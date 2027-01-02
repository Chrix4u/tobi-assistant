package com.lightworldtech.tobiassistant.domain

/**
 * Merges OCR text recognized on a mixed-content page into its native text
 * without duplicating anything (TA-001A P0-1). Mirrors
 * core/dotnet/TobiAssistant.Core/NativeOcrMerger.cs.
 */
object NativeOcrMerger {

    /** Aggressive normalization for duplicate detection: lowercase, letters
     * and digits only (spacing/punctuation differences disappear). */
    fun normalizeForCompare(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (c in text) {
            if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    /**
     * Keeps only OCR lines NOT already present in the native text (i.e.
     * text recognized from embedded images). Short lines and duplicates
     * are dropped.
     */
    fun extractImageText(nativeText: String, ocrLines: List<String>): List<String> {
        val nativeBlob = normalizeForCompare(nativeText)
        val seen = mutableSetOf<String>()
        val result = mutableListOf<String>()
        for (raw in ocrLines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val norm = normalizeForCompare(trimmed)
            if (norm.length < 3) continue            // too short to trust as image text
            if (nativeBlob.contains(norm)) continue  // already in the native text
            if (!seen.add(norm)) continue            // duplicate OCR line
            result.add(trimmed)
        }
        return result
    }

    /** Native text first (reading order), then unique image text. */
    fun merge(nativeText: String, imageTextLines: List<String>): String =
        if (imageTextLines.isEmpty()) nativeText
        else nativeText + "\n\n" + imageTextLines.joinToString("\n")

    /**
     * P0-03 box-aware variant (C# twin: ExtractImageLines): keeps the OCR
     * lines NOT already present in the native text together WITH their pixel
     * boxes, so the image-only content can be encoded into the page's
     * reading blocks instead of being invisible to the reader.
     */
    fun extractImageLines(nativeText: String, ocrLines: List<OcrLine>): List<OcrLine> {
        val nativeBlob = normalizeForCompare(nativeText)
        val seen = mutableSetOf<String>()
        val result = mutableListOf<OcrLine>()
        for (line in ocrLines) {
            val trimmed = line.text.trim()
            if (trimmed.isEmpty()) continue
            val norm = normalizeForCompare(trimmed)
            if (norm.length < 3) continue            // too short to trust as image text
            if (nativeBlob.contains(norm)) continue  // already in the native text
            if (!seen.add(norm)) continue            // duplicate OCR line
            result.add(line.copy(text = trimmed))
        }
        return result
    }
}
