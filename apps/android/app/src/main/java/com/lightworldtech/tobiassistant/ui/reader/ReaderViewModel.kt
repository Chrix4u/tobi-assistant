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

data class ReaderUiState(
    val document: TobiDocument? = null,
    val sentenceIndex: Int = 0,
    val isPlaying: Boolean = false,     // actively reading aloud
    val isPaused: Boolean = false,      // paused mid-document
    val searchQuery: String = "",
    val searchHits: List<SearchHit> = emptyList(),
    val statusMessage: String = ""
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
        // announce instead of advancing.
        app.speaker.onUtteranceFailed = { utteranceId ->
            val failed = com.lightworldtech.tobiassistant.speech.TobiSpeaker.parseSentenceId(utteranceId)
            if (failed != null && failed == _state.value.sentenceIndex) {
                app.speaker.stop()
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isPaused = false,
                    statusMessage = (app as Context).getString(R.string.tts_failed)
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
     * Resolves the effective voice with the offline policy (P1-9) and
     * announces when the selected voice was replaced or when no offline
     * voice exists at all.
     */
    private fun applySpeechSettings() {
        val s = app.settings.settings.value
        val (effectiveVoice, fellBack) = app.speaker.resolveVoice(s.voiceName, s.offlineVoicesOnly)
        app.speaker.applySettings(s.speechRate, s.pitch, effectiveVoice)
        if (!announcedVoiceFallback) {
            announcedVoiceFallback = true
            val message = when {
                app.speaker.hasNoOfflineVoice() ->
                    (app as Context).getString(R.string.no_offline_voice)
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
            _state.value = st.copy(isPlaying = false, isPaused = true)
        } else {
            applySpeechSettings()
            speakAt(st.sentenceIndex)
            _state.value = st.copy(isPlaying = true, isPaused = false)
        }
    }

    fun stop() {
        app.speaker.stop()
        _state.value = _state.value.copy(isPlaying = false, isPaused = false)
        persistPosition()
    }

    private fun speakAt(index: Int) {
        val sentence = sentences.at(index) ?: return
        app.speaker.speakSentence(index, sentence.text)
        _state.value = _state.value.copy(sentenceIndex = index)
        schedulePersist()
    }

    /** Called by the TTS callback after a sentence finished. */
    private fun advance(fromIndex: Int) {
        if (fromIndex != _state.value.sentenceIndex) return // stale callback
        val next = fromIndex + 1
        if (next < sentences.size) {
            speakAt(next)
        } else {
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

    /** Any manual move stops ongoing speech and starts from the new position. */
    private fun skipTo(index: Int) {
        if (sentences.size == 0) return
        val bounded = index.coerceIn(0, sentences.size - 1)
        app.speaker.stop()
        val wasPlaying = _state.value.isPlaying
        _state.value = _state.value.copy(sentenceIndex = bounded, isPlaying = false, isPaused = false)
        persistPosition()
        if (wasPlaying) {
            applySpeechSettings()
            speakAt(bounded)
            _state.value = _state.value.copy(isPlaying = true)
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
                    label = ref.text.take(80)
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
