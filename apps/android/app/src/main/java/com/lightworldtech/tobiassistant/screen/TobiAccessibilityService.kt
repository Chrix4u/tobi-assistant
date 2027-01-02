package com.lightworldtech.tobiassistant.screen

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.domain.screen.AccessibilityNode
import com.lightworldtech.tobiassistant.domain.screen.AppWindow
import com.lightworldtech.tobiassistant.domain.screen.BindingMap
import com.lightworldtech.tobiassistant.domain.screen.NotificationDeduper
import com.lightworldtech.tobiassistant.domain.screen.NotificationPolicy
import com.lightworldtech.tobiassistant.domain.screen.NotificationVerdict
import com.lightworldtech.tobiassistant.domain.screen.ReviewCursor
import com.lightworldtech.tobiassistant.domain.screen.ReviewGranularity
import com.lightworldtech.tobiassistant.domain.screen.ScreenAction
import com.lightworldtech.tobiassistant.domain.screen.TableCell
import com.lightworldtech.tobiassistant.domain.screen.TableMove
import com.lightworldtech.tobiassistant.domain.screen.TableNavigator
import com.lightworldtech.tobiassistant.domain.screen.WindowList
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

    /**
     * TA-MASTER-004 P1: notification announcements are opt-in (Settings → Tobi Screen →
     * Announce notifications; off by default because notifications can carry one-time codes)
     * and pass the shared policy: never Tobi's own, never secret (lock-screen-hidden)
     * content, no service/progress chatter, bounded length, duplicates within 10 s dropped.
     */
    private fun onNotification(event: AccessibilityEvent) {
        if (!app.settings.settings.value.screenAnnounceNotifications) return
        val notification = event.parcelableData as? android.app.Notification
        val title: String?
        val text: String?
        if (notification != null) {
            val extras = notification.extras
            title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            text = (extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString()
        } else {
            title = event.text?.firstOrNull()?.toString()
            text = event.text?.drop(1)?.joinToString(" ") { it.toString() }
        }
        val publicOnly = notification == null || notification.visibility != android.app.Notification.VISIBILITY_SECRET
        val chatter = notification?.category in NOTIFICATION_CHATTER
        val pkg = event.packageName?.toString()
        val verdict = NotificationPolicy.decide(pkg, packageName, publicOnly, chatter, title, text) {
            notificationDeduper.isDuplicate(NotificationPolicy.key(title, text))
        }
        if (verdict != NotificationVerdict.ANNOUNCE) return
        announce(ScreenReaderFormatter.describeNotification(NotificationPolicy.truncate(title), NotificationPolicy.truncate(text)), SpeechPriority.NORMAL)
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

    // ------------------------------------------------------------ gestures (P1: customizable)

    private var muted = false
    private val notificationDeduper = NotificationDeduper()
    private var lastStopRequestMs = 0L

    // Review state (P1): when `reviewing`, the next/previous gestures move through the focused
    // item's text by word or character instead of moving focus.
    private var reviewing = false
    private var reviewGranularity = ReviewGranularity.WORD
    private var reviewPosition = BEFORE_START
    private var reviewText: String? = null

    /** The gesture map follows the settings live; reserved gestures are never loaded from user data. */
    private fun gestureMap(): BindingMap = BindingMap.parse(app.settings.settings.value.screenGestures)

    override fun onGesture(gestureId: Int): Boolean {
        val control = when (gestureId) {
            GESTURE_SWIPE_UP -> BindingMap.SWIPE_UP
            GESTURE_SWIPE_DOWN -> BindingMap.SWIPE_DOWN
            GESTURE_SWIPE_LEFT -> BindingMap.SWIPE_LEFT
            GESTURE_SWIPE_RIGHT -> BindingMap.SWIPE_RIGHT
            GESTURE_SWIPE_RIGHT_AND_LEFT -> BindingMap.SWIPE_RIGHT_AND_LEFT
            GESTURE_SWIPE_UP_AND_DOWN -> BindingMap.SWIPE_UP_AND_DOWN
            GESTURE_SWIPE_DOWN_AND_UP -> BindingMap.SWIPE_DOWN_AND_UP
            GESTURE_SWIPE_LEFT_AND_RIGHT -> BindingMap.SWIPE_LEFT_AND_RIGHT
            GESTURE_DOUBLE_TAP -> BindingMap.DOUBLE_TAP
            else -> return false
        }
        return perform(gestureMap().actionFor(control))
    }

    /** Runs a Tobi Screen action; every action speaks its result (P1: voice feedback for system commands). */
    fun perform(action: ScreenAction): Boolean {
        when (action) {
            ScreenAction.NEXT_ITEM -> if (reviewing) review(forward = true) else navigateFocus(forward = true)
            ScreenAction.PREVIOUS_ITEM -> if (reviewing) review(forward = false) else navigateFocus(forward = false)
            ScreenAction.NEXT_HEADING -> navigate(NavigationTarget.HEADING, forward = true)
            ScreenAction.PREVIOUS_HEADING -> navigate(NavigationTarget.HEADING, forward = false)
            ScreenAction.NEXT_LINK -> navigate(NavigationTarget.LINK, forward = true)
            ScreenAction.PREVIOUS_LINK -> navigate(NavigationTarget.LINK, forward = false)
            ScreenAction.NEXT_LANDMARK -> navigate(NavigationTarget.LANDMARK, forward = true)
            ScreenAction.PREVIOUS_LANDMARK -> navigate(NavigationTarget.LANDMARK, forward = false)
            ScreenAction.NEXT_TABLE -> navigate(NavigationTarget.TABLE, forward = true)
            ScreenAction.PREVIOUS_TABLE -> navigate(NavigationTarget.TABLE, forward = false)
            ScreenAction.NEXT_ROW -> tableMove(TableMove.NEXT_ROW)
            ScreenAction.PREVIOUS_ROW -> tableMove(TableMove.PREVIOUS_ROW)
            ScreenAction.NEXT_COLUMN -> tableMove(TableMove.NEXT_COLUMN)
            ScreenAction.PREVIOUS_COLUMN -> tableMove(TableMove.PREVIOUS_COLUMN)
            ScreenAction.NEXT_GRANULARITY -> {
                // items → words → characters → items
                val next = when {
                    !reviewing -> ReviewGranularity.WORD
                    reviewGranularity == ReviewGranularity.WORD -> ReviewGranularity.CHARACTER
                    else -> null
                }
                reviewing = next != null
                reviewGranularity = next ?: ReviewGranularity.WORD
                reviewPosition = BEFORE_START
                reviewText = null
                announce(getString(when {
                    !reviewing -> R.string.screen_review_item
                    reviewGranularity == ReviewGranularity.WORD -> R.string.screen_review_word
                    else -> R.string.screen_review_character
                }), SpeechPriority.CRITICAL)
            }
            ScreenAction.REVIEW_NEXT -> { if (!reviewing) { reviewing = true; reviewGranularity = ReviewGranularity.WORD; reviewPosition = BEFORE_START; reviewText = null }; review(forward = true) }
            ScreenAction.REVIEW_PREVIOUS -> { if (!reviewing) { reviewing = true; reviewGranularity = ReviewGranularity.WORD; reviewPosition = BEFORE_START; reviewText = null }; review(forward = false) }
            ScreenAction.SAY_FOCUSED -> sayFocused()
            ScreenAction.READ_ALL -> readWindow()
            ScreenAction.LIST_HEADINGS -> listHeadings()
            ScreenAction.LIST_CONTROLS -> listControls()
            ScreenAction.LIST_WINDOWS -> listWindows()
            ScreenAction.CYCLE_PUNCTUATION -> cyclePunctuation()
            ScreenAction.CYCLE_VERBOSITY -> cycleVerbosity()
            ScreenAction.ACTIVATE -> activateFocused()
            ScreenAction.TOGGLE_MUTE -> toggleMute()
            ScreenAction.STOP_SPEECH -> { scheduler.clear(); speech.stop() }
            ScreenAction.STOP_SCREEN_READER, ScreenAction.START_OR_STOP -> stopScreenReaderStep()
            ScreenAction.NONE -> return false
        }
        return true
    }

    /**
     * Independent recovery control (P1): "swipe down then up" stops speech at once and says how
     * to confirm; a second swipe within 5 seconds stops Tobi Screen itself (disableSelf — only
     * this service; TalkBack and every other accessibility service are untouched). The user
     * always has a way to silence or stop Tobi Screen without seeing the screen or Tobi's app.
     */
    private fun stopScreenReaderStep() {
        scheduler.clear()
        speech.stop()
        val now = SystemClock.elapsedRealtime()
        if (lastStopRequestMs != 0L && now - lastStopRequestMs <= STOP_CONFIRM_WINDOW_MS) {
            lastStopRequestMs = 0L
            muted = false
            announce(getString(R.string.screen_stopping), SpeechPriority.CRITICAL)
            Handler(Looper.getMainLooper()).postDelayed({ disableSelf() }, STOP_ANNOUNCEMENT_DELAY_MS)   // the announcement is spoken first
            return
        }
        lastStopRequestMs = now
        announce(getString(R.string.screen_stop_again), SpeechPriority.CRITICAL)
    }

    private fun toggleMute() {
        muted = !muted
        if (muted) {
            scheduler.clear()
            speech.stop()
        } else {
            announce(getString(R.string.tobi_screen_resumed), SpeechPriority.CRITICAL)
        }
    }

    /** Moves through the focused item's text by word or character and speaks the unit. */
    private fun review(forward: Boolean) {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        if (focused == null || focused.isPassword) { announce(getString(R.string.tobi_screen_nothing), SpeechPriority.FOCUS); return }   // protected: never read
        val text = focused.text?.toString()?.takeIf { it.isNotBlank() }
            ?: focused.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            ?: (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) focused.hintText?.toString() else null)?.takeIf { it.isNotBlank() }
        if (text == null) {
            announce(getString(R.string.tobi_screen_nothing), SpeechPriority.FOCUS)
            return
        }
        if (reviewText != text) { reviewText = text; reviewPosition = BEFORE_START }
        val first = ReviewCursor.unitAt(text, 0, reviewGranularity)
        if (first == null) { announce(getString(R.string.tobi_screen_nothing), SpeechPriority.FOCUS); return }
        // A fresh cursor sits before the text: "next" reads the first unit, "previous" says there is nothing before it.
        val target = if (reviewPosition == BEFORE_START) (if (forward) 0 else null) else ReviewCursor.move(text, reviewPosition, reviewGranularity, forward).takeIf { it != reviewPosition }
        val unit = target?.let { ReviewCursor.unitAt(text, it, reviewGranularity) }
        if (unit == null) {
            announce(ReviewCursor.describeEdge(forward, atEndOfText = false), SpeechPriority.FOCUS)
            return
        }
        reviewPosition = target
        announce(ReviewCursor.describe(unit, punctuation()), SpeechPriority.FOCUS)
    }

    private fun sayFocused() {
        val node = (findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: rootInActiveWindow)?.let { mapNode(it) } ?: lastFocused ?: return
        announce(ScreenReaderFormatter.describeFocus(node, Verbosity.LONG, punctuation()), SpeechPriority.FOCUS)
    }

    /** Lists the actionable controls of the active window (buttons, links, edit fields, check boxes…). */
    private fun listControls() {
        val root = rootInActiveWindow ?: return
        val items = VirtualNavigator.collect(snapshot(root), NavigationTarget.FORM_CONTROL)
        if (items.isEmpty()) { announce(getString(R.string.screen_no_controls), SpeechPriority.NORMAL); return }
        announce(VirtualNavigator.describeList(getString(R.string.screen_list_title, getString(R.string.tobi_screen_controls)), items, punctuation()), SpeechPriority.NORMAL)
    }

    /** The open windows (titles + apps) from the interactive-window list, as a spoken list. */
    private fun listWindows() {
        val list = WindowList()
        val current = rootInActiveWindow?.packageName?.toString()
        list.open(windows.mapNotNull { w ->
            val root = w.root ?: return@mapNotNull null
            val title = root.text?.toString()?.takeIf { it.isNotBlank() } ?: root.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: appLabel(root.packageName?.toString().orEmpty())
            AppWindow(title, appLabel(root.packageName?.toString().orEmpty()))
        }, focusedTitle = null)
        announce(list.describeAll() + ". " + list.describe(), SpeechPriority.NORMAL)
    }

    /** Table navigation (P1): rows/columns of the grid the focused item is in. */
    private fun tableMove(move: TableMove) {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: return
        val info = focused.collectionItemInfo
        val parentInfo = focused.parent?.collectionInfo
        if (info == null || parentInfo == null) { announce(getString(R.string.screen_no_table), SpeechPriority.FOCUS); return }
        val cell = TableCell(info.rowIndex, info.columnIndex, info.rowSpan, info.columnSpan)
        val next = TableNavigator.move(cell, parentInfo.rowCount, parentInfo.columnCount, move)
        if (next == cell) { announce(TableNavigator.describeEdge(move), SpeechPriority.FOCUS); return }
        val parent = focused.parent ?: return
        for (i in 0 until parent.childCount) {
            val child = parent.getChild(i) ?: continue
            val ci = child.collectionItemInfo ?: continue
            if (ci.rowIndex == next.row && ci.columnIndex == next.column) {
                child.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                val text = child.text?.toString() ?: child.contentDescription?.toString()
                announce(TableNavigator.describe(next, parentInfo.rowCount, parentInfo.columnCount, text), SpeechPriority.FOCUS)
                return
            }
        }
        announce(TableNavigator.describeEdge(move), SpeechPriority.FOCUS)
    }

    private fun cyclePunctuation() {
        val order = listOf(PunctuationMode.NONE, PunctuationMode.SOME, PunctuationMode.ALL)
        val next = order[(order.indexOf(punctuation()) + 1).mod(order.size)]
        app.settings.update { it.copy(screenPunctuation = next.name.lowercase().replaceFirstChar { c -> c.uppercase() }) }
        announce("Punctuation ${next.name.lowercase()}", SpeechPriority.CRITICAL)
    }

    private fun cycleVerbosity() {
        val order = listOf(Verbosity.SHORT, Verbosity.MEDIUM, Verbosity.LONG)
        val next = order[(order.indexOf(verbosity()) + 1).mod(order.size)]
        app.settings.update { it.copy(screenVerbosity = next.name.lowercase().replaceFirstChar { c -> c.uppercase() }) }
        announce("Verbosity ${next.name.lowercase()}", SpeechPriority.CRITICAL)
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
        /** Review cursor position before the first unit: "next" reads the first word/character. */
        private const val BEFORE_START = -1
        private const val STOP_CONFIRM_WINDOW_MS = 5_000L
        private const val STOP_ANNOUNCEMENT_DELAY_MS = 1_500L
        private val NOTIFICATION_CHATTER = setOf(
            android.app.Notification.CATEGORY_SERVICE, android.app.Notification.CATEGORY_PROGRESS, android.app.Notification.CATEGORY_STATUS
        )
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
