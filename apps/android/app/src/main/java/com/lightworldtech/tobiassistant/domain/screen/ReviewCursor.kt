package com.lightworldtech.tobiassistant.domain.screen


/** Unit the review cursor moves by. */
enum class ReviewGranularity { CHARACTER, WORD, LINE, PARAGRAPH }

/** The unit at the review position. Offsets are character offsets into the reviewed text. */
data class ReviewUnit(
    val granularity: ReviewGranularity,
    val text: String,
    val start: Int,
    val end: Int,
    val index: Int,      // "word 3 of 7"
    val count: Int,
    val lineIndex: Int,  // "line 2 of 5" (1-based)
    val lineCount: Int
)

/**
 * Review cursor (twin of ReviewCursor.cs): moves through a text by character, word, line or
 * paragraph without moving the user's caret (the text is only read, never changed).
 * Positions are clamped to the text; moving past an edge returns the same position so the
 * caller can say "end of line" / "start of document".
 */
object ReviewCursor {
    /** Lines as (start, end) with the end excluding the line break; \r\n counts as one break. */
    fun lines(text: String): List<Pair<Int, Int>> {
        val list = mutableListOf<Pair<Int, Int>>()
        var s = 0
        for (i in text.indices) {
            if (text[i] == '\n') {
                var e = i
                if (e > s && text[e - 1] == '\r') e--
                list.add(s to e)
                s = i + 1
            }
        }
        list.add(s to text.length)
        return list
    }

    /** The unit at [position] (snapped forward to the start of the unit). */
    fun unitAt(text: String?, position: Int, granularity: ReviewGranularity): ReviewUnit? {
        if (text.isNullOrEmpty()) return null
        val p = position.coerceIn(0, text.length)
        val lines = lines(text)
        val lineIndex = lineOfOffset(lines, p)
        val (ls, le) = lines[lineIndex]
        return when (granularity) {
            ReviewGranularity.CHARACTER -> {
                val starts = characterStarts(text)
                val idx = starts.indexOfFirst { it >= p }
                if (idx < 0) null
                else {
                    val start = starts[idx]
                    val end = if (idx + 1 < starts.size) starts[idx + 1] else text.length
                    val inLine = starts.count { it in ls until le }
                    ReviewUnit(granularity, text.substring(start, end), start, end, starts.count { it in ls until start } + 1, inLine, lineIndex + 1, lines.size)
                }
            }
            ReviewGranularity.WORD -> {
                val words = wordSpans(text, ls, le)
                if (words.isEmpty()) null
                else {
                    var i = words.indexOfFirst { it.second > p }          // on whitespace: the next word on this line
                    if (i < 0) i = words.size - 1
                    val (s, e) = words[i]
                    ReviewUnit(granularity, text.substring(s, e), s, e, i + 1, words.size, lineIndex + 1, lines.size)
                }
            }
            ReviewGranularity.LINE -> ReviewUnit(granularity, text.substring(ls, le).trimEnd('\r'), ls, le, lineIndex + 1, lines.size, lineIndex + 1, lines.size)
            ReviewGranularity.PARAGRAPH -> {
                val paras = paragraphs(text)
                var i = paras.indexOfFirst { it.second > p }
                if (i < 0) i = paras.size - 1
                val (ps, pe) = paras[maxOf(0, i)]
                ReviewUnit(granularity, text.substring(ps, pe).trim(), ps, pe, i + 1, paras.size, lineIndex + 1, lines.size)
            }
        }
    }

    /** Position of the next/previous unit; the same position when already at the edge. */
    fun move(text: String?, position: Int, granularity: ReviewGranularity, forward: Boolean): Int {
        if (text.isNullOrEmpty()) return 0
        val unit = unitAt(text, position, granularity) ?: return if (forward) text.length else 0
        return when (granularity) {
            ReviewGranularity.CHARACTER -> {
                val starts = characterStarts(text)
                val idx = starts.indexOf(unit.start)
                if (forward) { if (idx + 1 < starts.size) starts[idx + 1] else unit.start } else { if (idx > 0) starts[idx - 1] else unit.start }
            }
            ReviewGranularity.WORD -> {
                val (ls, le) = lines(text)[unit.lineIndex - 1]
                val words = wordSpans(text, ls, le)
                val idx = unit.index - 1
                if (forward) { if (idx + 1 < words.size) words[idx + 1].first else unit.start } else { if (idx > 0) words[idx - 1].first else unit.start }
            }
            ReviewGranularity.LINE -> {
                val all = lines(text)
                val idx = unit.lineIndex - 1
                if (forward) { if (idx + 1 < all.size) all[idx + 1].first else unit.start } else { if (idx > 0) all[idx - 1].first else unit.start }
            }
            ReviewGranularity.PARAGRAPH -> {
                val paras = paragraphs(text)
                val pi = unit.index - 1
                if (forward) { if (pi + 1 < paras.size) paras[pi + 1].first else unit.start } else { if (pi > 0) paras[pi - 1].first else unit.start }
            }
        }
    }

    /** Speaks the reviewed unit: "word 3 of 7: fox", "line 2 of 5: …", "capital F". */
    fun describe(unit: ReviewUnit, punctuation: PunctuationMode): String = when (unit.granularity) {
        ReviewGranularity.CHARACTER -> {
            val focused = AccessibilityNode(id = "review", role = AccessibilityRole.EDITABLE_TEXT)
            if (unit.text.length == 1 && unit.text[0].isUpperCase())
                "capital " + ScreenReaderFormatter.echoCharacter(unit.text[0], focused, EchoMode.CHARACTERS)
            else if (unit.text.length > 1) unit.text
            else ScreenReaderFormatter.echoCharacter(unit.text[0], focused, EchoMode.CHARACTERS) ?: unit.text
        }
        ReviewGranularity.WORD -> "word ${unit.index} of ${unit.count}: " + ScreenReaderFormatter.applyPunctuation(unit.text, punctuation)
        ReviewGranularity.LINE -> "line ${unit.index} of ${unit.count}: " + ScreenReaderFormatter.applyPunctuation(unit.text, punctuation)
        ReviewGranularity.PARAGRAPH -> {
            val t = if (unit.text.length > 400) unit.text.take(400) + "…" else unit.text
            "paragraph ${unit.index} of ${unit.count}: " + ScreenReaderFormatter.applyPunctuation(t, punctuation)
        }
    }

    /** What to say when the cursor cannot move further. */
    fun describeEdge(forward: Boolean, atEndOfText: Boolean): String =
        if (atEndOfText) { if (forward) "End of text" else "Start of text" } else { if (forward) "End of line" else "Start of line" }

    private fun characterStarts(text: String): List<Int> {
        // Code points: surrogate pairs (emoji) are one unit.
        val starts = mutableListOf<Int>()
        var i = 0
        while (i < text.length) {
            starts.add(i)
            i += Character.charCount(text.codePointAt(i))
        }
        return starts
    }

    private fun lineOfOffset(lines: List<Pair<Int, Int>>, offset: Int): Int {
        for (i in lines.indices) if (offset >= lines[i].first && offset <= lines[i].second) return i
        return lines.size - 1
    }

    private fun wordSpans(text: String, from: Int, to: Int): List<Pair<Int, Int>> {
        val list = mutableListOf<Pair<Int, Int>>()
        var i = from
        while (i < to) {
            while (i < to && text[i].isWhitespace()) i++
            val s = i
            while (i < to && !text[i].isWhitespace()) i++
            if (i > s) list.add(s to i)
        }
        return list
    }

    private fun paragraphs(text: String): List<Pair<Int, Int>> {
        val list = mutableListOf<Pair<Int, Int>>()
        val lines = lines(text)
        var i = 0
        while (i < lines.size) {
            while (i < lines.size && text.substring(lines[i].first, lines[i].second).isBlank()) i++
            if (i >= lines.size) break
            val start = lines[i].first
            var end: Int
            while (true) {
                end = lines[i].second
                i++
                if (i >= lines.size || text.substring(lines[i].first, lines[i].second).isBlank()) break
            }
            list.add(start to end)
        }
        return list
    }
}
