package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.voice.ConfirmationGate
import com.lightworldtech.tobiassistant.domain.voice.TobiVoiceEngine
import com.lightworldtech.tobiassistant.domain.voice.VoiceCommandId
import com.lightworldtech.tobiassistant.domain.voice.VoiceSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TA-006 Tobi Voice — Kotlin twin of VoiceCommandTests.cs. */
class VoiceCommandTest {
    private val engine = TobiVoiceEngine()

    @Test
    fun phrases_map_to_commands() {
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
            val intent = engine.submit(utterance, VoiceSource.MICROPHONE, 0)
            assertEquals(utterance, expected, intent.command)
            assertFalse(intent.needsConfirmation)
        }
    }

    @Test
    fun arguments_are_extracted_for_pages_and_search() {
        assertEquals("3", engine.submit("go to page three", VoiceSource.MICROPHONE, 0).argument)
        assertEquals("12", engine.submit("page 12", VoiceSource.MICROPHONE, 0).argument)
        assertEquals("5", engine.submit("read page five", VoiceSource.MICROPHONE, 0).argument)
        assertEquals("contract terms", engine.submit("search for contract terms", VoiceSource.MICROPHONE, 0).argument)
        assertNull(engine.submit("go to page", VoiceSource.MICROPHONE, 0).argument)
        assertEquals(VoiceCommandId.NONE, engine.submit("make me a sandwich", VoiceSource.MICROPHONE, 0).command)
    }

    @Test
    fun sensitive_commands_need_an_explicit_yes_after_the_prompt() {
        val first = engine.submit("delete everything", VoiceSource.MICROPHONE, 0)
        assertTrue(first.needsConfirmation)
        assertEquals(VoiceCommandId.DELETE_ALL_DATA, first.command)
        assertNotNull(engine.pending)
        val chatter = engine.submit("delete this document and read the next page", VoiceSource.MICROPHONE, 1)
        assertEquals(VoiceCommandId.NONE, chatter.command)
        assertFalse(chatter.confirmed)
        assertNotNull(engine.pending)
        val no = engine.submit("no thanks", VoiceSource.MICROPHONE, 2)
        assertTrue(no.wasConfirmation); assertFalse(no.confirmed); assertNull(engine.pending)
        engine.submit("delete this document", VoiceSource.MICROPHONE, 3)
        val yes = engine.submit("yes", VoiceSource.MICROPHONE, 4)
        assertTrue(yes.wasConfirmation); assertTrue(yes.confirmed)
        assertEquals(VoiceCommandId.DELETE_DOCUMENT, yes.command)
    }

    @Test
    fun a_sentence_that_merely_contains_delete_words_is_not_a_confirmation() {
        engine.submit("delete everything", VoiceSource.MICROPHONE, 0)
        val notYes = engine.submit("yes maybe later read the document about deleting", VoiceSource.MICROPHONE, 1)
        assertFalse(notYes.confirmed)
        assertNotNull(engine.pending)
    }

    @Test
    fun confirmations_expire_and_cancel_works() {
        engine.submit("delete everything", VoiceSource.MICROPHONE, 0)
        engine.submit("cancel", VoiceSource.MICROPHONE, 2)
        assertNull(engine.pending)
        engine.submit("delete everything", VoiceSource.MICROPHONE, 10)
        assertNotNull(engine.pending)
        val late = engine.submit("yes", VoiceSource.MICROPHONE, 10 + ConfirmationGate.LIFETIME_TICKS)
        assertFalse(late.wasConfirmation)
        assertEquals(VoiceCommandId.NONE, late.command)
    }

    @Test
    fun document_and_external_text_can_never_start_a_command() {
        for (source in listOf(VoiceSource.DOCUMENT_SPEECH, VoiceSource.EXTERNAL_TEXT)) {
            val r = engine.submit("delete everything", source, 0)
            assertTrue(r.rejected); assertEquals(VoiceCommandId.NONE, r.command); assertNull(engine.pending)
            assertTrue(engine.submit("read", source, 0).rejected)
        }
    }

    @Test
    fun help_lists_commands() {
        val r = engine.submit("what can I say", VoiceSource.MICROPHONE, 0)
        assertEquals(VoiceCommandId.HELP, r.command)
        assertTrue(r.spokenReply!!.contains("read the document aloud"))
    }
}
