package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.reading.DateRange
import com.lightworldtech.tobiassistant.domain.reading.PageFollowPolicy
import com.lightworldtech.tobiassistant.domain.reading.SidebarState
import com.lightworldtech.tobiassistant.domain.reading.SidebarStates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.SimpleTimeZone
import java.util.TimeZone

/** Kotlin twin of UiPolicyTests.cs (Windows UI corrections). */
class UiPolicyTest {
    private val utc: TimeZone = SimpleTimeZone(0, "UTC")

    @Test
    fun reversed_ranges_are_reported_and_open_or_single_sided_ranges_are_valid() {
        assertNull(DateRange.OPEN.validationError)
        assertFalse(DateRange.OPEN.isSet)
        val reversed = DateRange(DateRange.of(2027, 1, 10), DateRange.of(2027, 1, 2))
        assertFalse(reversed.isValid)
        assertTrue(reversed.validationError!!.contains("before"))
        assertTrue(DateRange(DateRange.of(2027, 1, 2), DateRange.of(2027, 1, 2)).isValid)
        assertTrue(DateRange(DateRange.of(2027, 1, 2), null).isValid)
        assertTrue(DateRange(null, DateRange.of(2027, 1, 2)).isSet)
        val error = DateRange.firstError("Imported" to DateRange.OPEN, "Read on" to reversed)
        assertTrue(error!!.startsWith("Read on:"))
        assertNull(DateRange.firstError("Imported" to DateRange.OPEN))
    }

    @Test
    fun the_end_date_is_inclusive_up_to_the_last_millisecond_of_that_day() {
        val range = DateRange(DateRange.of(2027, 1, 2), DateRange.of(2027, 1, 3))
        fun ms(day: Int, h: Int, m: Int, s: Int) = DateRange.of(2027, 1, day).let { d ->
            val c = java.util.Calendar.getInstance(utc); c.clear(); c.set(2027, 0, day, h, m, s); c.timeInMillis
        }
        assertFalse(range.includes(ms(1, 23, 59, 59), utc))
        assertTrue(range.includes(ms(2, 0, 0, 0), utc))
        assertTrue(range.includes(ms(3, 23, 59, 59), utc))
        assertFalse(range.includes(ms(4, 0, 0, 0), utc))
        assertTrue(DateRange.OPEN.includes(0, utc))
    }

    @Test
    fun query_boundaries_match_the_inclusive_test() {
        val (start, end) = DateRange(DateRange.of(2027, 1, 2), DateRange.of(2027, 1, 3)).toUnixRange(utc)
        val lastMoment = java.util.Calendar.getInstance(utc).apply { clear(); set(2027, 0, 3, 23, 59, 59); set(java.util.Calendar.MILLISECOND, 999) }.timeInMillis
        assertEquals(java.util.Calendar.getInstance(utc).apply { clear(); set(2027, 0, 2, 0, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis, start)
        assertTrue(end!! >= lastMoment)
        assertTrue(end < lastMoment + 1000)
        assertNull(DateRange(null, DateRange.of(2027, 1, 3)).toUnixRange(utc).first)
        assertEquals("10 Jan 2027", DateRange.format(20270110))
    }

    @Test
    fun with_follow_on_the_viewed_page_follows_the_reading_page() {
        val policy = PageFollowPolicy(readingPage = 0)
        val (page, changed) = policy.onReadingPageChanged(1, 5)
        assertEquals(1, page); assertTrue(changed)
        assertEquals(1, policy.viewedPage); assertFalse(policy.isDetached)
        assertFalse(policy.onReadingPageChanged(1, 5).second)
        assertEquals("Page 2 of 5", PageFollowPolicy.describe(policy.viewedPage, policy.readingPage, 5, policy.isDetached))
    }

    @Test
    fun manual_browsing_detaches_the_view_and_reading_does_not_pull_it_back() {
        val policy = PageFollowPolicy(readingPage = 1)
        assertEquals(0, policy.onUserBrowsed(0, 5))
        assertTrue(policy.isDetached)
        val (page, changed) = policy.onReadingPageChanged(2, 5)
        assertEquals(0, page); assertFalse(changed)
        assertEquals(2, policy.readingPage)
        assertEquals("Viewing page 1 of 5 — reading is on page 3", PageFollowPolicy.describe(policy.viewedPage, policy.readingPage, 5, true))
    }

    @Test
    fun reading_coming_back_to_the_viewed_page_reattaches_the_view() {
        val policy = PageFollowPolicy(readingPage = 3)
        policy.onUserBrowsed(2, 5)
        assertTrue(policy.isDetached)
        val (page, changed) = policy.onReadingPageChanged(2, 5)
        assertEquals(2, page); assertFalse(changed)
        assertFalse(policy.isDetached)
        assertEquals(4, policy.onReadingPageChanged(4, 5).first)
    }

    @Test
    fun browsing_to_the_reading_page_itself_reattaches_the_view() {
        val policy = PageFollowPolicy(readingPage = 1)
        policy.onUserBrowsed(0, 5)
        assertTrue(policy.isDetached)
        policy.onUserBrowsed(1, 5)
        assertFalse(policy.isDetached)
        assertEquals(3, policy.onReadingPageChanged(3, 5).first)
    }

    @Test
    fun return_to_position_and_enabling_follow_go_back_to_the_reading_page() {
        val policy = PageFollowPolicy(readingPage = 0)
        policy.onUserBrowsed(4, 5)
        policy.onReadingPageChanged(2, 5)
        assertEquals(2, policy.returnToReading())
        assertFalse(policy.isDetached)
        policy.onUserBrowsed(0, 5)
        assertEquals(2, policy.returnToReading())
        assertEquals(2, policy.viewedPage)
    }

    @Test
    fun with_follow_off_reading_never_changes_the_viewed_page() {
        val policy = PageFollowPolicy(readingPage = 0)
        policy.setFollow(false)
        assertEquals(0, policy.onReadingPageChanged(3, 5).first)
        assertFalse(policy.isDetached)
        policy.setFollow(true)
        assertEquals(3, policy.viewedPage)
        assertEquals(4, policy.onReadingPageChanged(4, 5).first)
    }

    @Test
    fun pages_are_clamped_to_the_document() {
        val policy = PageFollowPolicy(0)
        assertEquals(2, policy.onUserBrowsed(99, 3))
        assertEquals(0, policy.onUserBrowsed(-5, 3))
        assertEquals(2, policy.onReadingPageChanged(99, 3).first)
        assertEquals(0, PageFollowPolicy(0).onReadingPageChanged(0, 0).first)
    }

    @Test
    fun the_toggle_cycles_through_three_states_and_the_choice_survives_a_restart() {
        assertEquals(SidebarState.COMPACT, SidebarStates.next(SidebarState.EXPANDED))
        assertEquals(SidebarState.HIDDEN, SidebarStates.next(SidebarState.COMPACT))
        assertEquals(SidebarState.EXPANDED, SidebarStates.next(SidebarState.HIDDEN))
        assertEquals(SidebarState.COMPACT, SidebarStates.parse("Compact"))
        assertEquals(SidebarState.HIDDEN, SidebarStates.parse("Hidden"))
        assertEquals(SidebarState.EXPANDED, SidebarStates.parse(null))
        assertEquals(SidebarState.EXPANDED, SidebarStates.parse("bogus"))
        assertTrue(SidebarStates.announce(SidebarState.HIDDEN).contains("Control B"))
    }
}
