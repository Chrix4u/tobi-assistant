package com.lightworldtech.tobiassistant.voice
import android.os.Bundle

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.domain.voice.TobiVoiceEngine
import com.lightworldtech.tobiassistant.domain.voice.VoiceIntent
import com.lightworldtech.tobiassistant.domain.voice.VoiceSource
import java.util.Locale

/**
 * TA-006 Tobi Voice on Android: push-to-talk through the phone's speech
 * recognizer. Tobi listens ONLY while the user holds the talk button. Before
 * listening, the caller's [duck] runs (Tobi pauses its own reading) so a
 * document being read aloud can never be heard back as a command; [unduck]
 * runs afterwards. Transcripts go to the shared TobiVoiceEngine, which alone
 * decides what runs. Offline recognition is preferred; Tobi itself never uses
 * the network (the app holds no internet permission).
 */
class PushToTalkController(private val context: Context) {

    val engine = TobiVoiceEngine()
    var onIntent: ((VoiceIntent) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null
    var duck: (() -> Unit)? = null
    var unduck: (() -> Unit)? = null

    var isListening: Boolean = false
        private set
    private var tick = 0
    private var recognizer: SpeechRecognizer? = null
    private var startedDucked = false

    val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening() {
        if (isListening) return
        if (!isAvailable) {
            onStatus?.invoke(context.getString(R.string.voice_unavailable))
            return
        }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        r.setRecognitionListener(listener)
        startedDucked = true
        duck?.invoke()
        isListening = true
        onStatus?.invoke(context.getString(R.string.voice_listening))
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500)
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            finishListening()
            onStatus?.invoke(context.getString(R.string.voice_error_start))
        }
    }

    /** The recognizer finalises on its own after speech; this only updates the button state. */
    fun stopListening() { /* end of speech is detected by the recognizer */ }

    fun cancel() {
        if (!isListening) return
        try { recognizer?.cancel() } catch (_: Exception) { }
        finishListening()
    }

    private fun finishListening() {
        isListening = false
        if (startedDucked) {
            startedDucked = false
            unduck?.invoke()
        }
    }

    fun dispose() {
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
    }

    private val listener = object : android.speech.RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { onStatus?.invoke(context.getString(R.string.voice_listening)) }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {
            finishListening()
            val message = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> context.getString(R.string.voice_nothing_heard)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> context.getString(R.string.voice_no_permission)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    context.getString(R.string.voice_needs_offline_language)
                else -> context.getString(R.string.voice_error_generic)
            }
            onStatus?.invoke(message)
        }
        override fun onResults(results: Bundle?) {
            finishListening()
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (text.isNullOrBlank()) {
                onStatus?.invoke(context.getString(R.string.voice_nothing_heard))
                return
            }
            onStatus?.invoke(context.getString(R.string.voice_heard, text))
            val intent = engine.submit(text, VoiceSource.MICROPHONE, tick++)
            intent.spokenReply?.takeIf { it.isNotBlank() }?.let { onStatus?.invoke(it) }
            onIntent?.invoke(intent)
        }
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
