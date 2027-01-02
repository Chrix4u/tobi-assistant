package com.lightworldtech.tobiassistant.domain.braille

import android.content.Context
import java.io.File

/** Copies the reviewed, bundled tables to an app-private, versioned local directory. */
object LiblouisAssets {
    private val required = listOf("braille-patterns.cti", "en-ueb-chardefs.uti", "en-ueb-g1.ctb", "en-ueb-g2.ctb",
        "en-ueb-math.ctb", "latinLetterDef6Dots.uti", "latinUppercaseComp6.uti", "spaces.uti", "text_nabcc.dis")
    @Synchronized fun prepare(context: Context): LiblouisEngine? {
        return try {
            val directory = File(context.filesDir, "liblouis-3.40.0/tables")
            check(directory.isDirectory || directory.mkdirs())
            for (name in required) {
                val bytes = context.assets.open("liblouis/tables/$name").use { it.readBytes() }
                val destination = File(directory, name)
                if (!destination.exists() || !destination.readBytes().contentEquals(bytes)) {
                    val temp = File.createTempFile("table-", ".tmp", directory)
                    try { temp.writeBytes(bytes); check(temp.renameTo(destination)) }
                    finally { if(temp.exists()) temp.delete() }
                }
            }
            NativeLiblouis.open(directory)
        } catch (_: Exception) { null }
    }
}
