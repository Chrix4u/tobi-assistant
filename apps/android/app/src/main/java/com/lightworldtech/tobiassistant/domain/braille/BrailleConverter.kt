package com.lightworldtech.tobiassistant.domain.braille

/** Explicit, offline conversion for pasted text and Unicode Braille. */
data class BrailleConversion(val output: String, val status: String, val translation: BrailleTranslation?) {
    val canExportBraille: Boolean get() = translation?.isComplete == true
}

object BrailleConverter {
    const val MAX_CHARACTERS = 50_000
    fun convert(input: String, mode: BrailleMode, toPrint: Boolean): BrailleConversion {
        require(input.isNotBlank()) { "Enter text or Unicode Braille first." }
        require(input.length <= MAX_CHARACTERS) { "Convert up to 50,000 characters at a time." }
        if (toPrint) {
            val max = if (mode == BrailleMode.UEB_GRADE1) 0x283f else 0x28ff
            require(input.all { it == '\r' || it == '\n' || it == ' ' || it.code in 0x2800..max }) {
                "Enter Unicode Braille cells that match the selected code. Grade 1 does not accept dots 7 or 8."
            }
            val output = BrailleTranslator.backTranslate(input.replace(' ', '\u2800'), mode)
            return BrailleConversion(output, "Print preview. Verify the reading against the original Braille; contracted Braille is not supported.", null)
        }
        val translation = BrailleTranslator.translate(input, mode)
        val status = if (translation.isComplete) "Converted ${translation.cells.size} cells. Ready to export."
            else "Incomplete preview. Export blocked because these characters have no mapping: " + translation.unmapped.joinToString(" ")
        return BrailleConversion(translation.unicode, status, translation)
    }
}
