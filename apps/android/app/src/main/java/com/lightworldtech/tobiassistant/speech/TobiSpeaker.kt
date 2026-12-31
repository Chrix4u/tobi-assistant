package com.lightworldtech.tobiassistant.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Text-to-speech engine wrapper (core/contracts: ITextToSpeechEngine v1).
 *
 * Sequencing model: the reader queues ONE sentence at a time with a stable
 * utterance id ("sent:<n>") and is told when it completes, which keeps the
 * highlighted sentence and the spoken sentence in lock-step across engines.
 * Pause is implemented as stop-and-remember because Android TTS has no
 * reliable cross-engine pause API.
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

    /** Set when the engine reports a completed/failed utterance. */
    var onUtteranceDone: ((utteranceId: String) -> Unit)? = null

    private var tts: TextToSpeech? = null
    private var pendingUtterance: String? = null

    @Volatile var speechRate: Float = 1.0f
    @Volatile var pitch: Float = 1.0f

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
                if (utteranceId != null && utteranceId.startsWith("sent:")) {
                    onUtteranceDone?.invoke(utteranceId)
                }
                _state.value = SpeechState.Ready
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                onError(utteranceId)
            }
        })
    }

    /** Applies settings; call before/while playing. */
    fun applySettings(rate: Float, pitchValue: Float, voiceName: String?) {
        speechRate = rate
        pitch = pitchValue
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

    fun availableVoices(): List<String> = try {
        tts?.voices.orEmpty().map { it.name }.sorted()
    } catch (_: Exception) {
        emptyList()
    }

    /** Speaks one sentence. Anything already queued is flushed. */
    fun speakSentence(sentenceIndex: Int, text: String) {
        val engine = tts ?: return
        if (_state.value is SpeechState.Failed) return
        applySettings(speechRate, pitch, null)
        pendingUtterance = "sent:$sentenceIndex"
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
