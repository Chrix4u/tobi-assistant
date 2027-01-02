package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.screen.AccessibilityNode
import com.lightworldtech.tobiassistant.domain.screen.AccessibilityRole
import com.lightworldtech.tobiassistant.domain.screen.Announcement
import com.lightworldtech.tobiassistant.domain.screen.EchoMode
import com.lightworldtech.tobiassistant.domain.screen.NavigationTarget
import com.lightworldtech.tobiassistant.domain.screen.PunctuationMode
import com.lightworldtech.tobiassistant.domain.screen.ScreenReaderFormatter
import com.lightworldtech.tobiassistant.domain.screen.SpeechDecision
import com.lightworldtech.tobiassistant.domain.screen.SpeechPriority
import com.lightworldtech.tobiassistant.domain.screen.SpeechScheduler
import com.lightworldtech.tobiassistant.domain.screen.Verbosity
import com.lightworldtech.tobiassistant.domain.screen.VirtualNavigator
import com.lightworldtech.tobiassistant.screen.TobiAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TA-MASTER-003 TA-002/TA-003: Kotlin twin of the screen-reader core tests
 * (core/dotnet/.../ScreenReaderCoreTests.cs runs the same cases).
 */
class ScreenReaderCoreTest {

    private fun node(
        id: String, role: AccessibilityRole, name: String? = null, value: String? = null,
        password: Boolean = false, isChecked: Boolean? = null, heading: Int? = null,
        index: Int? = null, count: Int? = null, enabled: Boolean = true, selected: Boolean = false,
        description: String? = null, shortcut: String? = null, children: List<AccessibilityNode> = emptyList()
    ) = AccessibilityNode(
        id = id, role = role, name = name, value = value, isPassword = password, isChecked = isChecked,
        headingLevel = heading, itemIndex = index, itemCount = count, isEnabled = enabled,
        isSelected = selected, description = description, shortcut = shortcut, children = children
    )

    @Test
    fun focus_announcement_reads_role_then_name() {
        assertEquals(
            "button, Save",
            ScreenReaderFormatter.describeFocus(node("b", AccessibilityRole.BUTTON, "Save"), Verbosity.SHORT, PunctuationMode.SOME)
        )
    }

    @Test
    fun password_field_value_is_never_spoken_at_any_verbosity() {
        val secret = "Hunter2!Secret"
        for (verbosity in Verbosity.entries) {
            val text = ScreenReaderFormatter.describeFocus(
                node("pw", AccessibilityRole.EDITABLE_TEXT, "Password", secret, password = true),
                verbosity, PunctuationMode.ALL
            )
            assertTrue(text.startsWith("password edit"))
            assertFalse(text.contains(secret))
            assertFalse(text.contains("Hunter"))
        }
    }

    @Test
    fun checkbox_states_and_list_position_follow_verbosity() {
        val cb = node("c", AccessibilityRole.CHECK_BOX, "Agree", isChecked = true)
        assertEquals("check box, Agree", ScreenReaderFormatter.describeFocus(cb, Verbosity.SHORT, PunctuationMode.SOME))
        assertEquals("check box, Agree, checked", ScreenReaderFormatter.describeFocus(cb, Verbosity.MEDIUM, PunctuationMode.SOME))
        val notChecked = node("u", AccessibilityRole.CHECK_BOX, "Agree", isChecked = false)
        assertTrue(ScreenReaderFormatter.describeFocus(notChecked, Verbosity.MEDIUM, PunctuationMode.SOME).contains("not checked"))
        val item = node("i", AccessibilityRole.LIST_ITEM, "Inbox", index = 2, count = 10)
        assertTrue(ScreenReaderFormatter.describeFocus(item, Verbosity.MEDIUM, PunctuationMode.SOME).contains("3 of 10"))
        assertFalse(ScreenReaderFormatter.describeFocus(item, Verbosity.SHORT, PunctuationMode.SOME).contains(" of "))
    }

    @Test
    fun heading_level_and_dimmed_state_are_announced() {
        val h = node("h", AccessibilityRole.HEADING, "Inbox", heading = 2)
        assertEquals("heading level 2, Inbox", ScreenReaderFormatter.describeFocus(h, Verbosity.SHORT, PunctuationMode.SOME))
        val disabled = node("d", AccessibilityRole.BUTTON, "Delete", enabled = false)
        assertEquals("button, Delete, dimmed", ScreenReaderFormatter.describeFocus(disabled, Verbosity.SHORT, PunctuationMode.SOME))
    }

    @Test
    fun punctuation_modes_shape_symbols() {
        assertEquals("Hello, world.", ScreenReaderFormatter.applyPunctuation("Hello, world.", PunctuationMode.NONE))
        assertEquals("Hello comma world dot", ScreenReaderFormatter.applyPunctuation("Hello, world.", PunctuationMode.SOME))
        assertEquals("Hello comma world dot", ScreenReaderFormatter.applyPunctuation("Hello, world.", PunctuationMode.ALL))
        assertEquals("50 percent of dollar 10", ScreenReaderFormatter.applyPunctuation("50% of \$10", PunctuationMode.ALL))
        assertEquals("50% of \$10", ScreenReaderFormatter.applyPunctuation("50% of \$10", PunctuationMode.SOME))
    }

    @Test
    fun caret_and_selection_announcements() {
        val text = "first line\nsecond line\nthird"
        assertEquals("line second line", ScreenReaderFormatter.describeCaretLine(text, 14, PunctuationMode.SOME))
        assertEquals("blank", ScreenReaderFormatter.describeCaretLine("", 0, PunctuationMode.SOME))
        assertEquals("selected quick brown", ScreenReaderFormatter.describeSelection("the quick brown fox", 4, 15, PunctuationMode.SOME))
        assertEquals("selection cleared", ScreenReaderFormatter.describeSelection("abc", 2, 2, PunctuationMode.SOME))
    }

    @Test
    fun echo_is_transient_and_skips_protected_fields() {
        val edit = node("e", AccessibilityRole.EDITABLE_TEXT, "Search")
        assertEquals("space", ScreenReaderFormatter.echoCharacter(' ', edit, EchoMode.CHARACTERS))
        assertEquals("new line", ScreenReaderFormatter.echoCharacter('\n', edit, EchoMode.CHARACTERS))
        assertEquals("at", ScreenReaderFormatter.echoCharacter('@', edit, EchoMode.CHARACTERS))
        assertEquals("a", ScreenReaderFormatter.echoCharacter('a', edit, EchoMode.CHARACTERS_AND_WORDS))
        assertNull(ScreenReaderFormatter.echoCharacter('a', edit, EchoMode.OFF))
        val pw = node("p", AccessibilityRole.EDITABLE_TEXT, "Password", "x", password = true)
        assertNull(ScreenReaderFormatter.echoCharacter('x', pw, EchoMode.CHARACTERS))
        assertNull(ScreenReaderFormatter.echoWord("secret", pw, EchoMode.WORDS))
        assertEquals("hello", ScreenReaderFormatter.echoWord("hello", edit, EchoMode.WORDS))
        assertNull(ScreenReaderFormatter.echoWord("hello", edit, EchoMode.CHARACTERS))
    }

    @Test
    fun scheduler_priorities_deduplication_and_queueing() {
        val s = SpeechScheduler()
        assertEquals(SpeechDecision.SPEAK_NOW, s.enqueue(Announcement("one", SpeechPriority.NORMAL)).decision)
        assertEquals(SpeechDecision.QUEUED, s.enqueue(Announcement("two", SpeechPriority.NORMAL)).decision)
        assertEquals("two", s.completed()!!.text)
        assertNull(s.completed())

        // critical preempts
        s.enqueue(Announcement("long paragraph", SpeechPriority.NORMAL))
        val mute = s.enqueue(Announcement("Tobi muted", SpeechPriority.CRITICAL))
        assertEquals(SpeechDecision.SPEAK_NOW, mute.decision)
        assertEquals("Tobi muted", s.current!!.text)

        // focus preempts normal; normal does not preempt focus
        s.clear()
        s.enqueue(Announcement("reading", SpeechPriority.NORMAL))
        assertEquals(SpeechDecision.SPEAK_NOW, s.enqueue(Announcement("button Save", SpeechPriority.FOCUS)).decision)
        assertEquals(SpeechDecision.QUEUED, s.enqueue(Announcement("more text", SpeechPriority.NORMAL)).decision)

        // low-priority chatter dropped while busy
        assertEquals(SpeechDecision.DROPPED, s.enqueue(Announcement("loading", SpeechPriority.LOW)).decision)

        // burst duplicates collapsed
        s.clear()
        s.enqueue(Announcement("button Save", SpeechPriority.FOCUS, "save-btn"))
        s.completed()
        s.enqueue(Announcement("button Save", SpeechPriority.FOCUS, "save-btn"))
        s.completed()
        assertEquals(SpeechDecision.DROPPED, s.enqueue(Announcement("button Save", SpeechPriority.FOCUS, "save-btn")).decision)
    }

    @Test
    fun queue_sheds_lowest_priority_when_full() {
        val s = SpeechScheduler(maxQueueLength = 2)
        s.enqueue(Announcement("focus", SpeechPriority.FOCUS))
        s.enqueue(Announcement("low", SpeechPriority.LOW))
        s.enqueue(Announcement("normal", SpeechPriority.NORMAL))
        assertEquals(SpeechDecision.QUEUED, s.enqueue(Announcement("normal2", SpeechPriority.NORMAL)).decision)
        assertEquals(2, s.queuedCount)
        assertEquals("normal", s.completed()!!.text)
        assertEquals("normal2", s.completed()!!.text)
    }

    private fun sampleTree(): AccessibilityNode = node("root", AccessibilityRole.WINDOW, "Document", children = listOf(
        node("h1", AccessibilityRole.HEADING, "Introduction", heading = 1),
        node("p1", AccessibilityRole.STATIC_TEXT, "Body text"),
        node("l1", AccessibilityRole.LINK, "Details"),
        node("h2", AccessibilityRole.HEADING, "Method", heading = 2),
        node("e1", AccessibilityRole.EDITABLE_TEXT, "Comment", "hello"),
        node("t1", AccessibilityRole.TABLE, "Results", children = listOf(
            node("r1", AccessibilityRole.TABLE_ROW, null, children = listOf(node("c1", AccessibilityRole.TABLE_CELL, "42")))
        )),
        node("h3", AccessibilityRole.HEADING, "Conclusion", heading = 1)
    ))

    @Test
    fun next_heading_wraps_and_reports_the_wrap() {
        val headings = VirtualNavigator.collect(sampleTree(), NavigationTarget.HEADING)
        assertEquals(3, headings.size)
        val next = VirtualNavigator.next(headings, "h2")!!
        assertEquals("h3", next.node.id)
        assertFalse(next.wrapped)
        val wrapped = VirtualNavigator.next(headings, "h3")!!
        assertEquals("h1", wrapped.node.id)
        assertTrue(wrapped.wrapped)
        assertNull(VirtualNavigator.next(headings, "h3", wrap = false))
        assertEquals("h2", VirtualNavigator.previous(headings, "h3")!!.node.id)
    }

    @Test
    fun element_list_is_numbered_and_readable() {
        val list = VirtualNavigator.describeList("headings", VirtualNavigator.collect(sampleTree(), NavigationTarget.HEADING), PunctuationMode.SOME)
        assertTrue(list.startsWith("3 headings"))
        assertTrue(list.contains("1 heading level 1, Introduction"))
        assertTrue(list.contains("3 heading level 1, Conclusion"))
        assertEquals("No links", VirtualNavigator.describeList("links", emptyList(), PunctuationMode.SOME))
    }

    @Test
    fun continuous_reading_follows_document_order() {
        val all = VirtualNavigator.readAll(sampleTree(), PunctuationMode.SOME)
        val intro = all.indexOf("Introduction")
        val details = all.indexOf("Details")
        val method = all.indexOf("Method")
        assertTrue(intro >= 0 && intro < details && details < method)
        assertTrue(all.contains("42"))
        assertTrue(all.contains("table, Results"))
    }
    @Test
    fun long_verbosity_reads_edit_content_description_and_shortcut() {
        val edit = node("e", AccessibilityRole.EDITABLE_TEXT, "Notes", "draft text", description = "Your notes", shortcut = "Alt+N")
        val longText = ScreenReaderFormatter.describeFocus(edit, Verbosity.LONG, PunctuationMode.SOME)
        assertTrue(longText.contains("draft text"))
        assertTrue(longText.contains("Your notes"))
        assertTrue(longText.contains("shortcut Alt+N"))
        val shortText = ScreenReaderFormatter.describeFocus(edit, Verbosity.SHORT, PunctuationMode.SOME)
        assertFalse(shortText.contains("draft"))
        assertEquals(
            "edit, Name, blank",
            ScreenReaderFormatter.describeFocus(node("b", AccessibilityRole.EDITABLE_TEXT, "Name", ""), Verbosity.LONG, PunctuationMode.SOME)
        )
    }

    @Test
    fun all_mode_names_non_sentence_symbols_and_keeps_letters_and_digits() {
        assertEquals("50 percent of dollar 10", ScreenReaderFormatter.applyPunctuation("50% of $10", PunctuationMode.ALL))
        assertEquals("50% of $10", ScreenReaderFormatter.applyPunctuation("50% of $10", PunctuationMode.SOME))
    }

    @Test
    fun caret_line_announcement_reports_the_line_under_the_caret() {
        val text = "first line\nsecond line\nthird"
        assertEquals("line second line", ScreenReaderFormatter.describeCaretLine(text, 14, PunctuationMode.SOME))
        assertEquals("line first line", ScreenReaderFormatter.describeCaretLine(text, 0, PunctuationMode.SOME))
        assertEquals("blank", ScreenReaderFormatter.describeCaretLine("", 0, PunctuationMode.SOME))
    }

    @Test
    fun selection_announcements() {
        assertEquals("selected quick brown", ScreenReaderFormatter.describeSelection("the quick brown fox", 4, 15, PunctuationMode.SOME))
        assertEquals("selection cleared", ScreenReaderFormatter.describeSelection("abc", 2, 2, PunctuationMode.SOME))
    }

    @Test
    fun scheduler_first_announcement_speaks_immediately_and_queue_advances() {
        val s = SpeechScheduler()
        val first = s.enqueue(Announcement("one", SpeechPriority.NORMAL))
        assertEquals(SpeechDecision.SPEAK_NOW, first.decision)
        val second = s.enqueue(Announcement("two", SpeechPriority.NORMAL))
        assertEquals(SpeechDecision.QUEUED, second.decision)
        assertEquals("two", s.completed()?.text)
        assertNull(s.completed())
    }

    @Test
    fun critical_announcements_preempt_current_speech() {
        val s = SpeechScheduler()
        s.enqueue(Announcement("long paragraph", SpeechPriority.NORMAL))
        val mute = s.enqueue(Announcement("Tobi muted", SpeechPriority.CRITICAL))
        assertEquals(SpeechDecision.SPEAK_NOW, mute.decision)
        assertEquals("Tobi muted", s.current?.text)
    }

    @Test
    fun focus_changes_preempt_normal_reading_but_normal_does_not_preempt_focus() {
        val s = SpeechScheduler()
        s.enqueue(Announcement("reading", SpeechPriority.NORMAL))
        assertEquals(SpeechDecision.SPEAK_NOW, s.enqueue(Announcement("button Save", SpeechPriority.FOCUS)).decision)
        assertEquals(SpeechDecision.QUEUED, s.enqueue(Announcement("more text", SpeechPriority.NORMAL)).decision)
    }

    @Test
    fun burst_duplicate_events_are_collapsed() {
        val s = SpeechScheduler()
        s.enqueue(Announcement("button Save", SpeechPriority.FOCUS, "save-btn"))
        s.completed()
        s.enqueue(Announcement("button Save", SpeechPriority.FOCUS, "save-btn"))
        s.completed()
        val third = s.enqueue(Announcement("button Save", SpeechPriority.FOCUS, "save-btn"))
        assertEquals(SpeechDecision.DROPPED, third.decision)
    }

    @Test
    fun low_priority_chatter_is_dropped_when_busy() {
        val s = SpeechScheduler()
        s.enqueue(Announcement("focus", SpeechPriority.FOCUS))
        s.enqueue(Announcement("text", SpeechPriority.NORMAL))
        val chatter = s.enqueue(Announcement("loading 40 percent", SpeechPriority.LOW))
        assertEquals(SpeechDecision.DROPPED, chatter.decision)
    }

    @Test
    fun navigation_from_unknown_node_starts_at_the_first_element() {
        val links = VirtualNavigator.collect(sampleTree(), NavigationTarget.LINK)
        val result = VirtualNavigator.next(links, "not-present")!!
        assertEquals("l1", result.node.id)
    }

}

/** TA-003: the on/off detection used by Settings must be exact, never a substring guess. */
class TobiScreenServiceListedTest {

    private val component = TobiAccessibilityService.flattenedComponentName("com.lightworldtech.tobiassistant")

    @Test
    fun flattened_component_has_the_form_android_stores() {
        assertEquals(
            "com.lightworldtech.tobiassistant/com.lightworldtech.tobiassistant.screen.TobiAccessibilityService",
            component
        )
    }

    @Test
    fun listed_when_exact_component_is_present() {
        assertTrue(TobiAccessibilityService.isServiceListed(component, component))
        val talkback = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"
        assertTrue(TobiAccessibilityService.isServiceListed("$talkback:$component", component))
        assertTrue(TobiAccessibilityService.isServiceListed("$component:other.pkg/OtherService", component))
    }

    @Test
    fun case_and_whitespace_do_not_matter() {
        assertTrue(
            TobiAccessibilityService.isServiceListed("  " + component.uppercase() + "  ", component)
        )
    }

    @Test
    fun not_listed_for_substrings_other_apps_or_empty_values() {
        assertFalse(TobiAccessibilityService.isServiceListed("com.other.app/com.lightworldtech.tobiassistant.screen.TobiAccessibilityService", component))
        assertFalse(TobiAccessibilityService.isServiceListed("com.lightworldtech.tobiassistant/screen.TobiAccessibilityService", component))
        assertFalse(TobiAccessibilityService.isServiceListed(component + ".Extra", component))
        assertFalse(TobiAccessibilityService.isServiceListed("", component))
        assertFalse(TobiAccessibilityService.isServiceListed(null, component))
        assertFalse(TobiAccessibilityService.isServiceListed(component, ""))
    }
}
