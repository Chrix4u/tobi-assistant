package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.braille.BrailleConverter
import com.lightworldtech.tobiassistant.domain.braille.BrailleCourse
import com.lightworldtech.tobiassistant.domain.braille.BrailleDisplayRouter
import com.lightworldtech.tobiassistant.domain.braille.DisplayKey
import com.lightworldtech.tobiassistant.domain.braille.SimulatedBrailleDisplay
import com.lightworldtech.tobiassistant.domain.braille.BrailleEditorModel
import com.lightworldtech.tobiassistant.domain.braille.BrailleFileFormats
import com.lightworldtech.tobiassistant.domain.braille.BrailleMode
import com.lightworldtech.tobiassistant.domain.braille.BrailleTranslator
import com.lightworldtech.tobiassistant.domain.braille.BrailleTutor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TA-004 Braille — Kotlin twin of BrailleTranslatorTests.cs: cell-for-cell parity
 * with the liblouis reference corpus plus behaviour tests for back-translation,
 * 8-dot computer Braille, BRF/PEF export, the six-key editor model and the tutor.
 */
class BrailleCoreTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, ".git").exists()) dir = dir.parentFile
        return dir ?: File(".")
    }

    private fun hex(cells: List<Int>) = cells.joinToString(" ") { it.toString(16) }

    @Test
    fun matches_the_liblouis_reference_corpus_cell_for_cell() {
        val file = File(findRepoRoot(), "tests/fixtures/braille/ueb-g1-oracle.json")
        val corpus = JSONObject(file.readText())
        val mismatches = StringBuilder()
        var compared = 0
        for (text in corpus.keys()) {
            if (text.contains('\t') || text.contains('\n')) continue
            val expected = corpus.getJSONArray(text).let { arr -> (0 until arr.length()).map { arr.getInt(it) } }
            if (expected.contains(-1)) continue
            val actual = BrailleTranslator.translate(text, BrailleMode.UEB_GRADE1).cells
            compared++
            if (actual != expected) mismatches.append("\"$text\"\n   expected ${hex(expected)}\n   actual   ${hex(actual)}\n")
        }
        assertTrue("corpus too small: $compared", compared > 80)
        assertEquals("", mismatches.toString())
    }

    @Test
    fun letters_digits_and_number_sign_follow_ueb() {
        fun u(s: String) = BrailleTranslator.translate(s, BrailleMode.UEB_GRADE1).unicode
        assertEquals("⠁⠃⠉", u("abc"))
        assertEquals("⠼⠁⠃⠉", u("123"))
        assertEquals("⠼⠁⠃⠂⠉", u("12,3"))
        assertEquals("⠼⠁⠃⠲⠉", u("12.3"))
        assertEquals("⠁⠼⠁⠰⠃", u("a1b"))
        assertEquals("⠼⠁⠝⠞", u("1nt"))
    }

    @Test
    fun capitalisation_uses_the_three_ueb_signs_and_passages() {
        fun u(s: String) = BrailleTranslator.translate(s, BrailleMode.UEB_GRADE1).unicode
        assertEquals("⠠⠓⠑⠇⠇⠕", u("Hello"))
        assertEquals("⠠⠠⠁⠍", u("AM"))
        assertEquals("⠠⠠⠛⠓⠠⠄⠉", u("GHc"))
        assertEquals("⠼⠉⠠⠙", u("3D"))
        assertEquals("⠠⠠⠠⠃⠑⠞⠺⠑⠑⠝⠒\u2800⠅⠕⠋⠊\u2800⠍⠑⠝⠎⠁⠓⠠⠄", u("BETWEEN: KOFI MENSAH"))
    }

    @Test
    fun unmapped_characters_are_reported_never_dropped_silently() {
        val r = BrailleTranslator.translate("Kofi ɛna Ama ɔyɛ", BrailleMode.UEB_GRADE1)
        assertFalse(r.isComplete)
        assertEquals(listOf('ɔ', 'ɛ'), r.unmapped)
        assertEquals("⠠⠅⠕⠋⠊⠀⠝⠁⠀⠠⠁⠍⠁⠀⠽", r.unicode)
    }

    @Test
    fun back_translation_reverses_grade_one_text() {
        for (text in listOf(
            "hello world", "The quick brown fox", "Chapter 12: quotes, (x). 50 percent of 10",
            "GHc and McDonald", "I AM here", "1,000 items at 12.50", "a1b 2 c", "e.g. don't",
            "Mr. Smith", "MixedCASE", "Version 2.0.1", "Cost: \$20 & 15%"
        )) {
            val braille = BrailleTranslator.translate(text, BrailleMode.UEB_GRADE1).unicode
            assertEquals(text, BrailleTranslator.backTranslate(braille, BrailleMode.UEB_GRADE1))
        }
    }

    @Test
    fun computer_braille_is_one_cell_per_ascii_character() {
        val r = BrailleTranslator.translate("Ab3 x\ny", BrailleMode.COMPUTER_8_DOT)
        assertEquals(listOf(0x41, 0x03, 0x12, 0x00, 0x2D, 0x3D), r.cells)
        assertTrue(r.isComplete)
        assertEquals("Ab3 x\ny", BrailleTranslator.backTranslate(r.unicode, BrailleMode.COMPUTER_8_DOT))
    }

    @Test
    fun brf_export_uses_braille_ascii_with_page_breaks() {
        val r = BrailleTranslator.translate("hello", BrailleMode.UEB_GRADE1)
        val brf = BrailleFileFormats.toBrf(r, cellsPerLine = 40, linesPerPage = 3)
        val lines = brf.split("\r\n")
        assertEquals("HELLO", lines[0])
        assertEquals("", lines[1])
        assertEquals("", lines[2])
        assertTrue(brf.endsWith("\u000C"))
        val back = BrailleFileFormats.fromBrf(brf)
        assertEquals("hello", BrailleTranslator.backTranslate(back.unicode, BrailleMode.UEB_GRADE1))
    }

    @Test
    fun pef_export_is_well_formed_and_carries_the_cells() {
        val r = BrailleTranslator.translate("Hello world\nSecond paragraph", BrailleMode.UEB_GRADE1)
        val pef = BrailleFileFormats.toPef("Test", r, "tobi-test-1", cols = 40, rows = 25)
        assertTrue(pef.contains("<pef version=\"2008-1\" xmlns=\"${BrailleFileFormats.PEF_NAMESPACE}\">"))
        assertTrue(pef.contains("<dc:format>application/x-pef+xml</dc:format>"))
        assertTrue(pef.contains("<dc:identifier>tobi-test-1</dc:identifier>"))
        assertTrue(pef.contains("<volume cols=\"40\" rows=\"25\" rowgap=\"0\" duplex=\"true\">"))
        val rows = Regex("<row>(.*?)</row>").findAll(pef).map { it.groupValues[1] }.toList()
        assertEquals(25, rows.size)
        assertEquals("⠠⠓⠑⠇⠇⠕⠀⠺⠕⠗⠇⠙", rows[0])
        assertEquals("⠠⠎⠑⠉⠕⠝⠙⠀⠏⠁⠗⠁⠛⠗⠁⠏⠓", rows[1])
        assertEquals("", rows[2])
    }

    @Test
    fun line_breaks_fall_on_spaces() {
        val r = BrailleTranslator.translate("aaaa bbbb cccc dddd eeee ffff", BrailleMode.UEB_GRADE1)
        val lines = BrailleFileFormats.lines(r, cellsPerLine = 10)
        assertEquals(listOf("⠁⠁⠁⠁⠀⠃⠃⠃⠃", "⠉⠉⠉⠉⠀⠙⠙⠙⠙", "⠑⠑⠑⠑⠀⠋⠋⠋⠋"), lines)
    }

    @Test
    fun six_key_editor_types_letters_numbers_and_capitals() {
        val m = BrailleEditorModel()
        m.pressDot(1); assertEquals("a", m.commit())
        m.pressDot(1); m.pressDot(2); assertEquals("b", m.commit())
        for (d in listOf(3, 4, 5, 6)) m.pressDot(d)
        assertEquals("", m.commit())
        m.pressDot(1); assertEquals("1", m.commit())
        m.pressDot(1); m.pressDot(4); assertEquals("3", m.commit())
        assertEquals(" ", m.commit())
        m.pressDot(6); assertEquals("", m.commit())
        m.pressDot(1); m.pressDot(2); m.pressDot(5); assertEquals("H", m.commit())
        assertEquals("ab13 H", m.textValue)
        assertEquals(8, m.cellsValue.size)
        m.backspace(); m.backspace()
        assertEquals("ab13 ", m.textValue)
        assertEquals(6, m.cellsValue.size)
        assertEquals("⠁⠃⠼⠁⠉⠀", m.brailleOfText().unicode)
    }

    @Test
    fun released_perkins_keys_commit_the_entire_chord() {
        val m = BrailleEditorModel()
        m.pressDot(1); m.pressDot(4)
        m.releaseDot(1); m.releaseDot(4)
        assertEquals("c", m.commit())
        assertEquals(listOf(9), m.cellsValue)
        assertEquals(" ", m.commit())
    }

    @Test
    fun brf_rejects_eight_dot_cells_instead_of_corrupting_them() {
        val r = BrailleTranslator.translate("A", BrailleMode.COMPUTER_8_DOT)
        try {
            BrailleFileFormats.toBrf(r)
            org.junit.Assert.fail("Eight-dot content must not be exported as BRF")
        } catch (_: IllegalArgumentException) { }
        assertTrue(BrailleFileFormats.toPef("Eight dots", r, "test").contains("⡁"))
    }

    @Test
    fun brf_import_accepts_standard_uppercase_without_dot_seven() {
        val r = BrailleFileFormats.fromBrf("HELLO")
        assertEquals("hello", BrailleTranslator.backTranslate(r.unicode, BrailleMode.UEB_GRADE1))
        assertTrue(r.cells.all { it in 0..63 })
    }

    @Test
    fun computer_braille_backspace_preserves_eight_dot_capitals() {
        val m = BrailleEditorModel(BrailleMode.COMPUTER_8_DOT)
        m.pressDot(1); m.pressDot(7); m.commit()
        m.pressDot(1); m.commit()
        m.backspace()
        assertEquals("A", m.textValue)
        assertEquals(listOf(65), m.cellsValue)
    }

    @Test
    fun literary_backspace_replays_blank_as_numeric_reset() {
        val m = BrailleEditorModel()
        for (dot in listOf(3,4,5,6)) m.pressDot(dot)
        m.commit(); m.pressDot(1); m.commit(); m.commit()
        m.pressDot(1); m.commit(); m.backspace()
        m.pressDot(1); m.commit()
        assertEquals("1 a", m.textValue)
    }

    @Test
    fun typed_export_preserves_prefix_and_untranslated_cells() {
        val m = BrailleEditorModel()
        m.pressDot(6); m.commit()
        assertEquals("⠠", m.typedTranslation().unicode)
        assertEquals(",", BrailleFileFormats.toBrf(m.typedTranslation(), 8, 1).split("\r\n")[0])
    }

    @Test
    fun all_sixty_four_brf_cells_roundtrip_and_invalid_page_sizes_fail() {
        val ascii = (32..95).map { it.toChar() }.joinToString("")
        val cells = BrailleFileFormats.fromBrf(ascii)
        assertEquals(64, cells.cells.distinct().size)
        assertEquals(ascii, BrailleFileFormats.toBrf(cells, 64, 1).split("\r\n")[0])
        try { BrailleFileFormats.toBrf(cells, 40, 0); org.junit.Assert.fail("zero height") } catch (_: IllegalArgumentException) {}
        try { BrailleFileFormats.toPef("test", cells, "test", 1, 1); org.junit.Assert.fail("invalid width") } catch (_: IllegalArgumentException) {}
    }

    @Test
    fun translation_preserves_every_paragraph_break() {
        for (text in listOf("\nabc\n\nxyz\n", "\n\n")) {
            for (mode in BrailleMode.entries) {
                val r = BrailleTranslator.translate(text, mode)
                assertEquals(text, BrailleTranslator.backTranslate(r.unicode, mode))
            }
        }
    }

    @Test
    fun converter_validates_input_and_labels_incomplete_translation() {
        val complete = BrailleConverter.convert("hello", BrailleMode.UEB_GRADE1, false)
        assertEquals("⠓⠑⠇⠇⠕", complete.output)
        assertTrue(complete.canExportBraille)
        val incomplete = BrailleConverter.convert("hello ɛ", BrailleMode.UEB_GRADE1, false)
        assertFalse(incomplete.canExportBraille)
        assertTrue(incomplete.status.contains("ɛ"))
        val back = BrailleConverter.convert("⠓⠑⠇⠇⠕", BrailleMode.UEB_GRADE1, true)
        assertEquals("hello", back.output)
        assertFalse(back.canExportBraille)
        for (input in listOf("hello ⠁", "⡁")) {
            try { BrailleConverter.convert(input, BrailleMode.UEB_GRADE1, true); org.junit.Assert.fail("invalid input") } catch (_: IllegalArgumentException) {}
        }
        try { BrailleConverter.convert("a".repeat(50001), BrailleMode.UEB_GRADE1, false); org.junit.Assert.fail("oversize") } catch (_: IllegalArgumentException) {}
    }

    @Test
    fun tutor_checks_chords_and_never_advances_on_a_wrong_one() {
        val lesson = BrailleCourse.lessons.first { it.id == "signs" }
        val tutor = BrailleTutor(lesson, shuffle = false)
        assertEquals(BrailleTranslator.CAPITAL_SIGN, tutor.current!!.mask)
        val wrong = tutor.submit(BrailleTranslator.NUMBER_SIGN)
        assertFalse(wrong.correct)
        assertEquals(1, tutor.attempted)
        assertEquals(0, tutor.correct)
        assertEquals(BrailleTranslator.CAPITAL_SIGN, tutor.current!!.mask)
        assertTrue(tutor.submit(BrailleTranslator.CAPITAL_SIGN).correct)
        assertFalse(tutor.current!!.mask == BrailleTranslator.CAPITAL_SIGN)
        assertEquals(5, BrailleCourse.lessons.size)
        assertEquals(26, BrailleCourse.lessons[0].exercises.size)
        assertEquals(10, BrailleCourse.lessons[1].exercises.size)
    }

    @Test
    fun tutor_word_exercises_check_every_letter() {
        val words = BrailleCourse.lessons.first { it.id == "words" }
        val tutor = BrailleTutor(words, shuffle = false)
        val first = tutor.current!!
        assertEquals(3, first.sequence.size)
        for (mask in first.sequence) assertTrue(tutor.submit(mask).correct)
        assertTrue(tutor.current !== first)
    }

    @Test
    fun alphabet_lesson_masks_equal_the_translator_cells() {
        val alphabet = BrailleCourse.lessons[0].exercises
        for (i in 0 until 26) {
            val letter = ('a' + i)
            assertEquals(letter, alphabet[i].prompt.last())
            assertEquals(BrailleTranslator.translate(letter.toString(), BrailleMode.UEB_GRADE1).cells[0], alphabet[i].mask)
            assertEquals(letter.toString(), BrailleTranslator.backTranslate(BrailleTranslator.toUnicode(alphabet[i].mask).toString(), BrailleMode.UEB_GRADE1))
        }
    }
}

class BrailleDisplayTest {
    @Test
    fun simulated_display_shows_a_window_and_the_cursor() {
        val display = SimulatedBrailleDisplay(cellCount = 10)
        display.connect()
        assertTrue(display.isConnected)
        display.write(listOf(1, 3, 9), 1)
        assertEquals(10, display.cellsValue.size)
        assertEquals("⠁⠃⠉", display.unicode.trimEnd('\u2800'))
        assertEquals(1, display.cursorCell)
        assertEquals(1, display.writeCount)
        display.disconnect()
        assertFalse(display.isConnected)
    }

    @Test
    fun router_pans_and_keeps_the_cursor_visible() {
        val display = SimulatedBrailleDisplay(cellCount = 8)
        val router = BrailleDisplayRouter(display)
        router.show(List(24) { 0x01 }, 0)
        assertEquals(0, router.windowStart)
        router.lineForward()
        assertEquals(8, router.windowStart)
        router.lineForward(); router.lineForward()
        assertEquals(16, router.windowStart)
        router.lineBack()
        assertEquals(8, router.windowStart)
        display.pressRouting(2)
        assertEquals(10, router.cursor)
        router.moveCursor(23)
        assertEquals(16, router.windowStart)
        assertEquals(7, display.cursorCell)
    }

    @Test
    fun display_keys_type_braille_into_the_editor() {
        val display = SimulatedBrailleDisplay(cellCount = 20)
        val editor = BrailleEditorModel()
        val router = BrailleDisplayRouter(display, editor)
        display.press(DisplayKey.DOT1)
        display.press(DisplayKey.SPACE)
        display.press(DisplayKey.DOT1); display.press(DisplayKey.DOT2)
        display.press(DisplayKey.SPACE)
        assertEquals("ab", editor.textValue)
        assertEquals("⠁⠃", display.unicode.trimEnd('\u2800'))
        display.press(DisplayKey.BACKSPACE)
        assertEquals("a", editor.textValue)
        router.moveCursor(0)
        assertEquals(0, router.cursor)
        router.close()
    }
}
