package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.BlockKind
import com.lightworldtech.tobiassistant.domain.BookmarkRelocator
import com.lightworldtech.tobiassistant.domain.ImportPolicy
import com.lightworldtech.tobiassistant.domain.PageKind
import com.lightworldtech.tobiassistant.domain.SentenceIndex
import com.lightworldtech.tobiassistant.domain.SentenceRef
import com.lightworldtech.tobiassistant.domain.LayoutLine
import com.lightworldtech.tobiassistant.domain.LineKind
import com.lightworldtech.tobiassistant.domain.TextAtom
import com.lightworldtech.tobiassistant.domain.TextLayerReliability
import com.lightworldtech.tobiassistant.domain.TextLayoutEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TA-001A §1 regression tests — Kotlin twin of the .NET TextLayoutEngineTests.
 * The same cases must pass on both platforms, keeping extraction identical.
 */
class TextLayoutEngineTest {

    private fun word(text: String, x: Double, fontSize: Double = 11.0): List<TextAtom> =
        text.mapIndexed { i, c ->
            TextAtom(c.toString(), x + i * 7.0, x + (i + 1) * 7.0, 700.0, fontSize, "F")
        }

    @Test
    fun word_gaps_split_words_only_at_real_spaces() {
        val atoms = word("Kofi", 60.0) + word("Mensah", 60 + 4 * 7 + 6.0)
        assertEquals("Kofi Mensah", TextLayoutEngine.buildLineText(atoms))
    }

    @Test
    fun tight_text_is_not_split_into_letters() {
        var x = 60.0
        val atoms = "court".map { c ->
            val atom = TextAtom(c.toString(), x, x + 6, 700.0, 11.0, "F")
            x += 6.2
            atom
        }
        assertEquals("court", TextLayoutEngine.buildLineText(atoms))
    }

    @Test
    fun explicit_space_atoms_are_preserved() {
        val atoms = listOf(
            TextAtom("Kofi", 60.0, 84.0, 700.0, 11.0, "F"),
            TextAtom(" ", 84.0, 90.0, 700.0, 11.0, "F"),
            TextAtom("Ama", 90.0, 108.0, 700.0, 11.0, "F")
        )
        assertEquals("Kofi Ama", TextLayoutEngine.buildLineText(atoms))
    }

    @Test
    fun adaptive_ratio_keeps_bimodal_lines_intact() {
        val ratio = TextLayoutEngine.adaptiveSpaceRatio(listOf(0.5, 0.6, 0.55, 1.8, 1.9, 2.0))
        assertTrue(ratio in 0.8..1.6)
        assertEquals(1.0, TextLayoutEngine.adaptiveSpaceRatio(listOf(0.5, 0.6, 0.55, 0.62)), 0.001)
    }

    @Test
    fun multicolumn_pages_are_read_column_by_column() {
        val left = listOf(
            "This journal page has two text",
            "columns side by side, like a law",
            "report. Reading must finish the",
            "left column completely before",
            "the right column starts, so",
            "sentences never interleave",
            "across the gutter."
        )
        val right = listOf(
            "The right column holds different",
            "content. If reconstruction mixed",
            "the columns line by line, the",
            "sentences would be unreadable",
            "and the reading order wrong.",
            "Regression tests assert that",
            "the left column precedes this."
        )
        val atoms = buildPageAtoms(
            full = listOf("JOURNAL OF SYNTHETIC ACCESSIBILITY RESEARCH" to 16.0),
            leftLines = left,
            rightLines = right
        )
        val layout = TextLayoutEngine.analyze(atoms, pageWidth = 595.0, pageHeight = 842.0)
        val text = layout.readingText
        val leftTail = text.indexOf("across the gutter.")
        val rightHead = text.indexOf("The right column holds different")
        assertTrue("left column missing: $text", leftTail >= 0)
        assertTrue("right column missing: $text", rightHead >= 0)
        assertTrue("columns interleaved: $text", leftTail < rightHead)
    }

    @Test
    fun table_rows_stay_row_major_and_cells_not_joined() {
        val rows = listOf(
            listOf("Name", "Amount", "Date"),
            listOf("Kofi Mensah", "GH\u00A21,250.00", "12 March 2024"),
            listOf("Ama Boakye", "GH\u00A2980.50", "3 April 2024"),
            listOf("Kwame Owusu", "GH\u00A214,000.00", "27 June 2024"),
            listOf("Abena Dartey", "GH\u00A2550.25", "15 August 2024"),
            listOf("Yaw Frimpong", "GH\u00A23,300.10", "9 October 2024"),
            listOf("Efua Sarpong", "GH\u00A2875.75", "30 November 2024")
        )
        val atoms = mutableListOf<TextAtom>()
        rows.forEachIndexed { r, cells ->
            val y = 90.0 + r * 18.0
            atoms += drawText(cells[0], 60.0, y)
            atoms += drawText(cells[1], 250.0, y)
            atoms += drawText(cells[2], 380.0, y)
        }
        val layout = TextLayoutEngine.analyze(atoms, pageWidth = 595.0, pageHeight = 842.0)
        val text = layout.readingText
        assertTrue("name not found: $text", text.contains("Kofi Mensah"))
        assertFalse("cells joined", text.contains("KofiMensah"))
        assertTrue("amount broken", text.contains("GH\u00A21,250.00"))
        assertTrue("date broken", text.contains("12 March 2024"))
        // row-major: the name precedes its own amount
        assertTrue(text.indexOf("Kofi Mensah") < text.indexOf("GH\u00A21,250.00"))
    }

    @Test
    fun headings_are_detected_by_font_size() {
        val atoms = drawText("Reading Technology for Everyone", 60.0, 70.0, fontSize = 32.0) +
            drawText("Body text follows the heading at body size.", 60.0, 130.0) +
            drawText("More body content on the second line.", 60.0, 146.0) +
            drawText("Third line of the same paragraph.", 60.0, 162.0) +
            drawText("Another paragraph begins here.", 60.0, 200.0) +
            drawText("It also has a second line.", 60.0, 216.0) +
            drawText("And a third line of content.", 60.0, 232.0)
        val layout = TextLayoutEngine.analyze(atoms, pageWidth = 595.0, pageHeight = 842.0)
        val heading = layout.blocks.firstOrNull { it.kind == BlockKind.HEADING }
        assertTrue("heading missing: ${layout.blocks}", heading != null)
        assertEquals("Reading Technology for Everyone", heading!!.text)
    }

    @Test
    fun list_items_and_page_numbers_are_recognized() {
        val atoms = mutableListOf<TextAtom>()
        atoms += drawText("42", 280.0, 800.0) // page number near the bottom
        // clause 1: wrapped over two lines (16pt), clauses separated by 32pt
        atoms += drawText("1. First numbered clause of the document", 60.0, 120.0)
        atoms += drawText("with its wrapped second line", 60.0, 136.0)
        atoms += drawText("2. Second numbered clause follows here", 60.0, 168.0)
        atoms += drawText("with its own wrapped line", 60.0, 184.0)
        atoms += drawText("(a) a sub-item under the second clause", 60.0, 216.0)
        atoms += drawText("(b) another sub-item of the same list", 60.0, 232.0)
        atoms += drawText("More regular paragraph text that wraps", 60.0, 264.0)
        atoms += drawText("onto a second line of the same paragraph", 60.0, 280.0)
        atoms += drawText("and then finishes the paragraph fully.", 60.0, 296.0)
        val layout = TextLayoutEngine.analyze(atoms, pageWidth = 595.0, pageHeight = 842.0)
        assertTrue(
            "first clause not a list item: ${layout.blocks}",
            layout.blocks.any { it.kind == BlockKind.LIST_ITEM && it.text.startsWith("1. First") }
        )
        assertTrue(layout.blocks.any { it.kind == BlockKind.LIST_ITEM && it.text.startsWith("(a)") })
        val pageNumber = layout.blocks.firstOrNull { it.kind == BlockKind.PAGE_NUMBER }
        assertTrue("page number not detected", pageNumber != null)
        assertFalse("page number must not enter reading text", layout.readingText.contains("42"))
    }

    @Test
    fun hyphenated_breaks_rejoin_in_reading_text() {
        val lines = listOf(
            LayoutLine("the court inter-", 60.0, 700.0, 100.0, 13.0, 11.0, LineKind.BODY),
            LayoutLine("pretation is clear", 60.0, 686.0, 100.0, 13.0, 11.0, LineKind.BODY)
        )
        assertEquals("the court interpretation is clear", TextLayoutEngine.joinParagraphLines(lines))
    }

    // ------------------------------------------------------------ helpers

    private fun drawText(text: String, x: Double, yTop: Double, fontSize: Double = 11.0): List<TextAtom> {
        val baseline = yTop + fontSize * 0.8
        var cursor = x
        return text.map { c ->
            val width = fontSize * 0.55
            val atom = TextAtom(c.toString(), cursor, cursor + width, baseline, fontSize, "F")
            cursor += width + fontSize * 0.07
            atom
        }
    }

    private fun buildPageAtoms(
        full: List<Pair<String, Double>>,
        leftLines: List<String>,
        rightLines: List<String>
    ): List<TextAtom> {
        val atoms = mutableListOf<TextAtom>()
        full.forEachIndexed { i, (text, fontSize) ->
            atoms += drawText(text, 60.0, 60.0 + i * 22.0, fontSize)
        }
        leftLines.forEachIndexed { i, line ->
            atoms += drawText(line, 60.0, 130.0 + i * 16.0)
        }
        rightLines.forEachIndexed { i, line ->
            atoms += drawText(line, 320.0, 130.0 + i * 16.0)
        }
        return atoms
    }
}

class TextLayerReliabilityTest {

    @Test
    fun normal_text_is_reliable() {
        assertTrue(TextLayerReliability.evaluate("Normal text with words.").reliable)
    }

    @Test
    fun replacement_characters_are_unreliable() {
        assertFalse(TextLayerReliability.evaluate("Bad \uFFFD layer").reliable)
    }

    @Test
    fun private_use_soup_is_unreliable() {
        assertFalse(TextLayerReliability.evaluate("\uE001\uE002\uE003\uE004\uE005\uE006 text").reliable)
    }

    @Test
    fun cid_markers_are_unreliable() {
        assertFalse(TextLayerReliability.evaluate("cid:1 cid:2 cid:3 markers").reliable)
    }

    @Test
    fun control_characters_are_unreliable() {
        assertFalse(TextLayerReliability.evaluate("\u0001\u0002\u0003\u0004\u0005 junk").reliable)
    }

    @Test
    fun space_starved_text_is_unreliable() {
        val joined = StringBuilder()
        repeat(50) { joined.append("wordjoined") }
        assertFalse(TextLayerReliability.evaluate(joined.toString()).reliable)
    }

    @Test
    fun symbol_soup_is_unreliable() {
        assertFalse(TextLayerReliability.evaluate("\u2666".repeat(60)).reliable)
    }

    @Test
    fun unreliable_layers_route_to_ocr() {
        assertEquals(
            PageKind.UNRELIABLE_TEXT,
            ImportPolicy.classify(nativeTextChars = 500, hasContentImage = false, nativeReliable = false)
        )
        // reliability flips the same page back to native text
        assertEquals(
            PageKind.NATIVE_TEXT,
            ImportPolicy.classify(nativeTextChars = 500, hasContentImage = false, nativeReliable = true)
        )
    }
}

class BookmarkRelocatorTest {

    private fun index(vararg sentences: String, pages: Int = 1): SentenceIndex {
        val list = sentences.mapIndexed { i, text ->
            SentenceRef(i, 0, 0, i, text)
        }
        return SentenceIndex(list)
    }

    @Test
    fun anchor_on_the_same_page_is_matched_exactly() {
        val idx = index("First sentence.", "Second sentence with the anchor.", "Third one.")
        val result = BookmarkRelocator.relocate("Second sentence with the anchor.", 0, idx)
        assertTrue(result.relocated)
        assertEquals(1, result.globalSentenceIndex)
    }

    @Test
    fun missing_anchor_falls_back_to_the_page_start() {
        val idx = index("First sentence.", "Second sentence.")
        val result = BookmarkRelocator.relocate(null, 0, idx)
        assertFalse(result.relocated)
        assertEquals(0, result.globalSentenceIndex)
    }

    @Test
    fun empty_index_falls_back_safely() {
        val result = BookmarkRelocator.relocate("anchor", 3, SentenceIndex(emptyList()))
        assertFalse(result.relocated)
        assertEquals(0, result.globalSentenceIndex)
    }
}
