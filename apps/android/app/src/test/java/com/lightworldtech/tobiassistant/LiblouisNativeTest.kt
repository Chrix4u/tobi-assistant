package com.lightworldtech.tobiassistant
import com.lightworldtech.tobiassistant.domain.braille.NativeLiblouis
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LiblouisNativeTest {
    @Test fun native_grade2_math_and_newlines_are_correct() {
        val path = System.getenv("TOBI_LIBLOUIS_TABLES")
        assumeTrue(!path.isNullOrBlank())
        val engine = NativeLiblouis.open(File(path!!))
        assertNotNull("Explicitly requested native engine must load", engine)
        val e = engine!!
        val grade2 = e.translate("the people of the world", "en-ueb-g2.ctb")
        assertTrue(grade2.isComplete)
        assertEquals("⠮⠀⠏⠀⠷⠀⠮⠀⠸⠺", grade2.unicode)
        assertEquals("the people of the world", e.backTranslate(grade2.unicode, "en-ueb-g2.ctb"))
        val math = e.translate("2 + 3 = 5", "en-ueb-g1.ctb")
        assertEquals("⠼⠃⠀⠐⠖⠀⠼⠉⠀⠐⠶⠀⠼⠑", math.unicode)
        assertEquals("2 + 3 = 5", e.backTranslate(math.unicode, "en-ueb-g1.ctb"))
        val lines = "\nthe people\n\nworld\n"
        assertEquals(lines, e.backTranslate(e.translate(lines, "en-ueb-g2.ctb").unicode, "en-ueb-g2.ctb"))
        assertFalse(e.translate("hello 🥳", "en-ueb-g2.ctb").isComplete)
        try { e.backTranslate("not Braille", "en-ueb-g2.ctb"); fail("invalid input") } catch (_:IllegalArgumentException) {}
    }
}
