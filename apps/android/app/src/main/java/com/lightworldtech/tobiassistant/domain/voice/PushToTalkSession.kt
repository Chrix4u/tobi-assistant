package com.lightworldtech.tobiassistant.domain.voice

enum class PushToTalkState { IDLE, LISTENING, FINALIZING }

/** Why a push-to-talk session ended. */
enum class PushToTalkReason {
    FINAL_RESULT,     // the recogniser delivered a final transcript
    PARTIAL_RESULT,   // released; no final arrived in time — the last partial transcript is used
    NOTHING_HEARD,    // released; nothing was recognised
    RECOGNISER_ERROR,
    CAPTURE_TIMEOUT,  // held longer than the maximum capture time
    CANCELLED         // cancelled by the user, lifecycle or a new session
}

/** Exactly one outcome per session. Carries the session id so an adapter can tell it from a stale callback. */
data class PushToTalkOutcome(
    val sessionId: Int,
    val transcript: String?,
    val reason: PushToTalkReason,
    val isFinalTranscript: Boolean
)

/**
 * Push-to-talk session logic (TA-MASTER-004 P0-1), shared by every platform (twin of
 * PushToTalkSession.cs): the microphone is open only between [begin] and the outcome.
 * Releasing the button ends capture and starts a short finalising window in which a final
 * transcript may still arrive; after that the last partial transcript is used, or
 * "nothing heard" is reported. Every callback carries the session id it belongs to, so a
 * late callback from a cancelled or superseded session is ignored instead of being
 * mistaken for current speech. Held sessions time out, so a button that is never released
 * cannot leave the microphone open.
 * Thread-safe: the release comes from the main thread, recogniser callbacks from the
 * recogniser's thread and the time limit from a timer, and a session is completed exactly
 * once whichever of them gets there first.
 */
class PushToTalkSession(
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val finalizeTimeoutMs: Int = DEFAULT_FINALIZE_TIMEOUT_MS,
    private val maxCaptureMs: Int = DEFAULT_MAX_CAPTURE_MS
) {
    private val gate = Any()
    private var nextSessionId = 1
    private var activeSession: Int? = null
    private var beganAtMs = 0L
    private var releaseAtMs = 0L
    private var lastFinal: String? = null
    private var lastPartial: String? = null
    private var heardAnything = false

    @Volatile var state: PushToTalkState = PushToTalkState.IDLE
        private set
    val activeSessionId: Int? get() = synchronized(gate) { activeSession }
    val isMicrophoneOpen: Boolean get() = state == PushToTalkState.LISTENING

    /** Raised exactly once per session with the transcript to submit (or null when nothing was heard).
     *  Raised outside the session lock, on whichever thread completed the session. */
    var onCompleted: ((PushToTalkOutcome) -> Unit)? = null

    /** Starts a session. A session already in progress is cancelled first. */
    fun begin(): Int {
        var superseded: PushToTalkOutcome? = null
        val id: Int
        synchronized(gate) {
            activeSession?.let { previous -> superseded = PushToTalkOutcome(previous, null, PushToTalkReason.CANCELLED, false) }
            id = nextSessionId++
            activeSession = id
            lastFinal = null
            lastPartial = null
            heardAnything = false
            beganAtMs = elapsedMs()
            releaseAtMs = 0
            state = PushToTalkState.LISTENING
        }
        superseded?.let { onCompleted?.invoke(it) }
        return id
    }

    /** The button was released: capture must stop now. Ends immediately when a final transcript already exists. */
    fun release() {
        var outcome: PushToTalkOutcome? = null
        synchronized(gate) {
            if (state != PushToTalkState.LISTENING || activeSession == null) return
            releaseAtMs = elapsedMs()
            val final = lastFinal
            if (final != null) outcome = finishLocked(PushToTalkOutcome(activeSession!!, final, PushToTalkReason.FINAL_RESULT, true))
            else state = PushToTalkState.FINALIZING
        }
        outcome?.let { onCompleted?.invoke(it) }
    }

    fun onPartial(sessionId: Int, text: String?) {
        synchronized(gate) {
            if (activeSession != sessionId || state == PushToTalkState.IDLE) return
            if (text.isNullOrBlank()) return
            lastPartial = text.trim()
            heardAnything = true
        }
    }

    /** A final transcript. During capture the latest final replaces earlier ones; after release it completes the session. */
    fun onFinal(sessionId: Int, text: String?) {
        if (text.isNullOrBlank()) { onError(sessionId); return }
        var outcome: PushToTalkOutcome? = null
        synchronized(gate) {
            if (activeSession != sessionId || state == PushToTalkState.IDLE) return
            val trimmed = text.trim()
            lastFinal = trimmed
            heardAnything = true
            if (state == PushToTalkState.FINALIZING) outcome = finishLocked(PushToTalkOutcome(sessionId, trimmed, PushToTalkReason.FINAL_RESULT, true))
        }
        outcome?.let { onCompleted?.invoke(it) }
    }

    /** The recogniser stopped (error, or cancelled by release). Anything heard so far is kept. */
    fun onError(sessionId: Int) {
        var outcome: PushToTalkOutcome? = null
        synchronized(gate) {
            if (activeSession != sessionId || state == PushToTalkState.IDLE) return
            outcome = finishLocked(heardLocked(sessionId))
        }
        outcome?.let { onCompleted?.invoke(it) }
    }

    /** User cancel, lifecycle pause, or disposal. Any callback for the cancelled session becomes stale. */
    fun cancel() {
        var outcome: PushToTalkOutcome? = null
        synchronized(gate) {
            activeSession?.let { id -> outcome = finishLocked(PushToTalkOutcome(id, null, PushToTalkReason.CANCELLED, false)) }
        }
        outcome?.let { onCompleted?.invoke(it) }
    }

    /** Call periodically (every [TICK_INTERVAL_MS]). Enforces the capture and finalising time limits. */
    fun tick() {
        var outcome: PushToTalkOutcome? = null
        synchronized(gate) {
            val id = activeSession ?: return
            val now = elapsedMs()
            if (state == PushToTalkState.LISTENING && now - beganAtMs >= maxCaptureMs) {
                val transcript = if (heardAnything) (lastFinal ?: lastPartial) else null
                outcome = finishLocked(PushToTalkOutcome(id, transcript, PushToTalkReason.CAPTURE_TIMEOUT, lastFinal != null))
            } else if (state == PushToTalkState.FINALIZING && now - releaseAtMs >= finalizeTimeoutMs) {
                outcome = finishLocked(heardLocked(id))
            }
        }
        outcome?.let { onCompleted?.invoke(it) }
    }

    /** True when the callback belongs to the session that is open right now. */
    fun isCurrent(sessionId: Int): Boolean = synchronized(gate) { activeSession == sessionId }

    private fun heardLocked(sessionId: Int): PushToTalkOutcome =
        if (heardAnything) PushToTalkOutcome(sessionId, lastPartial, PushToTalkReason.PARTIAL_RESULT, false)
        else PushToTalkOutcome(sessionId, null, PushToTalkReason.NOTHING_HEARD, false)

    private fun finishLocked(outcome: PushToTalkOutcome): PushToTalkOutcome {
        activeSession = null
        state = PushToTalkState.IDLE
        lastFinal = null
        lastPartial = null
        return outcome
    }

    companion object {
        const val DEFAULT_FINALIZE_TIMEOUT_MS = 2500
        const val DEFAULT_MAX_CAPTURE_MS = 30_000
        const val TICK_INTERVAL_MS = 250
    }
}
