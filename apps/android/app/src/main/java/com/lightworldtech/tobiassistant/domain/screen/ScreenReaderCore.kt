package com.lightworldtech.tobiassistant.domain.screen

// ======================================================================
// TA-MASTER-003 / TA-002 + TA-003 — platform-neutral screen-reader core.
// Exact twin of core/dotnet/TobiAssistant.Core/Screen/*.cs: formatting,
// verbosity, punctuation, speech priorities/interruption/de-duplication,
// virtual navigation, transient keyboard echo. The Android
// TobiAccessibilityService maps AccessibilityNodeInfo onto these types and
// speaks what the core decides; the Windows adapter does the same with UIA.
//
// Safety invariants enforced HERE:
//  - protected (password) fields never have their value spoken or echoed;
//  - keyboard echo is transient — nothing is recorded, persisted or batched;
//  - emergency mute/exit announcements always win the scheduler.
// ======================================================================

enum class AccessibilityRole {
    UNKNOWN, WINDOW, DIALOG, BUTTON, CHECK_BOX, RADIO_BUTTON, TOGGLE_BUTTON, COMBO_BOX,
    EDITABLE_TEXT, STATIC_TEXT, HEADING, LINK, IMAGE, LIST, LIST_ITEM, MENU_ITEM, MENU_BAR,
    TAB, TAB_LIST, TABLE, TABLE_CELL, TABLE_ROW, SLIDER, SWITCH, PROGRESS_BAR, STATUS_BAR,
    TOOL_BAR, TREE_ITEM, LANDMARK, NOTIFICATION, PANE, GROUPING
}

data class AccessibilityNode(
    val id: String,
    val role: AccessibilityRole = AccessibilityRole.UNKNOWN,
    val name: String? = null,
    val value: String? = null,
    val description: String? = null,
    val isPassword: Boolean = false,
    val isEnabled: Boolean = true,
    val isChecked: Boolean? = null,
    val isSelected: Boolean = false,
    val headingLevel: Int? = null,
    val itemIndex: Int? = null,
    val itemCount: Int? = null,
    val shortcut: String? = null,
    val children: List<AccessibilityNode> = emptyList()
) {
    /** Depth-first, document-order walk (this node first). */
    fun descendantsAndSelf(): Sequence<AccessibilityNode> = sequence {
        yield(this@AccessibilityNode)
        for (child in children) yieldAll(child.descendantsAndSelf())
    }
}

enum class Verbosity { SHORT, MEDIUM, LONG }
enum class PunctuationMode { NONE, SOME, ALL }
enum class EchoMode { OFF, CHARACTERS, WORDS, CHARACTERS_AND_WORDS }

enum class SpeechPriority { LOW, NORMAL, FOCUS, CRITICAL }

data class Announcement(val text: String, val priority: SpeechPriority, val dedupKey: String? = null)

enum class SpeechDecision { SPEAK_NOW, QUEUED, DROPPED }

data class SchedulerOutcome(val decision: SpeechDecision, val toSpeak: Announcement?)

/** Contract every speech output implements (Android TextToSpeech, tests). */
interface IScreenSpeech {
    fun speak(text: String, interrupt: Boolean)
    fun stop()
    val isSpeaking: Boolean
}

/**
 * Speech interruption, prioritization and event de-duplication. Deterministic
 * and synchronous so it is fully unit-testable (C# twin: SpeechScheduler).
 */
class SpeechScheduler(private val maxQueueLength: Int = 12) {

    /** De-duplication window in scheduler ticks (one tick = one enqueue). */
    var dedupWindow: Int = 6

    private val queue = mutableListOf<Announcement>()
    private val recentKeys = mutableMapOf<String, Int>()
    private var clock = 0

    var current: Announcement? = null
        private set
    val queuedCount: Int get() = queue.size

    fun enqueue(announcement: Announcement): SchedulerOutcome {
        clock++
        if (announcement.dedupKey != null) {
            val count = recentKeys[announcement.dedupKey] ?: 0
            if (count >= 2) return SchedulerOutcome(SpeechDecision.DROPPED, null)
            recentKeys[announcement.dedupKey] = count + 1
        }
        if (clock % dedupWindow == 0) recentKeys.clear()

        if (current == null) {
            current = announcement
            return SchedulerOutcome(SpeechDecision.SPEAK_NOW, announcement)
        }
        val preempts = announcement.priority == SpeechPriority.CRITICAL ||
            announcement.priority.ordinal > current!!.priority.ordinal
        if (preempts) {
            current = announcement
            return SchedulerOutcome(SpeechDecision.SPEAK_NOW, announcement)
        }
        if (announcement.priority == SpeechPriority.LOW && queue.isNotEmpty())
            return SchedulerOutcome(SpeechDecision.DROPPED, null)
        if (queue.size >= maxQueueLength) {
            var oldest = 0
            for (i in 1 until queue.size) if (queue[i].priority.ordinal < queue[oldest].priority.ordinal) oldest = i
            queue.removeAt(oldest)
        }
        queue.add(announcement)
        return SchedulerOutcome(SpeechDecision.QUEUED, null)
    }

    /** The synthesizer finished: hands back the next announcement (highest
     * priority first, FIFO within a priority) or null when idle. */
    fun completed(): Announcement? {
        current = null
        if (queue.isEmpty()) return null
        var best = 0
        for (i in 1 until queue.size) if (queue[i].priority.ordinal > queue[best].priority.ordinal) best = i
        current = queue[best]
        queue.removeAt(best)
        return current
    }

    /** Emergency mute: everything is discarded. */
    fun clear() {
        queue.clear()
        current = null
        recentKeys.clear()
    }
}

enum class NavigationTarget { HEADING, LINK, EDITABLE_CONTROL, FORM_CONTROL, TABLE, LANDMARK, LIST_ITEM, IMAGE, LIST_ITEM_OR_HEADING }

data class NavigationResult(val index: Int, val node: AccessibilityNode, val wrapped: Boolean)

/** TA-002 virtual navigation over an accessibility snapshot (C# twin). */
object VirtualNavigator {

    fun collect(root: AccessibilityNode, target: NavigationTarget): List<AccessibilityNode> =
        root.descendantsAndSelf().filter { matches(it, target) }.toList()

    fun matches(node: AccessibilityNode, target: NavigationTarget): Boolean = when (target) {
        NavigationTarget.HEADING -> node.role == AccessibilityRole.HEADING
        NavigationTarget.LINK -> node.role == AccessibilityRole.LINK
        NavigationTarget.EDITABLE_CONTROL -> node.role == AccessibilityRole.EDITABLE_TEXT
        NavigationTarget.FORM_CONTROL -> node.role in setOf(
            AccessibilityRole.BUTTON, AccessibilityRole.CHECK_BOX, AccessibilityRole.RADIO_BUTTON,
            AccessibilityRole.COMBO_BOX, AccessibilityRole.SLIDER, AccessibilityRole.TOGGLE_BUTTON,
            AccessibilityRole.SWITCH
        )
        NavigationTarget.TABLE -> node.role == AccessibilityRole.TABLE
        NavigationTarget.LANDMARK -> node.role == AccessibilityRole.LANDMARK
        NavigationTarget.LIST_ITEM -> node.role == AccessibilityRole.LIST_ITEM
        NavigationTarget.IMAGE -> node.role == AccessibilityRole.IMAGE
        NavigationTarget.LIST_ITEM_OR_HEADING ->
            node.role == AccessibilityRole.LIST_ITEM || node.role == AccessibilityRole.HEADING
    }

    fun indexOf(items: List<AccessibilityNode>, currentId: String?): Int =
        items.indexOfFirst { it.id == currentId }

    fun next(items: List<AccessibilityNode>, currentId: String?, wrap: Boolean = true): NavigationResult? {
        if (items.isEmpty()) return null
        val current = indexOf(items, currentId)
        val n = if (current < 0) 0 else current + 1
        if (n >= items.size) return if (!wrap) null else NavigationResult(0, items[0], wrapped = true)
        return NavigationResult(n, items[n], wrapped = false)
    }

    fun previous(items: List<AccessibilityNode>, currentId: String?, wrap: Boolean = true): NavigationResult? {
        if (items.isEmpty()) return null
        val current = indexOf(items, currentId)
        val p = if (current < 0) items.size - 1 else current - 1
        if (p < 0) return if (!wrap) null else NavigationResult(items.size - 1, items.last(), wrapped = true)
        return NavigationResult(p, items[p], wrapped = false)
    }

    /** "3 headings. 1 heading level 1, Inbox. …" (C# twin: DescribeList). */
    fun describeList(label: String, items: List<AccessibilityNode>, punctuation: PunctuationMode): String {
        if (items.isEmpty()) return "No $label"
        val sb = StringBuilder("${items.size} $label")
        for (i in items.indices.take(50)) {
            sb.append(". ").append(i + 1).append(' ')
            sb.append(ScreenReaderFormatter.describeFocus(items[i], Verbosity.MEDIUM, punctuation))
        }
        return sb.toString()
    }

    /** Continuous reading order (C# twin: ReadingSequence). */
    fun readingSequence(root: AccessibilityNode): List<AccessibilityNode> =
        root.descendantsAndSelf()
            .filter { it.role != AccessibilityRole.WINDOW && it.role != AccessibilityRole.DIALOG }
            .filter { !it.name.isNullOrBlank() || (it.role == AccessibilityRole.EDITABLE_TEXT && !it.value.isNullOrEmpty()) }
            .toList()

    fun readAll(root: AccessibilityNode, punctuation: PunctuationMode, maxCharacters: Int = 4000): String {
        val sb = StringBuilder()
        for (node in readingSequence(root)) {
            val line = ScreenReaderFormatter.describeFocus(node, Verbosity.MEDIUM, punctuation)
            if (line.isEmpty()) continue
            if (sb.length + line.length + 2 > maxCharacters) {
                sb.append(" …more content follows.")
                break
            }
            sb.append(line).append(". ")
        }
        return sb.toString().trim()
    }
}

/**
 * Focused-control reading, caret/selection announcements, transient echo,
 * punctuation and verbosity. Pure functions (C# twin: ScreenReaderFormatter).
 */
object ScreenReaderFormatter {

    private val roleNames = mapOf(
        AccessibilityRole.WINDOW to "window", AccessibilityRole.DIALOG to "dialog",
        AccessibilityRole.BUTTON to "button", AccessibilityRole.CHECK_BOX to "check box",
        AccessibilityRole.RADIO_BUTTON to "radio button", AccessibilityRole.TOGGLE_BUTTON to "toggle button",
        AccessibilityRole.COMBO_BOX to "combo box", AccessibilityRole.EDITABLE_TEXT to "edit",
        AccessibilityRole.STATIC_TEXT to "text", AccessibilityRole.HEADING to "heading",
        AccessibilityRole.LINK to "link", AccessibilityRole.IMAGE to "image",
        AccessibilityRole.LIST to "list", AccessibilityRole.LIST_ITEM to "item",
        AccessibilityRole.MENU_ITEM to "menu item", AccessibilityRole.MENU_BAR to "menu bar",
        AccessibilityRole.TAB to "tab", AccessibilityRole.TAB_LIST to "tab list",
        AccessibilityRole.TABLE to "table", AccessibilityRole.TABLE_CELL to "cell",
        AccessibilityRole.TABLE_ROW to "row", AccessibilityRole.SLIDER to "slider",
        AccessibilityRole.SWITCH to "switch", AccessibilityRole.PROGRESS_BAR to "progress bar",
        AccessibilityRole.STATUS_BAR to "status bar", AccessibilityRole.TOOL_BAR to "tool bar",
        AccessibilityRole.TREE_ITEM to "tree item", AccessibilityRole.LANDMARK to "landmark",
        AccessibilityRole.NOTIFICATION to "notification", AccessibilityRole.PANE to "pane",
        AccessibilityRole.GROUPING to "group"
    )

    private val symbolNames = mapOf(
        '.' to "dot", ',' to "comma", '?' to "question mark", '!' to "exclamation mark",
        ':' to "colon", ';' to "semicolon", '-' to "dash", '_' to "underscore",
        '/' to "slash", '\\' to "backslash", '(' to "left paren", ')' to "right paren",
        '[' to "left bracket", ']' to "right bracket", '{' to "left brace", '}' to "right brace",
        '"' to "quote", '\'' to "apostrophe", '@' to "at", '#' to "hash", '%' to "percent",
        '&' to "and", '*' to "star", '+' to "plus", '=' to "equals", '<' to "less than",
        '>' to "greater than", '|' to "bar", '~' to "tilde", '^' to "caret", '$' to "dollar"
    )

    private val sentencePunctuation = setOf('.', ',', '?', '!', ':', ';')

    fun roleName(role: AccessibilityRole): String = roleNames[role] ?: "item"

    fun describeWindow(title: String?, isDialog: Boolean): String {
        val kind = if (isDialog) "dialog" else "window"
        return if (title.isNullOrBlank()) kind else "$kind, ${title.trim()}"
    }

    fun describeNotification(title: String?, text: String?): String {
        val sb = StringBuilder("notification")
        if (!title.isNullOrBlank()) sb.append(", ").append(title.trim())
        if (!text.isNullOrBlank()) sb.append(". ").append(text.trim())
        return sb.toString()
    }

    /** PROTECTED FIELDS: a password node is announced as "password edit" plus
     * its label — its value is never read, whatever the verbosity. */
    fun describeFocus(node: AccessibilityNode, verbosity: Verbosity, punctuation: PunctuationMode): String {
        val parts = mutableListOf<String>()
        if (node.isPassword) {
            // TA-MASTER-004 P0-4: also reached for a node whose password status could not be
            // established (fail closed) — announced as protected, never read.
            parts.add(if (node.role == AccessibilityRole.UNKNOWN) "protected element" else "password edit")
            if (!node.name.isNullOrBlank()) parts.add(node.name.trim())
            if (!node.isEnabled) parts.add("dimmed")
            return parts.joinToString(", ")
        }
        if (node.role == AccessibilityRole.HEADING && node.headingLevel != null && node.headingLevel > 0) {
            parts.add("heading level ${node.headingLevel}")
        } else {
            parts.add(roleName(node.role))
        }
        if (!node.name.isNullOrBlank()) parts.add(applyPunctuation(node.name.trim(), punctuation))

        if (verbosity != Verbosity.SHORT) {
            if (node.isChecked != null && node.role in setOf(
                    AccessibilityRole.CHECK_BOX, AccessibilityRole.RADIO_BUTTON,
                    AccessibilityRole.TOGGLE_BUTTON, AccessibilityRole.SWITCH
                )
            ) parts.add(if (node.isChecked) "checked" else "not checked")
            if (node.isSelected) parts.add("selected")
            if (node.itemIndex != null && node.itemIndex >= 0 && node.itemCount != null && node.itemCount > 0) {
                parts.add("${node.itemIndex + 1} of ${node.itemCount}")
            }
        }
        if (verbosity == Verbosity.LONG) {
            if (node.role == AccessibilityRole.EDITABLE_TEXT && node.value != null) {
                parts.add(if (node.value.isEmpty()) "blank" else applyPunctuation(node.value, punctuation))
            }
            if (node.role == AccessibilityRole.SLIDER && node.value != null) parts.add(node.value)
            if (!node.description.isNullOrBlank()) parts.add(node.description.trim())
        }
        if (!node.isEnabled) parts.add("dimmed")
        if (verbosity == Verbosity.LONG && !node.shortcut.isNullOrBlank()) parts.add("shortcut ${node.shortcut}")
        return parts.joinToString(", ")
    }

    /** The line holding the caret ("line …", or "blank line"). */
    fun describeCaretLine(text: String?, caretOffset: Int, punctuation: PunctuationMode): String {
        if (text.isNullOrEmpty()) return "blank"
        val offset = caretOffset.coerceIn(0, text.length)
        var lineStart = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0))
        lineStart = if (lineStart < 0) 0 else lineStart + 1
        var lineEnd = text.indexOf('\n', offset)
        if (lineEnd < 0) lineEnd = text.length
        var line = text.substring(lineStart, lineEnd)
        if (line.length > 300) line = line.substring(0, 300) + "…"
        return if (line.isBlank()) "blank line" else "line ${applyPunctuation(line, punctuation)}"
    }

    fun describeSelection(text: String?, start: Int, end: Int, punctuation: PunctuationMode): String {
        if (text.isNullOrEmpty() || end <= start) return "selection cleared"
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(0, text.length)
        var selected = text.substring(s, e)
        if (selected.length > 200) selected = selected.substring(0, 200) + "…"
        return "selected ${applyPunctuation(selected.replace('\n', ' '), punctuation)}"
    }

    /** Configurable punctuation (C# twin). Letters, digits and whitespace
     * are never altered. */
    fun applyPunctuation(text: String, mode: PunctuationMode): String {
        if (text.isEmpty() || mode == PunctuationMode.NONE) return text
        val sb = StringBuilder(text.length + 16)
        for (c in text) {
            val name = symbolNames[c]
            if (name != null && (mode == PunctuationMode.ALL || c in sentencePunctuation)) {
                if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
                sb.append(name).append(' ')
            } else {
                sb.append(c)
            }
        }
        return sb.toString().replace(Regex(" {2,}"), " ").trim()
    }

    /** TRANSIENT character echo — spoken immediately, never stored. Null when
     * nothing should be spoken (echo off, protected field, controls). */
    fun echoCharacter(c: Char, focused: AccessibilityNode, mode: EchoMode): String? {
        if (mode == EchoMode.OFF) return null
        if (focused.isPassword) return null
        if (c.isISOControl() && c != '\n' && c != '\r' && c != '\t') return null
        return when (c) {
            ' ' -> "space"
            '\n', '\r' -> "new line"
            '\t' -> "tab"
            '\b' -> "backspace"
            else -> symbolNames[c] ?: c.toString()
        }
    }

    /** Word echo: the caller holds the current word in memory ONLY while it
     * is being typed (never persisted). */
    fun echoWord(currentWord: String?, focused: AccessibilityNode, mode: EchoMode): String? {
        if (mode == EchoMode.OFF || mode == EchoMode.CHARACTERS) return null
        if (focused.isPassword) return null
        if (currentWord.isNullOrBlank()) return null
        return currentWord.trim()
    }
}
