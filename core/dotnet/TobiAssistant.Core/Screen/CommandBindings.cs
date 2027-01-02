namespace TobiAssistant.Core.Screen;

/// <summary>Everything Tobi Screen can do on command (hotkey on Windows, gesture on Android).</summary>
public enum ScreenAction
{
    None,
    NextItem, PreviousItem, NextHeading, PreviousHeading, NextLink, PreviousLink,
    NextLandmark, PreviousLandmark, NextTable, PreviousTable,
    NextRow, PreviousRow, NextColumn, PreviousColumn,
    NextGranularity, ReviewNext, ReviewPrevious, SayFocused,
    ReadAll, ListHeadings, ListWindows, ListControls,
    CyclePunctuation, CycleVerbosity,
    Activate, ToggleMute, StopSpeech, StopScreenReader, StartOrStop,
}

/// <summary>
/// Bindings from a control (an Android gesture id or a Windows shortcut id) to a
/// <see cref="ScreenAction"/>, with the rules that keep the emergency controls
/// independent (P1): the mute, stop-speech and stop-screen-reader controls are
/// <b>reserved</b> — a user may re-bind everything else, but never these, so a
/// customized configuration can never leave the user without a way to silence or
/// stop Tobi Screen. Persisted as "Control=Action;Control=Action".
/// </summary>
public sealed class BindingMap
{
    public const string GestureSwipeUp = "SwipeUp", GestureSwipeDown = "SwipeDown", GestureSwipeLeft = "SwipeLeft", GestureSwipeRight = "SwipeRight",
        GestureSwipeRightAndLeft = "SwipeRightAndLeft", GestureSwipeUpAndDown = "SwipeUpAndDown",
        GestureSwipeDownAndUp = "SwipeDownAndUp", GestureSwipeLeftAndRight = "SwipeLeftAndRight", GestureDoubleTap = "DoubleTap";

    /// <summary>Controls that keep their meaning whatever the user customizes (emergency recovery and mute).</summary>
    public static readonly IReadOnlySet<string> ReservedGestures = new HashSet<string> { GestureSwipeDownAndUp, GestureSwipeLeftAndRight, GestureDoubleTap };

    /// <summary>Controls the user may re-bind.</summary>
    public static readonly string[] CustomizableGestures = { GestureSwipeUp, GestureSwipeDown, GestureSwipeLeft, GestureSwipeRight, GestureSwipeRightAndLeft, GestureSwipeUpAndDown };

    public static readonly ScreenAction[] CustomizableActions =
    {
        ScreenAction.NextItem, ScreenAction.PreviousItem, ScreenAction.NextHeading, ScreenAction.PreviousHeading,
        ScreenAction.NextLink, ScreenAction.PreviousLink,
        // NextLandmark / PreviousLandmark exist in the core but no adapter maps landmark regions yet, so they are not assignable.
        ScreenAction.NextTable, ScreenAction.PreviousTable, ScreenAction.NextRow, ScreenAction.PreviousRow,
        ScreenAction.NextColumn, ScreenAction.PreviousColumn, ScreenAction.NextGranularity, ScreenAction.ReviewNext,
        ScreenAction.ReviewPrevious, ScreenAction.SayFocused, ScreenAction.ReadAll, ScreenAction.ListHeadings,
        ScreenAction.ListControls, ScreenAction.CyclePunctuation, ScreenAction.CycleVerbosity,
    };

    private readonly Dictionary<string, ScreenAction> _bindings = new();

    public BindingMap(IEnumerable<KeyValuePair<string, ScreenAction>> bindings)
    {
        foreach (var (control, action) in bindings) _bindings[control] = action;
    }

    public IReadOnlyDictionary<string, ScreenAction> Bindings => _bindings;
    public ScreenAction ActionFor(string control) => _bindings.TryGetValue(control, out var a) ? a : ScreenAction.None;

    /// <summary>The default gesture map (Android ids). Swipe down then up: stop speech, twice = stop Tobi Screen. Swipe left then right: mute.</summary>
    public static BindingMap DefaultGestures() => new(new Dictionary<string, ScreenAction>
    {
        [GestureSwipeUp] = ScreenAction.NextItem,
        [GestureSwipeDown] = ScreenAction.PreviousItem,
        [GestureSwipeRight] = ScreenAction.NextHeading,
        [GestureSwipeLeft] = ScreenAction.PreviousHeading,
        [GestureSwipeRightAndLeft] = ScreenAction.NextLink,
        [GestureSwipeUpAndDown] = ScreenAction.ReadAll,
        [GestureSwipeDownAndUp] = ScreenAction.StopScreenReader,   // first time: stop speech; twice within 5 s: stop Tobi Screen
        [GestureSwipeLeftAndRight] = ScreenAction.ToggleMute,
        [GestureDoubleTap] = ScreenAction.Activate,
    });

    /// <summary>Re-binds a customizable control. Returns an error text instead of throwing when the request is refused.</summary>
    public string? Bind(string control, ScreenAction action)
    {
        if (ReservedGestures.Contains(control))
            return "The mute, stop and activate gestures are fixed so there is always a way to silence or stop Tobi Screen.";
        if (!CustomizableGestures.Contains(control)) return "Unknown gesture.";
        if (!CustomizableActions.Contains(action)) return "This action cannot be assigned to a gesture.";
        if (ActionFor(control) == action) return null;
        // One action per gesture: the gesture that held this action receives the action the
        // re-bound gesture had before (a swap), so no gesture silently loses its binding.
        var previous = ActionFor(control);
        var other = CustomizableGestures.FirstOrDefault(g => g != control && ActionFor(g) == action);
        _bindings[control] = action;
        if (other != null && previous != ScreenAction.None) _bindings[other] = previous;
        return null;
    }

    /// <summary>All rule violations in the current map (empty when valid).</summary>
    public IReadOnlyList<string> Validate()
    {
        var errors = new List<string>();
        foreach (var r in ReservedGestures)
            if (!_bindings.ContainsKey(r)) errors.Add($"{r} must stay bound (emergency control).");
        if (ActionFor(GestureSwipeDownAndUp) != ScreenAction.StopScreenReader) errors.Add("Swipe down then up must stop Tobi Screen.");
        if (ActionFor(GestureSwipeLeftAndRight) != ScreenAction.ToggleMute) errors.Add("Swipe left then right must mute or resume speech.");
        if (ActionFor(GestureDoubleTap) != ScreenAction.Activate) errors.Add("Double tap must activate the focused item.");
        foreach (var kv in _bindings)
            if (!Enum.IsDefined(kv.Value) || kv.Value == ScreenAction.None) errors.Add($"{kv.Key} is bound to nothing.");
        return errors;
    }

    public string Serialize() => string.Join(";", _bindings.OrderBy(kv => kv.Key, StringComparer.Ordinal).Select(kv => $"{kv.Key}={kv.Value}"));

    /// <summary>Reads a saved map. Unknown entries are dropped and reserved controls are always restored from the defaults.</summary>
    public static BindingMap Parse(string? saved, BindingMap? defaults = null)
    {
        var map = new BindingMap((defaults ?? DefaultGestures()).Bindings);
        if (string.IsNullOrWhiteSpace(saved)) return map;
        foreach (var entry in saved.Split(';', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            var eq = entry.IndexOf('=');
            if (eq <= 0) continue;
            var control = entry[..eq].Trim();
            if (ReservedGestures.Contains(control)) continue;        // never loaded from user data
            if (Enum.TryParse<ScreenAction>(entry[(eq + 1)..].Trim(), out var action)) map.Bind(control, action);
        }
        return map;
    }

    public static string ActionName(ScreenAction action) => action switch
    {
        ScreenAction.NextItem => "Next item", ScreenAction.PreviousItem => "Previous item",
        ScreenAction.NextHeading => "Next heading", ScreenAction.PreviousHeading => "Previous heading",
        ScreenAction.NextLink => "Next link", ScreenAction.PreviousLink => "Previous link",
        ScreenAction.NextLandmark => "Next landmark", ScreenAction.PreviousLandmark => "Previous landmark",
        ScreenAction.NextTable => "Next table", ScreenAction.PreviousTable => "Previous table",
        ScreenAction.NextRow => "Next table row", ScreenAction.PreviousRow => "Previous table row",
        ScreenAction.NextColumn => "Next table column", ScreenAction.PreviousColumn => "Previous table column",
        ScreenAction.NextGranularity => "Next review unit (item, word, character)",
        ScreenAction.ReviewNext => "Review next unit", ScreenAction.ReviewPrevious => "Review previous unit",
        ScreenAction.SayFocused => "Read the focused item", ScreenAction.ReadAll => "Read the whole screen",
        ScreenAction.ListHeadings => "Headings list", ScreenAction.ListWindows => "Open windows list", ScreenAction.ListControls => "Controls list",
        ScreenAction.CyclePunctuation => "Cycle punctuation", ScreenAction.CycleVerbosity => "Cycle verbosity",
        ScreenAction.Activate => "Activate", ScreenAction.ToggleMute => "Mute or resume speech",
        ScreenAction.StopSpeech => "Stop speech", ScreenAction.StopScreenReader => "Stop speech; twice: stop Tobi Screen",
        ScreenAction.StartOrStop => "Start or stop Tobi Screen",
        _ => "Nothing",
    };
}
