package com.lightworldtech.tobiassistant.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** One installable system voice, with its offline capability (TA-001A P1-9). */
data class VoiceInfo(
    val name: String,
    val displayName: String,
    /** True when the voice can synthesize without a network connection. */
    val offline: Boolean
)

/**
 * Text-to-speech engine wrapper (core/contracts: ITextToSpeechEngine v1).
 *
 * Sequencing model: the reader queues ONE sentence at a time with a stable
 * per-generation utterance id ("sent:<gen>:<n>") and is told when it
 * completes, which keeps the highlighted sentence and the spoken sentence in
 * lock-step across engines. Pause is implemented as stop-and-remember because
 * Android TTS has no reliable cross-engine pause API.
 *
 * TA-001A §2 (Android TTS failure, mandatory corrections):
 *  - waits for successful initialization before enabling reading;
 *  - verifies engine, language and installed voice data before speaking;
 *  - CHECKS the return value of [TextToSpeech.speak];
 *  - distinguishes initializing / ready / speaking / failed states, so the UI
 *    can never show a false "playing" state while no audio is produced;
 *  - tags utterance ids with a generation counter so stale callbacks from a
 *    cancelled or restarted playback can never advance the position;
 *  - requests audio focus and routes speech to STREAM_MEDIA, and reports a
 *    muted media stream instead of silently reading.
 * TA-001A P0-7: engine ERRORS are reported through [onUtteranceFailed] and
 * are NEVER treated as successfully completed sentences.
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

    enum class FailureReason { EngineInit, LanguageData }

    /** Why a speak request was refused (TA-001A §2: never a silent no-op). */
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

    /** Set when the engine FAILS on an utterance (P0-7). */
    var onUtteranceFailed: ((utteranceId: String) -> Unit)? = null

    /** Set when audio focus is lost (call/other app) — stop reading quietly. */
    var onExternalStop: (() -> Unit)? = null

    private var tts: TextToSpeech? = null

    @Volatile var speechRate: Float = 1.0f
    @Volatile var pitch: Float = 1.0f

    /** Last voice the user selected (never reset per sentence). */
    @Volatile private var appliedVoiceName: String? = null

    /** Utterance generation: bumped on stop/reinit so stale callbacks die. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)

    /** Result of the most recent "test:" utterance (Settings > Test voice). */
    @Volatile var lastTestResult: TestResult = TestResult.None

    /** True when the engine bound but the current language has no voice data. */
    @Volatile private var languageMissing = false

    val ready: Boolean get() = _state.value is SpeechState.Ready
    val initializing: Boolean get() = _state.value is SpeechState.Initializing
    val failed: Boolean get() = _state.value is SpeechState.Failed

    /** True while a content sentence is being spoken. */
    fun isBusy(): Boolean = _state.value is SpeechState.Speaking

    // ------------------------------------------------------------- lifecycle

    fun startup() {
        if (tts != null) return
        _state.value = SpeechState.Initializing
        val engine = TextToSpeech(context) { status -> handleInit(status) }
        tts = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId != null && utteranceId.startsWith("test:")) {
                    lastTestResult = TestResult.Started
                }
                if (utteranceId != null && (utteranceId.startsWith("sent:") || utteranceId.startsWith("test:"))) {
                    _state.value = SpeechState.Speaking(utteranceId)
                }
            }

            override fun onDone(utteranceId: String?) {
                when {
                    utteranceId == null -> _state.value = SpeechState.Ready
                    utteranceId.startsWith("test:") -> {
                        lastTestResult = TestResult.Completed
                        _state.value = SpeechState.Ready
                    }
                    utteranceId.startsWith("sent:") -> {
                        // Stale generations are dropped INSIDE the speaker so
                        // the reader can never act on a cancelled playback.
                        val (gen, _) = parseUtterance(utteranceId) ?: return
                        if (gen != generation.get()) return
                        _state.value = SpeechState.Ready
                        abandonFocus()
                        onUtteranceDone?.invoke(utteranceId)
                    }
                    else -> _state.value = SpeechState.Ready
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleError(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleError(utteranceId)
            }

            private fun handleError(utteranceId: String?) {
                if (utteranceId == null) {
                    _state.value = SpeechState.Ready
                    return
                }
                if (utteranceId.startsWith("test:")) {
                    lastTestResult = TestResult.Failed
                    _state.value = SpeechState.Ready
                    return
                }
                if (!utteranceId.startsWith("sent:")) {
                    _state.value = SpeechState.Ready
                    return
                }
                val (gen, _) = parseUtterance(utteranceId) ?: return
                if (gen != generation.get()) return // stale, already cancelled
                // P0-7: a failed utterance is NOT a completed sentence.
                _state.value = SpeechState.Ready
                abandonFocus()
                onUtteranceFailed?.invoke(utteranceId)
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
            // (setAudioAttributes exists since API 21; minSdk is 24.)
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

    /** Applies settings; call before/while playing. */
    fun applySettings(rate: Float, pitchValue: Float, voiceName: String?) {
        speechRate = rate
        pitch = pitchValue
        appliedVoiceName = voiceName
        try {
            tts?.setSpeechRate(rate)
            tts?.setPitch(pitchValue)
            if (voiceName != null) {
                val match = tts?.voices?.firstOrNull { it.name == voiceName }
                if (match != null) tts?.voice = match
            } else {
                tts?.voice = null
            }
        } catch (_: Exception) {
            // Engine may not support the requested voice; keep the default.
        }
    }

    /**
     * All installable voices with their offline capability. Network-only
     * voices are exposed so Settings can explain them, but the reader will
     * not use them while offline-only mode is on (TA-001A P1-9).
     */
    fun availableVoices(): List<VoiceInfo> = try {
        tts?.voices.orEmpty()
            .map { voice ->
                VoiceInfo(
                    name = voice.name,
                    displayName = voice.name,
                    offline = isOfflineVoice(voice)
                )
            }
            .sortedBy { it.name }
    } catch (_: Exception) {
        emptyList()
    }

    private fun isOfflineVoice(voice: Voice): Boolean =
        !voice.isNetworkConnectionRequired

    /**
     * Resolves the voice to actually use: when offline-only mode is on,
     * network-dependent voices are refused and the best offline voice is
     * used instead; null means "engine default".
     * Returns (voiceNameOrNull, fellBack: Boolean).
     */
    fun resolveVoice(preferredName: String?, offlineOnly: Boolean): Pair<String?, Boolean> {
        if (!offlineOnly) return preferredName to false
        if (preferredName == null) {
            // Even the "default" may be a network voice: pick an offline one.
            val offline = firstOfflineVoice()
            return offline to (offline != null)
        }
        val voices = try { tts?.voices.orEmpty() } catch (_: Exception) { emptyList() }
        val preferred = voices.firstOrNull { it.name == preferredName }
        if (preferred != null && !preferred.isNetworkConnectionRequired) return preferredName to false
        val offline = firstOfflineVoice()
        return offline to true
    }

    private fun firstOfflineVoice(): String? = try {
        tts?.voices.orEmpty()
            .firstOrNull { !it.isNetworkConnectionRequired }?.name
    } catch (_: Exception) {
        null
    }

    /** True when the device exposes no offline-capable voice at all. */
    fun hasNoOfflineVoice(): Boolean = firstOfflineVoice() == null &&
        (try { tts?.voices.orEmpty().isNotEmpty() } catch (_: Exception) { false })

    // ------------------------------------------------------------- speaking

    /**
     * Speaks one content sentence. Anything already queued is flushed.
     * TA-001A §2: the return value of speak() is CHECKED and a refusal is
     * reported so the reader never enters a false "playing" state.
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

        // Keep the user's voice selection — do NOT reset it per sentence.
        applySettings(speechRate, pitch, appliedVoiceName)
        requestFocus()
        val gen = generation.get()
        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sent:$gen:$sentenceIndex")
        } catch (_: Exception) {
            -1
        }
        return if (result == TextToSpeech.SUCCESS) {
            SpeechOutcome.Queued
        } else {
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
        try { tts?.stop() } catch (_: Exception) { }
        _state.value = SpeechState.Ready
        abandonFocus()
    }

    fun shutdown() {
        generation.incrementAndGet()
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
     * procedure (§2): engine, language availability, voice, media volume. */
    data class TtsDiagnostics(
        val engineName: String?,
        val engineCount: Int,
        val languageName: String?,
        val languageMissing: Boolean,
        val voiceName: String?,
        val voiceOffline: Boolean?,
        val offlineVoicesAvailable: Int,
        val mediaVolume: Int,
        val mediaVolumeMax: Int,
        val state: SpeechState
    )

    fun diagnostics(): TtsDiagnostics {
        val engine = tts
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val voices = try { engine?.voices.orEmpty() } catch (_: Exception) { emptyList<Voice>() }
        val currentVoice = try { engine?.voice } catch (_: Exception) { null }
        return TtsDiagnostics(
            engineName = try { engine?.defaultEngine } catch (_: Exception) { null },
            engineCount = try { engine?.engines?.size ?: 0 } catch (_: Exception) { 0 },
            languageName = try { engine?.language?.toString() } catch (_: Exception) { null },
            languageMissing = languageMissing,
            voiceName = currentVoice?.name,
            voiceOffline = currentVoice?.let { !it.isNetworkConnectionRequired },
            offlineVoicesAvailable = voices.count { !it.isNetworkConnectionRequired },
            mediaVolume = mediaVolume(),
            mediaVolumeMax = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0,
            state = _state.value
        )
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

    private fun requestFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        abandonFocus()
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            ) {
                // Someone else needs audio (a call, a video). Stop quietly;
                // the reader persists the position (§2 audio-focus behaviour).
                stop()
                onExternalStop?.invoke()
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
                am.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (_: Exception) {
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
        /** Parses "sent:<gen>:<n>" into (generation, sentenceIndex). */
        fun parseUtterance(utteranceId: String): Pair<Int, Int>? {
            val parts = utteranceId.split(':')
            if (parts.size != 3) return null
            val gen = parts[1].toIntOrNull() ?: return null
            val n = parts[2].toIntOrNull() ?: return null
            return gen to n
        }

        /** Legacy helper: sentence index of a "sent:" id (gen ignored). */
        fun parseSentenceId(utteranceId: String): Int? =
            parseUtterance(utteranceId)?.second
    }
}
