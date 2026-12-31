package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.ImportPolicy
import com.lightworldtech.tobiassistant.domain.NativeOcrMerger
import com.lightworldtech.tobiassistant.domain.PageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TA-001A P0-1 regression tests (Kotlin side): mixed-content page
 * classification and native/image text merging without duplicates.
 * Mirrors the .NET ImportPolicyTests.
 */
class ImportPolicyTest {

    @Test
    fun `classification covers all page kinds`() {
        assertEquals(PageKind.NATIVE_TEXT, ImportPolicy.classify(500, false))
        assertEquals(PageKind.HYBRID, ImportPolicy.classify(500, true))
        assertEquals(PageKind.SCANNED_IMAGE, ImportPolicy.classify(0, true))
        assertEquals(PageKind.EMPTY, ImportPolicy.classify(0, false))
    }

    @Test
    fun `content image detection ignores logos bullets and rules`() {
        assertFalse(ImportPolicy.isContentImage(149, 149))  // small logo
        assertFalse(ImportPolicy.isContentImage(10, 10))    // bullet
        assertTrue(ImportPolicy.isContentImage(150, 150))
        assertTrue(ImportPolicy.isContentImage(200, 200))
        assertTrue(ImportPolicy.isContentImage(80, 1000))   // thin strip, big area
    }

    @Test
    fun `low confidence requires valid confidence data`() {
        assertTrue(ImportPolicy.isLowConfidence(10, 3))
        assertFalse(ImportPolicy.isLowConfidence(0, 0))     // engine gave no data
        assertFalse(ImportPolicy.isLowConfidence(10, 0))    // all confidences fine
    }
}

class NativeOcrMergerTest {

    private val native =
        "IN THE HIGH COURT OF GHANA\n\nThe plaintiff sued for breach of contract. Judgment was entered for the plaintiff."

    @Test
    fun `image text not in native text is appended without duplicates`() {
        val imageText = NativeOcrMerger.extractImageText(
            native,
            listOf(
                "The plaintiff sued for breach of contract.",  // duplicate of native
                "Figure 1: revenue growth 2019-2026",          // image-only text
                "The plaintiff sued for breach",               // partial duplicate
                "Figure 1: revenue growth 2019-2026",          // duplicate OCR line
                "a"                                            // too short to trust
            )
        )
        val merged = NativeOcrMerger.merge(native, imageText)
        assertEquals(listOf("Figure 1: revenue growth 2019-2026"), imageText)
        assertTrue(merged.startsWith(native))                   // native text preserved first
        assertTrue(merged.endsWith("Figure 1: revenue growth 2019-2026"))
    }

    @Test
    fun `punctuation and case differences do not create duplicates`() {
        val imageText = NativeOcrMerger.extractImageText(
            "Judgment was entered, for the plaintiff.",
            listOf("JUDGMENT WAS ENTERED FOR THE PLAINTIFF.")
        )
        assertTrue(imageText.isEmpty())
    }

    @Test
    fun `normalization strips everything but letters and digits`() {
        assertEquals("theplaintiffsued", NativeOcrMerger.normalizeForCompare("The plaintiff sued!"))
        assertEquals("", NativeOcrMerger.normalizeForCompare("— ..."))
        assertEquals("", NativeOcrMerger.normalizeForCompare(null))
    }

    @Test
    fun `merge with no image text returns native unchanged`() {
        assertEquals(native, NativeOcrMerger.merge(native, emptyList()))
    }
}
