package com.lightworldtech.tobiassistant.screen

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.content.Intent
import android.os.Parcelable
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.domain.screen.AccessibilityNode
import com.lightworldtech.tobiassistant.domain.screen.AccessibilityRole
import com.lightworldtech.tobiassistant.domain.screen.Announcement
import com.lightworldtech.tobiassistant.domain.screen.EchoMode
import com.lightworldtech.tobiassistant.domain.screen.IScreenSpeech
import com.lightworldtech.tobiassistant.domain.screen.NavigationTarget
import com.lightworldtech.tobiassistant.domain.screen.PunctuationMode
import com.lightworldtech.tobiassistant.domain.screen.ScreenReaderFormatter
import com.lightworldtech.tobiassistant.domain.screen.SpeechDecision
import com.lightworldtech.tobiassistant.domain.screen.SpeechPriority
import com.lightworldtech.tobiassistant.domain.screen.SpeechScheduler
import com.lightworldtech.tobiassistant.domain.screen.Verbosity
import com.lightworldtech.tobiassistant.domain.screen.VirtualNavigator

/**
 * TA-003 — Tobi Screen: Tobi's Android AccessibilityService.
 *
 * This class is the platform ADAPTER. Every decision (what to say, how much
 * detail, punctuation, priorities, interruption, de-duplication, navigation
 * order) is made by the shared core in domain/screen (Kotlin twin of
 * core/dotnet/TobiAssistant.Core/Screen) and unit-tested on the JVM.
 *
 * Respect for Android's security model and the user's independence:
 *  - runs only after the user enables it in Android's Accessibility settings
 *    (explicit system consent) and can be disabled there at any time;
 *  - never requests key-event filtering: keystrokes are never intercepted or
 *    recorded; typing feedback uses the text-change events Android already
 *    delivers, is spoken instantly and discarded;
 *  - password fields are announced as "password edit" and never read;
 *  - Tobi never modifies, disables or hides TalkBack or any other service —
 *    when another screen reader is active the user is told how to switch.
 */
class TobiAccessibilityService : AccessibilityService() {

    private val app: TobiApplication get() = applicationContext as TobiApplication
    private val scheduler = SpeechScheduler()
    private var lastPackage: String? = null
    private var lastFocused: AccessibilityNode? = null
    private var wordBuffer = StringBuilder()

    private val speech = object : IScreenSpeech {
        override fun speak(text: String, interrupt: Boolean) =
            app.speaker.speakAnnouncement(text, interrupt)

        override fun stop() = app.speaker.stop()
        override val isSpeaking: Boolean get() = app.speaker.isBusy()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        app.speaker.onAnnouncementCompleted = { advance() }
        val talkBack = isTalkBackEnabled()
        announce(
            if (talkBack)
                getString(R.string.tobi_screen_started_with_talkback)
            else
                getString(R.string.tobi_screen_started),
            SpeechPriority.CRITICAL
        )
    }

    // Event types outside the service config fall through to `else`; the switch is exhaustive for our config.
    @android.annotation.SuppressLint("SwitchIntDef")
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        try {
            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_FOCUSED,
                AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> onFocus(event, hover = event.eventType == AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)

                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onWindow(event)

                AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> onNotification(event)

                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> onTextSelection(event)

                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> onTextChanged(event)

                AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                    // state changes (checked/unchecked) are read from the source
                    val node = event.source ?: return
                    val mapped = mapNode(node)
                    if (mapped.isChecked != null && !mapped.isPassword) {
                        announce(
                            getString(
                                if (mapped.isChecked) R.string.tobi_screen_checked else R.string.tobi_screen_unchecked
                            ),
                            SpeechPriority.FOCUS
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // accessibility must never crash; ignore malformed events
        }
    }

    override fun onInterrupt() {
        // System request (another service, call): stop speech, keep position.
        scheduler.clear()
        speech.stop()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        scheduler.clear()
        speech.stop()
        return super.onUnbind(intent)
    }

    // ------------------------------------------------------------ events

    private fun verbosity(): Verbosity = parseVerbosity(app.settings.settings.value.screenVerbosity)
    private fun punctuation(): PunctuationMode = parsePunctuation(app.settings.settings.value.screenPunctuation)
    private fun echoMode(): EchoMode = when (app.settings.settings.value.screenEcho) {
        "Characters" -> EchoMode.CHARACTERS
        "Words" -> EchoMode.WORDS
        "CharactersAndWords" -> EchoMode.CHARACTERS_AND_WORDS
        else -> EchoMode.OFF
    }

    private fun onFocus(event: AccessibilityEvent, hover: Boolean) {
        val source = event.source ?: return
        val node = mapNode(source)
        lastFocused = node
        wordBuffer = StringBuilder() // echo state never crosses controls
        val text = ScreenReaderFormatter.describeFocus(node, if (hover) Verbosity.SHORT else verbosity(), punctuation())
        announce(text, if (hover) SpeechPriority.NORMAL else SpeechPriority.FOCUS, dedupKey = "${node.role}:${node.name}")
    }

    private fun onWindow(event: AccessibilityEvent) {
        if (!app.settings.settings.value.screenAnnounceWindows) return
        val className = event.className?.toString().orEmpty()
        val isDialog = className.contains("Dialog") || className.contains("Popup")
        val title = event.text?.firstOrNull { it.isNotBlank() }?.toString()
            ?: event.packageName?.toString()?.let { appLabel(it) }
        // app switch: announce the application, then the window
        val pkg = event.packageName?.toString()
        if (pkg != null && pkg != lastPackage && pkg != packageName) {
            lastPackage = pkg
            announce(getString(R.string.tobi_screen_app, appLabel(pkg)), SpeechPriority.NORMAL, dedupKey = "app:$pkg")
        }
        if (title.isNullOrBlank() && !isDialog) return
        announce(ScreenReaderFormatter.describeWindow(title, isDialog), SpeechPriority.NORMAL, dedupKey = "win:$title")
    }

    private fun onNotification(event: AccessibilityEvent) {
        val notification = event.parcelableData as? Parcelable
        val title: String?
        val text: String?
        if (notification is android.app.Notification) {
            val extras = notification.extras
            title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            text = (extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString()
        } else {
            title = event.text?.firstOrNull()?.toString()
            text = event.text?.drop(1)?.joinToString(" ") { it.toString() }
        }
        if (event.packageName?.toString() == packageName) return // never re-announce Tobi itself
        announce(ScreenReaderFormatter.describeNotification(title, text), SpeechPriority.NORMAL)
    }

    private fun onTextSelection(event: AccessibilityEvent) {
        val source = event.source ?: return
        if (source.isPassword) return // protected
        val text = source.text?.toString() ?: return
        val start = source.textSelectionStart
        val end = source.textSelectionEnd
        val announcement = if (start == end)
            ScreenReaderFormatter.describeCaretLine(text, start, punctuation())
        else
            ScreenReaderFormatter.describeSelection(text, minOf(start, end), maxOf(start, end), punctuation())
        announce(announcement, SpeechPriority.NORMAL)
    }

    /**
     * TA-003 accessible editing / typing feedback: Android delivers the
     * changed text in the event. It is spoken at once and discarded — there
     * is no keystroke log, history or persistence, and password fields never
     * produce feedback.
     */
    private fun onTextChanged(event: AccessibilityEvent) {
        val mode = echoMode()
        if (mode == EchoMode.OFF) return
        val source = event.source ?: return
        if (source.isPassword) return // protected field
        val focused = lastFocused ?: AccessibilityNode(id = "focused", role = AccessibilityRole.EDITABLE_TEXT)
        val added = event.text?.joinToString("") { it.toString() } ?: ""
        val removed = event.beforeText?.toString().orEmpty()

        if (removed.isNotEmpty() && added.isEmpty()) {
            if (wordBuffer.isNotEmpty()) wordBuffer.setLength(wordBuffer.length - 1)
            if (mode == EchoMode.CHARACTERS || mode == EchoMode.CHARACTERS_AND_WORDS) {
                ScreenReaderFormatter.echoCharacter('\b', focused, mode)?.let { speech.speak(it, interrupt = true) }
            }
            return
        }
        for (c in added) {
            if (mode == EchoMode.CHARACTERS || mode == EchoMode.CHARACTERS_AND_WORDS) {
                ScreenReaderFormatter.echoCharacter(c, focused, mode)?.let { speech.speak(it, interrupt = true) }
            }
            if (mode == EchoMode.WORDS || mode == EchoMode.CHARACTERS_AND_WORDS) {
                if (c.isWhitespace()) {
                    ScreenReaderFormatter.echoWord(wordBuffer.toString(), focused, EchoMode.WORDS)?.let {
                        speech.speak(it, interrupt = true)
                    }
                    wordBuffer = StringBuilder()
                } else if (!c.isISOControl() && wordBuffer.length < 64) {
                    wordBuffer.append(c)
                }
            }
        }
    }

    // ------------------------------------------------------------ gestures

    override fun onGesture(gestureId: Int): Boolean {
        val handled = when (gestureId) {
            GESTURE_SWIPE_UP -> { navigateFocus(forward = true); true }
            GESTURE_SWIPE_DOWN -> { navigateFocus(forward = false); true }
            GESTURE_SWIPE_RIGHT -> { navigate(NavigationTarget.HEADING, forward = true); true }
            GESTURE_SWIPE_LEFT -> { navigate(NavigationTarget.HEADING, forward = false); true }
            GESTURE_SWIPE_RIGHT_AND_LEFT -> { navigate(NavigationTarget.LINK, forward = true); true }
            GESTURE_SWIPE_UP_AND_DOWN -> { readWindow(); true }
            GESTURE_SWIPE_DOWN_AND_UP -> { scheduler.clear(); speech.stop(); true }
            GESTURE_SWIPE_LEFT_AND_RIGHT -> { toggleMute(); true }
            GESTURE_DOUBLE_TAP -> { activateFocused(); true }
            else -> false
        }
        return handled
    }

    private var muted = false

    private fun toggleMute() {
        muted = !muted
        if (muted) {
            scheduler.clear()
            speech.stop()
        } else {
            announce(getString(R.string.tobi_screen_resumed), SpeechPriority.CRITICAL)
        }
    }

    private fun navigateFocus(forward: Boolean) {
        val current = findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: rootInActiveWindow ?: return
        val direction = if (forward) android.view.View.FOCUS_FORWARD else android.view.View.FOCUS_BACKWARD
        val next = current.focusSearch(direction) ?: return
        next.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
    }

    private fun activateFocused() {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: return
        if (focused.isClickable) focused.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** Virtual navigation over the active window using the shared navigator. */
    fun navigate(target: NavigationTarget, forward: Boolean) {
        val root = rootInActiveWindow ?: return
        val snapshot = snapshot(root)
        val items = VirtualNavigator.collect(snapshot, target)
        val currentId = findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.let { idOf(it) }
        val result = if (forward) VirtualNavigator.next(items, currentId) else VirtualNavigator.previous(items, currentId)
        if (result == null) {
            announce(getString(R.string.tobi_screen_none, targetName(target)), SpeechPriority.FOCUS)
            return
        }
        val wrapped = if (result.wrapped) getString(R.string.tobi_screen_wrapped) + " " else ""
        announce(wrapped + ScreenReaderFormatter.describeFocus(result.node, verbosity(), punctuation()), SpeechPriority.FOCUS)
        focusById(root, result.node.id)
    }

    fun listHeadings() {
        val root = rootInActiveWindow ?: return
        val items = VirtualNavigator.collect(snapshot(root), NavigationTarget.HEADING)
        announce(
            VirtualNavigator.describeList(getString(R.string.tobi_screen_headings), items, punctuation()),
            SpeechPriority.NORMAL
        )
    }

    /** "Read window" — continuous reading of the active window. */
    fun readWindow() {
        val root = rootInActiveWindow ?: return
        val text = VirtualNavigator.readAll(snapshot(root), punctuation(), maxCharacters = 3500)
        announce(if (text.isEmpty()) getString(R.string.tobi_screen_nothing) else text, SpeechPriority.NORMAL)
    }

    private fun focusById(root: AccessibilityNodeInfo, id: String) {
        if (idOf(root) == id) {
            root.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            return
        }
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            if (idOf(child) == id) {
                child.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                return
            }
            focusById(child, id)
        }
    }

    // ------------------------------------------------------------ speaking

    private fun announce(text: String, priority: SpeechPriority, dedupKey: String? = null) {
        if (muted || text.isBlank()) return
        val outcome = scheduler.enqueue(Announcement(text, priority, dedupKey))
        if (outcome.decision == SpeechDecision.SPEAK_NOW && outcome.toSpeak != null)
            speech.speak(outcome.toSpeak.text, interrupt = true)
    }

    private fun advance() {
        if (muted) return
        val next = scheduler.completed() ?: return
        speech.speak(next.text, interrupt = false)
    }

    private fun isTalkBackEnabled(): Boolean = try {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        enabled?.contains("talkback", ignoreCase = true) == true
    } catch (_: Exception) {
        false
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) {
        packageName
    }

    // ------------------------------------------------------------ mapping

    /** Maps an AccessibilityNodeInfo onto the shared node type. A password
     * node's text is NEVER copied. */
    fun mapNode(info: AccessibilityNodeInfo): AccessibilityNode {
        val role = roleOf(info)
        val isPassword = info.isPassword
        val text = if (isPassword) null else info.text?.toString()
        val description = if (isPassword) null else info.contentDescription?.toString()
        val name = description?.takeIf { it.isNotBlank() } ?: text?.takeIf { role != AccessibilityRole.EDITABLE_TEXT }
        return AccessibilityNode(
            id = idOf(info),
            role = role,
            name = name,
            value = if (role == AccessibilityRole.EDITABLE_TEXT) text else null,
            description = null,
            isPassword = isPassword,
            isEnabled = info.isEnabled,
            isChecked = if (info.isCheckable) info.isChecked else null,
            isSelected = info.isSelected,
            headingLevel = headingOf(info),
            itemIndex = info.collectionItemInfo?.rowIndex,
            itemCount = info.collectionInfo?.rowCount?.takeIf { it > 0 }
                ?: info.collectionInfo?.columnCount?.takeIf { it > 0 }
        )
    }

    private fun roleOf(info: AccessibilityNodeInfo): AccessibilityRole {
        val cls = info.className?.toString().orEmpty()
        return when {
            info.isEditable || cls.contains("EditText") -> AccessibilityRole.EDITABLE_TEXT
            cls.contains("CheckBox") -> AccessibilityRole.CHECK_BOX
            cls.contains("RadioButton") -> AccessibilityRole.RADIO_BUTTON
            cls.contains("Switch") -> AccessibilityRole.SWITCH
            cls.contains("ToggleButton") -> AccessibilityRole.TOGGLE_BUTTON
            cls.contains("Spinner") -> AccessibilityRole.COMBO_BOX
            headingOf(info) != null -> AccessibilityRole.HEADING
            cls.contains("Button") || (info.isClickable && info.text != null && !info.isEditable) -> AccessibilityRole.BUTTON
            cls.contains("ImageView") || cls.contains("ImageButton") -> AccessibilityRole.IMAGE
            cls.contains("ListView") || cls.contains("RecyclerView") || cls.contains("GridView") -> AccessibilityRole.LIST
            cls.contains("MenuItem") -> AccessibilityRole.MENU_ITEM
            cls.contains("SeekBar") -> AccessibilityRole.SLIDER
            cls.contains("ProgressBar") -> AccessibilityRole.PROGRESS_BAR
            cls.contains("WebView") -> AccessibilityRole.PANE
            info.isClickable && info.contentDescription != null -> AccessibilityRole.LINK
            else -> AccessibilityRole.STATIC_TEXT
        }
    }

    /**
     * Stable-enough identity for one navigation pass. Android exposes no public
     * node id, so the view's resource name (or class) plus its screen bounds
     * are used; snapshots are rebuilt for every navigation command.
     */
    /**
     * `AccessibilityNodeInfo.isHeading` exists only from Android 9 (API 28);
     * earlier releases flag headings on list rows. Returns the level Tobi can
     * prove (1) or null — Tobi never invents heading levels.
     */
    private fun headingOf(info: AccessibilityNodeInfo): Int? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.isHeading -> 1
        info.collectionItemInfo?.isHeading == true -> 1
        else -> null
    }

    private fun idOf(info: AccessibilityNodeInfo): String {
        val base = info.viewIdResourceName ?: info.className?.toString() ?: "node"
        val b = android.graphics.Rect()
        info.getBoundsInScreen(b)
        return "$base@${b.left},${b.top},${b.right},${b.bottom}"
    }

    /** Bounded snapshot of the active window (max 1500 nodes) for navigation. */
    fun snapshot(root: AccessibilityNodeInfo, maxNodes: Int = 1500): AccessibilityNode {
        var count = 0
        fun build(info: AccessibilityNodeInfo, depth: Int): AccessibilityNode {
            val node = mapNode(info)
            if (depth >= 40 || count >= maxNodes) return node
            val children = mutableListOf<AccessibilityNode>()
            for (i in 0 until info.childCount) {
                if (count >= maxNodes) break
                val child = info.getChild(i) ?: continue
                count++
                children.add(build(child, depth + 1))
            }
            return node.copy(children = children)
        }
        return build(root, 0)
    }

    private fun targetName(target: NavigationTarget): String = when (target) {
        NavigationTarget.HEADING -> getString(R.string.tobi_screen_headings_one)
        NavigationTarget.LINK -> getString(R.string.tobi_screen_links_one)
        else -> getString(R.string.tobi_screen_item)
    }

    companion object {
        fun parseVerbosity(s: String?): Verbosity = when (s) {
            "Short" -> Verbosity.SHORT
            "Long" -> Verbosity.LONG
            else -> Verbosity.MEDIUM
        }

        fun parsePunctuation(s: String?): PunctuationMode = when (s) {
            "None" -> PunctuationMode.NONE
            "All" -> PunctuationMode.ALL
            else -> PunctuationMode.SOME
        }

        /**
         * Pure check over Android's `enabled_accessibility_services` value:
         * a colon-separated list of flattened ComponentNames. Only an exact
         * (case-insensitive) entry counts — a substring match would wrongly
         * report "on" for a differently-named service of another app.
         */
        fun isServiceListed(enabledServices: String?, flattenedComponent: String): Boolean {
            if (enabledServices.isNullOrBlank() || flattenedComponent.isBlank()) return false
            val expected = flattenedComponent.trim()
            return enabledServices.split(':').any { it.trim().equals(expected, ignoreCase = true) }
        }

        /**
         * The flattened ComponentName Android stores for [TobiAccessibilityService]
         * (`package/class`, the same form `ComponentName.flattenToString()` produces).
         */
        fun flattenedComponentName(packageName: String): String =
            "$packageName/${TobiAccessibilityService::class.java.name}"
    }
}
