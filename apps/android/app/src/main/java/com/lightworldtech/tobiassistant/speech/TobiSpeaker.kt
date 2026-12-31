package com.lightworldtech.tobiassistant.speech

import android.content.Context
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
 * utterance id ("sent:<n>") and is told when it completes, which keeps the
 * highlighted sentence and the spoken sentence in lock-step across engines.
 * Pause is implemented as stop-and-remember because Android TTS has no
 * reliable cross-engine pause API.
 *
 * TA-001A P0-7: engine ERRORS are reported through [onUtteranceFailed] and
 * are NEVER treated as successfully completed sentences — the reader stops
 * at the failed sentence and announces the problem.
 */
class TobiSpeaker(private val context: Context) {

    sealed interface SpeechState {
        data object NotReady : SpeechState
        data object Ready : SpeechState
        data class Speaking(val utteranceId: String?) : SpeechState
        data class Paused(val utteranceId: String?) : SpeechState
        data object Failed : SpeechState
    }

    private val _state = MutableStateFlow<SpeechState>(SpeechState.NotReady)
    val state: StateFlow<SpeechState> = _state

    /** Set when the engine reports a COMPLETED utterance. */
    var onUtteranceDone: ((utteranceId: String) -> Unit)? = null

    /** Set when the engine FAILS on an utterance (P0-7). */
    var onUtteranceFailed: ((utteranceId: String) -> Unit)? = null

    private var tts: TextToSpeech? = null

    @Volatile var speechRate: Float = 1.0f
    @Volatile var pitch: Float = 1.0f

    /** Last voice the user selected (never reset per sentence). */
    @Volatile private var appliedVoiceName: String? = null

    val ready: Boolean get() = _state.value !is SpeechState.NotReady && _state.value !is SpeechState.Failed

    /** True while a content sentence is being spoken. */
    fun isBusy(): Boolean = _state.value is SpeechState.Speaking

    fun startup() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            _state.value = if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                SpeechState.Ready
            } else {
                SpeechState.Failed
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _state.value = SpeechState.Speaking(utteranceId)
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId != null && utteranceId.startsWith("sent:")) {
                    _state.value = SpeechState.Ready
                    onUtteranceDone?.invoke(utteranceId)
                } else {
                    _state.value = SpeechState.Ready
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
                if (utteranceId != null && utteranceId.startsWith("sent:")) {
                    // P0-7: a failed utterance is NOT a completed sentence.
                    _state.value = SpeechState.Ready
                    onUtteranceFailed?.invoke(utteranceId)
                } else {
                    _state.value = SpeechState.Ready
                }
            }
        })
    }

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
            return (offline ?: null) to (offline != null)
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

    /** Speaks one sentence. Anything already queued is flushed. */
    fun speakSentence(sentenceIndex: Int, text: String) {
        val engine = tts ?: return
        if (_state.value is SpeechState.Failed) return
        // Keep the user's voice selection — do NOT reset it per sentence.
        applySettings(speechRate, pitch, appliedVoiceName)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sent:$sentenceIndex")
    }

    /** Brief status message; never flushes active reading (queued additively). */
    fun speakStatus(text: String) {
        val engine = tts ?: return
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, "status:${System.nanoTime()}")
    }

    fun stop() {
        tts?.stop()
        _state.value = SpeechState.Ready
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        _state.value = SpeechState.NotReady
    }

    companion object {
        fun parseSentenceId(utteranceId: String): Int? =
            utteranceId.removePrefix("sent:").toIntOrNull()
    }
}
