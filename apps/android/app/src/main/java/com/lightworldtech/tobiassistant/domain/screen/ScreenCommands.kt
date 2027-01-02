package com.lightworldtech.tobiassistant.domain.screen

/** A cell in a table (0-based row/column, spans default to 1). Twin of TableCell.cs. */
data class TableCell(val row: Int, val column: Int, val rowSpan: Int = 1, val columnSpan: Int = 1)

enum class TableMove { NEXT_CELL, PREVIOUS_CELL, NEXT_ROW, PREVIOUS_ROW, NEXT_COLUMN, PREVIOUS_COLUMN }

/**
 * Table navigation for spreadsheets, tables and data grids (P1; twin of TableNavigator.cs).
 * Rows and columns are 0-based here and announced 1-based. Moving past an edge returns the
 * same cell so the caller can say "end of row"; with wrap the cursor continues at the
 * next/previous row like a screen reader's table mode.
 */
object TableNavigator {
    fun move(cell: TableCell, rowCount: Int, columnCount: Int, move: TableMove, wrap: Boolean = false): TableCell {
        if (rowCount <= 0 || columnCount <= 0) return cell
        var r = cell.row
        var c = cell.column
        when (move) {
            TableMove.NEXT_CELL -> {
                c += maxOf(1, cell.columnSpan)
                if (c >= columnCount) { if (!wrap) return cell; c = 0; r++ }
            }
            TableMove.PREVIOUS_CELL -> {
                if (c == 0) { if (!wrap) return cell; c = columnCount - 1; r-- } else c--
            }
            TableMove.NEXT_ROW -> r += maxOf(1, cell.rowSpan)        // a merged cell is left behind, not re-entered
            TableMove.PREVIOUS_ROW -> r -= maxOf(1, cell.rowSpan)
            TableMove.NEXT_COLUMN -> c += maxOf(1, cell.columnSpan)
            TableMove.PREVIOUS_COLUMN -> c--
        }
        if (r < 0 || r >= rowCount || c < 0 || c >= columnCount) return cell
        return TableCell(r, c)
    }

    /** "row 2 of 5, column 1 of 3: Amount" — spans are announced when present. */
    fun describe(cell: TableCell, rowCount: Int, columnCount: Int, cellText: String?): String {
        val text = if (cellText.isNullOrBlank()) "blank" else cellText.trim()
        var span = if (cell.rowSpan > 1) ", spanning ${cell.rowSpan} rows" else ""
        if (cell.columnSpan > 1) span += ", spanning ${cell.columnSpan} columns"
        return "row ${cell.row + 1} of $rowCount, column ${cell.column + 1} of $columnCount$span: $text"
    }

    fun describeEdge(move: TableMove): String = when (move) {
        TableMove.NEXT_ROW -> "End of column"
        TableMove.PREVIOUS_ROW -> "Top of column"
        TableMove.NEXT_COLUMN, TableMove.NEXT_CELL -> "End of row"
        else -> "Start of row"
    }
}

/** Everything Tobi Screen can do on command (gesture on Android, hotkey on Windows). */
enum class ScreenAction {
    NONE, NEXT_ITEM, PREVIOUS_ITEM, NEXT_HEADING, PREVIOUS_HEADING, NEXT_LINK, PREVIOUS_LINK,
    NEXT_LANDMARK, PREVIOUS_LANDMARK, NEXT_TABLE, PREVIOUS_TABLE,
    NEXT_ROW, PREVIOUS_ROW, NEXT_COLUMN, PREVIOUS_COLUMN,
    NEXT_GRANULARITY, REVIEW_NEXT, REVIEW_PREVIOUS, SAY_FOCUSED,
    READ_ALL, LIST_HEADINGS, LIST_WINDOWS, LIST_CONTROLS,
    CYCLE_PUNCTUATION, CYCLE_VERBOSITY,
    ACTIVATE, TOGGLE_MUTE, STOP_SPEECH, STOP_SCREEN_READER, START_OR_STOP;

    companion object {
        fun fromName(name: String?): ScreenAction? = entries.firstOrNull { it.name == name?.trim()?.uppercase() }
        fun nameOf(action: ScreenAction): String = when (action) {
            NEXT_ITEM -> "Next item"; PREVIOUS_ITEM -> "Previous item"
            NEXT_HEADING -> "Next heading"; PREVIOUS_HEADING -> "Previous heading"
            NEXT_LINK -> "Next link"; PREVIOUS_LINK -> "Previous link"
            NEXT_LANDMARK -> "Next landmark"; PREVIOUS_LANDMARK -> "Previous landmark"
            NEXT_TABLE -> "Next table"; PREVIOUS_TABLE -> "Previous table"
            NEXT_ROW -> "Next table row"; PREVIOUS_ROW -> "Previous table row"
            NEXT_COLUMN -> "Next table column"; PREVIOUS_COLUMN -> "Previous table column"
            NEXT_GRANULARITY -> "Next review unit (item, word, character)"
            REVIEW_NEXT -> "Review next unit"; REVIEW_PREVIOUS -> "Review previous unit"
            SAY_FOCUSED -> "Read the focused item"; READ_ALL -> "Read the whole screen"
            LIST_HEADINGS -> "Headings list"; LIST_WINDOWS -> "Open windows list"; LIST_CONTROLS -> "Controls list"
            CYCLE_PUNCTUATION -> "Cycle punctuation"; CYCLE_VERBOSITY -> "Cycle verbosity"
            ACTIVATE -> "Activate"; TOGGLE_MUTE -> "Mute or resume speech"
            STOP_SPEECH -> "Stop speech"; STOP_SCREEN_READER -> "Stop speech; twice: stop Tobi Screen"
            START_OR_STOP -> "Start or stop Tobi Screen"
            else -> "Nothing"
        }
    }
}

/**
 * Gestures → actions (twin of BindingMap.cs) with the rules that keep the emergency controls
 * independent (P1): the mute, stop and activate gestures are RESERVED — a user may re-bind
 * everything else, but never these, so a customized configuration can never leave the user
 * without a way to silence or stop Tobi Screen. Persisted as "Control=Action;Control=Action".
 */
class BindingMap private constructor(bindings: Map<String, ScreenAction>) {
    private val map = LinkedHashMap(bindings)

    val bindings: Map<String, ScreenAction> get() = map
    fun actionFor(control: String): ScreenAction = map[control] ?: ScreenAction.NONE

    /** Re-binds a customizable gesture. Returns an error text instead of throwing when refused. */
    fun bind(control: String, action: ScreenAction): String? {
        if (control in RESERVED) return "The mute, stop and activate gestures are fixed so there is always a way to silence or stop Tobi Screen."
        if (control !in CUSTOMIZABLE) return "Unknown gesture."
        if (action !in CUSTOMIZABLE_ACTIONS) return "This action cannot be assigned to a gesture."
        if (actionFor(control) == action) return null
        // One action per gesture: the gesture that held this action receives the action the
        // re-bound gesture had before (a swap), so no gesture silently loses its binding.
        val previous = actionFor(control)
        val other = CUSTOMIZABLE.firstOrNull { it != control && actionFor(it) == action }
        map[control] = action
        if (other != null && previous != ScreenAction.NONE) map[other] = previous
        return null
    }

    /** All rule violations in the current map (empty when valid). */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        for (r in RESERVED) if (r !in map) errors.add("$r must stay bound (emergency control).")
        if (actionFor(SWIPE_DOWN_AND_UP) != ScreenAction.STOP_SCREEN_READER) errors.add("Swipe down then up must stop Tobi Screen.")
        if (actionFor(SWIPE_LEFT_AND_RIGHT) != ScreenAction.TOGGLE_MUTE) errors.add("Swipe left then right must mute or resume speech.")
        if (actionFor(DOUBLE_TAP) != ScreenAction.ACTIVATE) errors.add("Double tap must activate the focused item.")
        for ((control, action) in map) if (action == ScreenAction.NONE) errors.add("$control is bound to nothing.")
        return errors
    }

    fun serialize(): String = map.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }

    companion object {
        const val SWIPE_UP = "SwipeUp"; const val SWIPE_DOWN = "SwipeDown"; const val SWIPE_LEFT = "SwipeLeft"; const val SWIPE_RIGHT = "SwipeRight"
        const val SWIPE_RIGHT_AND_LEFT = "SwipeRightAndLeft"; const val SWIPE_UP_AND_DOWN = "SwipeUpAndDown"
        const val SWIPE_DOWN_AND_UP = "SwipeDownAndUp"; const val SWIPE_LEFT_AND_RIGHT = "SwipeLeftAndRight"; const val DOUBLE_TAP = "DoubleTap"

        /** Controls that keep their meaning whatever the user customizes (emergency recovery and mute). */
        val RESERVED = setOf(SWIPE_DOWN_AND_UP, SWIPE_LEFT_AND_RIGHT, DOUBLE_TAP)
        val CUSTOMIZABLE = listOf(SWIPE_UP, SWIPE_DOWN, SWIPE_LEFT, SWIPE_RIGHT, SWIPE_RIGHT_AND_LEFT, SWIPE_UP_AND_DOWN)
        val CUSTOMIZABLE_ACTIONS = setOf(
            ScreenAction.NEXT_ITEM, ScreenAction.PREVIOUS_ITEM, ScreenAction.NEXT_HEADING, ScreenAction.PREVIOUS_HEADING,
            ScreenAction.NEXT_LINK, ScreenAction.PREVIOUS_LINK,
            // NEXT_LANDMARK / PREVIOUS_LANDMARK exist in the core but no adapter maps landmark regions yet, so they are not assignable.
            ScreenAction.NEXT_TABLE, ScreenAction.PREVIOUS_TABLE, ScreenAction.NEXT_ROW, ScreenAction.PREVIOUS_ROW,
            ScreenAction.NEXT_COLUMN, ScreenAction.PREVIOUS_COLUMN, ScreenAction.NEXT_GRANULARITY, ScreenAction.REVIEW_NEXT,
            ScreenAction.REVIEW_PREVIOUS, ScreenAction.SAY_FOCUSED, ScreenAction.READ_ALL, ScreenAction.LIST_HEADINGS,
            ScreenAction.LIST_CONTROLS, ScreenAction.CYCLE_PUNCTUATION, ScreenAction.CYCLE_VERBOSITY,
        )

        /** The default gesture map. Swipe down then up: stop speech, twice = stop Tobi Screen. Swipe left then right: mute. */
        fun defaultGestures(): BindingMap = BindingMap(
            linkedMapOf(
                SWIPE_UP to ScreenAction.NEXT_ITEM, SWIPE_DOWN to ScreenAction.PREVIOUS_ITEM,
                SWIPE_RIGHT to ScreenAction.NEXT_HEADING, SWIPE_LEFT to ScreenAction.PREVIOUS_HEADING,
                SWIPE_RIGHT_AND_LEFT to ScreenAction.NEXT_LINK, SWIPE_UP_AND_DOWN to ScreenAction.READ_ALL,
                SWIPE_DOWN_AND_UP to ScreenAction.STOP_SCREEN_READER,
                SWIPE_LEFT_AND_RIGHT to ScreenAction.TOGGLE_MUTE,
                DOUBLE_TAP to ScreenAction.ACTIVATE,
            )
        )

        /** Reads a saved map. Unknown entries are dropped and reserved controls are always restored from the defaults. */
        fun parse(saved: String?, defaults: BindingMap = defaultGestures()): BindingMap {
            val map = BindingMap(defaults.bindings)
            if (saved.isNullOrBlank()) return map
            for (entry in saved.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
                val eq = entry.indexOf('=')
                if (eq <= 0) continue
                val control = entry.substring(0, eq).trim()
                if (control in RESERVED) continue                       // never loaded from user data
                ScreenAction.fromName(entry.substring(eq + 1))?.let { map.bind(control, it) }
            }
            return map
        }
    }
}

/** Why a notification is or is not spoken (P1). */
enum class NotificationVerdict { ANNOUNCE, OWN_APP, NOT_PUBLIC, UNIMPORTANT_CATEGORY, EMPTY, DUPLICATE }

/**
 * Notification announcements (twin of NotificationPolicy.cs). Tobi never re-announces its own,
 * never reads content the app marked as private/secret (visibility below public), ignores
 * service and progress notifications that would produce constant chatter, caps the length and
 * drops an identical notification repeated within a few seconds.
 */
object NotificationPolicy {
    const val MAX_LENGTH = 200
    const val DUPLICATE_WINDOW_MS = 10_000L

    fun decide(
        packageName: String?, selfPackage: String?, publicOnly: Boolean, isChatter: Boolean,
        title: String?, text: String?, isDuplicate: (() -> Boolean)? = null
    ): NotificationVerdict = when {
        !selfPackage.isNullOrEmpty() && packageName.equals(selfPackage, ignoreCase = true) -> NotificationVerdict.OWN_APP
        !publicOnly -> NotificationVerdict.NOT_PUBLIC
        isChatter -> NotificationVerdict.UNIMPORTANT_CATEGORY
        title.isNullOrBlank() && text.isNullOrBlank() -> NotificationVerdict.EMPTY
        isDuplicate?.invoke() == true -> NotificationVerdict.DUPLICATE
        else -> NotificationVerdict.ANNOUNCE
    }

    /** One line, bounded, so a long mail body cannot take over the speech queue. */
    fun truncate(text: String?): String {
        var t = (text ?: "").replace('\r', ' ').replace('\n', ' ').trim()
        while (t.contains("  ")) t = t.replace("  ", " ")
        return if (t.length <= MAX_LENGTH) t else t.take(MAX_LENGTH).trimEnd() + "…"
    }

    fun key(title: String?, text: String?): String = (title ?: "") + "\u001F" + (text ?: "")
}

/** Drops a notification identical to one announced within [NotificationPolicy.DUPLICATE_WINDOW_MS]. */
class NotificationDeduper(private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val lastAnnounced = HashMap<String, Long>()
    private var lastSweep = 0L

    fun isDuplicate(key: String): Boolean {
        val now = elapsedMs()
        if (now - lastSweep > 60_000) {
            lastAnnounced.entries.removeAll { now - it.value >= NotificationPolicy.DUPLICATE_WINDOW_MS }
            lastSweep = now
        }
        val at = lastAnnounced[key]
        if (at != null && now - at < NotificationPolicy.DUPLICATE_WINDOW_MS) return true
        lastAnnounced[key] = now
        return false
    }

    fun clear() = lastAnnounced.clear()
}

/** An open window as announced by the applications list. */
data class AppWindow(val title: String, val application: String, val isDialog: Boolean = false)

/**
 * The "open windows / applications" list (twin of WindowList.cs): a cursor over the windows
 * that are open, so a blind user can hear what is running and choose a window without seeing
 * the taskbar. The adapter supplies the windows and performs the switch.
 */
class WindowList {
    private var items: List<AppWindow> = emptyList()
    private var index = 0
    var isOpen: Boolean = false; private set

    val current: AppWindow? get() = if (items.isEmpty()) null else items[index.coerceIn(0, items.size - 1)]
    val windows: List<AppWindow> get() = items
    val position: Int get() = index

    fun open(windows: Collection<AppWindow>, focusedTitle: String?) {
        items = windows.filter { it.title.isNotBlank() || it.isDialog }.sortedBy { it.title.lowercase() }
        index = items.indexOfFirst { it.title.equals(focusedTitle, ignoreCase = true) }.coerceAtLeast(0)
        isOpen = items.isNotEmpty()
    }

    fun close() { isOpen = false }

    /** Moves the cursor; returns false (and stays) at the edge. */
    fun move(forward: Boolean): Boolean {
        if (!isOpen) return false
        val next = index + (if (forward) 1 else -1)
        if (next < 0 || next >= items.size) return false
        index = next
        return true
    }

    fun describe(): String {
        val w = current ?: return "No windows are open."
        val title = if (w.title.isBlank()) "Untitled window" else w.title.trim()
        return "Window ${index + 1} of ${items.size}: $title" +
            (if (w.application.isBlank()) "" else ", ${w.application.trim()}") + (if (w.isDialog) ", dialog" else "")
    }

    fun describeEdge(forward: Boolean): String = if (forward) "Last window" else "First window"

    fun describeAll(): String {
        if (items.isEmpty()) return "No windows are open."
        val n = items.size
        return "$n window" + (if (n == 1) "" else "s") + " open: " + items.joinToString(", ") { if (it.title.isBlank()) "Untitled window" else it.title.trim() }
    }
}
