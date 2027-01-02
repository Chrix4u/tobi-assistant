package com.lightworldtech.tobiassistant.domain.reading

import java.util.Calendar
import java.util.TimeZone

/**
 * One date-range filter (imported / last opened / actually read). Twin of DateRange.cs.
 * Dates are plain calendar day numbers "yyyyMMdd" (e.g. 20270102), which compare like dates
 * and need no java.time (the app supports Android 7.0 / API 24, below java.time's API 26).
 */
data class DateRange(val from: Int?, val to: Int?) {
    /** Null when the range is usable, otherwise a message for the user. */
    val validationError: String?
        get() = if (from != null && to != null && from > to)
            "The “to” date (${format(to)}) is before the “from” date (${format(from)})."
        else null

    val isValid: Boolean get() = validationError == null
    val isSet: Boolean get() = from != null || to != null

    /** Inclusive test: a timestamp on the "to" date at 23:59:59.999 still matches. */
    fun includes(unixMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        val local = dayOf(unixMs, zone)
        if (from != null && local < from) return false
        if (to != null && local > to) return false
        return true
    }

    /** Boundaries in Unix milliseconds for a repository query; both inclusive. */
    fun toUnixRange(zone: TimeZone = TimeZone.getDefault()): Pair<Long?, Long?> = Pair(
        from?.let { startOfDay(it, zone) },
        to?.let { endOfDay(it, zone) }
    )

    companion object {
        val OPEN = DateRange(null, null)

        /** "20270102" → "2 Jan 2027" */
        fun format(day: Int): String {
            val (y, m, d) = parts(day)
            val months = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
            return "$d ${months[m - 1]} $y"
        }

        fun of(year: Int, month: Int, day: Int): Int = year * 10000 + month * 100 + day

        /** The calendar day (yyyyMMdd) of a timestamp in [zone]. */
        fun dayOf(unixMs: Long, zone: TimeZone): Int {
            val calendar = Calendar.getInstance(zone)
            calendar.timeInMillis = unixMs
            return of(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH))
        }

        fun firstError(vararg ranges: Pair<String, DateRange>): String? =
            ranges.firstNotNullOfOrNull { (label, range) -> range.validationError?.let { "$label: $it" } }

        private fun parts(day: Int): Triple<Int, Int, Int> = Triple(day / 10000, day / 100 % 100, day % 100)

        private fun startOfDay(day: Int, zone: TimeZone): Long = at(day, zone, hour = 0, minute = 0, second = 0, millis = 0)

        private fun endOfDay(day: Int, zone: TimeZone): Long = at(day, zone, hour = 23, minute = 59, second = 59, millis = 999)

        private fun at(day: Int, zone: TimeZone, hour: Int, minute: Int, second: Int, millis: Int): Long {
            val (y, m, d) = parts(day)
            val calendar = Calendar.getInstance(zone)
            calendar.clear()
            calendar.set(y, m - 1, d, hour, minute, second)
            calendar.set(Calendar.MILLISECOND, millis)
            return calendar.timeInMillis
        }
    }
}

/**
 * Which page the reader shows in Original view while speech moves through the document
 * (twin of PageFollowPolicy.cs). The page being READ and the page being VIEWED are never
 * confused: with follow on the view follows the reading page; manual browsing detaches it
 * until the user returns to the reading position.
 */
class PageFollowPolicy(readingPage: Int = 0) {
    var readingPage: Int = readingPage; private set
    var viewedPage: Int = readingPage; private set
    val isDetached: Boolean get() = detached
    var followEnabled: Boolean = true; private set
    private var detached = false

    /** Speech moved to another page (or a skip moved the reading position): (page to show, changed). */
    fun onReadingPageChanged(page: Int, pageCount: Int): Pair<Int, Boolean> {
        val clamped = page.coerceIn(0, maxOf(0, pageCount - 1))
        readingPage = clamped
        if (followEnabled && !detached) {
            val changed = viewedPage != clamped
            viewedPage = clamped
            return viewedPage to changed
        }
        // Detached, but the reading has come back to the page the user is looking at: following resumes.
        if (followEnabled && viewedPage == clamped) detached = false
        return viewedPage to false
    }

    /** The user moved the Original view by hand (previous / next page). */
    fun onUserBrowsed(page: Int, pageCount: Int): Int {
        viewedPage = page.coerceIn(0, maxOf(0, pageCount - 1))
        detached = viewedPage != readingPage
        return viewedPage
    }

    /** "Return to position": the view goes back to the reading page and follows again. */
    fun returnToReading(): Int { detached = false; viewedPage = readingPage; return viewedPage }

    /** Follow switched on or off. Switching on returns to the reading page. */
    fun setFollow(enabled: Boolean) { followEnabled = enabled; if (enabled) returnToReading() }

    companion object {
        fun describe(viewedPage: Int, readingPage: Int, pageCount: Int, detached: Boolean): String =
            if (detached) "Viewing page ${viewedPage + 1} of $pageCount — reading is on page ${readingPage + 1}"
            else "Page ${viewedPage + 1} of $pageCount"
    }
}

/** Navigation sidebar width states (Windows shell) — kept for parity with SidebarState.cs. */
enum class SidebarState { EXPANDED, COMPACT, HIDDEN }

object SidebarStates {
    fun next(state: SidebarState): SidebarState = when (state) {
        SidebarState.EXPANDED -> SidebarState.COMPACT
        SidebarState.COMPACT -> SidebarState.HIDDEN
        else -> SidebarState.EXPANDED
    }

    fun parse(saved: String?): SidebarState = when (saved) {
        "Compact" -> SidebarState.COMPACT
        "Hidden" -> SidebarState.HIDDEN
        else -> SidebarState.EXPANDED
    }

    fun announce(state: SidebarState): String = when (state) {
        SidebarState.EXPANDED -> "Navigation expanded."
        SidebarState.COMPACT -> "Navigation compact."
        else -> "Navigation hidden. Press Control B to show it again."
    }
}
