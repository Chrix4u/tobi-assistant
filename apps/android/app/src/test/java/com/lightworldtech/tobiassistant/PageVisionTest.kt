package com.lightworldtech.tobiassistant
import com.lightworldtech.tobiassistant.domain.PageVision
import org.junit.Assert.*
import org.junit.Test

class PageVisionTest {
    @Test fun reports_measured_palette_and_orientation() {
        val report = PageVision.analyze(200,100, intArrayOf(0xff000000.toInt(),0xffffffff.toInt(),0xffff0000.toInt(),0xff0000ff.toInt()))
        assertEquals("Landscape", report.orientation)
        assertEquals(25, report.darkPercent)
        assertEquals(25, report.lightPercent)
        assertTrue(report.colors.any { it.name == "Red" && it.percent == 25 })
        assertTrue(report.colors.any { it.name == "Blue" && it.percent == 25 })
        assertTrue(report.describe().contains("not object recognition"))
    }
    @Test fun transparency_is_composited_on_white_and_sampling_is_bounded() {
        val report = PageVision.analyze(100,100,intArrayOf(0x00000000,0x80000000.toInt()))
        assertEquals("Square",report.orientation)
        assertEquals(50,report.lightPercent)
        assertEquals(0,report.darkPercent)
        try { PageVision.analyze(0,1,intArrayOf(0)); fail("invalid dimensions") } catch (_: IllegalArgumentException) {}
        try { PageVision.analyze(1,1,IntArray(1025)); fail("oversize sample") } catch (_: IllegalArgumentException) {}
    }
}
