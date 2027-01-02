namespace TobiAssistant.Core.Screen;

// ======================================================================
// TA-MASTER-003 / TA-002 + TA-003 — platform-neutral screen-reader core.
//
// Everything a screen reader DECIDES lives here (formatting, verbosity,
// punctuation, priorities, interruption, de-duplication, virtual navigation,
// keyboard echo policy) so it is unit-tested once and shared verbatim by the
// Windows UI Automation adapter and the Android AccessibilityService twin
// (Kotlin: domain/screen/ScreenReaderCore.kt). Platform adapters only map
// their native nodes/events onto these types and speak what they are told.
//
// Safety invariants enforced HERE, not in the adapters:
//  - protected (password) fields NEVER have their value spoken or logged;
//  - keyboard echo is transient feedback computed on demand — nothing is
//    ever recorded, persisted or batched;
//  - emergency mute/exit announcements always win the speech scheduler.
// ======================================================================

/// <summary>Platform-neutral control roles (UIA ControlType / Android class
/// names map onto these).</summary>
public enum AccessibilityRole : byte
{
    Unknown, Window, Dialog, Button, CheckBox, RadioButton, ToggleButton, ComboBox,
    EditableText, StaticText, Heading, Link, Image, List, ListItem, MenuItem, MenuBar,
    Tab, TabList, Table, TableCell, TableRow, Slider, Switch, ProgressBar, StatusBar,
    ToolBar, TreeItem, Landmark, Notification, Pane, Grouping
}

/// <summary>
/// Immutable snapshot of a user-interface node. Adapters fill what their
/// platform exposes; everything else stays null/false. A password node MUST
/// carry <see cref="IsPassword"/> = true — the formatter then refuses to
/// expose any value.
/// </summary>
public sealed record AccessibilityNode
{
    public required string Id { get; init; }
    public AccessibilityRole Role { get; init; } = AccessibilityRole.Unknown;
    public string? Name { get; init; }
    public string? Value { get; init; }
    public string? Description { get; init; }
    public bool IsPassword { get; init; }
    public bool IsEnabled { get; init; } = true;
    public bool? IsChecked { get; init; }
    public bool IsSelected { get; init; }
    public int? HeadingLevel { get; init; }
    public int? ItemIndex { get; init; }
    public int? ItemCount { get; init; }
    public string? Shortcut { get; init; }
    public IReadOnlyList<AccessibilityNode> Children { get; init; } = Array.Empty<AccessibilityNode>();

    /// <summary>Depth-first, document-order walk (this node first).</summary>
    public IEnumerable<AccessibilityNode> DescendantsAndSelf()
    {
        yield return this;
        foreach (var child in Children)
            foreach (var descendant in child.DescendantsAndSelf())
                yield return descendant;
    }
}

/// <summary>Short (role + name), Medium (+ state, position), Long (+ value,
/// description, shortcut).</summary>
public enum Verbosity : byte { Short, Medium, Long }

/// <summary>TA-002 configurable punctuation.</summary>
public enum PunctuationMode : byte { None, Some, All }

/// <summary>TA-002 keyboard echo modes (transient feedback only).</summary>
public enum EchoMode : byte { Off, Characters, Words, CharactersAndWords }

/// <summary>Speech priority. Higher preempts lower; equal never interrupts.</summary>
public enum SpeechPriority : byte
{
    Low = 0,      // background/progress chatter — dropped when busy
    Normal = 1,   // ordinary content reading
    Focus = 2,    // focus changes, navigation results
    Critical = 3  // mute, exit, errors, warnings — always immediate
}

/// <summary>One thing to say. Announcements sharing a <see cref="DedupKey"/>
/// inside the scheduler's window are collapsed (event de-duplication).</summary>
public sealed record Announcement(string Text, SpeechPriority Priority, string? DedupKey = null);

public enum SpeechDecision : byte { SpeakNow, Queued, Dropped }

public sealed record SchedulerOutcome(SpeechDecision Decision, Announcement? ToSpeak);

/// <summary>Contract every speech output implements (Windows System.Speech,
/// Android TextToSpeech, a Braille display, the test doubles).</summary>
public interface IScreenSpeech
{
    void Speak(string text, bool interrupt);
    void Stop();
    bool IsSpeaking { get; }
}
