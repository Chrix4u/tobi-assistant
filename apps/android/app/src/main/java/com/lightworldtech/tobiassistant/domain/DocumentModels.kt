package com.lightworldtech.tobiassistant.domain

/**
 * Core in-memory document model shared by every module of Tobi Assistant.
 * A document is a list of pages; each page is a list of paragraphs; the reader
 * further splits paragraphs into sentences at display/speech time.
 */
data class TobiDocument(
    val id: Long,
    val title: String,
    val pages: List<TobiPage>
) {
    val pageCount: Int get() = pages.size

    /** All paragraphs flattened in reading order, tagged with their page. */
    val flatParagraphs: List<FlatParagraph> by lazy {
        pages.flatMapIndexed { pageIndex, page ->
            page.paragraphs.mapIndexed { paragraphIndex, text ->
                FlatParagraph(pageIndex, paragraphIndex, text)
            }
        }
    }
}

data class TobiPage(
    val pageIndex: Int,
    val text: String,
    val paragraphs: List<String>,
    /** Path of the stored page image (JPEG) when one exists (scans and photos). */
    val imageFile: String? = null,
    /** Page image width/height in pixels, when an image exists. */
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    /** Layout (line boxes) as JSON — v2 for layout-engine pages, legacy array
     * for older OCR rows. */
    val layoutJson: String? = null,
    /** True when the page text came from an OCR engine rather than native PDF text. */
    val fromOcr: Boolean = false,
    /** True when recognition confidence was low on this page (TA-001A P0-6). */
    val lowConfidence: Boolean = false,
    /** TA-001A §1: the raw native text layer, preserved verbatim (line-faithful)
     * even when it was unreliable and the page was re-read with OCR. */
    val rawText: String? = null,
    /** Reconstructed blocks (heading/paragraph/list) when the layout engine ran. */
    val blocks: List<PageBlock> = emptyList(),
    /** Reconstructed line boxes in PDF points (top-down), for original-view
     * highlighting. */
    val lines: List<PageLineBox> = emptyList()
)

/** One reconstructed block on a page (TA-001A §1). */
data class PageBlock(
    val kind: BlockKind,
    val text: String
)

/** One line box in PDF points, top-down origin, for highlight overlays. */
data class PageLineBox(
    val text: String,
    val x: Double,
    val top: Double,
    val width: Double,
    val height: Double,
    val fontSize: Double,
    val kind: LineKind
)

data class FlatParagraph(
    val pageIndex: Int,
    val paragraphIndex: Int,
    val text: String
)

/** One addressable reading unit: a single sentence within a paragraph. */
data class SentenceRef(
    val globalIndex: Int,
    val pageIndex: Int,
    val paragraphIndex: Int,
    val sentenceIndex: Int,
    val text: String
)

/** Flattened sentence list for one document, built by [TextSegmenter]. */
class SentenceIndex(val sentences: List<SentenceRef>) {

    val size: Int get() = sentences.size

    fun at(globalIndex: Int): SentenceRef? =
        sentences.getOrNull(globalIndex)

    /** First sentence index of a paragraph, or the closest sentence at/after it. */
    fun firstOfParagraph(globalIndex: Int): Int {
        val current = sentences.getOrNull(globalIndex) ?: return 0
        var i = globalIndex
        while (i > 0) {
            val prev = sentences[i - 1]
            if (prev.pageIndex != current.pageIndex || prev.paragraphIndex != current.paragraphIndex) break
            i--
        }
        return i
    }

    /** First sentence of the paragraph following the one containing [globalIndex]. */
    fun firstOfNextParagraph(globalIndex: Int): Int {
        val current = sentences.getOrNull(globalIndex) ?: return 0
        var i = globalIndex
        while (i < sentences.size) {
            val s = sentences[i]
            if (s.pageIndex != current.pageIndex || s.paragraphIndex != current.paragraphIndex) return i
            i++
        }
        return globalIndex
    }

    fun firstOfPage(pageIndex: Int): Int =
        sentences.indexOfFirst { it.pageIndex == pageIndex }.let { if (it >= 0) it else 0 }

    fun indexOfParagraph(paragraph: FlatParagraph): Int =
        sentences.indexOfFirst { it.pageIndex == paragraph.pageIndex && it.paragraphIndex == paragraph.paragraphIndex }
}

data class SearchHit(
    val pageIndex: Int,
    val paragraphIndex: Int,
    val sentenceIndex: Int,
    val globalSentenceIndex: Int,
    val paragraphText: String,
    val matchStart: Int,
    val matchEnd: Int
)
