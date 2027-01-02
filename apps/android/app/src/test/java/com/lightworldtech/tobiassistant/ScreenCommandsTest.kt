package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.screen.AppWindow
import com.lightworldtech.tobiassistant.domain.screen.BindingMap
import com.lightworldtech.tobiassistant.domain.screen.NotificationDeduper
import com.lightworldtech.tobiassistant.domain.screen.NotificationPolicy
import com.lightworldtech.tobiassistant.domain.screen.NotificationVerdict
import com.lightworldtech.tobiassistant.domain.screen.PunctuationMode
import com.lightworldtech.tobiassistant.domain.screen.ReviewCursor
import com.lightworldtech.tobiassistant.domain.screen.ReviewGranularity
import com.lightworldtech.tobiassistant.domain.screen.ScreenAction
import com.lightworldtech.tobiassistant.domain.screen.TableCell
import com.lightworldtech.tobiassistant.domain.screen.TableMove
import com.lightworldtech.tobiassistant.domain.screen.TableNavigator
import com.lightworldtech.tobiassistant.domain.screen.WindowList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TA-MASTER-004 P1 — Kotlin twin of ScreenCommandsTests.cs. */
class ReviewCursorTest {
    private val text = "The quick brown fox\r\njumps over\r\n\r\nthe lazy dog."

    @Test
    fun lines_and_paragraphs_are_recognised_with_crlf_as_one_break() {
        assertEquals(4, ReviewCursor.lines(text).size)
        val paragraph = ReviewCursor.unitAt(text, 0, ReviewGranularity.PARAGRAPH)!!
        assertEquals(1, paragraph.index)
        assertEquals(2, paragraph.count)
        assertEquals("The quick brown fox\r\njumps over", paragraph.text)
        assertEquals(1, paragraph.lineIndex)
        assertEquals(4, paragraph.lineCount)
    }

    @Test
    fun words_are_numbered_within_their_line_and_move_without_a_caret() {
        val word = ReviewCursor.unitAt(text, 5, ReviewGranularity.WORD)!!
        assertEquals("quick", word.text)
        assertEquals(2, word.index)
        assertEquals(4, word.count)
        val next = ReviewCursor.move(text, word.start, ReviewGranularity.WORD, forward = true)
        assertEquals("brown", ReviewCursor.unitAt(text, next, ReviewGranularity.WORD)!!.text)
        assertEquals(word.start, ReviewCursor.move(text, next, ReviewGranularity.WORD, forward = false))
        assertEquals("word 2 of 4: quick", ReviewCursor.describe(word, PunctuationMode.SOME))
    }

    @Test
    fun word_review_does_not_cross_lines_and_reports_the_edge_by_staying() {
        val last = ReviewCursor.unitAt(text, text.indexOf("fox"), ReviewGranularity.WORD)!!
        assertEquals(4, last.index)
        assertEquals(last.start, ReviewCursor.move(text, last.start, ReviewGranularity.WORD, forward = true))
        assertEquals(0, ReviewCursor.move(text, 0, ReviewGranularity.WORD, forward = false))
    }

    @Test
    fun line_review_moves_by_line_and_announces_line_numbers() {
        val line = ReviewCursor.unitAt(text, 25, ReviewGranularity.LINE)!!
        assertEquals(2, line.index)
        assertEquals("jumps over", line.text)
        assertEquals("line 2 of 4: jumps over", ReviewCursor.describe(line, PunctuationMode.SOME))
        val third = ReviewCursor.move(text, line.start, ReviewGranularity.LINE, forward = true)
        assertEquals(3, ReviewCursor.unitAt(text, third, ReviewGranularity.LINE)!!.index)
        assertEquals(line.start, ReviewCursor.move(text, third, ReviewGranularity.LINE, forward = false))
        val lastLine = ReviewCursor.unitAt(text, text.length - 1, ReviewGranularity.LINE)!!
        assertEquals(lastLine.start, ReviewCursor.move(text, lastLine.start, ReviewGranularity.LINE, forward = true))
    }

    @Test
    fun character_review_keeps_surrogate_pairs_together_and_names_capitals() {
        val s = "a😀b"
        val emoji = ReviewCursor.unitAt(s, 1, ReviewGranularity.CHARACTER)!!
        assertEquals("😀", emoji.text)
        assertEquals(2, emoji.index)
        assertEquals(1, ReviewCursor.move(s, 0, ReviewGranularity.CHARACTER, forward = true))
        assertEquals(3, ReviewCursor.move(s, 1, ReviewGranularity.CHARACTER, forward = true))
        assertEquals(1, ReviewCursor.move(s, 3, ReviewGranularity.CHARACTER, forward = false))
        assertEquals("capital T", ReviewCursor.describe(ReviewCursor.unitAt("The", 0, ReviewGranularity.CHARACTER)!!, PunctuationMode.SOME))
        assertEquals("space", ReviewCursor.describe(ReviewCursor.unitAt("a b", 1, ReviewGranularity.CHARACTER)!!, PunctuationMode.SOME))
    }

    @Test
    fun paragraph_review_moves_between_paragraphs_only() {
        val first = ReviewCursor.unitAt(text, 10, ReviewGranularity.PARAGRAPH)!!
        val second = ReviewCursor.move(text, first.start, ReviewGranularity.PARAGRAPH, forward = true)
        assertEquals(2, ReviewCursor.unitAt(text, second, ReviewGranularity.PARAGRAPH)!!.index)
        assertEquals(second, ReviewCursor.move(text, second, ReviewGranularity.PARAGRAPH, forward = true))
        assertEquals(first.start, ReviewCursor.move(text, second, ReviewGranularity.PARAGRAPH, forward = false))
        assertTrue(ReviewCursor.describe(ReviewCursor.unitAt(text, second, ReviewGranularity.PARAGRAPH)!!, PunctuationMode.SOME).startsWith("paragraph 2 of 2: the lazy dog"))
    }

    @Test
    fun empty_text_has_no_units_and_edges_are_named() {
        assertNull(ReviewCursor.unitAt("", 0, ReviewGranularity.WORD))
        assertNull(ReviewCursor.unitAt(null, 0, ReviewGranularity.LINE))
        assertEquals(0, ReviewCursor.move(null, 3, ReviewGranularity.WORD, true))
        assertEquals("End of text", ReviewCursor.describeEdge(true, true))
        assertEquals("Start of line", ReviewCursor.describeEdge(false, false))
    }
}

class TableNavigatorTest {
    @Test
    fun cells_move_by_row_and_column_and_stay_at_edges_unless_wrapping() {
        val cell = TableCell(0, 2)
        assertEquals(TableCell(1, 0), TableNavigator.move(cell, 3, 3, TableMove.NEXT_CELL, wrap = true))
        assertEquals(cell, TableNavigator.move(cell, 3, 3, TableMove.NEXT_CELL))
        assertEquals(TableCell(0, 1), TableNavigator.move(cell, 3, 3, TableMove.PREVIOUS_COLUMN))
        assertEquals(TableCell(1, 2), TableNavigator.move(cell, 3, 3, TableMove.NEXT_ROW))
        assertEquals(TableCell(0, 0), TableNavigator.move(TableCell(0, 0), 3, 3, TableMove.PREVIOUS_ROW))
        assertEquals(TableCell(2, 2), TableNavigator.move(TableCell(2, 2), 3, 3, TableMove.NEXT_ROW))
        assertEquals(TableCell(1, 2), TableNavigator.move(TableCell(2, 0), 3, 3, TableMove.PREVIOUS_CELL, wrap = true))
    }

    @Test
    fun merged_cells_are_skipped_by_their_span() {
        assertEquals(TableCell(1, 3), TableNavigator.move(TableCell(1, 1, columnSpan = 2), 4, 4, TableMove.NEXT_COLUMN))
        assertEquals(TableCell(3, 1), TableNavigator.move(TableCell(1, 1, rowSpan = 2), 4, 4, TableMove.NEXT_ROW))
    }

    @Test
    fun cells_are_announced_one_based_with_extents_and_spans() {
        assertEquals("row 2 of 5, column 1 of 3: Amount", TableNavigator.describe(TableCell(1, 0), 5, 3, " Amount "))
        assertEquals("row 1 of 2, column 2 of 2, spanning 2 columns: blank", TableNavigator.describe(TableCell(0, 1, columnSpan = 2), 2, 2, "  "))
        assertEquals("End of row", TableNavigator.describeEdge(TableMove.NEXT_COLUMN))
    }
}

class BindingMapTest {
    @Test
    fun default_gestures_bind_every_control_and_validate() {
        val map = BindingMap.defaultGestures()
        assertTrue(map.validate().isEmpty())
        assertEquals(ScreenAction.NEXT_ITEM, map.actionFor(BindingMap.SWIPE_UP))
        assertEquals(ScreenAction.TOGGLE_MUTE, map.actionFor(BindingMap.SWIPE_LEFT_AND_RIGHT))
        assertEquals(ScreenAction.STOP_SCREEN_READER, map.actionFor(BindingMap.SWIPE_DOWN_AND_UP))
    }

    @Test
    fun emergency_gestures_cannot_be_rebound() {
        val map = BindingMap.defaultGestures()
        assertNotNull(map.bind(BindingMap.SWIPE_LEFT_AND_RIGHT, ScreenAction.NEXT_HEADING))
        assertNotNull(map.bind(BindingMap.SWIPE_DOWN_AND_UP, ScreenAction.READ_ALL))
        assertNotNull(map.bind(BindingMap.DOUBLE_TAP, ScreenAction.STOP_SPEECH))
        assertEquals(ScreenAction.TOGGLE_MUTE, map.actionFor(BindingMap.SWIPE_LEFT_AND_RIGHT))
    }

    @Test
    fun rebinding_swaps_actions_so_no_gesture_loses_its_binding() {
        val map = BindingMap.defaultGestures()
        assertNull(map.bind(BindingMap.SWIPE_UP, ScreenAction.NEXT_HEADING))
        assertEquals(ScreenAction.NEXT_HEADING, map.actionFor(BindingMap.SWIPE_UP))
        assertEquals(ScreenAction.NEXT_ITEM, map.actionFor(BindingMap.SWIPE_RIGHT))
        assertTrue(map.validate().isEmpty())
    }

    @Test
    fun unknown_actions_and_controls_are_refused() {
        val map = BindingMap.defaultGestures()
        assertNotNull(map.bind("Pinch", ScreenAction.NEXT_ITEM))
        assertNotNull(map.bind(BindingMap.SWIPE_UP, ScreenAction.TOGGLE_MUTE))
        assertNotNull(map.bind(BindingMap.SWIPE_UP, ScreenAction.STOP_SCREEN_READER))
        assertNotNull(map.bind(BindingMap.SWIPE_UP, ScreenAction.NONE))
    }

    @Test
    fun saved_maps_round_trip_and_reserved_controls_are_never_loaded_from_user_data() {
        val map = BindingMap.defaultGestures()
        map.bind(BindingMap.SWIPE_LEFT, ScreenAction.READ_ALL)
        val loaded = BindingMap.parse(map.serialize() + ";SwipeLeftAndRight=NEXT_HEADING;Bogus=READ_ALL;SwipeUp=NotAnAction")
        assertEquals(ScreenAction.READ_ALL, loaded.actionFor(BindingMap.SWIPE_LEFT))
        assertEquals(ScreenAction.TOGGLE_MUTE, loaded.actionFor(BindingMap.SWIPE_LEFT_AND_RIGHT))
        assertTrue(loaded.validate().isEmpty())
        assertEquals(ScreenAction.NEXT_ITEM, BindingMap.parse(null).actionFor(BindingMap.SWIPE_UP))
        assertTrue(BindingMap.defaultGestures().serialize().contains("SwipeUp=NEXT_ITEM"))
    }

    private fun assertNotNull(s: String?) = assertTrue(s != null)
}

class NotificationPolicyTest {
    @Test
    fun own_private_and_chatter_notifications_are_not_spoken() {
        assertEquals(NotificationVerdict.OWN_APP, NotificationPolicy.decide("com.tobi", "com.tobi", true, false, "Hi", "there"))
        assertEquals(NotificationVerdict.NOT_PUBLIC, NotificationPolicy.decide("com.mail", "com.tobi", publicOnly = false, isChatter = false, title = "Code", text = "1234"))
        assertEquals(NotificationVerdict.UNIMPORTANT_CATEGORY, NotificationPolicy.decide("com.app", "com.tobi", true, isChatter = true, title = "Syncing", text = null))
        assertEquals(NotificationVerdict.EMPTY, NotificationPolicy.decide("com.app", "com.tobi", true, false, " ", ""))
        assertEquals(NotificationVerdict.ANNOUNCE, NotificationPolicy.decide("com.mail", "com.tobi", true, false, "Mail", "New message"))
        assertEquals(NotificationVerdict.DUPLICATE, NotificationPolicy.decide("com.mail", "com.tobi", true, false, "Mail", "New message") { true })
    }

    @Test
    fun long_text_is_truncated_to_one_line() {
        val longText = "x".repeat(300)
        val t = NotificationPolicy.truncate("Line one\nLine two  spaced\r\n$longText")
        assertEquals(200, t.length - 1)
        assertTrue(t.endsWith("…"))
        assertTrue(t.startsWith("Line one Line two spaced"))
    }

    @Test
    fun identical_notifications_within_ten_seconds_are_duplicates_and_the_memory_is_bounded() {
        var now = 0L
        val deduper = NotificationDeduper { now }
        assertFalse(deduper.isDuplicate("a"))
        assertTrue(deduper.isDuplicate("a"))
        assertFalse(deduper.isDuplicate("b"))
        now = 9_999; assertTrue(deduper.isDuplicate("a"))
        now = 10_000; assertFalse(deduper.isDuplicate("a"))
        repeat(500) { i -> now += 1_000; deduper.isDuplicate("k$i") }
        deduper.clear()
        assertFalse(deduper.isDuplicate("a"))
    }
}

class WindowListTest {
    private val windows = listOf(
        AppWindow("Inbox - Mail", "Mail"), AppWindow("Calculator", "Calculator"),
        AppWindow("Confirm delete", "Tobi", isDialog = true), AppWindow("", "Background")
    )

    @Test
    fun the_list_starts_at_the_focused_window_and_moves_to_its_edges() {
        val list = WindowList()
        assertFalse(list.isOpen)
        list.open(windows, "Calculator")
        assertTrue(list.isOpen)
        assertEquals("Window 1 of 3: Calculator, Calculator", list.describe())
        assertFalse(list.move(false))
        assertEquals("First window", list.describeEdge(false))
        assertTrue(list.move(true))
        assertEquals("Window 2 of 3: Confirm delete, Tobi, dialog", list.describe())
        assertTrue(list.move(true))
        assertEquals("Window 3 of 3: Inbox - Mail, Mail", list.describe())
        assertFalse(list.move(true))
        assertEquals("Last window", list.describeEdge(true))
        assertEquals("3 windows open: Calculator, Confirm delete, Inbox - Mail", list.describeAll())
        list.close()
        assertFalse(list.move(true))
    }

    @Test
    fun empty_and_untitled_lists_are_announced_honestly() {
        val list = WindowList()
        list.open(emptyList(), null)
        assertFalse(list.isOpen)
        assertEquals("No windows are open.", list.describe())
        list.open(listOf(AppWindow("", "Background helper")), null)
        assertFalse(list.isOpen)
        list.open(listOf(AppWindow("", "Notes", isDialog = true)), null)
        assertEquals("Window 1 of 1: Untitled window, Notes, dialog", list.describe())
        assertEquals("1 window open: Untitled window", list.describeAll())
    }
}
