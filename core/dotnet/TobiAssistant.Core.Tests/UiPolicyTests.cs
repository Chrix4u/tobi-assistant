using System.Globalization;
using Xunit;
using TobiAssistant.Core.Reading;

namespace TobiAssistant.Core.Tests;

/// <summary>Windows UI corrections: date filters (inclusive ranges, validation) and Original-view page following.</summary>
public class DateRangeTests
{
    private static readonly TimeZoneInfo Utc = TimeZoneInfo.Utc;

    [Fact]
    public void Reversed_ranges_are_reported_and_open_or_single_sided_ranges_are_valid()
    {
        Assert.Null(DateRange.Open.ValidationError);
        Assert.True(DateRange.Open.IsSet == false);
        var reversed = new DateRange(new DateOnly(2027, 1, 10), new DateOnly(2027, 1, 2));
        Assert.False(reversed.IsValid);
        Assert.Contains("before", reversed.ValidationError);
        // The message is read aloud and shown in the error line: both dates appear, with no stray spacing
        // (the first Windows render showed "( 2 Jan 2027)" because the format string kept a leading space).
        var previousCulture = CultureInfo.CurrentCulture;
        try
        {
            CultureInfo.CurrentCulture = new CultureInfo("en-GB");
            Assert.Equal("The “to” date (2 Jan 2027) is before the “from” date (10 Jan 2027).", reversed.ValidationError);
            CultureInfo.CurrentCulture = new CultureInfo("fr-FR");
            Assert.Contains("2 janv. 2027", reversed.ValidationError);   // the user's own date format, in every culture
        }
        finally { CultureInfo.CurrentCulture = previousCulture; }
        Assert.DoesNotContain("  ", reversed.ValidationError);
        Assert.True(new DateRange(new DateOnly(2027, 1, 2), new DateOnly(2027, 1, 2)).IsValid);   // same day is a valid one-day range
        Assert.True(new DateRange(new DateOnly(2027, 1, 2), null).IsValid);
        Assert.True(new DateRange(null, new DateOnly(2027, 1, 2)).IsSet);

        var error = DateFilterValidation.FirstError(("Imported", DateRange.Open), ("Read on", reversed));
        Assert.StartsWith("Read on:", error);
        Assert.Null(DateFilterValidation.FirstError(("Imported", DateRange.Open)));
    }

    [Fact]
    public void The_end_date_is_inclusive_up_to_the_last_millisecond_of_that_day()
    {
        var range = new DateRange(new DateOnly(2027, 1, 2), new DateOnly(2027, 1, 3));
        long Ms(int day, int h, int m, int s) => new DateTimeOffset(2027, 1, day, h, m, s, TimeSpan.Zero).ToUnixTimeMilliseconds();
        Assert.False(range.Includes(Ms(1, 23, 59, 59), Utc));
        Assert.True(range.Includes(Ms(2, 0, 0, 0), Utc));
        Assert.True(range.Includes(Ms(3, 23, 59, 59), Utc));
        Assert.False(range.Includes(Ms(4, 0, 0, 0), Utc));
        Assert.True(DateRange.Open.Includes(0, Utc));
    }

    [Fact]
    public void Query_boundaries_match_the_inclusive_test()
    {
        var zone = TimeZoneInfo.CreateCustomTimeZone("Ghana-fixed", TimeSpan.FromHours(0), "Ghana", "Ghana");
        var (start, end) = new DateRange(new DateOnly(2027, 1, 2), new DateOnly(2027, 1, 3)).ToUnixRange(zone);
        var lastMoment = new DateTimeOffset(2027, 1, 3, 23, 59, 59, 999, TimeSpan.Zero).ToUnixTimeMilliseconds();
        Assert.Equal(new DateTimeOffset(2027, 1, 2, 0, 0, 0, TimeSpan.Zero).ToUnixTimeMilliseconds(), start);
        Assert.True(end >= lastMoment, "a document read at 23:59:59.999 on the end date must match");
        Assert.True(end < lastMoment + 1000, "and nothing from the next day must match");
        Assert.Null(new DateRange(null, new DateOnly(2027, 1, 3)).ToUnixRange(zone).StartMs);
    }
}

public class PageFollowPolicyTests
{
    [Fact]
    public void With_follow_on_the_viewed_page_follows_the_reading_page()
    {
        var policy = new PageFollowPolicy(readingPage: 0);
        var (page, changed) = policy.OnReadingPageChanged(1, 5);
        Assert.Equal(1, page);
        Assert.True(changed);
        Assert.Equal(1, policy.ViewedPage);
        Assert.False(policy.IsDetached);
        Assert.False(policy.OnReadingPageChanged(1, 5).Changed);                 // same page: nothing to re-render
        Assert.Equal("Page 2 of 5", PageFollowPolicy.Describe(policy.ViewedPage, policy.ReadingPage, 5, policy.IsDetached));
    }

    [Fact]
    public void Manual_browsing_detaches_the_view_and_reading_does_not_pull_it_back()
    {
        var policy = new PageFollowPolicy(readingPage: 1);      // reading on page 2, view on page 2
        Assert.Equal(0, policy.OnUserBrowsed(0, 5));              // the user steps back to page 1
        Assert.True(policy.IsDetached);
        var (page, changed) = policy.OnReadingPageChanged(2, 5); // speech moves on to page 3
        Assert.Equal(0, page);                                    // the view stays on page 1
        Assert.False(changed);
        Assert.Equal(2, policy.ReadingPage);
        Assert.Equal("Viewing page 1 of 5 — reading is on page 3", PageFollowPolicy.Describe(policy.ViewedPage, policy.ReadingPage, 5, true));
    }

    [Fact]
    public void Reading_coming_back_to_the_viewed_page_reattaches_the_view()
    {
        var policy = new PageFollowPolicy(readingPage: 3);
        policy.OnUserBrowsed(2, 5);                               // user looks at page 3 while reading is on page 4
        Assert.True(policy.IsDetached);
        var (page, changed) = policy.OnReadingPageChanged(2, 5);  // the reading returns to page 3
        Assert.Equal(2, page);
        Assert.False(changed);                                    // nothing to re-render: that page is already shown
        Assert.False(policy.IsDetached);
        Assert.Equal(4, policy.OnReadingPageChanged(4, 5).Page);  // and following resumes
    }

    [Fact]
    public void Browsing_to_the_reading_page_itself_reattaches_the_view()
    {
        var policy = new PageFollowPolicy(readingPage: 1);
        policy.OnUserBrowsed(0, 5);
        Assert.True(policy.IsDetached);
        policy.OnUserBrowsed(1, 5);                               // back on the page being read
        Assert.False(policy.IsDetached);
        Assert.Equal(3, policy.OnReadingPageChanged(3, 5).Page);  // following again
    }

    [Fact]
    public void Return_to_position_and_enabling_follow_go_back_to_the_reading_page()
    {
        var policy = new PageFollowPolicy(readingPage: 0);
        policy.OnUserBrowsed(4, 5);
        policy.OnReadingPageChanged(2, 5);
        Assert.Equal(2, policy.ReturnToReading());
        Assert.False(policy.IsDetached);

        policy.OnUserBrowsed(0, 5);
        Assert.Equal(2, policy.ReturnToReading());
        Assert.Equal(2, policy.ViewedPage);
    }

    [Fact]
    public void With_follow_off_reading_never_changes_the_viewed_page()
    {
        var policy = new PageFollowPolicy(readingPage: 0);
        policy.SetFollow(false);
        Assert.Equal(0, policy.OnReadingPageChanged(3, 5).Page);
        Assert.False(policy.IsDetached);                           // not detached: simply not following
        policy.SetFollow(true);                                    // switching follow on recentres
        Assert.Equal(3, policy.ViewedPage);
        Assert.Equal(4, policy.OnReadingPageChanged(4, 5).Page);               // and follows again
    }

    [Fact]
    public void Pages_are_clamped_to_the_document()
    {
        var policy = new PageFollowPolicy(0);
        Assert.Equal(2, policy.OnUserBrowsed(99, 3));
        Assert.Equal(0, policy.OnUserBrowsed(-5, 3));
        Assert.Equal(2, policy.OnReadingPageChanged(99, 3).Page);
        Assert.Equal(0, new PageFollowPolicy(0).OnReadingPageChanged(0, 0).Page);
    }
}

public class SidebarStateTests
{
    [Fact]
    public void The_toggle_cycles_through_three_states_and_the_choice_survives_a_restart()
    {
        Assert.Equal(SidebarState.Compact, SidebarStates.Next(SidebarState.Expanded));
        Assert.Equal(SidebarState.Hidden, SidebarStates.Next(SidebarState.Compact));
        Assert.Equal(SidebarState.Expanded, SidebarStates.Next(SidebarState.Hidden));
        Assert.Equal(SidebarState.Compact, SidebarStates.Parse("Compact"));
        Assert.Equal(SidebarState.Hidden, SidebarStates.Parse("Hidden"));
        Assert.Equal(SidebarState.Expanded, SidebarStates.Parse(null));
        Assert.Equal(SidebarState.Expanded, SidebarStates.Parse("bogus"));
        Assert.Contains("Control B", SidebarStates.Announce(SidebarState.Hidden));
        Assert.Equal("Hidden", SidebarStates.Name(SidebarState.Hidden));
    }
}
