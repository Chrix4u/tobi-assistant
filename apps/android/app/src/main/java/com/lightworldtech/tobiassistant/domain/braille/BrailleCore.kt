package com.lightworldtech.tobiassistant.domain.braille

import kotlin.random.Random

/** Braille code the translator produces. */
enum class BrailleMode { UEB_GRADE1, COMPUTER_8_DOT }

/** Result of a forward translation. [unicode] carries '\n' at paragraph starts. */
data class BrailleTranslation(
    val cells: List<Int>,
    val unicode: String,
    /** Print characters with no Braille cell in this code (never silently dropped). */
    val unmapped: List<Char> = emptyList(),
    /** Index into [cells] where each paragraph starts (first entry is 0). */
    val paragraphStarts: List<Int> = listOf(0)
) {
    val isComplete: Boolean get() = unmapped.isEmpty()
}

/**
 * Pure, offline text↔Braille translator (TA-004). Kotlin twin of
 * core/dotnet/.../Braille/BrailleTranslator.cs — same tables, same rules
 * (UEB number sign and numeric mode, the three capitalisation signs, the
 * letter indicator after digits), verified against the same liblouis
 * reference corpus by BrailleCoreTest.
 */
object BrailleTranslator {
    /** Dots 3456 — number sign. */
    const val NUMBER_SIGN = 0x3C
    /** Dots 6 — capital sign. */
    const val CAPITAL_SIGN = 0x20
    /** Dots 3 — second cell of the capitals terminator (6-3). */
    const val CAP_TERMINATOR_SECOND = 0x04
    /** Dots 56 — letter / grade 1 symbol indicator. */
    const val LETTER_INDICATOR = 0x30
    /** Dots 2 — numeric comma. */
    const val NUMERIC_COMMA = 0x02
    /** Dots 256 — decimal point inside a number. */
    const val DECIMAL_POINT = 0x32

    /** Digits 0–9 use the cells of j, a, b … i (UEB numeric mode), read from the table. */
    val DIGIT_CELLS: List<Int> = buildList {
        add(BrailleTables.uebGrade1.getValue('j').first())
        for (d in 1..9) add(BrailleTables.uebGrade1.getValue('a' + d - 1).first())
    }

    fun toUnicode(mask: Int): Char = (0x2800 + (mask and 0xFF)).toChar()
    fun fromUnicode(c: Char): Int = if (c.code in 0x2800..0x28FF) c.code - 0x2800 else -1

    /** Braille ASCII (the BRF encoding): the ASCII character whose computer-Braille cell is [mask]. */
    fun toBrailleAscii(mask: Int): Char = brailleAsciiByCell[mask] ?: '?'

    private val brailleAsciiByCell: Map<Int, Char> =
        BrailleTables.computer8Dot.filterValues { it.size == 1 }.entries.associate { it.value[0] to it.key }

    private fun isLetter(c: Char): Boolean = c.isLetter() && BrailleTables.uebGrade1.containsKey(c)
    private fun isDigit(c: Char): Boolean = c in '0'..'9'

    fun translate(text: String, mode: BrailleMode): BrailleTranslation {
        if (text.isEmpty()) return BrailleTranslation(emptyList(), "", emptyList(), listOf(0))
        val cells = ArrayList<Int>(text.length + 8)
        val unmapped = ArrayList<Char>()
        val paragraphStarts = ArrayList<Int>().apply { add(0) }
        if (mode == BrailleMode.COMPUTER_8_DOT) translateComputer(text, cells, unmapped, paragraphStarts)
        else translateUeb(text, cells, unmapped, paragraphStarts)
        val sb = StringBuilder(cells.size + paragraphStarts.size)
        var nextBreak = 1
        for (i in 0..cells.size) {
            while (nextBreak < paragraphStarts.size && paragraphStarts[nextBreak] == i) {
                sb.append('\n'); nextBreak++
            }
            if (i < cells.size) sb.append(toUnicode(cells[i]))
        }
        return BrailleTranslation(cells, sb.toString(), unmapped.distinct().sorted(), paragraphStarts)
    }

    fun backTranslate(brailleUnicode: String, mode: BrailleMode): String {
        val sb = StringBuilder(brailleUnicode.length)
        brailleUnicode.split('\n').forEachIndexed { p, part ->
            if (p > 0) sb.append('\n')
            val cells = part.filter { it != '\r' }.mapNotNull { c -> fromUnicode(c).takeIf { it >= 0 } }
            sb.append(if (mode == BrailleMode.COMPUTER_8_DOT) backComputer(cells) else backUeb(cells))
        }
        return sb.toString()
    }

    private fun appendCells(cells: MutableList<Int>, c: Char) {
        BrailleTables.uebGrade1.getValue(c.lowercaseChar()).forEach(cells::add)
    }

    private fun translateComputer(text: String, cells: MutableList<Int>, unmapped: MutableList<Char>, paragraphStarts: MutableList<Int>) {
        for (c in text) {
            if (c == '\r') continue
            if (c == '\n') { paragraphStarts.add(cells.size); continue }
            val seq = BrailleTables.computer8Dot[c]
            if (seq != null) cells.addAll(seq) else unmapped.add(c)
        }
    }

    private data class Passages(val starts: Set<Int>, val lastWords: Set<Int>)

    /** Runs of three or more consecutive all-capital words (punctuation between them does not interrupt). */
    private fun findCapitalsPassages(text: String): Passages {
        val words = ArrayList<Pair<Int, Boolean>>() // start index, allCaps
        var i = 0
        while (i < text.length) {
            if (!isLetter(text[i])) { i++; continue }
            var end = i
            var allCaps = true
            while (end < text.length && isLetter(text[end])) { if (!text[end].isUpperCase()) allCaps = false; end++ }
            words.add(i to allCaps)
            i = end
        }
        val starts = HashSet<Int>()
        val lastWords = HashSet<Int>()
        var runStart = -1
        var runLength = 0
        for (w in 0..words.size) {
            val caps = w < words.size && words[w].second
            if (caps) { if (runLength == 0) runStart = w; runLength++; continue }
            if (runLength >= 3) { starts.add(words[runStart].first); lastWords.add(words[w - 1].first) }
            runLength = 0
        }
        return Passages(starts, lastWords)
    }

    private fun translateUeb(text: String, cells: MutableList<Int>, unmapped: MutableList<Char>, paragraphStarts: MutableList<Int>) {
        val n = text.length
        var i = 0
        var inNumeric = false
        val passages = findCapitalsPassages(text)
        var inPassage = false
        var terminatorPending = false
        fun flushTerminator() {
            if (terminatorPending) { cells.add(CAPITAL_SIGN); cells.add(CAP_TERMINATOR_SECOND); terminatorPending = false; inPassage = false }
        }
        while (i < n) {
            var c = text[i]
            if (c == '\r') { i++; continue }
            if (c == '\n' || c == ' ' || c == '\t') flushTerminator()
            if (c == '\n') { paragraphStarts.add(cells.size); inNumeric = false; i++; continue }
            if (c == '\t') c = ' '
            if (isLetter(c)) {
                if (inNumeric && c in 'a'..'j') cells.add(LETTER_INDICATOR)
                inNumeric = false
                var end = i
                while (end < n && isLetter(text[end])) end++
                if (i in passages.starts) {
                    cells.add(CAPITAL_SIGN); cells.add(CAPITAL_SIGN); cells.add(CAPITAL_SIGN)
                    inPassage = true
                }
                if (inPassage) {
                    for (k in i until end) appendCells(cells, text[k].uppercaseChar())
                    if (i in passages.lastWords) terminatorPending = true
                } else emitWord(text, i, end, cells)
                i = end
                continue
            }
            if (isDigit(c)) {
                if (!inNumeric) cells.add(NUMBER_SIGN)
                inNumeric = true
                while (i < n) {
                    val d = text[i]
                    if (isDigit(d)) { cells.add(DIGIT_CELLS[d - '0']); i++; continue }
                    if ((d == ',' || d == '.') && i + 1 < n && isDigit(text[i + 1])) {
                        cells.add(if (d == ',') NUMERIC_COMMA else DECIMAL_POINT); i++; continue
                    }
                    break
                }
                continue
            }
            inNumeric = false
            if (c == '?' && i > 0 && (isLetter(text[i - 1]) || isDigit(text[i - 1])) && !(i + 1 < n && isLetter(text[i + 1]))) {
                cells.add(0x26); i++; continue
            }
            if (c == '"') {
                val opens = i == 0 || text[i - 1] in " ([{\n\t" || text[i - 1] == '\u2014'
                cells.add(if (opens) 0x26 else 0x34); i++; continue
            }
            val seq = BrailleTables.uebGrade1[c]
            if (seq != null) cells.addAll(seq) else unmapped.add(c)
            i++
        }
        flushTerminator()
    }

    private fun emitWord(text: String, start: Int, end: Int, cells: MutableList<Int>) {
        var k = start
        while (k < end) {
            if (text[k].isUpperCase()) {
                var runEnd = k
                while (runEnd < end && text[runEnd].isUpperCase()) runEnd++
                val multiple = runEnd - k > 1
                cells.add(CAPITAL_SIGN)
                if (multiple) cells.add(CAPITAL_SIGN)
                for (m in k until runEnd) appendCells(cells, text[m])
                if (multiple && runEnd < end) { cells.add(CAPITAL_SIGN); cells.add(CAP_TERMINATOR_SECOND) }
                k = runEnd
            } else {
                appendCells(cells, text[k]); k++
            }
        }
    }

    // ---- backward ---------------------------------------------------------------

    private val digitByCell: Map<Int, Char> = DIGIT_CELLS.withIndex().associate { it.value to ('0' + it.index) }

    /** Cell → print, letters winning for letter cells. */
    private val printByCell: Map<Int, String> = buildMap {
        for ((c, seq) in BrailleTables.uebGrade1) {
            if (seq.size != 1) continue
            val mask = seq[0]
            val isLowerLetter = c.isLetter() && !c.isUpperCase() && c.code < 0x80
            val existing = get(mask)
            if (existing != null) {
                val existingIsLetter = existing.length == 1 && existing[0].isLetter() && !existing[0].isUpperCase()
                if (existingIsLetter && !isLowerLetter) continue
                if (!existingIsLetter && isLowerLetter) { put(mask, c.toString()); continue }
                if (c == ' ') continue
                if (c.code >= 0x80 && existing[0].code < 0x80) continue
            }
            put(mask, c.toString())
        }
    }

    private val printBySequence: Map<String, String> = buildMap {
        for ((c, seq) in BrailleTables.uebGrade1) {
            if (seq.size < 2) continue
            val key = seq.joinToString(",")
            if (c.isUpperCase() && containsKey(key)) continue
            put(key, c.toString())
        }
    }

    private val computerReverse: Map<Int, Char> =
        BrailleTables.computer8Dot.filterValues { it.size == 1 }.entries.associate { it.value[0] to it.key }

    private fun backComputer(cells: List<Int>): String =
        String(cells.map { computerReverse[it] ?: '\uFFFD' }.toCharArray())

    private fun backUeb(cells: List<Int>): String {
        val sb = StringBuilder(cells.size)
        var inNumeric = false
        var capNext = false
        var capWord = false
        var i = 0
        while (i < cells.size) {
            val m = cells[i]
            if (m == NUMBER_SIGN) { inNumeric = true; i++; continue }
            if (m == LETTER_INDICATOR) { inNumeric = false; i++; continue }
            if (m == CAPITAL_SIGN) {
                if (i + 2 < cells.size && cells[i + 1] == CAPITAL_SIGN && cells[i + 2] == CAPITAL_SIGN) { capWord = true; i += 3; continue }
                if (i + 1 < cells.size && cells[i + 1] == CAPITAL_SIGN) { capWord = true; i += 2; continue }
                if (i + 1 < cells.size && cells[i + 1] == CAP_TERMINATOR_SECOND) { capWord = false; i += 2; continue }
                capNext = true; i++; continue
            }
            if (m == 0) capWord = false
            if (inNumeric) {
                val d = digitByCell[m]
                if (d != null) { sb.append(d); i++; continue }
                if (m == NUMERIC_COMMA) { sb.append(','); i++; continue }
                if (m == DECIMAL_POINT) { sb.append('.'); i++; continue }
                inNumeric = false
            }
            var found: String? = null
            var foundLen = 0
            for (len in minOf(3, cells.size - i) downTo 2) {
                val key = cells.subList(i, i + len).joinToString(",")
                printBySequence[key]?.let { found = it; foundLen = len }
                if (found != null) break
            }
            if (found == null) printByCell[m]?.let { found = it; foundLen = 1 }
            if (found == null) { sb.append('\uFFFD'); i++; continue }
            var f = found!!
            if ((capNext || capWord) && f.isNotEmpty() && f[0].isLetter()) f = f[0].uppercaseChar() + f.substring(1)
            capNext = false
            sb.append(f)
            i += foundLen
        }
        return sb.toString()
    }
}

/** Braille file formats: BRF (Braille ASCII) and PEF 1.0 (Portable Embosser Format, XML). */
object BrailleFileFormats {
    const val PEF_NAMESPACE = "http://www.daisy.org/ns/2008/pef"
    const val DEFAULT_CELLS_PER_LINE = 40
    const val DEFAULT_LINES_PER_PAGE = 25

    // Six-dot BRF encoding, distinct from eight-dot NABCC.
    private val brfMasks = intArrayOf(
        0x00,0x2E,0x10,0x3C,0x2B,0x29,0x2F,0x04,0x37,0x3E,0x21,0x2C,0x20,0x24,0x28,0x0C,
        0x34,0x02,0x06,0x12,0x32,0x22,0x16,0x36,0x26,0x14,0x31,0x30,0x23,0x3F,0x1C,0x39,
        0x08,0x01,0x03,0x09,0x19,0x11,0x0B,0x1B,0x13,0x0A,0x1A,0x05,0x07,0x0D,0x1D,0x15,
        0x0F,0x1F,0x17,0x0E,0x1E,0x25,0x27,0x3A,0x2D,0x3D,0x35,0x2A,0x33,0x3B,0x18,0x38
    )
    private fun encodeBrf(cell: Char): Char {
        val index = brfMasks.indexOf(BrailleTranslator.fromUnicode(cell))
        require(index >= 0) { "BRF supports six-dot Braille only. Use PEF for eight-dot cells." }
        return (32 + index).toChar()
    }

    /** Splits the cell stream into lines of at most [cellsPerLine] cells, breaking at blank cells. */
    fun lines(translation: BrailleTranslation, cellsPerLine: Int = DEFAULT_CELLS_PER_LINE): List<String> {
        require(cellsPerLine in 8..200) { "Cells per line must be 8–200." }
        val width = cellsPerLine
        val out = ArrayList<String>()
        val line = StringBuilder(width + 4)
        var lastSpace = -1
        for (c in translation.unicode) {
            if (c == '\n') { out.add(line.toString()); line.setLength(0); lastSpace = -1; continue }
            if (line.length >= width) {
                if (lastSpace >= 0) {
                    val tail = line.substring(lastSpace + 1) + c
                    out.add(line.substring(0, lastSpace))
                    line.setLength(0); line.append(tail)
                } else {
                    out.add(line.toString()); line.setLength(0); line.append(c)
                }
                lastSpace = -1
                continue
            }
            if (c == BrailleTranslator.toUnicode(0)) lastSpace = line.length
            line.append(c)
        }
        if (line.isNotEmpty() || out.isEmpty()) out.add(line.toString())
        return out
    }

    fun toBrf(translation: BrailleTranslation, cellsPerLine: Int = DEFAULT_CELLS_PER_LINE, linesPerPage: Int = DEFAULT_LINES_PER_PAGE): String {
        require(linesPerPage in 1..200) { "Lines per page must be 1–200." }
        val sb = StringBuilder()
        val lines = lines(translation, cellsPerLine)
        for (p in 0 until ((lines.size + linesPerPage - 1) / linesPerPage)) {
            for (l in 0 until linesPerPage) {
                val idx = p * linesPerPage + l
                if (idx < lines.size) for (c in lines[idx]) sb.append(encodeBrf(c))
                sb.append("\r\n")
            }
            sb.append('\u000C')
        }
        return sb.toString()
    }

    fun fromBrf(brf: String): BrailleTranslation {
        val cells = ArrayList<Int>(brf.length)
        val paragraphStarts = ArrayList<Int>().apply { add(0) }
        val unmapped = ArrayList<Char>()
        for (c in brf) {
            when {
                c == '\r' || c == '\u000C' -> {}
                c == '\n' -> paragraphStarts.add(cells.size)
                else -> { val upper = c.uppercaseChar(); if (upper in ' '..'_') cells.add(brfMasks[upper.code - 32]) else unmapped.add(c) }
            }
        }
        val sb = StringBuilder(cells.size + paragraphStarts.size)
        var nextBreak = 1
        for (k in cells.indices) {
            while (nextBreak < paragraphStarts.size && paragraphStarts[nextBreak] == k && k != 0) { sb.append('\n'); nextBreak++ }
            sb.append(BrailleTranslator.toUnicode(cells[k]))
        }
        return BrailleTranslation(cells, sb.toString(), unmapped.distinct(), paragraphStarts)
    }

    fun toPef(title: String, translation: BrailleTranslation, identifier: String, cols: Int = DEFAULT_CELLS_PER_LINE, rows: Int = DEFAULT_LINES_PER_PAGE, language: String = "en"): String {
        require(rows in 1..200) { "Rows must be 1–200." }
        val lines = lines(translation, cols)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n")
        sb.append("<pef version=\"2008-1\" xmlns=\"").append(PEF_NAMESPACE).append("\">\r\n")
        sb.append("  <head>\r\n    <meta xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\r\n")
        sb.append("      <dc:title>").append(escape(title)).append("</dc:title>\r\n")
        sb.append("      <dc:language>").append(escape(language)).append("</dc:language>\r\n")
        sb.append("      <dc:format>application/x-pef+xml</dc:format>\r\n")
        sb.append("      <dc:identifier>").append(escape(identifier)).append("</dc:identifier>\r\n")
        sb.append("    </meta>\r\n  </head>\r\n  <body>\r\n    <volume cols=\"").append(cols).append("\" rows=\"").append(rows).append("\" rowgap=\"0\" duplex=\"true\">\r\n      <section>\r\n")
        for (p in 0 until ((lines.size + rows - 1) / rows)) {
            sb.append("        <page>\r\n")
            for (l in 0 until rows) {
                val idx = p * rows + l
                sb.append("          <row>").append(if (idx < lines.size) lines[idx] else "").append("</row>\r\n")
            }
            sb.append("        </page>\r\n")
        }
        sb.append("      </section>\r\n    </volume>\r\n  </body>\r\n</pef>\r\n")
        return sb.toString()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

/** Six-key chord buffer: dots are toggled while keys are down; the chord is committed on release. */
class BrailleChordBuffer {
    var mask: Int = 0
        private set
    val isEmpty: Boolean get() = mask == 0
    fun press(dot: Int) { if (dot in 1..8) mask = mask or (1 shl (dot - 1)) }
    fun release(dot: Int) { /* Retain the accumulated dot until commit. */ }
    fun take(): Int { val m = mask; clear(); return m }
    fun clear() { mask = 0 }
}

/**
 * The Braille editor's state machine: chords in, print text and cells out. The
 * typist uses real UEB mechanics (number-sign chord, capital-sign chord, a–j
 * cells as digits), mirrored from the C# BrailleEditorModel.
 */
class BrailleEditorModel(val mode: BrailleMode = BrailleMode.UEB_GRADE1) {
    private enum class CapState { NONE, NEXT, WORD }

    private val text = StringBuilder()
    private val cells = ArrayList<Int>()
    val chord = BrailleChordBuffer()
    private var numeric = false
    private var caps = CapState.NONE
    private var lastWasCapitalSign = false

    var onCharacterCommitted: ((String) -> Unit)? = null

    val textValue: String get() = text.toString()
    val cellsValue: List<Int> get() = cells

    fun pressDot(dot: Int) = chord.press(dot)
    fun releaseDot(dot: Int) = chord.release(dot)

    /** Commits the current chord. An empty chord is a space. */
    fun commit(): String {
        val mask = chord.take()
        val print: String = when {
            mask == 0 -> { numeric = false; caps = CapState.NONE; lastWasCapitalSign = false; " " }
            mode == BrailleMode.COMPUTER_8_DOT -> reverseComputer(mask)?.toString() ?: "?"
            else -> commitLiterary(mask)
        }
        cells.add(mask)
        text.append(print)
        onCharacterCommitted?.invoke(print)
        return print
    }

    private fun commitLiterary(mask: Int): String { return when {
        mask == BrailleTranslator.NUMBER_SIGN -> { numeric = true; caps = CapState.NONE; lastWasCapitalSign = false; "" }
        mask == BrailleTranslator.CAPITAL_SIGN -> { caps = if (lastWasCapitalSign) CapState.WORD else CapState.NEXT; numeric = false; lastWasCapitalSign = true; "" }
        mask == BrailleTranslator.CAP_TERMINATOR_SECOND && lastWasCapitalSign -> { caps = CapState.NONE; lastWasCapitalSign = false; "" }
        mask == BrailleTranslator.LETTER_INDICATOR -> { numeric = false; caps = CapState.NONE; lastWasCapitalSign = false; "" }
        else -> {
            lastWasCapitalSign = false
            if (numeric) digitOf(mask)?.let { return it.toString() }
            numeric = false
            val c = letterOrSymbol(mask) ?: return ""
            var p = c
            if (p.isLetter() && caps != CapState.NONE) p = p.uppercaseChar()
            if (caps == CapState.NEXT) caps = CapState.NONE
            else if (caps == CapState.WORD && !p.isLetter()) caps = CapState.NONE
            p.toString()
        }
    }

    }

    fun backspace() {
        if (cells.isEmpty()) return
        cells.removeAt(cells.size - 1)
        val remaining = cells.toList()
        text.setLength(0); numeric = false; caps = CapState.NONE; lastWasCapitalSign = false
        for (m in remaining) {
            val print = when {
                m == 0 -> { numeric = false; caps = CapState.NONE; lastWasCapitalSign = false; " " }
                mode == BrailleMode.COMPUTER_8_DOT -> reverseComputer(m)?.toString() ?: "?"
                else -> commitLiterary(m)
            }
            text.append(print)
        }
    }

    fun clear() { text.setLength(0); cells.clear(); chord.clear(); numeric = false; caps = CapState.NONE; lastWasCapitalSign = false }

    /** The print text translated as a whole. */
    fun brailleOfText(): BrailleTranslation = BrailleTranslator.translate(textValue, mode)

    /** Export the exact typed cells rather than translating the approximate print reading again. */
    fun typedTranslation(): BrailleTranslation =
        BrailleTranslation(cells.toList(), cells.map(BrailleTranslator::toUnicode).joinToString(""), emptyList(), listOf(0))

    private fun digitOf(mask: Int): Char? {
        val d = BrailleTranslator.DIGIT_CELLS.indexOf(mask)
        return if (d < 0) null else ('0' + d)
    }

    private fun letterOrSymbol(mask: Int): Char? {
        var symbol: Char? = null
        for ((c, seq) in BrailleTables.uebGrade1) {
            if (seq.size != 1 || seq[0] != mask) continue
            if (c.code < 0x80 && c.isLetter() && !c.isUpperCase()) return c
            if (symbol == null && c.code < 0x80 && c != ' ') symbol = c
        }
        return symbol
    }

    private fun reverseComputer(mask: Int): Char? =
        BrailleTables.computer8Dot.entries.firstOrNull { it.value.size == 1 && it.value[0] == mask }?.key
}

/** One typing exercise: show [prompt], the learner dots each mask in [sequence]. */
data class BrailleExercise(val prompt: String, val mask: Int, val hint: String, val masks: List<Int>? = null) {
    val sequence: List<Int> get() = masks ?: listOf(mask)
}

data class BrailleLesson(val id: String, val title: String, val introduction: String, val exercises: List<BrailleExercise>)

/** Braille learning module (TA-004): the course is built from the translator's tables. */
object BrailleCourse {
    val lessons: List<BrailleLesson> = build()

    private fun build(): List<BrailleLesson> {
        val letters = "abcdefghijklmnopqrstuvwxyz".map { c ->
            BrailleExercise("Type the letter $c", BrailleTables.uebGrade1.getValue(c).first(), "letter $c")
        }
        val numbers = (0..9).map { d ->
            BrailleExercise("Type the digit $d", digitMask(d), "digit $d — the number sign comes first when you write it in text")
        }
        val punctuation = ".,;:!?-'\"()/".map { c ->
            BrailleExercise("Type the symbol ${description(c)}", BrailleTables.uebGrade1.getValue(c).first(), description(c))
        }
        val signs = listOf(
            BrailleExercise("Type the capital sign", BrailleTranslator.CAPITAL_SIGN, "capital sign — dot 6"),
            BrailleExercise("Type the number sign", BrailleTranslator.NUMBER_SIGN, "number sign — dots 3 4 5 6"),
            BrailleExercise("Type the letter indicator", BrailleTranslator.LETTER_INDICATOR, "letter indicator — dots 5 6")
        )
        val words = listOf("cat", "dog", "the", "and", "ghana", "tobi", "accra", "read", "write", "book").map { w ->
            val cells = BrailleTranslator.translate(w, BrailleMode.UEB_GRADE1).cells
            BrailleExercise("Type the word $w — one chord per letter", cells.first(), "word $w — ${cells.size} letters", cells)
        }
        return listOf(
            BrailleLesson("alphabet", "The alphabet", "Every letter is one cell. Learn the first ten letters (a–j): every other sign is built from them.", letters),
            BrailleLesson("numbers", "Numbers", "Digits use the same cells as a–j. In text the number sign (dots 3 4 5 6) comes first.", numbers),
            BrailleLesson("punctuation", "Punctuation", "Full stop, comma, question mark and friends.", punctuation),
            BrailleLesson("signs", "Signs", "Three signs do the work of capital letters, numbers and letters after numbers.", signs),
            BrailleLesson("words", "Words", "Put letters together. Dot each cell, release, then the next.", words)
        )
    }

    fun digitMask(digit: Int): Int = BrailleTranslator.DIGIT_CELLS[digit]

    private fun description(c: Char): String = when (c) {
        '.' -> "full stop"; ',' -> "comma"; ';' -> "semicolon"; ':' -> "colon"; '!' -> "exclamation mark"; '?' -> "question mark"
        '-' -> "hyphen"; '\'' -> "apostrophe"; '"' -> "quotation marks"; '(' -> "opening parenthesis"; ')' -> "closing parenthesis"
        else -> c.toString()
    }
}

data class TutorResult(val correct: Boolean, val lessonFinished: Boolean, val message: String, val correctCount: Int, val attempted: Int)

/** Drives one practice session over a lesson; a wrong chord repeats the exercise. */
class BrailleTutor(val lesson: BrailleLesson, shuffle: Boolean = true, seed: Int = 17) {
    private val queue = lesson.exercises.toMutableList()
    private val random = Random(seed)
    private var index = 0
    private var position = 0

    var attempted = 0; private set
    var correct = 0; private set
    val finished: Boolean get() = index >= queue.size
    val current: BrailleExercise? get() = queue.getOrNull(index)

    init {
        if (shuffle) for (i in queue.size - 1 downTo 1) { val j = random.nextInt(i + 1); val t = queue[i]; queue[i] = queue[j]; queue[j] = t }
    }

    fun submit(mask: Int): TutorResult {
        val ex = current ?: return TutorResult(false, true, "Lesson complete.", 0, 0)
        attempted++
        val ok = mask == ex.sequence[minOf(position, ex.sequence.size - 1)]
        if (ok) { correct++; position++; if (position >= ex.sequence.size) { index++; position = 0 } }
        val done = position >= ex.sequence.size || index >= queue.size
        val message = if (ok) {
            if (done) "Correct. ${ex.prompt.replace("Type", "Typed")}."
            else "Correct — $position of ${ex.sequence.size}. Next."
        } else "Not yet. ${ex.hint}. Try again."
        return TutorResult(ok, finished, message, correct, attempted)
    }

    fun skip() { if (index < queue.size) { index++; position = 0 } }
}
