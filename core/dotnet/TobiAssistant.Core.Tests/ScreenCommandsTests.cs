using Xunit;
using TobiAssistant.Core.Screen;

namespace TobiAssistant.Core.Tests;

/// <summary>TA-MASTER-004 P1: review cursor, table navigation, command bindings, notification policy, window list.</summary>
public class ReviewCursorTests
{
    private const string Text = "The quick brown fox\r\njumps over\r\n\r\nthe lazy dog.";

    [Fact]
    public void Lines_and_paragraphs_are_recognised_with_crlf_as_one_break()
    {
        Assert.Equal(4, ReviewCursor.Lines(Text).Count);
        var paragraph = ReviewCursor.UnitAt(Text, 0, ReviewGranularity.Paragraph)!;
        Assert.Equal(1, paragraph.Index);
        Assert.Equal(2, paragraph.Count);
        Assert.Equal("The quick brown fox\r\njumps over", paragraph.Text);
        Assert.Equal(1, paragraph.LineIndex);
        Assert.Equal(4, paragraph.LineCount);
    }

    [Fact]
    public void Words_are_numbered_within_their_line_and_move_without_a_caret()
    {
        var word = ReviewCursor.UnitAt(Text, 5, ReviewGranularity.Word)!;      // "quick"
        Assert.Equal("quick", word.Text);
        Assert.Equal(2, word.Index);
        Assert.Equal(4, word.Count);
        var next = ReviewCursor.Move(Text, word.Start, ReviewGranularity.Word, forward: true);
        Assert.Equal("brown", ReviewCursor.UnitAt(Text, next, ReviewGranularity.Word)!.Text);
        var back = ReviewCursor.Move(Text, next, ReviewGranularity.Word, forward: false);
        Assert.Equal(word.Start, back);
        Assert.Equal("word 2 of 4: quick", ReviewCursor.Describe(word, PunctuationMode.Some));
    }

    [Fact]
    public void Word_review_does_not_cross_lines_and_reports_the_edge_by_staying()
    {
        var last = ReviewCursor.UnitAt(Text, Text.IndexOf("fox", StringComparison.Ordinal), ReviewGranularity.Word)!;
        Assert.Equal(4, last.Index);
        Assert.Equal(last.Start, ReviewCursor.Move(Text, last.Start, ReviewGranularity.Word, forward: true));
        Assert.Equal(ReviewCursor.Move(Text, 0, ReviewGranularity.Word, forward: false), 0);
    }

    [Fact]
    public void Line_review_moves_by_line_and_announces_line_numbers()
    {
        var line = ReviewCursor.UnitAt(Text, 25, ReviewGranularity.Line)!;
        Assert.Equal(2, line.Index);
        Assert.Equal("jumps over", line.Text);
        Assert.Equal("line 2 of 4: jumps over", ReviewCursor.Describe(line, PunctuationMode.Some));
        var third = ReviewCursor.Move(Text, line.Start, ReviewGranularity.Line, forward: true);
        Assert.Equal(3, ReviewCursor.UnitAt(Text, third, ReviewGranularity.Line)!.Index);
        Assert.Equal(line.Start, ReviewCursor.Move(Text, third, ReviewGranularity.Line, forward: false));
        var lastLine = ReviewCursor.UnitAt(Text, Text.Length - 1, ReviewGranularity.Line)!;
        Assert.Equal(lastLine.Start, ReviewCursor.Move(Text, lastLine.Start, ReviewGranularity.Line, forward: true));
    }

    [Fact]
    public void Character_review_keeps_surrogate_pairs_together_and_names_capitals()
    {
        const string s = "a😀b";
        var emoji = ReviewCursor.UnitAt(s, 1, ReviewGranularity.Character)!;
        Assert.Equal("😀", emoji.Text);
        Assert.Equal(2, emoji.Index);                                           // second character of the line
        Assert.Equal(1, ReviewCursor.Move(s, 0, ReviewGranularity.Character, forward: true));
        Assert.Equal(3, ReviewCursor.Move(s, 1, ReviewGranularity.Character, forward: true));   // the pair is one unit
        Assert.Equal(1, ReviewCursor.Move(s, 3, ReviewGranularity.Character, forward: false));
        Assert.Equal("capital T", ReviewCursor.Describe(ReviewCursor.UnitAt("The", 0, ReviewGranularity.Character)!, PunctuationMode.Some));
        Assert.Equal("space", ReviewCursor.Describe(ReviewCursor.UnitAt("a b", 1, ReviewGranularity.Character)!, PunctuationMode.Some));
    }

    [Fact]
    public void Paragraph_review_moves_between_paragraphs_only()
    {
        var first = ReviewCursor.UnitAt(Text, 10, ReviewGranularity.Paragraph)!;
        var second = ReviewCursor.Move(Text, first.Start, ReviewGranularity.Paragraph, forward: true);
        Assert.Equal(2, ReviewCursor.UnitAt(Text, second, ReviewGranularity.Paragraph)!.Index);
        Assert.Equal(second, ReviewCursor.Move(Text, second, ReviewGranularity.Paragraph, forward: true));   // end of text: stays
        Assert.Equal(first.Start, ReviewCursor.Move(Text, second, ReviewGranularity.Paragraph, forward: false));
        Assert.StartsWith("paragraph 2 of 2: the lazy dog", ReviewCursor.Describe(ReviewCursor.UnitAt(Text, second, ReviewGranularity.Paragraph)!, PunctuationMode.Some));
    }

    [Fact]
    public void Empty_text_has_no_units_and_edges_are_named()
    {
        Assert.Null(ReviewCursor.UnitAt("", 0, ReviewGranularity.Word));
        Assert.Null(ReviewCursor.UnitAt(null, 0, ReviewGranularity.Line));
        Assert.Equal(0, ReviewCursor.Move(null, 3, ReviewGranularity.Word, true));
        Assert.Equal("End of text", ReviewCursor.DescribeEdge(true, true));
        Assert.Equal("Start of line", ReviewCursor.DescribeEdge(false, false));
    }
}

public class TableNavigatorTests
{
    [Fact]
    public void Cells_move_by_row_and_column_and_stay_at_edges_unless_wrapping()
    {
        var cell = new TableCell(0, 2);
        Assert.Equal(new TableCell(1, 0), TableNavigator.Move(cell, 3, 3, TableMove.NextCell, wrap: true));
        Assert.Equal(cell, TableNavigator.Move(cell, 3, 3, TableMove.NextCell));                 // end of row: stays
        Assert.Equal(new TableCell(0, 1), TableNavigator.Move(cell, 3, 3, TableMove.PreviousColumn));
        Assert.Equal(new TableCell(1, 2), TableNavigator.Move(cell, 3, 3, TableMove.NextRow));
        Assert.Equal(new TableCell(0, 0), TableNavigator.Move(new TableCell(0, 0), 3, 3, TableMove.PreviousRow));   // top: stays
        Assert.Equal(new TableCell(2, 2), TableNavigator.Move(new TableCell(2, 2), 3, 3, TableMove.NextRow));      // bottom: stays
        Assert.Equal(new TableCell(1, 2), TableNavigator.Move(new TableCell(2, 0), 3, 3, TableMove.PreviousCell, wrap: true));
    }

    [Fact]
    public void Merged_cells_are_skipped_by_their_span()
    {
        var merged = new TableCell(1, 1, ColumnSpan: 2);
        Assert.Equal(new TableCell(1, 3), TableNavigator.Move(merged, 4, 4, TableMove.NextColumn));
        Assert.Equal(new TableCell(3, 1), TableNavigator.Move(new TableCell(1, 1, RowSpan: 2), 4, 4, TableMove.NextRow));
    }

    [Fact]
    public void Cells_are_announced_one_based_with_extents_and_spans()
    {
        Assert.Equal("row 2 of 5, column 1 of 3: Amount", TableNavigator.Describe(new TableCell(1, 0), 5, 3, " Amount "));
        Assert.Equal("row 1 of 2, column 2 of 2, spanning 2 columns: blank", TableNavigator.Describe(new TableCell(0, 1, ColumnSpan: 2), 2, 2, "  "));
        Assert.Equal("End of row", TableNavigator.DescribeEdge(TableMove.NextColumn));
    }
}

public class BindingMapTests
{
    [Fact]
    public void Default_gestures_bind_every_control_and_validate()
    {
        var map = BindingMap.DefaultGestures();
        Assert.Empty(map.Validate());
        Assert.Equal(ScreenAction.NextItem, map.ActionFor(BindingMap.GestureSwipeUp));
        Assert.Equal(ScreenAction.ToggleMute, map.ActionFor(BindingMap.GestureSwipeLeftAndRight));
        Assert.Equal(ScreenAction.StopScreenReader, map.ActionFor(BindingMap.GestureSwipeDownAndUp));
    }

    [Fact]
    public void Emergency_gestures_cannot_be_rebound()
    {
        var map = BindingMap.DefaultGestures();
        Assert.NotNull(map.Bind(BindingMap.GestureSwipeLeftAndRight, ScreenAction.NextHeading));
        Assert.NotNull(map.Bind(BindingMap.GestureSwipeDownAndUp, ScreenAction.ReadAll));
        Assert.NotNull(map.Bind(BindingMap.GestureDoubleTap, ScreenAction.StopSpeech));
        Assert.Equal(ScreenAction.ToggleMute, map.ActionFor(BindingMap.GestureSwipeLeftAndRight));
    }

    [Fact]
    public void Rebinding_swaps_actions_so_no_gesture_loses_its_binding()
    {
        var map = BindingMap.DefaultGestures();
        Assert.Null(map.Bind(BindingMap.GestureSwipeUp, ScreenAction.NextHeading));     // currently on SwipeRight
        Assert.Equal(ScreenAction.NextHeading, map.ActionFor(BindingMap.GestureSwipeUp));
        Assert.Equal(ScreenAction.NextItem, map.ActionFor(BindingMap.GestureSwipeRight)); // received the old action
        Assert.Empty(map.Validate());
    }

    [Fact]
    public void Unknown_actions_and_controls_are_refused()
    {
        var map = BindingMap.DefaultGestures();
        Assert.NotNull(map.Bind("Pinch", ScreenAction.NextItem));
        Assert.NotNull(map.Bind(BindingMap.GestureSwipeUp, ScreenAction.ToggleMute));    // emergency actions are not assignable
        Assert.NotNull(map.Bind(BindingMap.GestureSwipeUp, ScreenAction.StopScreenReader));
        Assert.NotNull(map.Bind(BindingMap.GestureSwipeUp, ScreenAction.None));
    }

    [Fact]
    public void Saved_maps_round_trip_and_reserved_controls_are_never_loaded_from_user_data()
    {
        var map = BindingMap.DefaultGestures();
        map.Bind(BindingMap.GestureSwipeLeft, ScreenAction.ReadAll);
        var saved = map.Serialize();
        var loaded = BindingMap.Parse(saved + ";SwipeLeftAndRight=NextHeading;Bogus=ReadAll;SwipeUp=NotAnAction", BindingMap.DefaultGestures());
        Assert.Equal(ScreenAction.ReadAll, loaded.ActionFor(BindingMap.GestureSwipeLeft));
        Assert.Equal(ScreenAction.ToggleMute, loaded.ActionFor(BindingMap.GestureSwipeLeftAndRight));
        Assert.Empty(loaded.Validate());
        Assert.Equal(ScreenAction.NextItem, BindingMap.Parse(null).ActionFor(BindingMap.GestureSwipeUp));
        Assert.Contains("SwipeUp=NextItem", BindingMap.DefaultGestures().Serialize());
    }
}

public class NotificationPolicyTests
{
    [Fact]
    public void Own_private_and_chatter_notifications_are_not_spoken()
    {
        Assert.Equal(NotificationVerdict.OwnApp, NotificationPolicy.Decide("com.tobi", "com.tobi", true, false, "Hi", "there"));
        Assert.Equal(NotificationVerdict.NotPublic, NotificationPolicy.Decide("com.mail", "com.tobi", publicOnly: false, false, "Code", "1234"));
        Assert.Equal(NotificationVerdict.UnimportantCategory, NotificationPolicy.Decide("com.app", "com.tobi", true, isChatter: true, "Syncing", null));
        Assert.Equal(NotificationVerdict.Empty, NotificationPolicy.Decide("com.app", "com.tobi", true, false, " ", ""));
        Assert.Equal(NotificationVerdict.Announce, NotificationPolicy.Decide("com.mail", "com.tobi", true, false, "Mail", "New message"));
        Assert.Equal(NotificationVerdict.Duplicate, NotificationPolicy.Decide("com.mail", "com.tobi", true, false, "Mail", "New message", () => true));
    }

    [Fact]
    public void Long_text_is_truncated_to_one_line()
    {
        var longText = new string('x', 300);
        var t = NotificationPolicy.Truncate("Line one\nLine two  spaced\r\n" + longText);
        Assert.Equal(200, t.Length - 1);
        Assert.EndsWith("…", t);
        Assert.StartsWith("Line one Line two spaced", t);
    }

    [Fact]
    public void Identical_notifications_within_ten_seconds_are_duplicates_and_the_memory_is_bounded()
    {
        long now = 0;
        var deduper = new NotificationDeduper(() => now);
        Assert.False(deduper.IsDuplicate("a"));
        Assert.True(deduper.IsDuplicate("a"));
        Assert.False(deduper.IsDuplicate("b"));
        now = 9_999; Assert.True(deduper.IsDuplicate("a"));
        now = 10_000; Assert.False(deduper.IsDuplicate("a"));
        for (var i = 0; i < 500; i++) { now += 1_000; deduper.IsDuplicate("k" + i); }   // the sweep keeps the dictionary small
        deduper.Clear();
        Assert.False(deduper.IsDuplicate("a"));
    }
}

public class WindowListTests
{
    private static readonly AppWindow[] Windows =
    {
        new("Inbox - Mail", "Mail"), new("Calculator", "Calculator"), new("Confirm delete", "Tobi", IsDialog: true), new("", "Background"),
    };

    [Fact]
    public void The_list_starts_at_the_focused_window_and_moves_to_its_edges()
    {
        var list = new WindowList();
        Assert.False(list.IsOpen);
        list.Open(Windows, "Calculator");                  // alphabetical: Calculator, Confirm delete, Inbox
        Assert.True(list.IsOpen);
        Assert.Equal("Window 1 of 3: Calculator, Calculator", list.Describe());
        Assert.False(list.Move(false));
        Assert.Equal("First window", list.DescribeEdge(false));
        Assert.True(list.Move(forward: true));
        Assert.Equal("Window 2 of 3: Confirm delete, Tobi, dialog", list.Describe());
        Assert.True(list.Move(forward: true));
        Assert.Equal("Window 3 of 3: Inbox - Mail, Mail", list.Describe());
        Assert.False(list.Move(forward: true));
        Assert.Equal("Last window", list.DescribeEdge(true));
        Assert.Equal("3 windows open: Calculator, Confirm delete, Inbox - Mail", list.DescribeAll());
        list.Close();
        Assert.False(list.Move(true));
    }

    [Fact]
    public void Empty_and_untitled_lists_are_announced_honestly()
    {
        var list = new WindowList();
        list.Open(Array.Empty<AppWindow>(), null);
        Assert.False(list.IsOpen);
        Assert.Equal("No windows are open.", list.Describe());
        list.Open(new[] { new AppWindow("", "Background helper") }, null);   // untitled, non-dialog windows are not listed
        Assert.False(list.IsOpen);
        list.Open(new[] { new AppWindow("", "Notes", IsDialog: true) }, null);
        Assert.Equal("Window 1 of 1: Untitled window, Notes, dialog", list.Describe());
        Assert.Equal("1 window open: Untitled window", list.DescribeAll());
    }
}
