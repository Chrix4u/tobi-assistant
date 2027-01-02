package com.lightworldtech.tobiassistant.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkOutcome
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkSession
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkState
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkReason
import com.lightworldtech.tobiassistant.domain.voice.TobiVoiceEngine
import com.lightworldtech.tobiassistant.domain.voice.VoiceContext
import com.lightworldtech.tobiassistant.domain.voice.VoiceIntent
import com.lightworldtech.tobiassistant.domain.voice.VoiceSource
import java.util.Locale

/**
 * TA-006 / TA-MASTER-004 P0-1 Tobi Voice on Android: push-to-talk through the phone's
 * ON-DEVICE speech recognizer. Tobi listens ONLY while the user holds the talk button:
 * [stopListening] is called the moment the finger or switch is released and ends capture
 * (the recognizer's stopListening), then a short finalising window (2.5 s) lets the final
 * transcript arrive; otherwise the last partial transcript, or "nothing heard", is used.
 * A session that is never released is closed by Tobi after 30 s. Leaving the screen
 * ([cancel]) closes it too. Every recognizer callback is attributed to the session whose
 * capture produced it, so a late callback from an earlier session can never be mistaken
 * for current speech.
 *
 * On-device recognition is VERIFIED, not assumed (P0-5): the controller only uses the
 * recognizer returned by [SpeechRecognizer.createOnDeviceSpeechRecognizer], which exists on
 * Android 12 (API 31) and later only when the device reports on-device recognition. There is
 * no network fallback and the old "prefer offline" hint is gone — a preference flag is not
 * proof of local processing. On any other device Tobi Voice reports a clear unavailable
 * state. The app holds no internet permission.
 *
 * Before listening, the caller's [duck] runs (Tobi pauses its own reading) so a document
 * being read aloud cannot be heard back as a command; [unduck] runs afterwards. Transcripts
 * go to the shared [TobiVoiceEngine], which alone decides what runs.
 */
class PushToTalkController(private val context: Context) {

    val engine = TobiVoiceEngine()
    var onIntent: ((VoiceIntent) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null
    var duck: (() -> Unit)? = null
    var unduck: (() -> Unit)? = null

    private val session = PushToTalkSession()
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var startedDucked = false
    private var voiceContext = VoiceContext.NONE
    private var capturingSessionId: Int? = null     // the session the recognizer is capturing for

    /** True while the microphone is open (the button is held). Observable, so the button can show it. */
    var isListening: Boolean by mutableStateOf(false)
        private set

    /** True while a released session is still waiting for its final transcript. */
    val isFinalizing: Boolean get() = session.state == PushToTalkState.FINALIZING

    /** Why Tobi Voice is unavailable on this device, or null when on-device recognition is present. */
    val unavailableReason: String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) null
        else context.getString(R.string.voice_needs_on_device)

    val isAvailable: Boolean get() = unavailableReason == null

    init {
        session.onCompleted = { outcome -> onSessionCompleted(outcome) }
    }

    /** Starts one utterance. The document that is open now is passed in so a destructive
     *  confirmation can be bound to it. Tobi's own speech is silenced first. */
    fun startListening(voiceContext: VoiceContext = VoiceContext.NONE) {
        this.voiceContext = voiceContext
        if (isListening) return
        if (!isAvailable) {
            onStatus?.invoke(unavailableReason ?: context.getString(R.string.voice_unavailable))
            return
        }
        if (session.state != PushToTalkState.IDLE) session.cancel()   // a new press supersedes a session still finalising
        startedDucked = true
        duck?.invoke()
        val id = session.begin()
        capturingSessionId = id
        isListening = true
        onStatus?.invoke(context.getString(R.string.voice_listening))
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, PushToTalkSession.TICK_INTERVAL_MS.toLong())

        val r = recognizer ?: createRecognizer().also { recognizer = it }
        if (r == null) { failStart(); return }
        r.setRecognitionListener(listener)
        try {
            r.startListening(recognizerIntent())
        } catch (e: Exception) {
            try { r.cancel() } catch (_: Exception) { }
            failStart()
        }
    }

    private fun failStart() {
        session.cancel()
        capturingSessionId = null
        onStatus?.invoke(context.getString(R.string.voice_error_start))
    }

    /** The button was released: capture ends now. The final transcript may still arrive during the finalising window. */
    fun stopListening() {
        if (!session.isMicrophoneOpen) return
        session.release()
        try { recognizer?.stopListening() } catch (_: Exception) { }   // the recognizer closes the microphone
    }

    /** User cancel, screen left, app backgrounded, or disposal: the microphone closes and nothing is executed. */
    fun cancel() {
        session.cancel()
        stopCapture()
    }

    private fun stopCapture() {
        try { recognizer?.cancel() } catch (_: Exception) { }
        capturingSessionId = null
    }

    /** The document that is open now. A pending destructive confirmation bound to another document is dropped. */
    fun setContext(voiceContext: VoiceContext) {
        this.voiceContext = voiceContext
        if (engine.invalidateConfirmation(voiceContext))
            onStatus?.invoke(context.getString(R.string.voice_confirmation_cancelled))
    }

    private val tick = object : Runnable {
        override fun run() {
            session.tick()
            if (session.state != PushToTalkState.IDLE) handler.postDelayed(this, PushToTalkSession.TICK_INTERVAL_MS.toLong())
        }
    }

    private fun onSessionCompleted(outcome: PushToTalkOutcome) {
        handler.removeCallbacks(tick)
        if (outcome.reason == PushToTalkReason.CAPTURE_TIMEOUT) stopCapture()   // the limit closes the microphone
        isListening = false
        if (startedDucked) {
            startedDucked = false
            unduck?.invoke()
        }
        if (outcome.reason == PushToTalkReason.CANCELLED) {
            onStatus?.invoke(context.getString(R.string.voice_cancelled))
            return
        }
        val text = outcome.transcript
        if (text == null) {
            onStatus?.invoke(context.getString(
                when (outcome.reason) {
                    PushToTalkReason.CAPTURE_TIMEOUT -> R.string.voice_capture_timeout
                    PushToTalkReason.RECOGNISER_ERROR -> R.string.voice_error_generic
                    else -> R.string.voice_nothing_heard
                }
            ))
            return
        }
        onStatus?.invoke(context.getString(R.string.voice_heard, text))
        val intent = engine.submit(text, VoiceSource.MICROPHONE, voiceContext)
        intent.spokenReply?.takeIf { it.isNotBlank() }?.let { onStatus?.invoke(it) }
        onIntent?.invoke(intent)
    }

    fun dispose() {
        cancel()
        handler.removeCallbacks(tick)
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
    }

    private fun createRecognizer(): SpeechRecognizer? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: Exception) { null }
        } else null

    private fun recognizerIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500)
    }

    /** One listener per capture; it reports to the session the capture belongs to (stale callbacks are ignored by the session). */
    private val listener = object : android.speech.RecognitionListener {
        private val sessionId: Int? get() = capturingSessionId
        override fun onReadyForSpeech(params: Bundle?) { onStatus?.invoke(context.getString(R.string.voice_listening)) }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {
            val id = sessionId ?: return
            session.onError(id)
            val message = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> context.getString(R.string.voice_nothing_heard)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> context.getString(R.string.voice_no_permission)
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    context.getString(R.string.voice_needs_offline_language)
                SpeechRecognizer.ERROR_CLIENT -> return          // follows stopListening()/cancel(): not an error for the user
                else -> context.getString(R.string.voice_error_generic)
            }
            onStatus?.invoke(message)
        }
        override fun onResults(results: Bundle?) {
            val id = sessionId ?: return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            session.onFinal(id, text)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val id = sessionId ?: return
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            session.onPartial(id, text)
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
