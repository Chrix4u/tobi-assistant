package com.lightworldtech.tobiassistant.ui.reader

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.db.BookmarkEntity
import com.lightworldtech.tobiassistant.domain.SearchEngine
import com.lightworldtech.tobiassistant.domain.SearchHit
import com.lightworldtech.tobiassistant.domain.SentenceIndex
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** §1: the two synchronized viewing modes. */
enum class ViewingMode { READING, ORIGINAL }

/**
 * TA-001B P0-04: explicit playback phases. "Queued" means the engine
 * ACCEPTED the utterance but audio has not started yet; "Speaking" means the
 * engine confirmed synthesis started; "Failed" never advances the position.
 */
enum class PlaybackPhase { IDLE, QUEUED, SPEAKING, PAUSED, COMPLETED, FAILED }

data class ReaderUiState(
    val document: TobiDocument? = null,
    val sentenceIndex: Int = 0,
    val isPlaying: Boolean = false,     // actively reading aloud
    val isPaused: Boolean = false,      // paused mid-document
    /** P0-04: explicit phase for UI labels and accessibility announcements. */
    val playbackPhase: PlaybackPhase = PlaybackPhase.IDLE,
    val searchQuery: String = "",
    val searchHits: List<SearchHit> = emptyList(),
    val statusMessage: String = "",
    /** §1: Reading view / Original view toggle. */
    val viewingMode: ViewingMode = ViewingMode.READING,
    /** §3: Follow Reading — keep the spoken sentence visible (default on). */
    val followReading: Boolean = true,
    /** §1: a Reprocess run is in progress. */
    val isReprocessing: Boolean = false
)

/**
 * Drives the reading experience: sentence-level TTS sequencing with
 * highlight, navigation (sentence/paragraph/page), search, bookmarks,
 * position persistence and exports.
 *
 * TA-001A:
 *  - P0-7: engine errors stop playback AT the failed sentence (never
 *    counted as completed) and are announced.
 *  - P0-6: pages with low recognition confidence are announced when the
 *    reader reaches them.
 *  - P1-9: the effective voice is resolved through the offline-voice policy
 *    and any fallback is announced.
 */
class ReaderViewModel(
    private val app: TobiApplication,
    private val documentId: Long
) : ViewModel() {

    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state

    private var sentences: SentenceIndex = SentenceIndex(emptyList())
    private var positionJob: Job? = null

    /** Pages already announced as low-confidence (P0-6). */
    private val announcedLowConfidencePages = mutableSetOf<Int>()

    /** Offline-voice warning already announced for this document (P1-9). */
    private var announcedVoiceFallback = false

    val bookmarks: StateFlow<List<BookmarkEntity>> =
        app.documents.observeBookmarks(documentId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // P0-7: a FAILED utterance is not a completed sentence — stop and
        // announce instead of advancing. (Stale generations are already
        // filtered inside TobiSpeaker, TA-001A §2.)
        app.speaker.onUtteranceFailed = { utteranceId ->
            val failed = com.lightworldtech.tobiassistant.speech.TobiSpeaker.parseSentenceId(utteranceId)
            if (failed != null && failed == _state.value.sentenceIndex) {
                val timedOut = app.speaker.state.value is
                    com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechState.Failed &&
                    (app.speaker.state.value as com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechState.Failed)
                        .reason == com.lightworldtech.tobiassistant.speech.TobiSpeaker.FailureReason.Timeout
                app.speaker.stop()
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isPaused = false,
                    playbackPhase = PlaybackPhase.FAILED,
                    statusMessage = (app as Context).getString(
                        if (timedOut) R.string.tts_timeout else R.string.tts_failed
                    )
                )
                persistPosition()
            }
        }
        // Wire TTS completion -> advance to the next sentence.
        app.speaker.onUtteranceDone = { utteranceId ->
            val spoken = com.lightworldtech.tobiassistant.speech.TobiSpeaker.parseSentenceId(utteranceId)
            if (spoken != null && _state.value.isPlaying) {
                advance(fromIndex = spoken)
            }
        }
        // TA-001A §2 / TA-001B P0-04: audio focus was lost (a call, another
        // media app). A TRANSIENT loss pauses and auto-resumes when focus
        // returns; a permanent loss stops. Either way the position is kept
        // and there is never a false playing state.
        app.speaker.onExternalStop = { transientLoss ->
            if (_state.value.isPlaying) {
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isPaused = true,
                    playbackPhase = PlaybackPhase.PAUSED,
                    statusMessage = (app as Context).getString(R.string.tts_interrupted)
                )
                persistPosition()
            }
        }
        // P0-04: focus regained after a transient interruption — resume
        // reading automatically from the paused position.
        app.speaker.onFocusRegained = {
            val st = _state.value
            if (!st.isPlaying && st.isPaused) {
                applySpeechSettings()
                if (speakAt(st.sentenceIndex)) {
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        isPaused = false,
                        playbackPhase = PlaybackPhase.QUEUED,
                        statusMessage = (app as Context).getString(R.string.tts_resumed)
                    )
                }
            }
        }
        // P0-04: the engine confirmed audio started — move Queued -> Speaking.
        viewModelScope.launch {
            app.speaker.state.collect { speakerState ->
                if (speakerState is com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechState.Speaking &&
                    _state.value.isPlaying && _state.value.playbackPhase == PlaybackPhase.QUEUED
                ) {
                    _state.value = _state.value.copy(playbackPhase = PlaybackPhase.SPEAKING)
                }
            }
        }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { app.documents.loadDocument(documentId) }
            if (loaded == null) {
                _state.value = _state.value.copy(statusMessage = (app as Context).getString(R.string.error_generic))
                return@launch
            }
            sentences = TextSegmenter.buildSentenceIndex(loaded)
            val saved = app.database.documentDao().getById(documentId)?.readingPosition ?: -1
            val start = if (saved in 0 until sentences.size) saved else 0
            // Carry the import summary note (unreadable/empty/low-confidence
            // pages) into the reader's status so it is announced (P0-5/P0-6).
            val importNote = app.pendingImportNote
            app.pendingImportNote = null
            _state.value = ReaderUiState(document = loaded, sentenceIndex = start, statusMessage = importNote ?: "")
            withContext(Dispatchers.IO) { app.documents.markOpened(documentId) }
            applySpeechSettings()
            if (importNote != null) {
                // The note must not linger on screen once announced.
                viewModelScope.launch {
                    delay(1500)
                    if (_state.value.statusMessage == importNote) _state.value = _state.value.copy(statusMessage = "")
                }
            }
        }
    }

    /**
     * Resolves the effective voice with the offline policy (P1-9) and the
     * P0-05 gender preference, and announces when the selected voice was
     * replaced, the preferred gender is unavailable, or no offline voice
     * exists at all. TA-001A §2: missing voice data is announced with
     * guidance instead of letting reading start silently inaudible.
     */
    private fun applySpeechSettings() {
        val s = app.settings.settings.value
        val gender = when (s.voiceGender) {
            com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.MALE ->
                com.lightworldtech.tobiassistant.speech.VoiceGender.MALE
            com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.FEMALE ->
                com.lightworldtech.tobiassistant.speech.VoiceGender.FEMALE
            else -> com.lightworldtech.tobiassistant.speech.VoiceGender.NOT_REPORTED
        }
        val (effectiveVoice, fellBack) =
            app.speaker.resolveVoice(s.voiceName, s.offlineVoicesOnly, gender)
        app.speaker.applySettings(s.speechRate, s.pitch, effectiveVoice)
        if (!announcedVoiceFallback) {
            announcedVoiceFallback = true
            val genderWanted = s.voiceGender !=
                com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.SYSTEM_DEFAULT
            val genderAvailable = !genderWanted ||
                app.speaker.availableVoices().any {
                    it.gender == gender && (!s.offlineVoicesOnly || it.offline)
                }
            val message = when {
                app.speaker.isLanguageMissing() ->
                    (app as Context).getString(R.string.tts_install_voice_data)
                app.speaker.hasNoOfflineVoice() ->
                    (app as Context).getString(R.string.no_offline_voice)
                genderWanted && !genderAvailable ->
                    (app as Context).getString(
                        R.string.voice_gender_unavailable,
                        (app as Context).getString(
                            if (gender == com.lightworldtech.tobiassistant.speech.VoiceGender.MALE)
                                R.string.voice_gender_male else R.string.voice_gender_female
                        )
                    )
                fellBack ->
                    (app as Context).getString(R.string.offline_voice_substituted)
                else -> null
            }
            if (message != null) {
                _state.value = _state.value.copy(statusMessage = message)
            }
        }
    }

    /** P0-6: announce low-confidence pages once as the reader reaches them. */
    fun announceLowConfidenceIfNeeded() {
        val doc = _state.value.document ?: return
        val sentence = sentences.at(_state.value.sentenceIndex) ?: return
        val page = doc.pages.getOrNull(sentence.pageIndex) ?: return
        if (page.lowConfidence && sentence.pageIndex !in announcedLowConfidencePages) {
            announcedLowConfidencePages.add(sentence.pageIndex)
            _state.value = _state.value.copy(
                statusMessage = (app as Context).getString(R.string.page_low_confidence)
            )
        }
    }

    // ------------------------------------------------------------ transport

    fun playPause() {
        val st = _state.value
        if (st.document == null) return
        if (st.isPlaying) {
            app.speaker.stop()
            _state.value = st.copy(isPlaying = false, isPaused = true, playbackPhase = PlaybackPhase.PAUSED)
            return
        }
        // TA-001A §2: only a QUEUED utterance may switch the reader into the
        // playing state — a blocked request reports WHY instead.
        when (app.speaker.state.value) {
            is com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechState.Failed -> {
                app.speaker.reinit()
                _state.value = st.copy(
                    isPlaying = false,
                    isPaused = false,
                    playbackPhase = PlaybackPhase.FAILED,
                    statusMessage = (app as Context).getString(R.string.tts_init_failed)
                )
                return
            }
            is com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechState.Initializing -> {
                _state.value = st.copy(
                    isPlaying = false,
                    isPaused = false,
                    playbackPhase = PlaybackPhase.IDLE,
                    statusMessage = (app as Context).getString(R.string.tts_starting)
                )
                return
            }
            else -> Unit
        }
        applySpeechSettings()
        if (speakAt(st.sentenceIndex)) {
            _state.value = _state.value.copy(
                isPlaying = true, isPaused = false, playbackPhase = PlaybackPhase.QUEUED
            )
        }
    }

    fun stop() {
        app.speaker.stop()
        _state.value = _state.value.copy(isPlaying = false, isPaused = false, playbackPhase = PlaybackPhase.IDLE)
        persistPosition()
    }

    /** Speaks a sentence; true only when the engine accepted it (§2). */
    private fun speakAt(index: Int): Boolean {
        val sentence = sentences.at(index) ?: return false
        val outcome = app.speaker.speakSentence(index, sentence.text)
        val blockedMessage = when ((outcome as? com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechOutcome.Blocked)?.reason) {
            com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.NotInitialized ->
                (app as Context).getString(R.string.tts_starting)
            com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.EngineFailed ->
                (app as Context).getString(R.string.tts_init_failed)
            com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.LanguageData ->
                (app as Context).getString(R.string.tts_install_voice_data)
            com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.VolumeMuted ->
                (app as Context).getString(R.string.tts_volume_muted)
            null -> null
        }
        return if (blockedMessage != null) {
            _state.value = _state.value.copy(
                isPlaying = false,
                isPaused = false,
                playbackPhase = PlaybackPhase.FAILED,
                statusMessage = blockedMessage
            )
            persistPosition()
            false
        } else {
            _state.value = _state.value.copy(sentenceIndex = index, playbackPhase = PlaybackPhase.QUEUED)
            schedulePersist()
            true
        }
    }

    /** Called by the TTS callback after a sentence finished. */
    private fun advance(fromIndex: Int) {
        if (fromIndex != _state.value.sentenceIndex) return // stale callback
        val next = fromIndex + 1
        if (next >= sentences.size) {
            _state.value = _state.value.copy(
                isPlaying = false,
                isPaused = false,
                playbackPhase = PlaybackPhase.COMPLETED,
                statusMessage = (app as Context).getString(R.string.reader_end_of_document)
            )
            // §5: reaching the end marks the document completed.
            viewModelScope.launch {
                withContext(Dispatchers.IO) { app.documents.markCompleted(documentId) }
            }
            persistPosition()
            return
        }
        if (!speakAt(next)) {
            // Engine refused the next sentence: stop, keep the position.
            _state.value = _state.value.copy(isPlaying = false, isPaused = false)
            persistPosition()
        }
    }

    fun nextSentence() = skipTo(_state.value.sentenceIndex + 1)
    fun previousSentence() = skipTo(_state.value.sentenceIndex - 1)

    fun nextParagraph() = skipTo(sentences.firstOfNextParagraph(_state.value.sentenceIndex))
    fun previousParagraph() = skipTo(sentences.firstOfParagraph(_state.value.sentenceIndex))

    fun nextPage() {
        val current = sentences.at(_state.value.sentenceIndex) ?: return
        val doc = _state.value.document ?: return
        if (current.pageIndex + 1 >= doc.pageCount) return // already on last page
        skipTo(sentences.firstOfPage(current.pageIndex + 1))
    }

    fun previousPage() {
        val current = sentences.at(_state.value.sentenceIndex) ?: return
        if (current.pageIndex == 0) return
        skipTo(sentences.firstOfPage(current.pageIndex - 1))
    }

    fun jumpTo(globalIndex: Int) = skipTo(globalIndex)

    /** TA-006: page number spoken by the user (1-based). False when out of range. */
    fun goToPage(page: Int): Boolean {
        val doc = _state.value.document ?: return false
        if (page < 1 || page > doc.pageCount) return false
        skipTo(sentences.firstOfPage(page - 1))
        return true
    }

    /** TA-006: a message for the reader's status line / announcements. */
    fun sayStatus(message: String) {
        _state.value = _state.value.copy(statusMessage = message)
    }

    /** Any manual move stops ongoing speech and starts from the new position. */
    private fun skipTo(index: Int) {
        if (sentences.size == 0) return
        val bounded = index.coerceIn(0, sentences.size - 1)
        app.speaker.stop()
        val wasPlaying = _state.value.isPlaying
        _state.value = _state.value.copy(
            sentenceIndex = bounded, isPlaying = false, isPaused = false,
            playbackPhase = PlaybackPhase.IDLE
        )
        persistPosition()
        if (wasPlaying) {
            applySpeechSettings()
            // §2: only a queued utterance re-enters the playing state.
            if (speakAt(bounded)) {
                _state.value = _state.value.copy(
                    isPlaying = true, playbackPhase = PlaybackPhase.QUEUED
                )
            }
        }
    }

    // ------------------------------------------------------------ search

    fun search(query: String) {
        val doc = _state.value.document ?: return
        _state.value = _state.value.copy(
            searchQuery = query,
            searchHits = SearchEngine.search(doc, sentences, query)
        )
    }

    fun clearSearch() {
        _state.value = _state.value.copy(searchQuery = "", searchHits = emptyList())
    }

    // ------------------------------------------------------------ bookmarks

    fun addBookmarkAtCurrentPosition() {
        val ref = sentences.at(_state.value.sentenceIndex) ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                app.documents.addBookmark(
                    documentId = documentId,
                    pageIndex = ref.pageIndex,
                    paragraphIndex = ref.paragraphIndex,
                    sentenceIndex = ref.sentenceIndex,
                    globalSentenceIndex = ref.globalIndex,
                    label = ref.text.take(80),
                    // §1: anchor sentence text so reprocessing can relocate.
                    anchorText = ref.text
                )
            }
            _state.value = _state.value.copy(
                statusMessage = (app as Context).getString(R.string.bookmark_added)
            )
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { withContext(Dispatchers.IO) { app.documents.deleteBookmark(id) } }
    }

    // ------------------------------------------------------------ viewing modes

    /** §1: synchronized switch between Reading view and Original view. */
    fun setViewingMode(mode: ViewingMode) {
        _state.value = _state.value.copy(viewingMode = mode)
    }

    /** §3: Follow Reading toggle (on by default). */
    fun setFollowReading(enabled: Boolean) {
        _state.value = _state.value.copy(followReading = enabled)
    }

    /**
     * §1: Reprocess Document — re-run extraction with the current engine,
     * keeping files, bookmarks (relocated) and reading history. The reading
     * position is preserved when it still exists in the new text.
     * P0-03: [forceOcr] lets the user demand full OCR re-reading of a PDF
     * whose embedded text layer is unreliable but was not auto-flagged.
     */
    fun reprocess(forceOcr: Boolean = false) {
        if (_state.value.isReprocessing) return
        _state.value = _state.value.copy(isReprocessing = true, statusMessage = (app as Context).getString(R.string.reprocess_running))
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val summary = app.documents.reprocessDocument(
                        documentId,
                        object : com.lightworldtech.tobiassistant.data.repository.DocumentRepository.ProgressListener {
                            override fun onStatus(message: String) {}
                            override fun onPage(page: Int, total: Int) {}
                        },
                        forceOcr = forceOcr
                    )
                    Either.Right(summary)
                } catch (e: Exception) {
                    Either.Left(e.message ?: "")
                }
            }
            when (result) {
                is Either.Right -> {
                    val reloaded = withContext(Dispatchers.IO) { app.documents.loadDocument(documentId) }
                    if (reloaded != null) {
                        sentences = TextSegmenter.buildSentenceIndex(reloaded)
                        val saved = _state.value.sentenceIndex
                        val bounded = if (saved in 0 until sentences.size) saved else 0
                        _state.value = _state.value.copy(document = reloaded, sentenceIndex = bounded)
                    }
                    val summaryNote = app.importSummaryNote(result.value)
                    _state.value = _state.value.copy(
                        isReprocessing = false,
                        statusMessage = (app as Context).getString(R.string.reprocess_done) +
                            if (summaryNote.isNotBlank()) " $summaryNote" else ""
                    )
                }
                is Either.Left -> {
                    _state.value = _state.value.copy(
                        isReprocessing = false,
                        statusMessage = (app as Context).getString(R.string.reprocess_failed, result.value)
                    )
                }
            }
        }
    }

    private sealed interface Either<out L, out R> {
        data class Left<out L>(val value: L) : Either<L, Nothing>
        data class Right<out R>(val value: R) : Either<Nothing, R>
    }

    // ------------------------------------------------------------ exports

    /** Plain-text export into a SAF-created document. */
    fun exportText(target: Uri, onDone: (Boolean) -> Unit) {
        val doc = _state.value.document ?: return onDone(false)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    (app as Context).contentResolver.openOutputStream(target)?.use { out ->
                        out.write(app.exports.buildPlainText(doc).toByteArray(Charsets.UTF_8))
                    } != null
                } catch (_: Exception) {
                    false
                }
            }
            _state.value = _state.value.copy(statusMessage = statusForExport(ok, 0))
            onDone(ok)
        }
    }

    /** Searchable-PDF export into a SAF-created document. */
    fun exportPdf(target: Uri, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            var fallbackLines = 0
            val ok = withContext(Dispatchers.IO) {
                try {
                    val tmp = File((app as Context).cacheDir, "export-tmp.pdf")
                    val result = app.exports.buildSearchablePdf(documentId, tmp)
                    fallbackLines = result.fallbackLines
                    (app as Context).contentResolver.openOutputStream(target)?.use { out ->
                        tmp.inputStream().use { it.copyTo(out) }
                    } != null
                } catch (_: Exception) {
                    false
                }
            }
            _state.value = _state.value.copy(statusMessage = statusForExport(ok, fallbackLines))
            onDone(ok)
        }
    }

    /** Builds the searchable PDF and returns a share intent (or null). */
    fun buildShareIntent(): Intent? {
        val doc = _state.value.document ?: return null
        return try {
            val name = doc.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim()
                .ifEmpty { "document" }.replace(' ', '_').take(60)
            val tmp = com.lightworldtech.tobiassistant.data.repository.ExportService.exportCacheFile(
                app.documents, documentId, "$name-Tobi.pdf"
            )
            // Synchronous build on the calling thread is acceptable for share:
            // the button handler already runs off the main thread via LaunchedEffect.
            val result = kotlinx.coroutines.runBlocking { app.exports.buildSearchablePdf(documentId, tmp) }
            if (result.fallbackLines > 0) {
                _state.value = _state.value.copy(
                    statusMessage = (app as Context).getString(R.string.export_fallback_lines, result.fallbackLines)
                )
            }
            val uri = FileProvider.getUriForFile(
                app, "${app.packageName}.fileprovider", tmp
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, doc.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun statusForExport(ok: Boolean, fallbackLines: Int): String = with(app as Context) {
        when {
            !ok -> getString(R.string.export_failed, getString(R.string.error_generic))
            fallbackLines > 0 -> getString(R.string.export_fallback_lines, fallbackLines)
            else -> getString(R.string.export_done)
        }
    }

    fun clearStatus() {
        _state.value = _state.value.copy(statusMessage = "")
    }

    // ------------------------------------------------------------ persistence

    private fun schedulePersist() {
        positionJob?.cancel()
        positionJob = viewModelScope.launch {
            delay(400)
            persistPosition()
        }
    }

    private fun persistPosition() {
        val index = _state.value.sentenceIndex
        viewModelScope.launch {
            withContext(Dispatchers.IO) { app.documents.saveReadingPosition(documentId, index) }
        }
    }

    override fun onCleared() {
        app.speaker.onUtteranceDone = null
        app.speaker.onUtteranceFailed = null
        app.speaker.stop()
        val index = _state.value.sentenceIndex
        // Fire-and-forget save: kotlinx runBlocking in onCleared is safe here.
        kotlinx.coroutines.runBlocking {
            withContext(Dispatchers.IO) { app.documents.saveReadingPosition(documentId, index) }
        }
        super.onCleared()
    }
}
