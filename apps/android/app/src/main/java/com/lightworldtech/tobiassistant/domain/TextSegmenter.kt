package com.lightworldtech.tobiassistant.domain

/**
 * Splits raw page text into paragraphs and paragraphs into sentences.
 * Pure Kotlin, no Android dependencies, so it is fully unit-testable on the JVM.
 *
 * Rules are tuned for legal and academic English documents (Ghanaian legal
 * citations such as "s. 5 (1)" or "v." must not split a sentence).
 */
object TextSegmenter {

    // Abbreviations that must NOT terminate a sentence when followed by a dot.
    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "v", "no", "s", "reg",
        "art", "sec", "ed", "eds", "vol", "chap", "fig", "e.g", "i.e", "etc",
        "al", "ca", "cf", "ibid", "rd", "hon", "rev", "capt", "sgt", "esq"
    )

    private val WHITESPACE = Regex("\\s+")

    /**
     * Normalizes OCR/PDF text: strips Windows line endings, collapses
     * internal whitespace but keeps paragraph breaks (blank lines).
     */
    fun normalize(raw: String): String {
        val cleaned = raw.replace("\r\n", "\n").replace("\r", "\n")
        val sb = StringBuilder(cleaned.length)
        var inBlank = false
        for (line in cleaned.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                // Upgrade the previous line break into a paragraph break
                // (blank lines must survive normalization).
                if (sb.isNotEmpty() && !sb.endsWith("\n\n")) sb.append('\n')
                inBlank = true
            } else {
                sb.append(trimmed)
                sb.append('\n')
                inBlank = false
            }
        }
        return sb.toString().trim('\n')
    }

    /**
     * Splits a page's normalized text into paragraphs. A paragraph is a block
     * of consecutive non-empty lines; hard-wrapped lines are joined with a
     * space and trailing hyphens are de-hyphenated. Blank lines close the
     * current paragraph (identical to the C# TextSegmenter rules).
     */
    fun splitParagraphs(pageText: String): List<String> {
        val normalized = normalize(pageText)
        if (normalized.isEmpty()) return emptyList()
        val paragraphs = mutableListOf<String>()
        val current = StringBuilder()
        for (line in normalized.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (current.isNotEmpty()) {
                    paragraphs.add(current.toString())
                    current.setLength(0)
                }
                continue
            }
            if (current.isEmpty()) {
                current.append(trimmed)
            } else if (current[current.length - 1] == '-') {
                current.deleteCharAt(current.length - 1)
                current.append(trimmed)
            } else {
                current.append(' ').append(trimmed)
            }
        }
        if (current.isNotEmpty()) paragraphs.add(current.toString())
        return paragraphs.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Splits a single paragraph into sentences. */
    fun splitSentences(paragraph: String): List<String> {
        val text = paragraph.trim()
        if (text.isEmpty()) return emptyList()
        val sentences = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            current.append(c)
            if (c == '.' || c == '!' || c == '?') {
                val next = text.getOrNull(i + 1)
                val after = text.getOrNull(i + 2)
                val endsHere = when {
                    next == null -> true                       // end of paragraph
                    next == '"' || next == '\u201D' || next == '\'' || next == '\u2019' -> {
                        // sentence may end just after a closing quote
                        text.getOrNull(i + 2) == null || text.getOrNull(i + 2) == ' '
                    }
                    next == ' ' -> {
                        val rest = text.substring(i + 2).trimStart()
                        !isAbbreviation(current.toString()) && startsNewSentence(rest)
                    }
                    else -> false
                }
                if (endsHere) {
                    val candidate = current.toString().trim()
                    if (candidate.isNotEmpty()) sentences.add(candidate)
                    current.setLength(0)
                }
            }
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) sentences.add(tail)
        return sentences
    }

    private fun isAbbreviation(candidate: String): Boolean {
        // last word of the candidate, lowercased, dot stripped
        val lastWord = candidate.substringAfterLast(' ', candidate)
            .trim('.', '"', '\u201D', '\'', '\u2019')
            .lowercase()
        return lastWord in ABBREVIATIONS && candidate.length > 1
    }

    private fun startsNewSentence(rest: String): Boolean {
        val first = rest.firstOrNull() ?: return true
        // New sentences begin with a capital, a digit, a quote or an opening bracket.
        return first.isUpperCase() || first.isDigit() ||
            first == '"' || first == '\u201C' || first == '(' || first == '[' ||
            first == '\u2018' || first.isWhitespace()
    }

    /**
     * Builds the flattened, addressable sentence list for a whole document.
     * Empty paragraphs contribute no sentences.
     */
    fun buildSentenceIndex(document: TobiDocument): SentenceIndex {
        val sentences = mutableListOf<SentenceRef>()
        var global = 0
        for (flat in document.flatParagraphs) {
            val parts = splitSentences(flat.text)
            for ((sentenceIndex, sentence) in parts.withIndex()) {
                sentences.add(SentenceRef(global++, flat.pageIndex, flat.paragraphIndex, sentenceIndex, sentence))
            }
        }
        return SentenceIndex(sentences)
    }

    fun joinWords(lines: Iterable<String>): String =
        WHITESPACE.replace(lines.joinToString(" ") { it.trim() }, " ").trim()
}
