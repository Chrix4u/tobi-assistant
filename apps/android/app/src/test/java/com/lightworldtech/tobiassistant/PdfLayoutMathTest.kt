package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.PdfLayoutMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TA-001A P0-3 regression tests (Kotlin side): image pages must fit ENTIRELY
 * inside the A4 page — landscape images used to be drawn beyond the page
 * bounds and cropped. Mirrors the .NET PdfLayoutMathTests.
 */
class PdfLayoutMathTest {

    @Test
    fun `portrait image fills width and is centered`() {
        val fit = PdfLayoutMath.fitPage(1650, 2200)
        assertEquals(595f, fit.drawWidth, 1f)
        assertEquals(793.3f, fit.drawHeight, 1f)
        assertEquals(0f, fit.marginX, 0.1f)
        assertEquals(842f / 2f - fit.drawHeight / 2f, fit.marginY, 0.1f)
    }

    @Test
    fun `landscape image fits entirely inside the page`() {
        val fit = PdfLayoutMath.fitPage(2200, 1650)
        // Landscape fits by WIDTH: 2200px -> 595pt, height 1650px -> ~446pt.
        assertEquals(595f, fit.drawWidth, 1f)
        assertTrue("landscape must not stretch to page height", fit.drawHeight < 842f)
        assertEquals(446.25f, fit.drawHeight, 2f)
        assertEquals(0f, fit.marginX, 0.1f)
        assertEquals((842f - fit.drawHeight) / 2f, fit.marginY, 0.1f)
    }

    @Test
    fun `extreme aspect ratios stay inside the page`() {
        for ((w, h) in listOf(10000 to 100, 100 to 10000, 1 to 1, 3000 to 1000)) {
            val fit = PdfLayoutMath.fitPage(w, h)
            assertTrue("$w x $h", fit.marginX >= 0f && fit.marginY >= 0f)
            assertTrue("$w x $h", fit.marginX + fit.drawWidth <= 595.01f)
            assertTrue("$w x $h", fit.marginY + fit.drawHeight <= 842.01f)
        }
    }

    @Test
    fun `font size never grows to force a fit and never drops below minimum`() {
        // Fits already: unchanged.
        assertEquals(12f, PdfLayoutMath.fitFontSize(100f, 12f, 200f))
        // Too wide: shrink proportionally, but not below 4pt.
        assertEquals(6f, PdfLayoutMath.fitFontSize(400f, 12f, 200f))
        assertEquals(4f, PdfLayoutMath.fitFontSize(10000f, 12f, 200f))
    }
}

class OrientationPolicyTest {

    @Test
    fun `retry only when first pass recognized too little`() {
        assertTrue(com.lightworldtech.tobiassistant.domain.OrientationPolicy.needsRetry(0))
        assertTrue(com.lightworldtech.tobiassistant.domain.OrientationPolicy.needsRetry(39))
        assertTrue(!com.lightworldtech.tobiassistant.domain.OrientationPolicy.needsRetry(40))
        assertTrue(!com.lightworldtech.tobiassistant.domain.OrientationPolicy.needsRetry(500))
    }

    @Test
    fun `picks the rotation with the most text`() {
        val best = com.lightworldtech.tobiassistant.domain.OrientationPolicy.pickBest(
            0, listOf(0 to 5, 90 to 312, 180 to 8, 270 to 12)
        )
        assertEquals(90, best)
    }

    @Test
    fun `ties prefer rotation closest to base`() {
        assertEquals(
            0,
            com.lightworldtech.tobiassistant.domain.OrientationPolicy.pickBest(0, listOf(0 to 10, 90 to 10, 270 to 10))
        )
        assertEquals(
            180,
            com.lightworldtech.tobiassistant.domain.OrientationPolicy.pickBest(180, listOf(0 to 10, 180 to 10))
        )
    }
}
