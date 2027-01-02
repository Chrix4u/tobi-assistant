package com.lightworldtech.tobiassistant.domain.braille

import java.io.File

/** Shared, replaceable native library. All Liblouis calls are serialized because its table cache is global. */
object NativeLiblouis {
    private val loaded: Boolean by lazy {
        try { System.loadLibrary("louis"); System.loadLibrary("tobi_louis_jni"); true }
        catch (_: LinkageError) { false }
        catch (_: SecurityException) { false }
    }
    @JvmStatic private external fun translateNative(table: String, line: String, toPrint: Boolean): String
    @JvmStatic private external fun checkTableNative(table: String): Boolean
    @JvmStatic private external fun versionNative(): String
    val knownTables = listOf("en-ueb-g1.ctb" to "English UEB Grade 1 / linear maths (uncontracted)",
        "en-ueb-g2.ctb" to "English UEB Grade 2 (contracted)")

    @Synchronized fun open(directory: File): LiblouisEngine? {
        if (!loaded || directory.absolutePath.contains(',')) return null
        return try {
            val tables = knownTables.filter { (name, _) ->
                val file = File(directory, name)
                file.isFile && checkTableNative(file.absolutePath)
            }
            if (tables.isEmpty()) null else LiblouisEngine(directory, tables, versionNative())
        } catch (_: LinkageError) { null } catch (_: RuntimeException) { null }
    }

    @Synchronized internal fun translate(table: File, line: String, toPrint: Boolean): String =
        translateNative(table.absolutePath, line, toPrint)
}

class LiblouisEngine internal constructor(private val directory: File, val tables: List<Pair<String,String>>, val version: String) {
    private fun table(name: String): File {
        require(tables.any { it.first == name }) { "The requested Braille table is unavailable." }
        return File(directory, name)
    }
    private fun checkInput(input: String) { require(input.length <= 50_000) { "Convert up to 50,000 characters at a time." } }

    fun translate(input: String, name: String): BrailleTranslation {
        checkInput(input)
        val table = table(name)
        val unsupported = BrailleTranslator.translate(input, BrailleMode.UEB_GRADE1).unmapped
        if (unsupported.isNotEmpty()) return BrailleTranslation(emptyList(), "", unsupported, listOf(0))
        val cells = mutableListOf<Int>()
        val starts = mutableListOf(0)
        val text = input.replace("\r\n", "\n").replace('\r', '\n').split('\n').mapIndexed { index, line ->
            if (index > 0) starts.add(cells.size)
            val converted = NativeLiblouis.translate(table, line, false)
            check(converted.all { it.code in 0x2800..0x28ff }) { "Liblouis returned non-Braille output." }
            cells.addAll(converted.map { it.code - 0x2800 })
            converted
        }.joinToString("\n")
        return BrailleTranslation(cells, text, emptyList(), starts)
    }

    fun backTranslate(input: String, name: String): String {
        checkInput(input)
        val table = table(name)
        require(input.all { it == '\r' || it == '\n' || it == ' ' || it.code in 0x2800..0x283f }) {
            "Enter six-dot Unicode Braille for the selected UEB code."
        }
        return input.replace(' ', '\u2800').replace("\r\n", "\n").replace('\r', '\n').split('\n')
            .joinToString("\n") { NativeLiblouis.translate(table, it, true) }
    }

    fun convert(input: String, name: String, toPrint: Boolean): BrailleConversion {
        require(input.isNotBlank()) { "Enter text or Unicode Braille first." }
        checkInput(input)
        if (toPrint) return BrailleConversion(backTranslate(input, name),
            "Print preview from Liblouis $version. Review contractions and mathematical notation against the source.", null)
        val translated = translate(input, name)
        val status = if (translated.isComplete) "Liblouis $version: ${translated.cells.size} cells. Review before embossing; ready to export."
            else "Translation blocked because these characters are outside the validated repertoire: " + translated.unmapped.joinToString(" ")
        return BrailleConversion(translated.unicode, status, translated)
    }
}
