package com.lightworldtech.tobiassistant.domain

/**
 * TA-001A §1: reprocesses shift sentence indexes, so bookmarks recorded
 * before a reprocess must be RELOCATED, not dropped. The anchor is the
 * bookmarked sentence's own text (stored at creation time).
 *
 * Strategy (conservative, honest):
 *  1. exact sentence-text match on the ORIGINAL page first;
 *  2. exact match anywhere in the document;
 *  3. fall back to the first sentence of the original page (the page itself
 *     is stable — extraction changes text, not pagination) and REPORT the
 *     downgrade via `relocated=false`.
 */
object BookmarkRelocator {

    data class Result(val globalSentenceIndex: Int, val relocated: Boolean)

    fun relocate(
        anchor: String?,
        oldPageIndex: Int,
        index: SentenceIndex
    ): Result {
        val target = anchor?.trim().orEmpty()
        if (target.isNotEmpty()) {
            // 1. same page, exact text
            index.sentences.firstOrNull {
                it.pageIndex == oldPageIndex && it.text.trim() == target
            }?.let { return Result(it.globalIndex, relocated = true) }

            // 2. anywhere in the document
            index.sentences.firstOrNull { it.text.trim() == target }
                ?.let { return Result(it.globalIndex, relocated = true) }
        }
        // 3. page-level fallback — the page still exists (numbering is stable)
        return Result(index.firstOfPage(oldPageIndex), relocated = false)
    }
}
