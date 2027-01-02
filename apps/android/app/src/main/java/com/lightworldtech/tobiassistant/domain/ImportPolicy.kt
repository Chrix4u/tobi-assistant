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
    /** TA-001A §1: the native text layer EXISTS but is unusable (broken font
     * mapping). The page is rendered and OCR'd; the raw layer is preserved
     * and the page is counted as repaired. */
    UNRELIABLE_TEXT,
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
    /** TA-001A §1: pages whose broken text layer was re-read with OCR. */
    var repairedPages: Int = 0

    /** TA-008: extraction warnings from text formats (DOCX/XLSX/PPTX/HTML/EPUB). */
    val notes: MutableList<String> = mutableListOf()

    val hasIssues: Boolean
        get() = unreadablePages > 0 || emptyPages > 0 || lowConfidencePages > 0 || repairedPages > 0

    fun add(other: ImportSummary): ImportSummary {
        totalPages += other.totalPages
        unreadablePages += other.unreadablePages
        emptyPages += other.emptyPages
        lowConfidencePages += other.lowConfidencePages
        hybridPages += other.hybridPages
        repairedPages += other.repairedPages
        notes.addAll(other.notes)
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

    /** TA-001A §1: classification takes text-layer reliability into account —
     * an unreliable layer goes to OCR even when it "extracts" many characters,
     * so garbage is never read aloud. */
    fun classify(nativeTextChars: Int, hasContentImage: Boolean, nativeReliable: Boolean = true): PageKind {
        if (!nativeReliable && nativeTextChars > 0) return PageKind.UNRELIABLE_TEXT
        return if (nativeTextChars >= MIN_NATIVE_TEXT_CHARS) {
            if (hasContentImage) PageKind.HYBRID else PageKind.NATIVE_TEXT
        } else {
            if (hasContentImage) PageKind.SCANNED_IMAGE else PageKind.EMPTY
        }
    }

    fun isLowConfidence(validConfidenceLines: Int, lowConfidenceLines: Int): Boolean =
        validConfidenceLines > 0 && lowConfidenceLines > 0
}
