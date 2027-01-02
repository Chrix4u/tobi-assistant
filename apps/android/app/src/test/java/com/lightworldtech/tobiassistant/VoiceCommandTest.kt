package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.voice.TobiVoiceEngine
import com.lightworldtech.tobiassistant.domain.voice.VoiceCommandId
import com.lightworldtech.tobiassistant.domain.voice.VoiceContext
import com.lightworldtech.tobiassistant.domain.voice.VoiceSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TA-MASTER-004 P0-2/P0-3/P0-6 — Kotlin twin of VoiceConfirmationTests.cs: time-based
 * confirmation expiry, confirmations bound to one document, bulk deletion disabled,
 * delayed and context-changed confirmations.
 */
class VoiceCommandTest {
    private class FakeClock { var elapsedMs = 0L; fun now(): Long = elapsedMs }

    private val docA = "documents/42"
    private val docB = "documents/43"

    private fun newEngine(): Pair<TobiVoiceEngine, FakeClock> {
        val clock = FakeClock()
        return TobiVoiceEngine { clock.now() } to clock
    }

    @Test
    fun phrases_map_to_commands() {
        val (engine, _) = newEngine()
        val cases = mapOf(
            "read" to VoiceCommandId.READ_ALOUD,
            "Read aloud, please." to VoiceCommandId.READ_ALOUD,
            "Tobi, start reading" to VoiceCommandId.READ_ALOUD,
            "stop reading" to VoiceCommandId.STOP_READING,
            "next page" to VoiceCommandId.NEXT_PAGE,
            "read page" to VoiceCommandId.READ_PAGE,
            "pause" to VoiceCommandId.PAUSE,
            "SPEAK SLOWER" to VoiceCommandId.SPEAK_SLOWER,
            "my documents" to VoiceCommandId.OPEN_DOCUMENTS,
            "braille" to VoiceCommandId.OPEN_BRAILLE
        )
        for ((utterance, expected) in cases) {
            val intent = engine.submit(utterance, VoiceSource.MICROPHONE)
            assertEquals(utterance, expected, intent.command)
            assertFalse(intent.needsConfirmation)
        }
    }

    @Test
    fun arguments_are_extracted_for_pages_and_search() {
        val (engine, _) = newEngine()
        assertEquals("3", engine.submit("go to page three", VoiceSource.MICROPHONE).argument)
        assertEquals("12", engine.submit("page 12", VoiceSource.MICROPHONE).argument)
        assertEquals("5", engine.submit("read page five", VoiceSource.MICROPHONE).argument)
        assertEquals("contract terms", engine.submit("search for contract terms", VoiceSource.MICROPHONE).argument)
        assertNull(engine.submit("go to page", VoiceSource.MICROPHONE).argument)
        assertEquals(VoiceCommandId.NONE, engine.submit("make me a sandwich", VoiceSource.MICROPHONE).command)
    }

    @Test
    fun confirmation_expires_after_30_seconds_of_monotonic_time_not_after_N_utterances() {
        val (engine, clock) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertNotNull(engine.pending)
        assertEquals(30_000L, engine.pending!!.expiresAtMs)                        // clock starts at 0

        // many utterances inside the window do not expire it
        repeat(10) { engine.submit("still there?", VoiceSource.MICROPHONE, VoiceContext(docA)) }
        clock.elapsedMs = 29_999
        val justInTime = engine.submit("yes", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertTrue(justInTime.wasConfirmation)
        assertTrue(justInTime.confirmed)
        assertEquals(docA, justInTime.targetId)
    }

    @Test
    fun a_delayed_yes_is_not_a_confirmation() {
        val (engine, clock) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        clock.elapsedMs = 30_001
        val late = engine.submit("yes", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertFalse(late.wasConfirmation)
        assertEquals(VoiceCommandId.NONE, late.command)
        assertNull(engine.pending)
        assertTrue(late.spokenReply!!.contains("expired"))
    }

    @Test
    fun confirmation_is_bound_to_the_document_that_was_open() {
        val (engine, _) = newEngine()
        val first = engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertTrue(first.needsConfirmation)
        assertEquals(docA, first.targetId)
        val yes = engine.submit("yes", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertTrue(engine.isConfirmationValidFor(yes, VoiceContext(docA)))
        assertFalse(engine.isConfirmationValidFor(yes, VoiceContext(docB)))
        assertFalse(engine.isConfirmationValidFor(yes, VoiceContext.NONE))
    }

    @Test
    fun changing_the_open_document_invalidates_the_pending_confirmation() {
        val (engine, _) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        // the user opens another document, then says yes
        val yes = engine.submit("yes", VoiceSource.MICROPHONE, VoiceContext(docB))
        assertFalse(yes.wasConfirmation)
        assertFalse(yes.confirmed)
        assertEquals(VoiceCommandId.NONE, yes.command)
        assertNull(engine.pending)
        assertTrue(yes.spokenReply!!.contains("changed"))
        assertTrue(yes.spokenReply!!.contains("Nothing was done"))
    }

    @Test
    fun the_ui_can_drop_a_pending_confirmation_the_moment_the_document_changes() {
        val (engine, _) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertFalse(engine.invalidateConfirmation(VoiceContext(docA)))    // same document: still pending
        assertNotNull(engine.pending)
        assertTrue(engine.invalidateConfirmation(VoiceContext(docB)))      // another document: dropped at once
        assertNull(engine.pending)
        assertFalse(engine.invalidateConfirmation(VoiceContext(docB)))     // nothing left to drop
    }

    @Test
    fun deleting_a_document_requires_an_open_document_to_bind_to() {
        val (engine, _) = newEngine()
        val r = engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext.NONE)
        assertFalse(r.needsConfirmation)
        assertNull(engine.pending)
        assertTrue(r.spokenReply!!.contains("No document is open"))
    }

    @Test
    fun bulk_deletion_by_voice_is_disabled() {
        val (engine, _) = newEngine()
        for (phrase in listOf("delete everything", "delete all my documents", "delete all data", "erase everything")) {
            val r = engine.submit(phrase, VoiceSource.MICROPHONE, VoiceContext(docA))
            assertEquals(phrase, VoiceCommandId.NONE, r.command)
            assertFalse(r.needsConfirmation)
            assertNull(engine.pending)
            assertTrue(r.spokenReply!!.contains("not available"))
        }
        // and a later "yes" confirms nothing
        val yes = engine.submit("yes", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertFalse(yes.wasConfirmation)
    }

    @Test
    fun a_pending_confirmation_blocks_other_commands_until_answered() {
        val (engine, _) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        val chatter = engine.submit("delete this document and read the next page", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertEquals(VoiceCommandId.NONE, chatter.command)
        assertFalse(chatter.confirmed)
        assertNotNull(engine.pending)
        val notYes = engine.submit("yes maybe later read the document about deleting", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertFalse(notYes.confirmed)
        assertNotNull(engine.pending)
        val no = engine.submit("no thanks", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertTrue(no.wasConfirmation); assertFalse(no.confirmed); assertNull(engine.pending)
    }

    @Test
    fun a_clean_yes_confirms_and_a_clean_no_cancels() {
        val (engine, _) = newEngine()
        for (reply in listOf("yes", "yes please", "confirm", "confirmed", "do it", "Yes.")) {
            engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
            val r = engine.submit(reply, VoiceSource.MICROPHONE, VoiceContext(docA))
            assertTrue(reply, r.wasConfirmation); assertTrue(reply, r.confirmed); assertEquals(docA, r.targetId)
        }
        for (reply in listOf("no", "no thanks", "no idea", "cancel", "Cancel it", "don't", "do not")) {
            engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
            val r = engine.submit(reply, VoiceSource.MICROPHONE, VoiceContext(docA))
            assertTrue(reply, r.wasConfirmation); assertFalse(reply, r.confirmed)
            assertEquals(VoiceCommandId.DELETE_DOCUMENT, r.command)
            assertEquals(docA, r.targetId)
            assertNull(engine.pending)
        }
    }

    @Test
    fun a_yes_with_other_words_attached_never_confirms() {
        // The confirmation is for ONE action on ONE document; a reply that names something else is not a yes.
        for (reply in listOf("yes delete the other document", "yes maybe later", "yesterday", "confirm nothing", "do it later", "confirmed but not yet")) {
            val (engine, _) = newEngine()
            engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
            val r = engine.submit(reply, VoiceSource.MICROPHONE, VoiceContext(docA))
            assertFalse(reply, r.confirmed)
            assertFalse(reply, r.wasConfirmation)
            assertNotNull(engine.pending)
            assertTrue(r.spokenReply!!.contains("yes to confirm"))
        }
    }

    @Test
    fun cancel_clears_a_pending_confirmation() {
        val (engine, _) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        // "cancel" is a clean answer to the confirmation: it declines the delete and nothing runs
        val cancel = engine.submit("cancel", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertTrue(cancel.wasConfirmation); assertFalse(cancel.confirmed)
        assertEquals(VoiceCommandId.DELETE_DOCUMENT, cancel.command)
        assertNull(engine.pending)
        // another cancel phrase that is not a yes/no closes the confirmation as the Cancel command
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        val neverMind = engine.submit("never mind", VoiceSource.MICROPHONE, VoiceContext(docA))
        assertEquals(VoiceCommandId.CANCEL, neverMind.command)
        assertTrue(neverMind.wasConfirmation); assertFalse(neverMind.confirmed)
        assertNull(engine.pending)
    }

    @Test
    fun document_and_external_text_can_never_start_a_command_or_a_confirmation() {
        val (engine, _) = newEngine()
        engine.submit("delete this document", VoiceSource.MICROPHONE, VoiceContext(docA))
        for (source in listOf(VoiceSource.DOCUMENT_SPEECH, VoiceSource.EXTERNAL_TEXT)) {
            val yes = engine.submit("yes", source, VoiceContext(docA))
            assertTrue(yes.rejected); assertFalse(yes.confirmed); assertNotNull(engine.pending)
            val r = engine.submit("read", source, VoiceContext(docA))
            assertTrue(r.rejected)
        }
    }

    @Test
    fun help_no_longer_advertises_bulk_deletion() {
        val (engine, _) = newEngine()
        val help = engine.submit("what can I say", VoiceSource.MICROPHONE).spokenReply!!
        assertTrue(help.contains("read the document aloud"))
        assertTrue(help.contains("delete this document"))
        assertFalse(help.contains("delete everything"))
    }
}
