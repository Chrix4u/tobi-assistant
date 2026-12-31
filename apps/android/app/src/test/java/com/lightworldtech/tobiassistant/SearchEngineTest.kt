package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.SearchEngine
import com.lightworldtech.tobiassistant.domain.TextSegmenter
import com.lightworldtech.tobiassistant.domain.TobiDocument
import com.lightworldtech.tobiassistant.domain.TobiPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM unit tests for case-insensitive document search (QA directive §8). */
class SearchEngineTest {

    private fun doc(): TobiDocument = TobiDocument(
        id = 1, title = "Judgment",
        pages = listOf(
            TobiPage(
                0,
                "The plaintiff sued for breach of contract. The defence argued contributory negligence.\n\nDamages were awarded.",
                listOf(
                    "The plaintiff sued for breach of contract. The defence argued contributory negligence.",
                    "Damages were awarded."
                )
            ),
            TobiPage(1, "Costs followed the event.", listOf("Costs followed the event."))
        )
    )

    @Test
    fun `search is case insensitive and reports page and paragraph`() {
        val document = doc()
        val index = TextSegmenter.buildSentenceIndex(document)
        val hits = SearchEngine.search(document, index, "PLAINTIFF")
        assertEquals(1, hits.size)
        assertEquals(0, hits[0].pageIndex)
        assertEquals(0, hits[0].paragraphIndex)
        assertEquals(0, hits[0].globalSentenceIndex)
    }

    @Test
    fun `multiple matches across pages are all found`() {
        val document = doc()
        val index = TextSegmenter.buildSentenceIndex(document)
        val hits = SearchEngine.search(document, index, "the ")
        assertTrue(hits.size >= 3)
        assertEquals(1, hits.last().pageIndex)
    }

    @Test
    fun `blank query returns nothing`() {
        val document = doc()
        val index = TextSegmenter.buildSentenceIndex(document)
        assertTrue(SearchEngine.search(document, index, "   ").isEmpty())
    }

    @Test
    fun `missing term returns nothing`() {
        const val missing = "xylophone"
        val document = doc()
        val index = TextSegmenter.buildSentenceIndex(document)
        assertTrue(SearchEngine.search(document, index, missing).isEmpty())
    }
}
