package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.voice.PushToTalkOutcome
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkReason
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkSession
import com.lightworldtech.tobiassistant.domain.voice.PushToTalkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

/**
 * TA-MASTER-004 P0-1/P0-6 — Kotlin twin of PushToTalkSessionTests.cs: microphone capture
 * ends on release; cancellation, timeouts, lifecycle stops and late callbacks behave safely.
 */
class PushToTalkSessionTest {
    private class Clock { var ms = 0L; fun now(): Long = ms }

    private class Rig(finalizeMs: Int = PushToTalkSession.DEFAULT_FINALIZE_TIMEOUT_MS, maxMs: Int = PushToTalkSession.DEFAULT_MAX_CAPTURE_MS) {
        val clock = Clock()
        val outcomes = Collections.synchronizedList(ArrayList<PushToTalkOutcome>())
        val session = PushToTalkSession(clock::now, finalizeMs, maxMs).also { it.onCompleted = { o -> outcomes.add(o) } }
    }

    @Test
    fun releasing_the_button_ends_capture_and_a_final_transcript_completes_the_session() {
        val r = Rig()
        val id = r.session.begin()
        assertTrue(r.session.isMicrophoneOpen)
        r.session.onPartial(id, "pa")
        r.session.release()
        assertFalse(r.session.isMicrophoneOpen)                   // capture is over the moment the button is released
        assertEquals(PushToTalkState.FINALIZING, r.session.state)
        r.session.onFinal(id, "pause")
        val o = r.outcomes.single()
        assertEquals(id, o.sessionId)
        assertEquals("pause", o.transcript)
        assertEquals(PushToTalkReason.FINAL_RESULT, o.reason)
        assertEquals(PushToTalkState.IDLE, r.session.state)
    }

    @Test
    fun no_final_after_release_uses_the_last_partial_then_reports_nothing_heard() {
        val r = Rig(finalizeMs = 2000)
        val id = r.session.begin()
        r.session.onPartial(id, "next pa")
        r.session.release()
        r.clock.ms = 1999; r.session.tick()
        assertTrue(r.outcomes.isEmpty())                            // still waiting inside the window
        r.clock.ms = 2001; r.session.tick()
        val o = r.outcomes.single()
        assertEquals("next pa", o.transcript)
        assertEquals(PushToTalkReason.PARTIAL_RESULT, o.reason)
        assertFalse(o.isFinalTranscript)

        r.session.begin()
        r.session.release()
        r.clock.ms = 5000; r.session.tick()
        assertEquals(PushToTalkReason.NOTHING_HEARD, r.outcomes.last().reason)
        assertNull(r.outcomes.last().transcript)
    }

    @Test
    fun holding_the_button_too_long_times_out() {
        val r = Rig(maxMs = 5000)
        r.session.begin()
        r.clock.ms = 4999; r.session.tick()
        assertTrue(r.outcomes.isEmpty())
        assertTrue(r.session.isMicrophoneOpen)
        r.clock.ms = 5001; r.session.tick()
        val o = r.outcomes.single()
        assertEquals(PushToTalkReason.CAPTURE_TIMEOUT, o.reason)
        assertFalse(r.session.isMicrophoneOpen)
    }

    @Test
    fun cancel_ignores_every_late_callback_from_the_cancelled_session() {
        val r = Rig()
        val old = r.session.begin()
        r.session.cancel()
        assertEquals(PushToTalkReason.CANCELLED, r.outcomes.single().reason)

        r.session.onFinal(old, "delete this document")            // late callback: must be ignored
        r.session.onPartial(old, "delete")
        r.session.onError(old)
        assertEquals(1, r.outcomes.size)
        assertFalse(r.session.isCurrent(old))

        val current = r.session.begin()
        assertNotEquals(old, current)
        assertTrue(r.session.isCurrent(current))
    }

    @Test
    fun callbacks_from_a_superseded_session_cannot_complete_the_new_one() {
        val r = Rig()
        val first = r.session.begin()
        val second = r.session.begin()                              // a new press cancels the first session
        assertEquals(PushToTalkReason.CANCELLED, r.outcomes[0].reason)
        r.session.onFinal(first, "stale words")
        assertEquals(1, r.outcomes.size)                            // the stale callback produced nothing
        assertTrue(r.session.isMicrophoneOpen)                      // the new session is unaffected
        r.session.onFinal(second, "fresh words")
        assertEquals(1, r.outcomes.size)                            // held: kept until release
        r.session.release()
        assertEquals("fresh words", r.outcomes.last().transcript)
        assertEquals(second, r.outcomes.last().sessionId)
    }

    @Test
    fun a_recogniser_error_ends_the_session_once() {
        val r = Rig()
        val id = r.session.begin()
        r.session.onError(id)
        r.session.onError(id)                                       // duplicate error callback
        r.session.onFinal(id, "late")
        val o = r.outcomes.single()
        assertEquals(PushToTalkReason.NOTHING_HEARD, o.reason)
    }

    @Test
    fun unexpected_callbacks_while_idle_are_ignored() {
        val r = Rig()
        r.session.onFinal(99, "nobody is listening")
        r.session.onPartial(99, "x")
        r.session.onError(99)
        r.session.release()
        r.session.tick()
        assertTrue(r.outcomes.isEmpty())
        assertEquals(PushToTalkState.IDLE, r.session.state)
    }

    @Test
    fun lifecycle_pause_cancels_the_open_session() {
        val r = Rig()
        r.session.begin()
        assertTrue(r.session.isMicrophoneOpen)
        r.session.cancel()                                          // called from ON_PAUSE / ON_STOP / dispose
        assertFalse(r.session.isMicrophoneOpen)
        assertEquals(PushToTalkReason.CANCELLED, r.outcomes.single().reason)
    }

    @Test
    fun a_final_transcript_arriving_while_still_held_is_kept_and_release_completes_immediately() {
        val r = Rig()
        val id = r.session.begin()
        r.session.onFinal(id, "first")
        r.session.onFinal(id, "second")                             // latest final wins while held
        assertTrue(r.outcomes.isEmpty())
        r.session.release()
        val o = r.outcomes.single()
        assertEquals("second", o.transcript)
        assertTrue(o.isFinalTranscript)
    }

    @Test
    fun blank_and_partial_noise_never_count_as_speech() {
        val r = Rig()
        val id = r.session.begin()
        r.session.onPartial(id, "   ")
        r.session.onFinal(id, "")
        assertEquals(PushToTalkReason.NOTHING_HEARD, r.outcomes.single().reason)
    }

    @Test
    fun a_timed_out_session_rejects_the_callbacks_of_its_own_id() {
        val r = Rig(maxMs = 1000)
        val id = r.session.begin()
        r.clock.ms = 1001
        r.session.tick()
        assertEquals(PushToTalkReason.CAPTURE_TIMEOUT, r.outcomes.single().reason)
        r.session.onFinal(id, "said after the time limit")          // the recogniser may still deliver this
        assertEquals(1, r.outcomes.size)
    }

    @Test
    fun racing_release_callbacks_and_ticks_complete_a_session_exactly_once() {
        // Main thread (release), recogniser thread (final) and the timer (tick) can all try to
        // finish the same session; whichever wins, the outcome is raised once.
        repeat(300) {
            val ms = AtomicLong(0)
            val outcomes = Collections.synchronizedList(ArrayList<PushToTalkOutcome>())
            val session = PushToTalkSession({ ms.get() }, finalizeTimeoutMs = 0)
            session.onCompleted = { o -> outcomes.add(o) }
            val id = session.begin()
            session.onPartial(id, "race")
            session.release()
            ms.set(10)                                               // finalising window over: tick and onFinal both qualify
            val start = CountDownLatch(1)
            val threads = (1..8).map {
                Thread {
                    start.await()
                    session.onFinal(id, "final")
                    session.tick()
                    session.onError(id)
                    session.cancel()
                }
            }
            threads.forEach { it.start() }
            start.countDown()
            threads.forEach { it.join() }
            assertEquals(1, outcomes.size)
            assertEquals(id, outcomes[0].sessionId)
            assertTrue(outcomes[0].transcript != null)
            assertEquals(PushToTalkState.IDLE, session.state)
            assertFalse(session.isMicrophoneOpen)
        }
    }
}
