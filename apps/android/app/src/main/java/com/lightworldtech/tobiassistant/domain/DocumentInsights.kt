package com.lightworldtech.tobiassistant.domain

import java.util.Locale

data class DocumentExcerpt(val globalIndex: Int, val pageIndex: Int, val paragraphIndex: Int,
                           val text: String, val lowConfidence: Boolean, val matchedTerms: Int, val queryTerms: Int)
data class DocumentInsightReport(val items: List<DocumentExcerpt>, val totalPages: Int,
                                 val unreadablePages: Int, val lowConfidencePages: Int)

/** Offline, deterministic excerpts from the reading index. No generated answer or legal advice. */
object DocumentInsights {
    private val tokenPattern = Regex("[\\p{L}\\p{N}]+")
    private val stopWords = setOf("a", "an", "and", "are", "as", "at", "be", "by", "can", "did", "do", "does", "for", "from", "has", "have",
        "how", "i", "in", "is", "it", "me", "of", "on", "or", "please", "show", "that", "the", "this", "to",
        "was", "were", "what", "when", "where", "which", "who", "why", "with", "would", "you")
    private fun tokens(value: String) = tokenPattern.findAll(value).map { it.value.lowercase(Locale.ROOT) }
    fun find(doc: TobiDocument, index: SentenceIndex, query: String, limit: Int = 10): DocumentInsightReport {
        require(query.length <= 300) { "Enter up to 300 characters." }
        val terms = tokens(query).filter { it !in stopWords }.distinct().toList()
        if (terms.isEmpty()) return report(doc, index, emptyList())
        val hits = index.sentences.mapNotNull { sentence ->
            val words = tokens(sentence.text).toSet()
            val count = terms.count { it in words }
            if (count > 0) excerpt(doc, sentence, count, terms.size) else null
        }.sortedWith(compareByDescending<DocumentExcerpt> { it.matchedTerms }.thenBy { it.globalIndex })
        return report(doc, index, hits.take(limit.coerceIn(1, 10)))
    }
    fun overview(doc: TobiDocument, index: SentenceIndex, limit: Int = 6): DocumentInsightReport {
        val openings = index.sentences.filter { it.text.isNotBlank() }.distinctBy { it.pageIndex }
        val count = minOf(limit.coerceIn(1, 10), openings.size)
        val results = (0 until count).map { i ->
            val chosen = if (count == 1) 0 else i * (openings.size - 1) / (count - 1)
            excerpt(doc, openings[chosen], 0, 0)
        }
        return report(doc, index, results)
    }
    private fun excerpt(doc: TobiDocument, s: SentenceRef, matches: Int, total: Int) =
        DocumentExcerpt(s.globalIndex, s.pageIndex, s.paragraphIndex, s.text, doc.pages.getOrNull(s.pageIndex)?.lowConfidence ?: true, matches, total)
    private fun report(doc: TobiDocument, index: SentenceIndex, items: List<DocumentExcerpt>) =
        DocumentInsightReport(items, doc.pageCount, (doc.pageCount - index.sentences.map { it.pageIndex }.distinct().size).coerceAtLeast(0),
            doc.pages.count { it.lowConfidence })
}
