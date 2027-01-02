namespace TobiAssistant.Core.Reading;

// ======================================================================
// TA-MASTER-004 Windows UI corrections — platform-neutral decisions behind
// the document-list date filters (inclusive ranges, validation) and the
// reader's Original view (which page is shown while speech moves on).
// ======================================================================

/// <summary>One date-range filter (imported / last opened / actually read).</summary>
public sealed record DateRange(DateOnly? From, DateOnly? To)
{
    public static readonly DateRange Open = new(null, null);

    /// <summary>Null when the range is usable, otherwise a message for the user.</summary>
    public string? ValidationError =>
        From is { } from && To is { } to && from > to
            ? $"The “to” date ({to.ToString("d MMM yyyy")}) is before the “from” date ({from.ToString("d MMM yyyy")})."
            : null;

    public bool IsValid => ValidationError == null;
    public bool IsSet => From != null || To != null;

    /// <summary>Inclusive test: a timestamp on the "to" date at 23:59:59.999 still matches.</summary>
    public bool Includes(long unixMs, TimeZoneInfo zone)
    {
        var local = DateOnly.FromDateTime(TimeZoneInfo.ConvertTime(DateTimeOffset.FromUnixTimeMilliseconds(unixMs), zone).DateTime);
        if (From is { } from && local < from) return false;
        if (To is { } to && local > to) return false;
        return true;
    }

    /// <summary>Boundaries in Unix milliseconds for a repository query; both inclusive.</summary>
    public (long? StartMs, long? EndMs) ToUnixRange(TimeZoneInfo zone)
    {
        long? start = From is { } f ? new DateTimeOffset(TimeZoneInfo.ConvertTimeToUtc(f.ToDateTime(TimeOnly.MinValue), zone)).ToUnixTimeMilliseconds() : null;
        long? end = To is { } t ? new DateTimeOffset(TimeZoneInfo.ConvertTimeToUtc(t.ToDateTime(TimeOnly.MaxValue), zone)).ToUnixTimeMilliseconds() : null;
        return (start, end);
    }
}

/// <summary>Validates the three date filters together and reports the first problem.</summary>
public static class DateFilterValidation
{
    public static string? FirstError(params (string Label, DateRange Range)[] ranges)
    {
        foreach (var (label, range) in ranges)
            if (range.ValidationError is { } error) return $"{label}: {error}";
        return null;
    }
}

/// <summary>
/// Which page the reader shows in Original view while speech moves through the document.
/// Two positions exist and must never be confused: the page being READ (where the spoken
/// sentence is) and the page being VIEWED (what the user is looking at). With "Follow
/// reading" on, the viewed page follows the read page. As soon as the user browses pages
/// by hand, the view is detached from the reading position and stays where the user put
/// it — clearly announced — until the user returns to the reading position.
/// </summary>
public sealed class PageFollowPolicy
{
    public int ReadingPage { get; private set; }
    public int ViewedPage { get; private set; }
    /// <summary>False while the view shows the reading page; true after manual browsing.</summary>
    public bool IsDetached => _detached;
    public bool FollowEnabled { get; private set; } = true;
    private bool _detached;

    public PageFollowPolicy(int readingPage = 0) { ReadingPage = ViewedPage = readingPage; }

    /// <summary>Speech moved to another page (or a skip moved the reading position).</summary>
    /// <returns>The page to show now, and whether the view has to change.</returns>
    public (int Page, bool Changed) OnReadingPageChanged(int page, int pageCount)
    {
        var clamped = Math.Clamp(page, 0, Math.Max(0, pageCount - 1));
        ReadingPage = clamped;
        if (FollowEnabled && !_detached)
        {
            var changed = ViewedPage != clamped;
            ViewedPage = clamped;
            return (ViewedPage, changed);
        }
        // Detached, but the reading has come back to the page the user is looking at:
        // the view shows the reading page again, so following resumes from here.
        if (FollowEnabled && ViewedPage == clamped) _detached = false;
        return (ViewedPage, false);
    }

    /// <summary>The user moved the Original view by hand (previous / next page).</summary>
    public int OnUserBrowsed(int page, int pageCount)
    {
        ViewedPage = Math.Clamp(page, 0, Math.Max(0, pageCount - 1));
        _detached = ViewedPage != ReadingPage;
        return ViewedPage;
    }

    /// <summary>"Return to position": the view goes back to the reading page and follows again.</summary>
    public int ReturnToReading()
    {
        _detached = false;
        ViewedPage = ReadingPage;
        return ViewedPage;
    }

    /// <summary>Follow switched on or off. Switching on returns to the reading page.</summary>
    public void SetFollow(bool enabled)
    {
        FollowEnabled = enabled;
        if (enabled) ReturnToReading();
    }

    /// <summary>Text for the page indicator: "Page 1 — reading is on page 2" when detached.</summary>
    public static string Describe(int viewedPage, int readingPage, int pageCount, bool detached) =>
        detached
            ? $"Viewing page {viewedPage + 1} of {pageCount} — reading is on page {readingPage + 1}"
            : $"Page {viewedPage + 1} of {pageCount}";
}

/// <summary>Navigation sidebar width states (Windows shell).</summary>
public enum SidebarState
{
    Expanded,
    /// <summary>Narrow rail: short labels, full accessible names.</summary>
    Compact,
    /// <summary>Not shown; the toggle in the status bar and its shortcut bring it back.</summary>
    Hidden,
}

public static class SidebarStates
{
    public const string SettingKey = "SidebarState";

    public static SidebarState Parse(string? saved) => saved switch
    {
        nameof(SidebarState.Compact) => SidebarState.Compact,
        nameof(SidebarState.Hidden) => SidebarState.Hidden,
        _ => SidebarState.Expanded
    };

    /// <summary>The toggle cycles expanded → compact → hidden → expanded.</summary>
    public static SidebarState Next(SidebarState state) => state switch
    {
        SidebarState.Expanded => SidebarState.Compact,
        SidebarState.Compact => SidebarState.Hidden,
        _ => SidebarState.Expanded
    };

    public static string Name(SidebarState state) => state.ToString();

    /// <summary>Spoken / status announcement for a state.</summary>
    public static string Announce(SidebarState state) => state switch
    {
        SidebarState.Expanded => "Navigation expanded.",
        SidebarState.Compact => "Navigation compact.",
        _ => "Navigation hidden. Press Control B to show it again."
    };
}
