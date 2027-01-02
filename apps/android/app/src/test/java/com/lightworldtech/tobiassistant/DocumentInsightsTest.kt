package com.lightworldtech.tobiassistant
import com.lightworldtech.tobiassistant.domain.*
import org.junit.Assert.*
import org.junit.Test

class DocumentInsightsTest {
    private fun fixture() = TobiDocument(1, "Example", listOf(
        TobiPage(0, "", listOf("The rent is GH₵ 2000 per month.", "The landlord maintains the roof.")),
        TobiPage(1, "", listOf("Rent payment is due on 15 January.", "A tenant must send notice."), lowConfidence = true),
        TobiPage(2, "", emptyList())))
    @Test fun finds_verbatim_source_with_page_and_confidence_not_invented_answer() {
        val doc = fixture()
        val report = DocumentInsights.find(doc, TextSegmenter.buildSentenceIndex(doc), "When is rent payment due?")
        assertEquals("Rent payment is due on 15 January.", report.items[0].text)
        assertEquals(1, report.items[0].pageIndex)
        assertEquals(2, report.items[0].globalIndex)
        assertTrue(report.items[0].lowConfidence)
        assertEquals(1, report.unreadablePages)
        assertTrue(DocumentInsights.find(doc, TextSegmenter.buildSentenceIndex(doc), "mortgage").items.isEmpty())
    }
    @Test fun overview_is_bounded_and_labels_missing_pages() {
        val doc = fixture()
        val report = DocumentInsights.overview(doc, TextSegmenter.buildSentenceIndex(doc), 2)
        assertEquals(listOf(0, 1), report.items.map { it.pageIndex })
        assertEquals(1, report.unreadablePages)
        assertEquals(1, report.lowConfidencePages)
        try { DocumentInsights.find(doc, TextSegmenter.buildSentenceIndex(doc), "a".repeat(301)); fail("oversize query") } catch (_: IllegalArgumentException) {}
    }
}
