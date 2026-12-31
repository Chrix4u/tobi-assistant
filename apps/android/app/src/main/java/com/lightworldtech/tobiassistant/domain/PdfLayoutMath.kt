package com.lightworldtech.tobiassistant.domain

/**
 * Shared geometry for image-page PDF export (TA-001A P0-3): every exported
 * page is A4 portrait; the page image is fitted inside it preserving aspect
 * ratio and centered, so no part of a landscape or oddly shaped image is
 * ever cropped. Mirrors core/dotnet/TobiAssistant.Core/PdfLayoutMath.cs.
 */
object PdfLayoutMath {
    const val PAGE_WIDTH = 595f    // A4 in points
    const val PAGE_HEIGHT = 842f

    const val MIN_INVISIBLE_FONT_SIZE = 4f
    const val MAX_INVISIBLE_FONT_SIZE = 36f
    /** Fraction of the OCR line box height used as the font size. */
    const val LINE_HEIGHT_FONT_FACTOR = 0.8f

    /** Fitted, centered image placement inside the A4 page. */
    data class Placement(
        val drawWidth: Float,
        val drawHeight: Float,
        val marginX: Float,
        val marginY: Float
    )

    fun fitPage(imageWidth: Int, imageHeight: Int): Placement {
        val w = imageWidth.toFloat()
        val h = imageHeight.toFloat()
        if (w <= 0 || h <= 0) return Placement(PAGE_WIDTH, PAGE_HEIGHT, 0f, 0f)
        val scale = minOf(PAGE_WIDTH / w, PAGE_HEIGHT / h)
        val drawW = w * scale
        val drawH = h * scale
        return Placement(drawW, drawH, (PAGE_WIDTH - drawW) / 2f, (PAGE_HEIGHT - drawH) / 2f)
    }

    /**
     * Font size for one invisible OCR line, fitted to the available width.
     * Never enlarges beyond the box-derived size, never below 4pt.
     */
    fun fitFontSize(textWidthAtBase: Float, baseFontSize: Float, availableWidth: Float): Float {
        if (textWidthAtBase <= availableWidth || textWidthAtBase <= 0f) return baseFontSize
        val fitted = baseFontSize * (availableWidth / textWidthAtBase)
        return fitted.coerceIn(MIN_INVISIBLE_FONT_SIZE, baseFontSize)
    }

    /** Vertical stacking step for text that still does not fit at the
     * minimum font size (segments continue on the line below). */
    fun stackStep(fontSize: Float): Float = fontSize * 1.2f
}
