package com.lightworldtech.tobiassistant.domain

import android.graphics.Rect

/**
 * Versioned OCR provider contract (core/contracts: IOcrEngine v1).
 * Implementations must run fully on-device and must never invent text:
 * uncertain recognition is surfaced through confidence values and low
 * confidence lines may be dropped from the result.
 */
interface OcrEngine {
    /**
     * Recognizes text in [bitmap].
     * @param rotationHint extra rotation (degrees, multiple of 90) to apply first.
     * @return recognized page content with line bounding boxes for export layouts.
     */
    suspend fun recognize(bitmap: android.graphics.Bitmap, rotationHint: Int = 0): OcrPageResult
}

/** A single recognized text line with its position in page pixels. */
data class OcrLine(
    val text: String,
    val box: Rect,
    val confidence: Float? = null
)

/** A block (visual paragraph) of recognized lines. */
data class OcrBlock(
    val text: String,
    val lines: List<OcrLine>,
    val confidence: Float? = null
)

data class OcrPageResult(
    val width: Int,
    val height: Int,
    val blocks: List<OcrBlock>,
    /** Number of lines for which the engine reported a valid confidence. */
    val validConfidenceLines: Int = 0,
    /** Lines whose reported confidence is below the low-confidence threshold. */
    val lowConfidenceLines: Int = 0
) {
    val fullText: String
        get() = blocks.joinToString("\n\n") { it.text.trim() }

    val allLines: List<OcrLine>
        get() = blocks.flatMap { it.lines }

    /** Page-level low-confidence flag (only meaningful with valid data). */
    val lowConfidence: Boolean
        get() = validConfidenceLines > 0 && lowConfidenceLines > 0
}
