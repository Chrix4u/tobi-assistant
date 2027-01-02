package com.lightworldtech.tobiassistant.domain.reading

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One date-range filter (imported / last opened / actually read). Twin of DateRange.cs. */
data class DateRange(val from: LocalDate?, val to: LocalDate?) {
    /** Null when the range is usable, otherwise a message for the user. */
    val validationError: String?
        get() = if (from != null && to != null && from.isAfter(to))
            "The “to” date ($to) is before the “from” date ($from)."
        else null

    val isValid: Boolean get() = validationError == null
    val isSet: Boolean get() = from != null || to != null

    /** Inclusive test: a timestamp on the "to" date at 23:59:59.999 still matches. */
    fun includes(unixMs: Long, zone: ZoneId): Boolean {
        val local = Instant.ofEpochMilli(unixMs).atZone(zone).toLocalDate()
        if (from != null && local.isBefore(from)) return false
        if (to != null && local.isAfter(to)) return false
        return true
    }

    /** Boundaries in Unix milliseconds for a repository query; both inclusive. */
    fun toUnixRange(zone: ZoneId): Pair<Long?, Long?> = Pair(
        from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(),
        to?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1)
    )

    companion object {
        val OPEN = DateRange(null, null)
        fun firstError(vararg ranges: Pair<String, DateRange>): String? =
            ranges.firstNotNullOfOrNull { (label, range) -> range.validationError?.let { "$label: $it" } }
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
