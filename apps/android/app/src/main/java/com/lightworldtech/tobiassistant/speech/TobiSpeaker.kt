package com.lightworldtech.tobiassistant.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Engine-reported voice gender (P0-05). Derived ONLY from metadata the engine
 * itself provides (Voice.features gender tokens, or names that literally
 * contain "male"/"female") — never guessed from identifiers or simulated
 * with pitch. NOT_REPORTED means the engine gave no gender information.
 */
enum class VoiceGender { MALE, FEMALE, NOT_REPORTED }

/** One installable system voice, with its offline capability (TA-001A P1-9). */
data class VoiceInfo(
    val name: String,
    val displayName: String,
    /** True when the voice can synthesize without a network connection. */
    val offline: Boolean,
    /** Engine-reported gender; NOT_REPORTED when the engine says nothing. */
    val gender: VoiceGender = VoiceGender.NOT_REPORTED
)

/**
 * Text-to-speech engine wrapper (core/contracts: ITextToSpeechEngine v1).
 *
 * Sequencing model: the reader queues ONE sentence at a time with a stable
 * per-generation utterance id ("sent:<gen>:<n>[:<chunk>]") and is told when
 * it completes, which keeps the highlighted sentence and the spoken sentence
 * in lock-step across engines. Pause is implemented as stop-and-remember
 * because Android TTS has no reliable cross-engine pause API.
 *
 * TA-001A §2 (Android TTS failure, mandatory corrections):
 *  - waits for successful initialization before enabling reading;
 *  - verifies engine, language and installed voice data before speaking;
 *  - CHECKS the return value of [TextToSpeech.speak] and [TextToSpeech.setVoice];
 *  - distinguishes initializing / ready / speaking / failed states, so the UI
 *    can never show a false "playing" state while no audio is produced;
 *  - tags utterance ids with a generation counter so stale callbacks from a
 *    cancelled or restarted playback can never advance the position;
 *  - requests audio focus and routes speech to the media stream, and reports
 *    a muted media stream instead of silently reading.
 *
 * TA-001B P0-04 (speech reliability hardening):
 *  - TIMEOUT WATCHDOG: an utterance the engine accepted but never started
 *    (or never finished) is declared failed after an adaptive deadline — the
 *    silent "highlight moves but nothing speaks" engine death can no longer
 *    freeze the reader in a false playing state;
 *  - LONG SENTENCES are chunked to the engine's real input limit
 *    ([TextToSpeech.getMaxSpeechInputLength]) and the sentence only counts
 *    as completed when its LAST chunk finished;
 *  - Android speech ERROR CODES are mapped to human-readable reasons and
 *    exposed through the diagnostics panel;
 *  - audio focus: LOSS_TRANSIENT pauses reading (position kept),
 *    LOSS_TRANSIENT_CAN_DUCK keeps speaking, and focus GAIN auto-resumes a
 *    transiently paused playback ([onFocusRegained]);
 *  - the active audio route (speaker / wired / Bluetooth) is reported;
 *  - playback NEVER uses network voices while offline-only mode is on, so
 *    confidential document text is never transmitted to external services.
 */
class TobiSpeaker(private val context: Context) {

    // ------------------------------------------------------------- state

    sealed interface SpeechState {
        /** The engine is binding; onInit has not returned yet. */
        data object Initializing : SpeechState
        data object Ready : SpeechState
        data class Speaking(val utteranceId: String?) : SpeechState
        data class Failed(val reason: FailureReason) : SpeechState
    }

    enum class FailureReason { EngineInit, LanguageData, Timeout }

    /** Why a speak request was refused (never a silent no-op). */
    enum class BlockReason { NotInitialized, EngineFailed, LanguageData, VolumeMuted }

    sealed interface SpeechOutcome {
        /** Utterance accepted by the engine. */
        data object Queued : SpeechOutcome
        /** Refused — the reader must NOT show a playing state (§2). */
        data class Blocked(val reason: BlockReason) : SpeechOutcome
    }

    /** Result of the Settings "Test voice" probe. */
    enum class TestResult { None, Started, Completed, Failed }

    private val _state = MutableStateFlow<SpeechState>(SpeechState.Initializing)
    val state: StateFlow<SpeechState> = _state

    /** Set when the engine reports a COMPLETED content utterance. */
    var onUtteranceDone: ((utteranceId: String) -> Unit)? = null

    /** Set when the engine FAILS on an utterance (P0-7 / P0-04 timeout). */
    var onUtteranceFailed: ((utteranceId: String) -> Unit)? = null

    /** Audio focus lost (call or other app): transient=true -> auto-resume
     * may follow on focus gain. Stop or pause reading, keep the position. */
    var onExternalStop: ((transientLoss: Boolean) -> Unit)? = null

    /** Focus regained after a transient loss — auto-resume (P0-04). */
    var onFocusRegained: (() -> Unit)? = null

    private var tts: TextToSpeech? = null

    @Volatile var speechRate: Float = 1.0f
    @Volatile var pitch: Float = 1.0f

    /** Last voice the user selected (never reset per sentence). */
    @Volatile private var appliedVoiceName: String? = null

    /** True when the last setVoice() call failed (engine refused). */
    @Volatile private var voiceApplyFailed = false

    /** Utterance generation: bumped on stop/reinit so stale callbacks die. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)

    /** Result of the most recent "test:" utterance (Settings > Test voice). */
    @Volatile var lastTestResult: TestResult = TestResult.None

    /** True when the engine bound but the current language has no voice data. */
    @Volatile private var languageMissing = false

    /** Last engine error (P0-04 diagnostics): code + readable name. */
    @Volatile private var lastError: String? = null
    @Volatile private var lastErrorCode: Int = 0

    val ready: Boolean get() = _state.value is SpeechState.Ready
    val initializing: Boolean get() = _state.value is SpeechState.Initializing
    val failed: Boolean get() = _state.value is SpeechState.Failed

    /** True while a content sentence is being spoken. */
    fun isBusy(): Boolean = _state.value is SpeechState.Speaking

    // ------------------------------------------------------- watchdog (P0-04)

    /** Deadline for the engine to START speaking an accepted utterance. */
    private val startWatchdogMs = 5_000L

    /** Main-thread timer; TTS callbacks race benignly via the generation id. */
    private val watchdogHandler = Handler(Looper.getMainLooper())

    /** "sent:<gen>:<n>" currently in flight (chunk state tracked separately). */
    @Volatile private var expectedUtteranceId: String? = null
    @Volatile private var expectedChunkCount = 0
    @Volatile private var expectedChunkIndex = 0
    @Volatile private var expectedChunkTexts: List<String> = emptyList()
    @Volatile private var watchdogArmed = false

    private val watchdog = Runnable {
        val id = expectedUtteranceId ?: return@Runnable
        if (!watchdogArmed) return@Runnable
        // The engine accepted the utterance but never started/finished it —
        // the exact silent failure behind "highlight moves, no speech".
        lastErrorCode = -999
        lastError = "engine timeout: accepted utterance never produced audio"
        _state.value = SpeechState.Failed(FailureReason.Timeout)
        generation.incrementAndGet() // everything in flight is now stale
        try { tts?.stop() } catch (_: Exception) { }
        watchdogArmed = false
        abandonFocus()
        onUtteranceFailed?.invoke(id)
    }

    private fun armWatchdog(timeoutMs: Long) {
        watchdogArmed = true
        watchdogHandler.removeCallbacks(watchdog)
        watchdogHandler.postDelayed(watchdog, timeoutMs)
    }

    private fun disarmWatchdog() {
        watchdogArmed = false
        watchdogHandler.removeCallbacks(watchdog)
    }

    // ------------------------------------------------------------- lifecycle

    fun startup() {
        if (tts != null) return
        _state.value = SpeechState.Initializing
        val engine = TextToSpeech(context) { status -> handleInit(status) }
        tts = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null) return
                if (utteranceId.startsWith("test:")) {
                    lastTestResult = TestResult.Started
                }
                if (utteranceId.startsWith("sent:")) {
                    // accepted AND producing audio: give it a finish deadline
                    // scaled by text length and the user's reading speed.
                    val chars = expectedChunkTexts.getOrNull(expectedChunkIndex)?.length ?: 400
                    val estimateSec = chars / (13.0 * speechRate.coerceAtLeast(0.5f)) + 4.0
                    armWatchdog((estimateSec * 1000).toLong().coerceIn(8_000L, 300_000L))
                }
                if (utteranceId.startsWith("sent:") || utteranceId.startsWith("test:")) {
                    _state.value = SpeechState.Speaking(utteranceId)
                }
            }

            override fun onDone(utteranceId: String?) {
                when {
                    utteranceId == null -> {
                        _state.value = SpeechState.Ready
                        onAnnouncementCompleted?.invoke()
                    }
                    utteranceId.startsWith("test:") -> {
                        lastTestResult = TestResult.Completed
                        _state.value = SpeechState.Ready
                    }
                    utteranceId.startsWith("sent:") -> {
                        val parsed = parseUtterance(utteranceId) ?: return
                        val (gen, sentence, chunk) = parsed
                        if (gen != generation.get()) return // stale
                        if (chunk != null && chunk + 1 < expectedChunkCount) {
                            // long sentence: speak the next chunk; the
                            // sentence completes only when the LAST chunk did
                            armWatchdog(startWatchdogMs)
                            speakChunk(chunk + 1)
                            return
                        }
                        disarmWatchdog()
                        expectedUtteranceId = null
                        _state.value = SpeechState.Ready
                        abandonFocus()
                        // report the canonical sentence id to the reader
                        onUtteranceDone?.invoke("sent:$gen:$sentence")
                    }
                    else -> {
                        _state.value = SpeechState.Ready
                        // TA-003: announcements ("status:" ids) report completion so
                        // the screen-reader scheduler can advance its queue.
                        if (utteranceId.startsWith("status:")) onAnnouncementCompleted?.invoke()
                    }
                }
            }

            /** API 23+: the engine stopped an utterance without completing it
             * (service killed, queue displaced). NOT a completed sentence. */
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId == null || !utteranceId.startsWith("sent:")) return
                val (gen, _, _) = parseUtterance(utteranceId) ?: return
                if (gen != generation.get()) return // our own stop — already stale
                disarmWatchdog()
                expectedUtteranceId = null
                _state.value = SpeechState.Ready
                abandonFocus()
                lastError = "engine stopped the utterance before it finished"
                lastErrorCode = -998
                onUtteranceFailed?.invoke("sent:$gen:${parseUtterance(utteranceId)!!.second}")
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleError(utteranceId, -1)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleError(utteranceId, errorCode)
            }

            private fun handleError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == null) {
                    _state.value = SpeechState.Ready
                    return
                }
                if (utteranceId.startsWith("test:")) {
                    lastTestResult = TestResult.Failed
                    lastErrorCode = errorCode
                    lastError = describeErrorCode(errorCode)
                    _state.value = SpeechState.Ready
                    return
                }
                if (!utteranceId.startsWith("sent:")) {
                    _state.value = SpeechState.Ready
                    return
                }
                val parsed = parseUtterance(utteranceId) ?: return
                if (parsed.first != generation.get()) return // stale, already cancelled
                // P0-7: a failed utterance is NOT a completed sentence.
                disarmWatchdog()
                expectedUtteranceId = null
                lastErrorCode = errorCode
                lastError = describeErrorCode(errorCode)
                _state.value = SpeechState.Ready
                abandonFocus()
                onUtteranceFailed?.invoke("sent:${parsed.first}:${parsed.second}")
            }
        })
    }

    /** TA-001A §2: allow a clean retry after a failed/lost engine. */
    fun reinit() {
        shutdown()
        startup()
    }

    private fun handleInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            _state.value = SpeechState.Failed(FailureReason.EngineInit)
            return
        }
        val engine = tts ?: run {
            _state.value = SpeechState.Failed(FailureReason.EngineInit)
            return
        }
        try {
            // Speech must play on the media stream with speech content type
            // so volume buttons and routing behave like a reading app (§2).
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (_: Exception) {
            // Some engines reject attributes; the default stream still works.
        }
        languageMissing = !ensureUsableLanguage()
        _state.value = SpeechState.Ready
    }

    /**
     * Picks a language the engine actually HAS data for: the system locale
     * first, then generic English, then US English. Returns false when no
     * variant has installed voice data — reading is then blocked with an
     * actionable message instead of silently producing no audio (§2).
     */
    private fun ensureUsableLanguage(): Boolean {
        val engine = tts ?: return false
        val candidates = listOf(
            Locale.getDefault(),
            Locale("en"),
            Locale.US,
            Locale.UK
        ).distinctBy { it.toString() }
        for (locale in candidates) {
            try {
                val result = engine.setLanguage(locale)
                if (result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    return true
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    /** True when the engine bound but no voice data is installed. */
    fun isLanguageMissing(): Boolean = languageMissing

    /** Intent that opens the system flow installing voice data (or null). */
    fun installVoiceDataIntent(): android.content.Intent? = try {
        android.content.Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------- settings

    /** Applies settings; call before/while playing. P0-04: the result of
     * setVoice() is CHECKED — a refusal is visible in diagnostics and the
     * engine default is kept instead of pretending the voice is active. */
    fun applySettings(rate: Float, pitchValue: Float, voiceName: String?) {
        speechRate = rate
        pitch = pitchValue
        appliedVoiceName = voiceName
        voiceApplyFailed = false
        val engine = tts ?: return
        try {
            engine.setSpeechRate(rate)
            engine.setPitch(pitchValue)
            if (voiceName != null) {
                val match = engine.voices?.firstOrNull { it.name == voiceName }
                if (match != null) {
                    val result = engine.setVoice(match)
                    if (result != TextToSpeech.SUCCESS) {
                        voiceApplyFailed = true
                        appliedVoiceName = null
                    }
                } else {
                    voiceApplyFailed = true
                    appliedVoiceName = null
                }
            }
            // voiceName == null keeps the engine default (system default).
        } catch (_: Exception) {
            voiceApplyFailed = true
            appliedVoiceName = null
        }
    }

    /**
     * All installable voices with their offline capability and ENGINE-REPORTED
     * gender (P0-05). Gender comes only from metadata the engine itself
     * provides — never guessed from identifiers or pitch.
     */
    fun availableVoices(): List<VoiceInfo> = try {
        tts?.voices.orEmpty()
            .map { voice ->
                VoiceInfo(
                    name = voice.name,
                    displayName = voice.name,
                    offline = isOfflineVoice(voice),
                    gender = reportedGender(voice)
                )
            }
            .sortedBy { it.name }
    } catch (_: Exception) {
        emptyList()
    }

    /** Engine-reported gender only: feature tokens ("gender=male") or names
     * that literally contain male/female. NOT_REPORTED when the engine is
     * silent — the UI shows that honestly instead of guessing (P0-05). */
    private fun reportedGender(voice: Voice): VoiceGender {
        try {
            for (feature in voice.features.orEmpty()) {
                val f = feature.lowercase()
                if (f.contains("gender")) {
                    if (f.contains("female")) return VoiceGender.FEMALE
                    if (f.contains("male")) return VoiceGender.MALE
                }
            }
        } catch (_: Exception) {
        }
        val name = voice.name.lowercase()
        if (name.contains("female")) return VoiceGender.FEMALE
        if (name.contains("male")) return VoiceGender.MALE
        return VoiceGender.NOT_REPORTED
    }

    private fun isOfflineVoice(voice: Voice): Boolean =
        !voice.isNetworkConnectionRequired

    /**
     * Resolves the voice to actually use. Preference order: an explicit voice
     * name; otherwise a voice matching the requested GENDER (P0-05); when
     * offline-only mode is on, network-dependent voices are refused and the
     * best offline voice is used instead; null means "engine default".
     * Returns (voiceNameOrNull, fellBack: Boolean).
     */
    fun resolveVoice(
        preferredName: String?,
        offlineOnly: Boolean,
        preferredGender: VoiceGender = VoiceGender.NOT_REPORTED
    ): Pair<String?, Boolean> {
        val voices = voiceList()
        if (preferredName != null) {
            val preferred = voices.firstOrNull { it.name == preferredName }
            if (preferred != null) {
                if (!offlineOnly || !preferred.isNetworkConnectionRequired) return preferredName to false
                // preferred voice needs a network: substitute an offline voice
                val offline = pickOfflineWithGender(voices, VoiceGender.NOT_REPORTED)
                return offline to true
            }
        }
        if (preferredGender != VoiceGender.NOT_REPORTED) {
            val gendered = voices.filter { reportedGender(it) == preferredGender }
            if (gendered.isNotEmpty()) {
                val offline = gendered.firstOrNull { !it.isNetworkConnectionRequired }
                if (offline != null) return offline.name to false
                if (!offlineOnly) return gendered.first().name to false
                // gendered voices exist but all need network + offline-only:
                val fallback = pickOfflineWithGender(voices, VoiceGender.NOT_REPORTED)
                return fallback to true
            }
            // no voice of that gender: system default (flagged by caller)
        }
        if (!offlineOnly) return preferredName to false
        // Even the "default" may be a network voice: pick an offline one.
        val offline = pickOfflineWithGender(voices, VoiceGender.NOT_REPORTED)
        return offline to (offline != null)
    }

    private fun voiceList(): List<Voice> = try {
        tts?.voices?.toList() ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    private fun pickOfflineWithGender(voices: Collection<Voice>, gender: VoiceGender): String? =
        voices.firstOrNull { !it.isNetworkConnectionRequired && (gender == VoiceGender.NOT_REPORTED || reportedGender(it) == gender) }?.name

    private fun firstOfflineVoice(): String? = try {
        voiceList().firstOrNull { !it.isNetworkConnectionRequired }?.name
    } catch (_: Exception) {
        null
    }

    /** True when the device exposes no offline-capable voice at all. */
    fun hasNoOfflineVoice(): Boolean = firstOfflineVoice() == null &&
        (try { tts?.voices.orEmpty().isNotEmpty() } catch (_: Exception) { false })

    // ------------------------------------------------------------- speaking

    /** The engine's real per-utterance input limit (fallback: 4000 chars). */
    private fun maxUtteranceChars(): Int = try {
        val limit = TextToSpeech.getMaxSpeechInputLength()
        (limit - 200).coerceAtLeast(500)
    } catch (_: Exception) {
        3800
    }

    /**
     * P0-04: splits a sentence into chunks the engine can actually accept
     * (delegates to the pure SpeechChunker so the logic is JVM-testable).
     */
    fun chunkForEngine(text: String, limit: Int = maxUtteranceChars()): List<String> =
        com.lightworldtech.tobiassistant.domain.SpeechChunker.chunk(text, limit)

    /**
     * Speaks one content sentence. Anything already queued is flushed.
     * TA-001A §2: the return value of speak() is CHECKED and a refusal is
     * reported so the reader never enters a false "playing" state.
     * TA-001B P0-04: long sentences are chunked; a WATCHDOG declares the
     * utterance failed when the engine never starts/finishes it.
     */
    fun speakSentence(sentenceIndex: Int, text: String): SpeechOutcome {
        val engine = tts ?: return SpeechOutcome.Blocked(BlockReason.NotInitialized)
        val st = _state.value
        if (st is SpeechState.Failed) return SpeechOutcome.Blocked(BlockReason.EngineFailed)
        if (st is SpeechState.Initializing) return SpeechOutcome.Blocked(BlockReason.NotInitialized)
        if (languageMissing) return SpeechOutcome.Blocked(BlockReason.LanguageData)
        if (text.isBlank()) return SpeechOutcome.Blocked(BlockReason.EngineFailed)
        // A muted media stream means TTS is INAUDIBLE: refuse and explain,
        // rather than "reading" a document nobody can hear (§2).
        if (mediaVolume() == 0) return SpeechOutcome.Blocked(BlockReason.VolumeMuted)

        val chunks = chunkForEngine(text)
        if (chunks.isEmpty()) return SpeechOutcome.Blocked(BlockReason.EngineFailed)

        // Keep the user's voice selection — do NOT reset it per sentence.
        applySettings(speechRate, pitch, appliedVoiceName)
        requestFocus()
        val gen = generation.get()
        expectedUtteranceId = "sent:$gen:$sentenceIndex"
        expectedChunkTexts = chunks
        expectedChunkCount = chunks.size
        expectedChunkIndex = 0
        armWatchdog(startWatchdogMs)
        return speakChunk(0)
    }

    /** Sends chunk [index] of the current sentence; guards every return. */
    private fun speakChunk(index: Int): SpeechOutcome {
        val engine = tts ?: return SpeechOutcome.Blocked(BlockReason.EngineFailed)
        val id = expectedUtteranceId ?: return SpeechOutcome.Blocked(BlockReason.EngineFailed)
        val chunks = expectedChunkTexts
        val text = chunks.getOrNull(index) ?: return SpeechOutcome.Blocked(BlockReason.EngineFailed)
        val gen = generation.get()
        expectedChunkIndex = index
        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "$id:$index")
        } catch (_: Exception) {
            -1
        }
        return if (result == TextToSpeech.SUCCESS) {
            SpeechOutcome.Queued
        } else {
            if (index == 0) { disarmWatchdog(); expectedUtteranceId = null }
            abandonFocus()
            SpeechOutcome.Blocked(BlockReason.EngineFailed)
        }
    }

    /**
     * Settings > Test voice: speaks a short sample through the exact same
     * path as reading and records the outcome for the UI (§2). The utterance
     * carries the current generation so it dies on stop().
     */
    fun speakTest(text: String): SpeechOutcome {
        val engine = tts ?: return SpeechOutcome.Blocked(BlockReason.NotInitialized)
        val st = _state.value
        if (st is SpeechState.Failed) return SpeechOutcome.Blocked(BlockReason.EngineFailed)
        if (st is SpeechState.Initializing) return SpeechOutcome.Blocked(BlockReason.NotInitialized)
        if (languageMissing) return SpeechOutcome.Blocked(BlockReason.LanguageData)
        if (mediaVolume() == 0) return SpeechOutcome.Blocked(BlockReason.VolumeMuted)
        applySettings(speechRate, pitch, appliedVoiceName)
        requestFocus()
        lastTestResult = TestResult.None
        val gen = generation.get()
        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "test:$gen")
        } catch (_: Exception) {
            -1
        }
        return if (result == TextToSpeech.SUCCESS) SpeechOutcome.Queued
        else {
            abandonFocus()
            SpeechOutcome.Blocked(BlockReason.EngineFailed)
        }
    }

    /** TA-003: screen-reader announcement. [interrupt] flushes whatever is
     * speaking (preemption); otherwise the message queues additively. */
    fun speakAnnouncement(text: String, interrupt: Boolean) {
        val engine = tts ?: return
        if (languageMissing) return
        try {
            engine.speak(
                text, if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                null, "status:${System.nanoTime()}"
            )
        } catch (_: Exception) {
        }
    }

    /** Set by the screen-reader scheduler: an announcement finished speaking. */
    var onAnnouncementCompleted: (() -> Unit)? = null

    /** Brief status message; never flushes active reading (queued additively). */
    fun speakStatus(text: String) {
        val engine = tts ?: return
        if (languageMissing) return // no voice data: speaking is silent anyway
        try {
            engine.speak(text, TextToSpeech.QUEUE_ADD, null, "status:${System.nanoTime()}")
        } catch (_: Exception) {
        }
    }

    fun stop() {
        generation.incrementAndGet() // all in-flight callbacks become stale
        disarmWatchdog()
        expectedUtteranceId = null
        pausedByTransientLoss = false
        try { tts?.stop() } catch (_: Exception) { }
        _state.value = SpeechState.Ready
        abandonFocus()
    }

    fun shutdown() {
        generation.incrementAndGet()
        disarmWatchdog()
        expectedUtteranceId = null
        pausedByTransientLoss = false
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        abandonFocus()
        _state.value = SpeechState.Initializing
    }

    // ------------------------------------------------------------- diagnostics

    /** Snapshot for the Settings diagnostics panel and the on-device test
     * procedure (§2 / P0-04): engine, language availability, voice, media
     * volume, audio route, focus state and the last engine error. */
    data class TtsDiagnostics(
        val engineName: String?,
        val engineCount: Int,
        val languageName: String?,
        val languageMissing: Boolean,
        val voiceName: String?,
        val voiceOffline: Boolean?,
        val voiceGender: VoiceGender,
        val voiceApplyFailed: Boolean,
        val offlineVoicesAvailable: Int,
        val maleVoicesAvailable: Int,
        val femaleVoicesAvailable: Int,
        val mediaVolume: Int,
        val mediaVolumeMax: Int,
        val audioRoute: String,
        val audioActive: Boolean,
        val focusHeld: Boolean,
        val focusRequestResult: String,
        val lastError: String?,
        val state: SpeechState
    )

    fun diagnostics(): TtsDiagnostics {
        val engine = tts
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val voices = try { engine?.voices.orEmpty() } catch (_: Exception) { emptyList<Voice>() }
        val currentVoice = try { engine?.voice } catch (_: Exception) { null }
        val voiceInfos = voices.map { VoiceInfo(it.name, it.name, isOfflineVoice(it), reportedGender(it)) }
        return TtsDiagnostics(
            engineName = try { engine?.defaultEngine } catch (_: Exception) { null },
            engineCount = try { engine?.engines?.size ?: 0 } catch (_: Exception) { 0 },
            languageName = try { engine?.language?.toString() } catch (_: Exception) { null },
            languageMissing = languageMissing,
            voiceName = currentVoice?.name ?: appliedVoiceName,
            voiceOffline = currentVoice?.let { !it.isNetworkConnectionRequired },
            voiceGender = currentVoice?.let { reportedGender(it) } ?: VoiceGender.NOT_REPORTED,
            voiceApplyFailed = voiceApplyFailed,
            offlineVoicesAvailable = voiceInfos.count { it.offline },
            maleVoicesAvailable = voiceInfos.count { it.gender == VoiceGender.MALE && it.offline },
            femaleVoicesAvailable = voiceInfos.count { it.gender == VoiceGender.FEMALE && it.offline },
            mediaVolume = mediaVolume(),
            mediaVolumeMax = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0,
            audioRoute = audioRouteLabel(),
            audioActive = try { am?.isMusicActive == true } catch (_: Exception) { false },
            focusHeld = focusRequest != null || focusListener != null,
            focusRequestResult = when (lastFocusResult) {
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "granted"
                AudioManager.AUDIOFOCUS_REQUEST_FAILED -> "failed"
                AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "delayed"
                else -> "not requested"
            },
            lastError = lastError,
            state = _state.value
        )
    }

    /** Human-readable active media output route (P0-04 audio routing). */
    private fun audioRouteLabel(): String = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "unknown"
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        when {
            outputs.any { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP } -> "Bluetooth headphones"
            outputs.any { it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET } -> "Wired headphones"
            outputs.any { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } -> "Device speaker"
            else -> "unknown"
        }
    } catch (_: Exception) {
        "unknown"
    }

    /** Maps Android TTS error codes to readable reasons (P0-04). */
    fun describeErrorCode(code: Int): String = when (code) {
        TextToSpeech.ERROR_SYNTHESIS -> "engine failed to synthesize the text"
        TextToSpeech.ERROR_NETWORK -> "voice requires a network connection (not installed for offline use)"
        TextToSpeech.ERROR_NETWORK_TIMEOUT -> "network timeout (voice requires a network connection)"
        TextToSpeech.ERROR_INVALID_REQUEST -> "engine rejected the request (invalid text or parameters)"
        TextToSpeech.ERROR_OUTPUT -> "audio output failed"
        TextToSpeech.ERROR_SERVICE -> "speech engine service failure"
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "voice data is not installed yet"
        -998 -> "engine stopped the utterance before it finished"
        -999 -> "engine timeout: accepted utterance never produced audio"
        else -> "unknown speech error ($code)"
    }

    private fun mediaVolume(): Int = try {
        (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
            ?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
    } catch (_: Exception) {
        0
    }

    // ------------------------------------------------------------- audio focus

    private var focusRequest: AudioFocusRequest? = null
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null

    /** True when a LOSS_TRANSIENT paused us and GAIN should auto-resume. */
    @Volatile private var pausedByTransientLoss = false

    /** P0-04: result of the last audio-focus request, for diagnostics. */
    @Volatile private var lastFocusResult = 0

    private fun requestFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        abandonFocus()
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    // Someone else needs the audio permanently (a call):
                    // stop quietly; the reader persists the position.
                    pausedByTransientLoss = false
                    if (_state.value is SpeechState.Speaking) {
                        stop()
                        onExternalStop?.invoke(false)
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    // Temporary interruption: PAUSE (position kept) and mark
                    // for auto-resume when focus returns (P0-04).
                    if (_state.value is SpeechState.Speaking) {
                        pausedByTransientLoss = true
                        stop()
                        onExternalStop?.invoke(true)
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    // A notification wants to beep over us: keep speaking —
                    // reading continues underneath (P0-04).
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (pausedByTransientLoss) {
                        pausedByTransientLoss = false
                        onFocusRegained?.invoke()
                    }
                }
            }
        }
        focusListener = listener
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(listener)
                    .build()
                focusRequest = request
                lastFocusResult = am.requestAudioFocus(request) // P0-04: result checked
            } else {
                @Suppress("DEPRECATION")
                lastFocusResult = am.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (_: Exception) {
            lastFocusResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }
    }

    private fun abandonFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            val request = focusRequest
            if (Build.VERSION.SDK_INT >= 26 && request != null) {
                am.abandonAudioFocusRequest(request)
            } else {
                focusListener?.let { am.abandonAudioFocus(it) }
            }
        } catch (_: Exception) {
        }
        focusRequest = null
        focusListener = null
    }

    companion object {
        /**
         * Parses "sent:<gen>:<n>" (whole sentence) and "sent:<gen>:<n>:<chunk>"
         * into (generation, sentenceIndex, chunkIndex-or-null).
         */
        fun parseUtterance(utteranceId: String): Triple<Int, Int, Int?>? {
            val parts = utteranceId.split(':')
            if (parts.size < 3) return null
            if (parts[0] != "sent") return null
            val gen = parts[1].toIntOrNull() ?: return null
            val n = parts[2].toIntOrNull() ?: return null
            val chunk = if (parts.size >= 4) parts[3].toIntOrNull() else null
            return Triple(gen, n, chunk)
        }

        /** Legacy helper: sentence index of a "sent:" id (gen/chunk ignored). */
        fun parseSentenceId(utteranceId: String): Int? =
            parseUtterance(utteranceId)?.second
    }
}
