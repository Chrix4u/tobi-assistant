package com.lightworldtech.tobiassistant.domain.braille

/** Physical keys a refreshable Braille display can send (subset every display shares). Kotlin twin of DisplayKey. */
enum class DisplayKey(val code: Int) {
    PAN_LEFT(900), PAN_RIGHT(901), LINE_FRONT(902), LINE_BACK(903),
    DOT1(910), DOT2(911), DOT3(912), DOT4(913), DOT5(914), DOT6(915), DOT7(916), DOT8(917),
    SPACE(920), ENTER(921), BACKSPACE(922);

    companion object {
        const val ROUTING_KEY0 = 1000
        fun routingKey(index: Int): Int = ROUTING_KEY0 + index
        fun fromCode(code: Int): DisplayKey? = entries.firstOrNull { it.code == code }
    }
}

/**
 * TA-005: the contract every Braille display adapter implements. Adapters translate
 * a device protocol into this shape; only [SimulatedBrailleDisplay] is shipped —
 * no physical display compatibility is claimed until a device has been tested.
 */
interface IBrailleDisplay {
    val name: String
    val cellCount: Int
    val isConnected: Boolean
    var onKeyPressed: ((Int) -> Unit)? // raw key codes (DisplayKey codes / routing keys)
    fun write(cells: List<Int>, cursorCell: Int?)
    fun connect()
    fun disconnect()
    fun dispose()
}

/** An in-memory display for tests and as a "practice display" when no hardware is attached. */
class SimulatedBrailleDisplay(cellCount: Int = 20) : IBrailleDisplay {
    override val cellCount: Int = maxOf(8, cellCount)
    private val cells = MutableList(this.cellCount) { 0 }
    private var connected = false
    override var onKeyPressed: ((Int) -> Unit)? = null

    override val name: String get() = "Simulated $cellCount-cell Braille display"
    override val isConnected: Boolean get() = connected
    val cellsValue: List<Int> get() = cells
    var cursorCell: Int? = null; private set
    var writeCount: Int = 0; private set
    val unicode: String get() = String(cells.map { BrailleTranslator.toUnicode(it) }.toCharArray())

    override fun write(cells: List<Int>, cursorCell: Int?) {
        for (i in 0 until cellCount) this.cells[i] = if (i < cells.size) cells[i] and 0xFF else 0
        this.cursorCell = cursorCell
        writeCount++
    }

    override fun connect() { connected = true }
    override fun disconnect() { connected = false }
    override fun dispose() { connected = false }
    fun press(key: DisplayKey) = onKeyPressed?.invoke(key.code)
    fun pressRouting(index: Int) = onKeyPressed?.invoke(DisplayKey.routingKey(index))
}

/** Keeps a window of a cell stream on a display and turns display keys into navigation or editing. */
class BrailleDisplayRouter(private val display: IBrailleDisplay, private val editor: BrailleEditorModel? = null) {
    private var cells: List<Int> = emptyList()
    var windowStart: Int = 0; private set
    var cursor: Int = 0; private set

    private val handler: (Int) -> Unit = { code -> onKey(code) }

    init { display.onKeyPressed = handler }

    fun show(cells: List<Int>, cursor: Int = 0) {
        this.cells = cells
        this.cursor = cursor.coerceIn(0, maxOf(0, cells.size))
        windowStart = (this.cursor - display.cellCount / 2).coerceIn(0, maxOf(0, cells.size - display.cellCount))
        render()
    }

    fun lineForward() { windowStart = minOf(windowStart + display.cellCount, maxOf(0, cells.size - display.cellCount)); render() }
    fun lineBack() { windowStart = maxOf(0, windowStart - display.cellCount); render() }

    fun moveCursor(cell: Int) {
        cursor = cell.coerceIn(0, maxOf(0, cells.size))
        if (cursor < windowStart) windowStart = maxOf(0, cursor - 1)
        else if (cursor >= windowStart + display.cellCount) windowStart = cursor - display.cellCount + 1
        render()
    }

    private fun render() {
        val window = cells.drop(windowStart).take(display.cellCount)
        val cursorOnWindow = if (cursor in windowStart until windowStart + display.cellCount) cursor - windowStart else null
        display.write(window, cursorOnWindow)
    }

    private fun refreshEditor(preview: Boolean) {
        val e = editor ?: return
        val shown = if (preview && e.chord.mask != 0) e.cellsValue + e.chord.mask else e.cellsValue
        show(shown, shown.size)
    }

    private fun onKey(code: Int) {
        val routingIndex = code - DisplayKey.ROUTING_KEY0
        when {
            routingIndex in 0..199 -> moveCursor(routingIndex + windowStart)
            else -> when (DisplayKey.fromCode(code)) {
                DisplayKey.PAN_RIGHT, DisplayKey.LINE_BACK -> lineForward()
                DisplayKey.PAN_LEFT, DisplayKey.LINE_FRONT -> lineBack()
                DisplayKey.ENTER, DisplayKey.SPACE -> { editor?.commit(); refreshEditor(preview = false) }
                DisplayKey.BACKSPACE -> { editor?.backspace(); refreshEditor(preview = false) }
                null -> {}
                else -> {
                    val dot = code - DisplayKey.DOT1.code + 1
                    if (dot in 1..8) { editor?.pressDot(dot); refreshEditor(preview = true) }
                }
            }
        }
    }

    fun close() { display.onKeyPressed = null }
}
