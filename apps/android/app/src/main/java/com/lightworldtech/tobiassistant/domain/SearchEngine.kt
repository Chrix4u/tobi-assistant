package com.lightworldtech.tobiassistant.domain

/**
 * Case-insensitive document search over the flattened sentence index.
 * Returns hits tagged with page, paragraph and sentence so the reader can
 * jump straight to them and announce their location.
 */
object SearchEngine {

    fun search(document: TobiDocument, index: SentenceIndex, rawQuery: String): List<SearchHit> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        val queryLower = query.lowercase()
        val hits = mutableListOf<SearchHit>()
        val paragraphs = document.flatParagraphs
        for (paragraph in paragraphs) {
            val lower = paragraph.text.lowercase()
            var from = 0
            while (true) {
                val at = lower.indexOf(queryLower, from)
                if (at < 0) break
                val sentenceGlobal = nearestSentence(index, paragraph)
                val sentenceIdx = sentenceAt(index, paragraph, at)
                hits.add(
                    SearchHit(
                        pageIndex = paragraph.pageIndex,
                        paragraphIndex = paragraph.paragraphIndex,
                        sentenceIndex = sentenceIdx,
                        globalSentenceIndex = sentenceGlobal,
                        paragraphText = paragraph.text,
                        matchStart = at,
                        matchEnd = at + query.length
                    )
                )
                from = at + query.length
                if (hits.size >= 200) return hits // safety cap
            }
        }
        return hits
    }

    /** Global index of the first sentence of this paragraph (or -1). */
    private fun nearestSentence(index: SentenceIndex, paragraph: FlatParagraph): Int =
        index.indexOfParagraph(paragraph).let { if (it >= 0) it else 0 }

    /** Index of the sentence containing a character offset within the paragraph. */
    private fun sentenceAt(index: SentenceIndex, paragraph: FlatParagraph, charOffset: Int): Int {
        var best = 0
        var seen = 0
        val start = index.indexOfParagraph(paragraph)
        if (start < 0) return 0
        var i = start
        while (i < index.size) {
            val s = index.at(i) ?: break
            if (s.pageIndex != paragraph.pageIndex || s.paragraphIndex != paragraph.paragraphIndex) break
            if (charOffset >= seen) best = s.sentenceIndex
            seen += s.text.length + 1
            i++
        }
        return best
    }
}
