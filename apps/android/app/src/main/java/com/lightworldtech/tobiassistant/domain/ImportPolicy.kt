package com.lightworldtech.tobiassistant.domain

/**
 * Pure import decision rules shared by the importer (TA-001A P0-1/P0-5/P0-6).
 * Mirrors core/dotnet/TobiAssistant.Core/ImportPolicy.cs; both sides are
 * unit-tested with the same cases.
 */
enum class PageKind {
    /** Page carries extractable native text and no content images. */
    NATIVE_TEXT,
    /** Native text AND embedded content images: native text preserved,
     * image text recognized and merged (no duplicates). */
    HYBRID,
    /** No native text but embedded content images: render and OCR the page. */
    SCANNED_IMAGE,
    /** No native text and no content images: nothing to recognize; the page
     * is still stored so numbering is preserved. */
    EMPTY
}

/** Per-import statistics, surfaced to the user with accessible announcements. */
class ImportSummary {
    var totalPages: Int = 0
    /** Pages that could not be rendered or recognized at all. */
    var unreadablePages: Int = 0
    /** Pages with no readable text (blank or nothing recognized). */
    var emptyPages: Int = 0
    /** Pages flagged as low-confidence recognition. */
    var lowConfidencePages: Int = 0
    /** Mixed-content pages whose embedded image text was merged in. */
    var hybridPages: Int = 0

    fun add(other: ImportSummary): ImportSummary {
        totalPages += other.totalPages
        unreadablePages += other.unreadablePages
        emptyPages += other.emptyPages
        lowConfidencePages += other.lowConfidencePages
        hybridPages += other.hybridPages
        return this
    }
}

object ImportPolicy {
    /** Below this many extracted characters a page counts as text-less. */
    const val MIN_NATIVE_TEXT_CHARS = 30

    /** Images at least this wide AND tall count as content images
     * (smaller ones are logos, bullets and rules). */
    const val CONTENT_IMAGE_MIN_SIDE = 150

    /** ...or with at least this pixel area. */
    const val CONTENT_IMAGE_MIN_AREA = 40_000L

    /** First OCR pass below this many characters triggers the rotation retry. */
    const val RETRY_ORIENTATION_BELOW_CHARS = 40

    /** Line confidences below this flag the page as low-confidence
     * (only when the engine reports valid confidence values). */
    const val LOW_CONFIDENCE_THRESHOLD = 0.5f

    fun isContentImage(widthPx: Int, heightPx: Int): Boolean =
        (widthPx >= CONTENT_IMAGE_MIN_SIDE && heightPx >= CONTENT_IMAGE_MIN_SIDE) ||
            widthPx.toLong() * heightPx >= CONTENT_IMAGE_MIN_AREA

    fun classify(nativeTextChars: Int, hasContentImage: Boolean): PageKind =
        if (nativeTextChars >= MIN_NATIVE_TEXT_CHARS) {
            if (hasContentImage) PageKind.HYBRID else PageKind.NATIVE_TEXT
        } else {
            if (hasContentImage) PageKind.SCANNED_IMAGE else PageKind.EMPTY
        }

    fun isLowConfidence(validConfidenceLines: Int, lowConfidenceLines: Int): Boolean =
        validConfidenceLines > 0 && lowConfidenceLines > 0
}
