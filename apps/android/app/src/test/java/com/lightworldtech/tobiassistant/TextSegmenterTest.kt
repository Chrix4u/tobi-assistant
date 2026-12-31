package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import com.lightworldtech.tobiassistant.domain.TobiPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the pure text-segmentation logic. These run on the build
 * host with no Android device required (QA directive §8: offline pipeline,
 * reading order, legal abbreviations).
 */
class TextSegmenterTest {

    @Test
    fun `paragraphs split on blank lines and hard wraps are joined`() {
        val raw = "This is the first paragraph\nwrapped over two lines.\n\nSecond paragraph here."
        val paragraphs = TextSegmenter.splitParagraphs(raw)
        assertEquals(listOf("This is the first paragraph wrapped over two lines.", "Second paragraph here."), paragraphs)
    }

    @Test
    fun `trailing hyphens are de-hyphenated`() {
        val raw = "The defen-\ndant appeared in court."
        val paragraphs = TextSegmenter.splitParagraphs(raw)
        assertEquals(listOf("The defendant appeared in court."), paragraphs)
    }

    @Test
    fun `sentences split on terminal punctuation`() {
        val sentences = TextSegmenter.splitSentences("The court dismissed the appeal. Costs follow the event. Thank you.")
        assertEquals(3, sentences.size)
        assertEquals("The court dismissed the appeal.", sentences[0])
        assertEquals("Costs follow the event.", sentences[1])
    }

    @Test
    fun `legal abbreviations do not split sentences`() {
        val text = "In Mensah v. Agyei the court held that s. 5 (1) of the Act applies. Judgment followed."
        val sentences = TextSegmenter.splitSentences(text)
        assertEquals(2, sentences.size)
        assertTrue(sentences[0].contains("s. 5 (1)"))
        assertTrue(sentences[1].startsWith("Judgment"))
    }

    @Test
    fun `question and exclamation marks terminate sentences`() {
        val sentences = TextSegmenter.splitSentences("Is the contract valid? Yes! Agreed.")
        assertEquals(3, sentences.size)
    }

    @Test
    fun `quotes after punctuation handled`() {
        val sentences = TextSegmenter.splitSentences("He said \"the appeal fails.\" Then he left.")
        assertTrue(sentences.size >= 2)
    }

    @Test
    fun `normalize strips carriage returns`() {
        val normalized = TextSegmenter.normalize("Line one.\r\nLine two.\r\n")
        assertEquals("Line one.\nLine two.", normalized)
    }

    @Test
    fun `empty page yields no paragraphs`() {
        assertTrue(TextSegmenter.splitParagraphs("   \n\n   ").isEmpty())
    }

    @Test
    fun `sentence index keeps stable global ordering with page and paragraph refs`() {
        val doc = TobiDocument(
            id = 1, title = "t",
            pages = listOf(
                TobiPage(0, "First page para one. Second sentence.", listOf("First page para one. Second sentence.")),
                TobiPage(1, "Page two text.", listOf("Page two text."))
            )
        )
        val index = TextSegmenter.buildSentenceIndex(doc)
        assertEquals(3, index.size)
        assertEquals(0, index.at(0)!!.pageIndex)
        assertEquals(0, index.at(0)!!.paragraphIndex)
        assertEquals(0, index.at(0)!!.sentenceIndex)
        assertEquals(1, index.at(1)!!.sentenceIndex)
        assertEquals(1, index.at(2)!!.pageIndex)
    }

    @Test
    fun `sentence navigation helpers move by paragraph and page`() {
        val doc = TobiDocument(
            id = 1, title = "t",
            pages = listOf(
                TobiPage(0, "A one. A two. A three.", listOf("A one. A two. A three.")),
                TobiPage(1, "B one. B two.", listOf("B one. B two."))
            )
        )
        val index = TextSegmenter.buildSentenceIndex(doc)
        assertEquals(0, index.firstOfParagraph(1))   // same paragraph -> back to its start
        assertEquals(3, index.firstOfNextParagraph(0))
        assertEquals(3, index.firstOfPage(1))
        assertEquals(0, index.firstOfPage(0))
    }
}
