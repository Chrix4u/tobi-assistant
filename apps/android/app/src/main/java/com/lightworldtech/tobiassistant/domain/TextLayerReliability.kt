package com.lightworldtech.tobiassistant.domain

/**
 * Detects unusable PDF text layers (TA-001A §1) — Kotlin twin of
 * core/dotnet/TobiAssistant.Core/TextLayerReliability.cs. When a page is
 * unreliable the importer falls back to OCR of the RENDERED page instead of
 * reading garbage aloud; the raw layer is preserved for transparency.
 */
object TextLayerReliability {

    class ReliabilityReport(val reliable: Boolean, val reasons: List<String>) {
        val description: String
            get() = if (reliable) "text layer reliable"
            else "unreliable text layer: " + reasons.joinToString("; ")
    }

    fun evaluate(text: String): ReliabilityReport {
        if (text.isBlank()) return ReliabilityReport(true, emptyList())

        val reasons = mutableListOf<String>()
        val length = text.length
        var replacement = 0
        var privateUse = 0
        var control = 0
        var cidTokens = 0
        var readable = 0
        var whitespace = 0

        for (c in text) {
            when {
                c == '�' -> replacement++
                c in '\uE000'..'\uF8FF' -> privateUse++
                Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t' -> control++
            }
            if (c.isWhitespace()) whitespace++
            if (isReadable(c)) readable++
        }

        var idx = text.indexOf("cid:")
        while (idx >= 0) {
            cidTokens++
            if (cidTokens >= 3) break
            idx = text.indexOf("cid:", idx + 4)
        }

        if (replacement > 0) reasons.add("replacement characters: $replacement")
        if (privateUse >= maxOf(3.0, length * 0.03).toInt()) reasons.add("private-use codepoints: $privateUse")
        if (cidTokens >= 3) reasons.add("unmapped glyph markers (cid:): $cidTokens")
        if (control >= maxOf(2.0, length * 0.01).toInt()) reasons.add("control characters: $control")
        if (length >= 40 && readable.toDouble() / length < 0.3) reasons.add("garbled text layer (symbol soup)")
        if (length >= 200 && whitespace == 0) reasons.add("no word spacing detected")

        return ReliabilityReport(reasons.isEmpty(), reasons)
    }

    /** Letters, digits, whitespace and real punctuation are readable;
     * symbol soup (font-mapping garbage) is not. */
    private fun isReadable(c: Char): Boolean {
        if (c.isLetterOrDigit() || c.isWhitespace()) return true
        return when (Character.getType(c).toInt()) {
            Character.OTHER_PUNCTUATION.toInt(),
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt() -> true
            else -> false
        }
    }
}
