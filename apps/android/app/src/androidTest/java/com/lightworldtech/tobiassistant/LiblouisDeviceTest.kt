package com.lightworldtech.tobiassistant

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lightworldtech.tobiassistant.domain.braille.LiblouisAssets
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiblouisDeviceTest {
    @Test fun packaged_native_engine_reads_bundled_tables_offline_both_directions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = LiblouisAssets.prepare(context)
        assertNotNull("The packaged native library and tables must load on device", engine)
        val e = engine!!
        assertEquals("3.40.0", e.version)
        val grade2 = e.translate("the people of the world", "en-ueb-g2.ctb")
        assertTrue(grade2.isComplete)
        assertEquals("⠮⠀⠏⠀⠷⠀⠮⠀⠸⠺", grade2.unicode)
        assertEquals("the people of the world", e.backTranslate(grade2.unicode, "en-ueb-g2.ctb"))
        val math = e.translate("2 + 3 = 5", "en-ueb-g1.ctb")
        assertEquals("⠼⠃⠀⠐⠖⠀⠼⠉⠀⠐⠶⠀⠼⠑", math.unicode)
        assertEquals("2 + 3 = 5", e.backTranslate(math.unicode, "en-ueb-g1.ctb"))
        val multiline = "\nthe people\n\nworld\n"
        assertEquals(multiline, e.backTranslate(e.translate(multiline,"en-ueb-g2.ctb").unicode,"en-ueb-g2.ctb"))
        assertFalse(e.translate("hello 🥳", "en-ueb-g2.ctb").isComplete)
        assertTrue(context.assets.open("liblouis/licenses/COPYING.LESSER").use { it.read() >= 0 })
        val digest = MessageDigest.getInstance("SHA-256")
        context.assets.open("liblouis/licenses/liblouis-3.40.0.tar.gz.bin").use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        assertEquals("0527738de38be935dca6e9e0031d4700a07cb4ccf6e078939f330268bd482231",
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) })
    }
}
