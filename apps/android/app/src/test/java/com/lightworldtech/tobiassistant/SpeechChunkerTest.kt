package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.data.repository.PageLayoutJson
import com.lightworldtech.tobiassistant.domain.BlockKind
import com.lightworldtech.tobiassistant.domain.LayoutBlock
import com.lightworldtech.tobiassistant.domain.LayoutLine
import com.lightworldtech.tobiassistant.domain.LineKind
import com.lightworldtech.tobiassistant.domain.NativeOcrMerger
import com.lightworldtech.tobiassistant.domain.OcrBox
import com.lightworldtech.tobiassistant.domain.OcrLine
import com.lightworldtech.tobiassistant.domain.SpeechChunker
import com.lightworldtech.tobiassistant.domain.TextLayoutEngine
import com.lightworldtech.tobiassistant.speech.TobiSpeaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TA-001B P0-04/P0-03 unit tests: long-sentence chunking, chunked utterance
 * id parsing, and the box-aware image-text extraction that fixes the hybrid
 * reader defect. Pure JVM, no device needed.
 */
class SpeechChunkerTest {

    @Test
    fun short_sentences_are_not_chunked() {
        assertEquals(listOf("This is a clause."), SpeechChunker.chunk("This is a clause.", 100))
    }

    @Test
    fun long_legal_sentences_chunk_at_spaces_under_the_limit() {
        val sentence = ("The plaintiff claims against the defendant for recovery of the sum of " +
            "GH\u00A212,500.00 being the balance of the purchase price of the property known as " +
            "Test Plot 7 situated at Accra in the Greater Accra Region of Ghana, together with " +
            "general damages for breach of contract and interest at 12.5 per cent per annum ").repeat(3)
        val chunks = SpeechChunker.chunk(sentence, 300)
        assertTrue("must produce more than one chunk", chunks.size > 1)
        chunks.forEach { chunk ->
            assertTrue("chunk exceeds the engine limit: ${chunk.length}", chunk.length <= 300)
        }
        // content survives EXACTLY — no characters lost or invented
        val rejoined = chunks.joinToString(" ") { it.trim() }
        val original = sentence.trim()
        assertEquals(original.replace("\\s+".toRegex(), " "), rejoined.replace("\\s+".toRegex(), " "))
    }

    @Test
    fun chunked_utterance_ids_parse_back_to_sentence_indexes() {
        // "sent:<gen>:<n>:<chunk>" -> (gen, n, chunk)
        val parsed = TobiSpeaker.parseUtterance("sent:7:42:1")
        assertEquals(Triple(7, 42, 1), parsed)
        // legacy whole-sentence ids still parse
        assertEquals(Triple(7, 42, null), TobiSpeaker.parseUtterance("sent:7:42"))
        // non-sentence ids are rejected
        assertEquals(null, TobiSpeaker.parseUtterance("test:7"))
        assertEquals(null, TobiSpeaker.parseUtterance("sent:x:1"))
    }
}

/** P0-03: box-aware image-text extraction (the hybrid reader defect). */
class NativeOcrMergerLinesTest {

    private fun line(text: String, top: Int) =
        OcrLine(text = text, box = OcrBox(10, top, 300, top + 14))

    @Test
    fun image_only_lines_are_kept_with_boxes_and_duplicates_dropped() {
        val native = "Native paragraph one."
        val ocrLines = listOf(
            line("Native paragraph one.", 10),               // duplicate — dropped
            line("STAMPED NOTE FROM AN EMBEDDED IMAGE", 300), // image-only
            line("with a second stamped line", 310)           // image-only
        )
        val kept = NativeOcrMerger.extractImageLines(native, ocrLines)
        assertEquals(2, kept.size)
        assertEquals("STAMPED NOTE FROM AN EMBEDDED IMAGE", kept[0].text)
        assertEquals(310, kept[1].box.top) // boxes survive
        // merged text keeps reading order: native first, then image text
        val merged = NativeOcrMerger.merge(native, kept.map { it.text })
        assertTrue(merged.startsWith("Native paragraph one."))
        assertTrue(merged.contains("STAMPED NOTE FROM AN EMBEDDED IMAGE"))
        assertTrue(!merged.contains("Native paragraph one.\nNative")) // no duplication
    }
}

/** P0-03: the hybrid layout codec — reading blocks must contain the OCR
 * image-only content the reader previously showed nothing of. */
class PageLayoutJsonHybridTest {

    @Test
    fun hybrid_blocks_include_image_only_ocr_content() {
        val nativeLayout = TextLayoutEngine.PageLayout(
            rawText = "Native paragraph one.",
            lines = listOf(
                LayoutLine("Native paragraph one.", 60.0, 100.0, 200.0, 13.0, 11.0, LineKind.BODY)
            ),
            blocks = listOf(LayoutBlock(BlockKind.PARAGRAPH, "Native paragraph one.", 0))
        )
        val imageLines = listOf(
            OcrLine("STAMPED NOTE FROM AN EMBEDDED IMAGE", OcrBox(10, 300, 300, 314)),
            OcrLine("with a second stamped line", OcrBox(10, 310, 300, 324))
        )
        val json = PageLayoutJson.encodeHybrid(
            nativeLayout, imageLines, bitmapWidth = 1240, bitmapHeight = 1754,
            pageWidth = 595.0, pageHeight = 842.0
        )
        val parsed = PageLayoutJson.parse(json)!!

        // native block + ONE grouped image block: ALL recognized content
        assertEquals(2, parsed.blocks.size)
        assertTrue(parsed.blocks[1].text.contains("STAMPED NOTE FROM AN EMBEDDED IMAGE"))
        assertTrue(parsed.blocks[1].text.contains("with a second stamped line"))
        // native + image lines are both present (original-view highlight)
        assertEquals(3, parsed.lines.size)
        assertTrue(parsed.lines.any { it.text.contains("STAMPED NOTE") })
    }

    @Test
    fun distant_image_only_lines_form_separate_blocks() {
        val nativeLayout = TextLayoutEngine.PageLayout(
            rawText = "Body text.",
            lines = listOf(LayoutLine("Body text.", 60.0, 100.0, 80.0, 13.0, 11.0, LineKind.BODY)),
            blocks = listOf(LayoutBlock(BlockKind.PARAGRAPH, "Body text.", 0))
        )
        val imageLines = listOf(
            OcrLine("Top image caption", OcrBox(10, 100, 300, 114)),
            OcrLine("Bottom image caption far away", OcrBox(10, 900, 300, 914))
        )
        val json = PageLayoutJson.encodeHybrid(
            nativeLayout, imageLines, 1240, 1754, 595.0, 842.0
        )
        val parsed = PageLayoutJson.parse(json)!!
        assertEquals(3, parsed.blocks.size)
        assertTrue(parsed.blocks.any { it.text.contains("Top image caption") })
        assertTrue(parsed.blocks.any { it.text.contains("Bottom image caption") })
    }
}
