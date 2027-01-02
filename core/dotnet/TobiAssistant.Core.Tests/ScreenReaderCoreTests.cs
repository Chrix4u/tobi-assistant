using Xunit;
using TobiAssistant.Core.Screen;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// TA-MASTER-003 TA-002/TA-003: the shared screen-reader core — formatting,
/// protected fields, verbosity, punctuation, scheduler priorities and
/// de-duplication, virtual navigation, continuous reading, echo policy.
/// The Kotlin twin (domain/screen/ScreenReaderCoreTest.kt) runs the same cases.
/// </summary>
public class ScreenReaderCoreTests
{
    private static AccessibilityNode Node(string id, AccessibilityRole role, string? name = null, string? value = null,
        bool password = false, bool? isChecked = null, int? heading = null, int? index = null, int? count = null,
        bool enabled = true, bool selected = false, string? description = null, string? shortcut = null,
        AccessibilityNode[]? children = null) => new()
    {
        Id = id, Role = role, Name = name, Value = value, IsPassword = password, IsChecked = isChecked,
        HeadingLevel = heading, ItemIndex = index, ItemCount = count, IsEnabled = enabled, IsSelected = selected,
        Description = description, Shortcut = shortcut, Children = children ?? Array.Empty<AccessibilityNode>()
    };

    // ------------------------------------------------------------ focus

    [Fact]
    public void Focus_announcement_reads_role_then_name()
    {
        var text = ScreenReaderFormatter.DescribeFocus(Node("b", AccessibilityRole.Button, "Save"), Verbosity.Short, PunctuationMode.Some);
        Assert.Equal("button, Save", text);
    }

    [Fact]
    public void Password_field_value_is_never_spoken_at_any_verbosity()
    {
        const string secret = "Hunter2!Secret";
        foreach (var verbosity in new[] { Verbosity.Short, Verbosity.Medium, Verbosity.Long })
        {
            var text = ScreenReaderFormatter.DescribeFocus(
                Node("pw", AccessibilityRole.EditableText, "Password", secret, password: true), verbosity, PunctuationMode.All);
            Assert.StartsWith("password edit", text);
            Assert.DoesNotContain(secret, text);
            Assert.DoesNotContain("Hunter", text);
        }
    }

    [Fact]
    public void Checkbox_states_and_list_position_follow_verbosity()
    {
        var cb = Node("c", AccessibilityRole.CheckBox, "Agree", isChecked: true);
        Assert.Equal("check box, Agree", ScreenReaderFormatter.DescribeFocus(cb, Verbosity.Short, PunctuationMode.Some));
        Assert.Equal("check box, Agree, checked", ScreenReaderFormatter.DescribeFocus(cb, Verbosity.Medium, PunctuationMode.Some));
        var notChecked = Node("u", AccessibilityRole.CheckBox, "Agree", isChecked: false);
        Assert.Contains("not checked", ScreenReaderFormatter.DescribeFocus(notChecked, Verbosity.Medium, PunctuationMode.Some));
        var item = Node("i", AccessibilityRole.ListItem, "Inbox", index: 2, count: 10);
        Assert.Contains("3 of 10", ScreenReaderFormatter.DescribeFocus(item, Verbosity.Medium, PunctuationMode.Some));
        Assert.DoesNotContain("of", ScreenReaderFormatter.DescribeFocus(item, Verbosity.Short, PunctuationMode.Some));
    }

    [Fact]
    public void Heading_level_and_dimmed_state_are_announced()
    {
        var h = Node("h", AccessibilityRole.Heading, "Inbox", heading: 2);
        Assert.Equal("heading level 2, Inbox", ScreenReaderFormatter.DescribeFocus(h, Verbosity.Short, PunctuationMode.Some));
        var disabled = Node("d", AccessibilityRole.Button, "Delete", enabled: false);
        Assert.Equal("button, Delete, dimmed", ScreenReaderFormatter.DescribeFocus(disabled, Verbosity.Short, PunctuationMode.Some));
    }

    [Fact]
    public void Long_verbosity_reads_edit_content_description_and_shortcut()
    {
        var edit = Node("e", AccessibilityRole.EditableText, "Notes", "draft text", description: "Your notes", shortcut: "Alt+N");
        var longText = ScreenReaderFormatter.DescribeFocus(edit, Verbosity.Long, PunctuationMode.Some);
        Assert.Contains("draft text", longText);
        Assert.Contains("Your notes", longText);
        Assert.Contains("shortcut Alt+N", longText);
        var shortText = ScreenReaderFormatter.DescribeFocus(edit, Verbosity.Short, PunctuationMode.Some);
        Assert.DoesNotContain("draft", shortText);
        Assert.Equal("edit, Name, blank", ScreenReaderFormatter.DescribeFocus(Node("b", AccessibilityRole.EditableText, "Name", ""), Verbosity.Long, PunctuationMode.Some));
    }

    // ------------------------------------------------------------ punctuation

    [Theory]
    [InlineData(PunctuationMode.None, "Hello, world.")]
    [InlineData(PunctuationMode.Some, "Hello comma world dot")]
    [InlineData(PunctuationMode.All, "Hello comma world dot")]
    public void Punctuation_modes_shape_symbols(PunctuationMode mode, string expected)
    {
        Assert.Equal(expected, ScreenReaderFormatter.ApplyPunctuation("Hello, world.", mode));
    }

    [Fact]
    public void All_mode_names_non_sentence_symbols_and_keeps_letters_and_digits()
    {
        Assert.Equal("50 percent of dollar 10", ScreenReaderFormatter.ApplyPunctuation("50% of $10", PunctuationMode.All));
        Assert.Equal("50% of $10", ScreenReaderFormatter.ApplyPunctuation("50% of $10", PunctuationMode.Some));
    }

    // ------------------------------------------------------------ caret and selection

    [Fact]
    public void Caret_line_announcement_reports_the_line_under_the_caret()
    {
        var text = "first line\nsecond line\nthird";
        Assert.Equal("line second line", ScreenReaderFormatter.DescribeCaretLine(text, 14, PunctuationMode.Some));
        Assert.Equal("line first line", ScreenReaderFormatter.DescribeCaretLine(text, 0, PunctuationMode.Some));
        Assert.Equal("blank", ScreenReaderFormatter.DescribeCaretLine("", 0, PunctuationMode.Some));
    }

    [Fact]
    public void Selection_announcements()
    {
        Assert.Equal("selected quick brown", ScreenReaderFormatter.DescribeSelection("the quick brown fox", 4, 15, PunctuationMode.Some));
        Assert.Equal("selection cleared", ScreenReaderFormatter.DescribeSelection("abc", 2, 2, PunctuationMode.Some));
    }

    // ------------------------------------------------------------ echo

    [Fact]
    public void Echo_is_transient_and_skips_protected_fields()
    {
        var edit = Node("e", AccessibilityRole.EditableText, "Search");
        Assert.Equal("space", ScreenReaderFormatter.EchoCharacter(' ', edit, EchoMode.Characters));
        Assert.Equal("new line", ScreenReaderFormatter.EchoCharacter('\n', edit, EchoMode.Characters));
        Assert.Equal("at", ScreenReaderFormatter.EchoCharacter('@', edit, EchoMode.Characters));
        Assert.Equal("a", ScreenReaderFormatter.EchoCharacter('a', edit, EchoMode.CharactersAndWords));
        Assert.Null(ScreenReaderFormatter.EchoCharacter('a', edit, EchoMode.Off));
        // passwords: nothing is ever echoed
        var pw = Node("p", AccessibilityRole.EditableText, "Password", "x", password: true);
        Assert.Null(ScreenReaderFormatter.EchoCharacter('x', pw, EchoMode.Characters));
        Assert.Null(ScreenReaderFormatter.EchoWord("secret", pw, EchoMode.Words));
        Assert.Equal("hello", ScreenReaderFormatter.EchoWord("hello", edit, EchoMode.Words));
        Assert.Null(ScreenReaderFormatter.EchoWord("hello", edit, EchoMode.Characters));
    }

    // ------------------------------------------------------------ scheduler

    [Fact]
    public void Scheduler_first_announcement_speaks_immediately_and_queue_advances()
    {
        var s = new SpeechScheduler();
        var first = s.Enqueue(new Announcement("one", SpeechPriority.Normal));
        Assert.Equal(SpeechDecision.SpeakNow, first.Decision);
        var second = s.Enqueue(new Announcement("two", SpeechPriority.Normal));
        Assert.Equal(SpeechDecision.Queued, second.Decision);
        Assert.Equal("two", s.Completed()!.Text);
        Assert.Null(s.Completed());
    }

    [Fact]
    public void Critical_announcements_preempt_current_speech()
    {
        var s = new SpeechScheduler();
        s.Enqueue(new Announcement("long paragraph", SpeechPriority.Normal));
        var mute = s.Enqueue(new Announcement("Tobi muted", SpeechPriority.Critical));
        Assert.Equal(SpeechDecision.SpeakNow, mute.Decision);
        Assert.Equal("Tobi muted", s.Current!.Text);
    }

    [Fact]
    public void Focus_changes_preempt_normal_reading_but_normal_does_not_preempt_focus()
    {
        var s = new SpeechScheduler();
        s.Enqueue(new Announcement("reading", SpeechPriority.Normal));
        Assert.Equal(SpeechDecision.SpeakNow, s.Enqueue(new Announcement("button Save", SpeechPriority.Focus)).Decision);
        Assert.Equal(SpeechDecision.Queued, s.Enqueue(new Announcement("more text", SpeechPriority.Normal)).Decision);
    }

    [Fact]
    public void Burst_duplicate_events_are_collapsed()
    {
        var s = new SpeechScheduler();
        s.Enqueue(new Announcement("button Save", SpeechPriority.Focus, "save-btn"));
        s.Completed();
        s.Enqueue(new Announcement("button Save", SpeechPriority.Focus, "save-btn"));
        s.Completed();
        var third = s.Enqueue(new Announcement("button Save", SpeechPriority.Focus, "save-btn"));
        Assert.Equal(SpeechDecision.Dropped, third.Decision);
    }

    [Fact]
    public void Low_priority_chatter_is_dropped_when_busy()
    {
        var s = new SpeechScheduler();
        s.Enqueue(new Announcement("focus", SpeechPriority.Focus));
        s.Enqueue(new Announcement("text", SpeechPriority.Normal));
        var chatter = s.Enqueue(new Announcement("loading 40 percent", SpeechPriority.Low));
        Assert.Equal(SpeechDecision.Dropped, chatter.Decision);
    }

    [Fact]
    public void Queue_sheds_lowest_priority_when_full()
    {
        var s = new SpeechScheduler(maxQueueLength: 2);
        s.Enqueue(new Announcement("focus", SpeechPriority.Focus));        // current
        s.Enqueue(new Announcement("low", SpeechPriority.Low));           // queued
        s.Enqueue(new Announcement("normal", SpeechPriority.Normal));     // queued
        var outcome = s.Enqueue(new Announcement("normal2", SpeechPriority.Normal)); // full -> sheds low
        Assert.Equal(SpeechDecision.Queued, outcome.Decision);
        Assert.Equal(2, s.QueuedCount);
        Assert.Equal("normal", s.Completed()!.Text);   // highest first, FIFO within priority
        Assert.Equal("normal2", s.Completed()!.Text);  // the low item was shed
    }

    // ------------------------------------------------------------ navigation

    private static AccessibilityNode SampleTree() => Node("root", AccessibilityRole.Window, "Document", children: new[]
    {
        Node("h1", AccessibilityRole.Heading, "Introduction", heading: 1),
        Node("p1", AccessibilityRole.StaticText, "Body text"),
        Node("l1", AccessibilityRole.Link, "Details"),
        Node("h2", AccessibilityRole.Heading, "Method", heading: 2),
        Node("e1", AccessibilityRole.EditableText, "Comment", "hello"),
        Node("t1", AccessibilityRole.Table, "Results", children: new[]
        {
            Node("r1", AccessibilityRole.TableRow, null, children: new[] { Node("c1", AccessibilityRole.TableCell, "42") })
        }),
        Node("h3", AccessibilityRole.Heading, "Conclusion", heading: 1)
    });

    [Fact]
    public void Next_heading_wraps_and_reports_the_wrap()
    {
        var headings = VirtualNavigator.Collect(SampleTree(), NavigationTarget.Heading);
        Assert.Equal(3, headings.Count);
        var next = VirtualNavigator.Next(headings, "h2")!;
        Assert.Equal("h3", next.Node.Id);
        Assert.False(next.Wrapped);
        var wrapped = VirtualNavigator.Next(headings, "h3")!;
        Assert.Equal("h1", wrapped.Node.Id);
        Assert.True(wrapped.Wrapped);
        Assert.Null(VirtualNavigator.Next(headings, "h3", wrap: false));
        Assert.Equal("h2", VirtualNavigator.Previous(headings, "h3")!.Node.Id);
    }

    [Fact]
    public void Navigation_from_unknown_node_starts_at_the_first_element()
    {
        var links = VirtualNavigator.Collect(SampleTree(), NavigationTarget.Link);
        var result = VirtualNavigator.Next(links, "not-present")!;
        Assert.Equal("l1", result.Node.Id);
    }

    [Fact]
    public void Element_list_is_numbered_and_readable()
    {
        var list = VirtualNavigator.DescribeList("headings", VirtualNavigator.Collect(SampleTree(), NavigationTarget.Heading), PunctuationMode.Some);
        Assert.StartsWith("3 headings", list);
        Assert.Contains("1 heading level 1, Introduction", list);
        Assert.Contains("3 heading level 1, Conclusion", list);
        Assert.Equal("No links", VirtualNavigator.DescribeList("links", Array.Empty<AccessibilityNode>(), PunctuationMode.Some));
    }

    [Fact]
    public void Continuous_reading_follows_document_order_and_skips_empty_containers()
    {
        var all = VirtualNavigator.ReadAll(SampleTree(), PunctuationMode.Some);
        var intro = all.IndexOf("Introduction", StringComparison.Ordinal);
        var details = all.IndexOf("Details", StringComparison.Ordinal);
        var method = all.IndexOf("Method", StringComparison.Ordinal);
        Assert.True(intro >= 0 && intro < details && details < method);
        Assert.Contains("42", all);                 // table cell content is reached
        Assert.Contains("table, Results", all);     // named containers are announced too
    }
}
