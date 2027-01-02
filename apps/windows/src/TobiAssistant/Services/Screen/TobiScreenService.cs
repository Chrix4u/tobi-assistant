using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Automation.Text;
using System.Windows.Interop;
using System.Windows.Threading;
using TobiAssistant.Core.Screen;

namespace TobiAssistant.Windows.Services.Screen;

/// <summary>
/// TA-002 — Tobi Screen: the Windows system-wide screen reader built on UI
/// Automation (the supported Windows accessibility API; MSAA/IAccessible2
/// content is bridged into UIA by the operating system). This class is the
/// platform ADAPTER only: every decision (what to say, when to interrupt,
/// what to drop, where to navigate) is made by the tested core
/// (core/dotnet/TobiAssistant.Core/Screen).
///
/// Safety commitments implemented here:
///  - runs ONLY after explicit user consent (Settings → Tobi Screen);
///  - password fields are never read (UIA IsPasswordProperty) and never echoed;
///    when a control's password status cannot be established the control is
///    treated as protected (TA-MASTER-004 P0-4: fail closed), and keyboard
///    echo re-checks the focused control for every single keystroke instead of
///    trusting an earlier focus event;
///  - keyboard echo is computed per keystroke and discarded — there is no
///    keystroke log, buffer history or persistence of any kind;
///  - emergency mute (Ctrl+Alt+M) and exit (Ctrl+Alt+X) chords always work;
///  - no secure-desktop access, no UIAccess elevation, no bypass of OS
///    security — the client runs at the user's normal integrity level.
/// </summary>
public sealed class TobiScreenService : IDisposable
{
    private readonly SpeakerService _speaker;
    private readonly Func<TobiSettings> _settings;
    private readonly Action<string>? _status;
    private readonly SpeechScheduler _scheduler = new();
    private readonly object _lock = new();

    private Thread? _messageThread;
    private IntPtr _hotkeyHwnd;
    private HwndSource? _source;
    private IntPtr _keyboardHook;
    private Timer? _mouseTimer;
    private Point _lastMouse;
    private readonly List<int> _hotkeyIds = new();

    // transient echo state — in memory only, cleared on focus change
    private readonly StringBuilder _wordBuffer = new();
    // TA-MASTER-004 P0-4: the focused control and its protection. Fail closed: nothing is
    // echoed or read until a focus observation proves the control is not protected, and
    // a control whose password status cannot be established counts as protected.
    private readonly FocusGuard _focusGuard = new();
    // Keystrokes are echoed off the hook thread: a slow accessibility provider must never
    // stall the low-level hook (Windows removes hooks that answer too slowly).
    private BlockingCollection<(uint Vk, long QueuedAtMs)>? _echoQueue;
    private Thread? _echoThread;
    private static long NowMs => Environment.TickCount64;

    // ---- TA-MASTER-004 P1: review cursor, tables, landmarks, windows list, notifications, foreground tracking
    private const int BeforeStart = -1;
    private ReviewGranularity _reviewGranularity = ReviewGranularity.Word;
    private string? _reviewText;
    private int _reviewPosition;
    private bool _reviewFresh;
    private readonly WindowList _windows = new();
    private List<IntPtr> _windowHandles = new();
    private readonly NotificationDeduper _notificationDeduper = new();
    private AutomationElement? _notificationButton;
    private IntPtr _foregroundHook;
    private WinEventDelegate? _foregroundDelegate;   // kept alive while hooked
    private IntPtr _lastForeground;
    private bool _muted;
    private bool _coexistenceWarned;

    public bool IsActive { get; private set; }
    public bool IsMuted => _muted;
    /// <summary>Chords another program already owns (empty when all registered). Exposed so the UI can show them.</summary>
    public IReadOnlyList<string> FailedHotkeys => _failedHotkeys;
    private readonly List<string> _failedHotkeys = new();

    public TobiScreenService(SpeakerService speaker, Func<TobiSettings> settings, Action<string>? status = null)
    {
        _speaker = speaker;
        _settings = settings;
        _status = status;
        _speaker.AnnouncementCompleted += OnAnnouncementCompleted;
    }

    // ------------------------------------------------------------ lifecycle

    public void Start()
    {
        if (IsActive) return;
        var settings = _settings();
        if (!settings.TobiScreenEnabled)
        {
            // consent gate — never start without it
            return;
        }
        IsActive = true;
        _muted = false;
        _scheduler.Clear();

        System.Threading.Tasks.Task.Run(() =>
        {
            try
            {
                Automation.AddAutomationFocusChangedEventHandler(OnFocusChanged);
                Automation.AddAutomationEventHandler(WindowPattern.WindowOpenedEvent, AutomationElement.RootElement,
                    TreeScope.Subtree, OnWindowOpened);
                Automation.AddAutomationEventHandler(WindowPattern.WindowClosedEvent, AutomationElement.RootElement,
                    TreeScope.Subtree, OnWindowClosed);
            }
            catch (Exception ex)
            {
                _status?.Invoke($"Tobi Screen could not connect to Windows accessibility: {ex.Message}");
            }
        });

        StartMessageThread();
        if (_failedHotkeys.Count > 0)
        {
            var failed = string.Join(", ", _failedHotkeys);
            _status?.Invoke($"Tobi Screen is running, but these shortcuts are already used by another program: {failed}. Change them in Settings.");
            Announce($"Some Tobi Screen shortcuts are already used by another program: {failed}. You can change them in Tobi settings.", SpeechPriority.Normal);
        }
        if (ParseEcho(settings.ScreenEcho) != EchoMode.Off) InstallKeyboardHook();
        if (settings.ScreenMouseAnnouncements) StartMouseAnnouncements();
        _reviewText = null;
        if (settings.ScreenAnnounceNotifications) StartNotificationWatch();
        if (settings.ScreenAnnounceWindows) InstallForegroundHook();

        WarnAboutCoexistingScreenReaders();
        Announce("Tobi Screen is running. Press Control Alt M to mute, Control Alt X to stop Tobi Screen.", SpeechPriority.Critical);
        _status?.Invoke("Tobi Screen is running (Control Alt X stops it).");
    }

    public void Stop(string reason = "Tobi Screen stopped.")
    {
        if (!IsActive) return;
        IsActive = false;
        try
        {
            Automation.RemoveAutomationFocusChangedEventHandler(OnFocusChanged);
            Automation.RemoveAutomationEventHandler(WindowPattern.WindowOpenedEvent, AutomationElement.RootElement, OnWindowOpened);
            Automation.RemoveAutomationEventHandler(WindowPattern.WindowClosedEvent, AutomationElement.RootElement, OnWindowClosed);
        }
        catch { }
        StopMouseAnnouncements();
        RemoveKeyboardHook();
        RemoveForegroundHook();
        StopNotificationWatch();
        StopMessageThread();
        _scheduler.Clear();
        _speaker.StopAnnouncements();
        _focusGuard.Reset();
        UnsubscribeTextEvents();
        _reviewText = null;
        _windows.Close();
        _wordBuffer.Clear();
        if (!string.IsNullOrEmpty(reason)) _speaker.Say(reason);
        _status?.Invoke(reason);
    }

    /// <summary>Restarts with the current settings (used when a setting that is read only at start changes).</summary>
    public void Restart()
    {
        if (!IsActive) return;
        Stop("");
        Start();
    }

    /// <summary>Emergency mute: silence immediately; the same chord resumes.</summary>
    public void ToggleMute()
    {
        if (!IsActive) return;
        if (!_muted)
        {
            _muted = true;
            _scheduler.Clear();
            _speaker.StopAnnouncements();
            _status?.Invoke("Tobi Screen speech muted. Press Control Alt M to resume.");
        }
        else
        {
            _muted = false;
            Announce("Tobi Screen speech resumed.", SpeechPriority.Critical);
            _status?.Invoke("Tobi Screen speech resumed.");
        }
    }

    private void WarnAboutCoexistingScreenReaders()
    {
        if (_coexistenceWarned) return;
        try
        {
            // SPI_GETSCREENREADER: another screen reader (NVDA, JAWS) may be
            // active. Tobi never disables or modifies it — it just warns
            // about doubled speech and tells the user how to stop Tobi.
            if (IsScreenReaderFlagSet())
            {
                _coexistenceWarned = true;
                Announce("Another screen reader may be running on this computer. Speech may be doubled. " +
                         "Tobi does not change other screen readers. Press Control Alt X to stop Tobi Screen.",
                    SpeechPriority.Critical);
            }
        }
        catch { }
    }

    // ------------------------------------------------------------ speaking

    private void Announce(string text, SpeechPriority priority, string? dedupKey = null)
    {
        if (!IsActive || _muted || string.IsNullOrWhiteSpace(text)) return;
        var outcome = _scheduler.Enqueue(new Announcement(text, priority, dedupKey));
        if (outcome.Decision == SpeechDecision.SpeakNow && outcome.ToSpeak != null)
            _speaker.SpeakAnnouncement(outcome.ToSpeak.Text, interrupt: true);
    }

    private void OnAnnouncementCompleted()
    {
        if (!IsActive || _muted) return;
        var next = _scheduler.Completed();
        if (next != null) _speaker.SpeakAnnouncement(next.Text, interrupt: false);
    }

    // ------------------------------------------------------------ UIA events

    private void OnFocusChanged(object sender, AutomationFocusChangedEventArgs e)
    {
        if (!IsActive) return;
        try
        {
            var element = AutomationElement.FocusedElement;
            if (element == null) { FailClosed(); return; }
            var (node, protection) = MapDetailed(element);
            // The guard only remembers what this observation established; a control whose
            // password status could not be read is Unknown and nothing is echoed or read in it.
            _focusGuard.Observe(node.Id, protection);
            _reviewText = null;                                 // review always starts from the newly focused control
            lock (_lock) _wordBuffer.Clear(); // echo state never crosses controls
            if (protection != FocusProtection.Safe) UnsubscribeTextEvents();
            else SubscribeTextEvents(element, node);
            var s = _settings();
            var text = ScreenReaderFormatter.DescribeFocus(node, ParseVerbosity(s.ScreenVerbosity), ParsePunctuation(s.ScreenPunctuation));
            Announce(text, SpeechPriority.Focus, dedupKey: $"{node.Role}:{node.Name}");
        }
        catch (Exception) { FailClosed(); /* accessibility must never crash the host app */ }
    }

    /// <summary>
    /// The focused control could not be established (element vanished, access denied,
    /// provider failure). Stale knowledge about the previous control must not survive:
    /// echo and text reading stay off until a later observation proves them safe.
    /// </summary>
    private void FailClosed()
    {
        _focusGuard.Observe(null, FocusProtection.Unknown);
        UnsubscribeTextEvents();
        lock (_lock) _wordBuffer.Clear();
    }

    private AutomationElement? _textSubscribed;

    private void SubscribeTextEvents(AutomationElement element, AccessibilityNode node)
    {
        // Caret and selection announcements for editable text (TA-002) — never for a
        // protected or unknown control.
        try
        {
            UnsubscribeTextEvents();
            if (node.Role == AccessibilityRole.EditableText && !node.IsPassword)
            {
                Automation.AddAutomationEventHandler(TextPattern.TextSelectionChangedEvent, element, TreeScope.Element, OnTextSelectionChanged);
                _textSubscribed = element;
            }
        }
        catch { }
    }

    private void UnsubscribeTextEvents()
    {
        try
        {
            if (_textSubscribed != null)
                Automation.RemoveAutomationEventHandler(TextPattern.TextSelectionChangedEvent, _textSubscribed, OnTextSelectionChanged);
        }
        catch { }
        _textSubscribed = null;
    }

    private void OnTextSelectionChanged(object sender, AutomationEventArgs e)
    {
        if (!IsActive || _muted) return;
        try
        {
            var element = sender as AutomationElement;
            if (element == null) return;
            // TA-MASTER-004 P0-4: re-establish the control's status for every event. A control can
            // turn into a password field after the subscription (a "hide password" toggle), and a
            // focus event may have been lost — the text is only read while this exact control is
            // the focused, unprotected control.
            var (node, protection) = MapDetailed(element, withValue: false);
            if (protection != FocusProtection.Safe || !_focusGuard.CanReadText(node.Id)) return;
            if (!element.TryGetCurrentPattern(TextPattern.Pattern, out var pattern)) return;
            var textPattern = (TextPattern)pattern;
            var ranges = textPattern.GetSelection();
            if (ranges.Length == 0) return;
            var selected = ranges[0];
            var document = textPattern.DocumentRange.GetText(-1);
            var start = textPattern.DocumentRange.CompareEndpoints(TextPatternRangeEndpoint.Start, selected, TextPatternRangeEndpoint.Start);
            var end = textPattern.DocumentRange.CompareEndpoints(TextPatternRangeEndpoint.Start, selected, TextPatternRangeEndpoint.End);
            var s = _settings();
            var announcement = start == end
                ? ScreenReaderFormatter.DescribeCaretLine(document, start, ParsePunctuation(s.ScreenPunctuation))
                : ScreenReaderFormatter.DescribeSelection(document, Math.Min(start, end), Math.Max(start, end), ParsePunctuation(s.ScreenPunctuation));
            Announce(announcement, SpeechPriority.Normal, dedupKey: null);
        }
        catch { }
    }

    private void OnWindowOpened(object sender, AutomationEventArgs e)
    {
        if (!IsActive) return;
        try
        {
            var settings = _settings();
            if (!settings.ScreenAnnounceWindows) return;
            var element = sender as AutomationElement;
            if (element == null) return;
            var title = element.Current.Name;
            if (string.IsNullOrWhiteSpace(title)) return;
            var isDialog = element.Current.ClassName == "#32770" || LooksLikeDialog(element);
            Announce(ScreenReaderFormatter.DescribeWindow(title, isDialog), SpeechPriority.Normal, dedupKey: $"win:{title}");
        }
        catch { }
    }

    private static bool LooksLikeDialog(AutomationElement element)
    {
        try
        {
            if (element.Current.ControlType == ControlType.Window &&
                element.TryGetCurrentPattern(WindowPattern.Pattern, out var pattern))
                return ((WindowPattern)pattern).Current.IsModal;
        }
        catch { }
        return false;
    }

    private void OnWindowClosed(object sender, AutomationEventArgs e)
    {
        // Not announced: closing chatter is noise; the following focus or
        // window-open event tells the user where they are.
    }

    // ------------------------------------------------------------ node mapping

    /// <summary>Maps a UIA element onto the platform-neutral node. A password
    /// element's value is NEVER fetched; an element whose password status cannot be
    /// established is reported as protected (fail closed).</summary>
    public static AccessibilityNode Map(AutomationElement element) => MapDetailed(element).Node;

    /// <summary>
    /// TA-MASTER-004 P0-4: maps a UIA element and reports how its protection was established.
    /// The password status is read first and on its own. If it cannot be read, nothing else is
    /// fetched: the element is reported as protected and the caller must not echo into it or
    /// read from it. For a known unprotected element the status is read a second time AFTER the
    /// value, so a control that turns into a password field in between never exposes its value.
    /// </summary>
    public static (AccessibilityNode Node, FocusProtection Protection) MapDetailed(AutomationElement element, bool withValue = true)
    {
        string id;
        try { id = string.Join('.', element.GetRuntimeId()); }
        catch { id = "unavailable"; }

        bool statusKnown = true, isPassword = false;
        try { isPassword = element.Current.IsPassword; }
        catch { statusKnown = false; }
        var protection = ProtectedFieldPolicy.Decide(statusKnown, isPassword);
        if (protection != FocusProtection.Safe)
        {
            // Known password field: its label may be spoken, its value is never fetched.
            // Unknown status: not even the label is read.
            var protectedNode = new AccessibilityNode { Id = id, IsPassword = true };
            if (protection == FocusProtection.Protected)
            {
                try
                {
                    var c = element.Current;
                    protectedNode = protectedNode with { Role = MapRole(c.ControlType), Name = c.Name, IsEnabled = c.IsEnabled, Description = c.HelpText };
                }
                catch { }
            }
            return (protectedNode, protection);
        }

        var current = element.Current;
        var role = MapRole(current.ControlType);
        string? value = null;
        if (withValue && role is AccessibilityRole.EditableText or AccessibilityRole.Slider)
        {
            try
            {
                if (element.TryGetCurrentPattern(ValuePattern.Pattern, out var vp))
                {
                    value = ((ValuePattern)vp).Current.Value;
                    // Re-check afterwards: a control that became a password field meanwhile keeps its value private.
                    if (element.Current.IsPassword) { value = null; isPassword = true; }
                }
            }
            catch { value = null; }
        }
        bool? isChecked = null;
        try
        {
            if (element.TryGetCurrentPattern(TogglePattern.Pattern, out var tp))
                isChecked = ((TogglePattern)tp).Current.ToggleState == ToggleState.On;
            else if (element.TryGetCurrentPattern(SelectionItemPattern.Pattern, out var sp))
                isChecked = ((SelectionItemPattern)sp).Current.IsSelected;
        }
        catch { }
        int? heading = null;
        try
        {
            // UIA HeadingLevelProperty is an enum boxed as its integer value
            // (None = 80000, Level1 = 80001 … Level9 = 80009).
            var raw = element.GetCurrentPropertyValue(AutomationElement.HeadingLevelProperty, true);
            if (raw != null)
            {
                var level = Convert.ToInt32(raw) - 80000;
                if (level is >= 1 and <= 9)
                {
                    heading = level;
                    role = AccessibilityRole.Heading;
                }
            }
        }
        catch { }
        // Landmarks: the managed UI Automation wrapper (.NET 8 WPF) exposes no LandmarkType
        // property, so this adapter cannot map landmark regions yet; "Next landmark" is not
        // offered on Windows until a COM-based mapping exists (documented in SCREEN-READER-EVALUATION.md).
        var node = new AccessibilityNode
        {
            Id = id,
            Role = role,
            Name = current.Name,
            Value = value,
            Description = current.HelpText,
            IsPassword = isPassword,
            IsEnabled = current.IsEnabled,
            IsChecked = isChecked,
            HeadingLevel = heading
        };
        if (isPassword) return (node with { Value = null, IsPassword = true }, FocusProtection.Protected);
        return (node, FocusProtection.Safe);
    }

    public static AccessibilityRole MapRole(ControlType type) => type == null ? AccessibilityRole.Unknown : type.ProgrammaticName switch
    {
        "ControlType.Button" => AccessibilityRole.Button,
        "ControlType.CheckBox" => AccessibilityRole.CheckBox,
        "ControlType.RadioButton" => AccessibilityRole.RadioButton,
        "ControlType.ComboBox" => AccessibilityRole.ComboBox,
        "ControlType.Edit" => AccessibilityRole.EditableText,
        "ControlType.Text" => AccessibilityRole.StaticText,
        "ControlType.Hyperlink" => AccessibilityRole.Link,
        "ControlType.Image" => AccessibilityRole.Image,
        "ControlType.List" => AccessibilityRole.List,
        "ControlType.ListItem" => AccessibilityRole.ListItem,
        "ControlType.MenuItem" => AccessibilityRole.MenuItem,
        "ControlType.MenuBar" => AccessibilityRole.MenuBar,
        "ControlType.TabItem" => AccessibilityRole.Tab,
        "ControlType.Tab" => AccessibilityRole.TabList,
        "ControlType.Table" or "ControlType.DataGrid" => AccessibilityRole.Table,
        "ControlType.DataItem" or "ControlType.Custom" => AccessibilityRole.TableCell,
        "ControlType.Slider" => AccessibilityRole.Slider,
        "ControlType.ProgressBar" => AccessibilityRole.ProgressBar,
        "ControlType.StatusBar" => AccessibilityRole.StatusBar,
        "ControlType.ToolBar" => AccessibilityRole.ToolBar,
        "ControlType.TreeItem" => AccessibilityRole.TreeItem,
        "ControlType.Window" => AccessibilityRole.Window,
        "ControlType.Pane" => AccessibilityRole.Pane,
        "ControlType.Group" => AccessibilityRole.Grouping,
        _ => AccessibilityRole.Unknown
    };

    /// <summary>Builds a bounded snapshot of a window subtree for virtual
    /// navigation (max nodes/depth so huge documents cannot stall the UI).</summary>
    public static AccessibilityNode Snapshot(AutomationElement element, int maxNodes = 1500, int maxDepth = 40)
    {
        var count = 0;
        return Build(element, 0);

        AccessibilityNode Build(AutomationElement e, int depth)
        {
            AccessibilityNode node;
            try { node = Map(e); }
            catch { node = new AccessibilityNode { Id = "unavailable", IsPassword = true }; }   // fail closed
            if (depth >= maxDepth || count >= maxNodes) return node;
            var children = new List<AccessibilityNode>();
            try
            {
                var walker = TreeWalker.ControlViewWalker;
                var child = walker.GetFirstChild(e);
                while (child != null && count < maxNodes)
                {
                    count++;
                    children.Add(Build(child, depth + 1));
                    child = walker.GetNextSibling(child);
                }
            }
            catch { }
            return node with { Children = children };
        }
    }

    private static AutomationElement? FocusedWindow()
    {
        try
        {
            var element = AutomationElement.FocusedElement;
            var walker = TreeWalker.ControlViewWalker;
            while (element != null)
            {
                if (element.Current.ControlType == ControlType.Window) return element;
                element = walker.GetParent(element);
            }
        }
        catch { }
        return null;
    }

    // ------------------------------------------------------------ navigation commands

    private void Navigate(NavigationTarget target, bool forward)
    {
        var window = FocusedWindow();
        if (window == null) return;
        var snapshot = Snapshot(window);
        var items = VirtualNavigator.Collect(snapshot, target);
        AccessibilityNode focused;
        try { focused = Map(AutomationElement.FocusedElement); }
        catch { return; }
        var result = forward ? VirtualNavigator.Next(items, focused.Id) : VirtualNavigator.Previous(items, focused.Id);
        if (result == null)
        {
            Announce($"No {TargetName(target)}", SpeechPriority.Focus);
            return;
        }
        var s = _settings();
        Announce((result.Wrapped ? "Wrapped. " : "") +
                 ScreenReaderFormatter.DescribeFocus(result.Node, ParseVerbosity(s.ScreenVerbosity), ParsePunctuation(s.ScreenPunctuation)),
            SpeechPriority.Focus);
        MoveFocusTo(window, result.Node.Id);
    }

    private void ListElements(NavigationTarget target)
    {
        var window = FocusedWindow();
        if (window == null) return;
        var items = VirtualNavigator.Collect(Snapshot(window), target);
        Announce(VirtualNavigator.DescribeList(TargetName(target) + " list", items,
            ParsePunctuation(_settings().ScreenPunctuation)), SpeechPriority.Normal);
    }

    private void ReadWindow()
    {
        var window = FocusedWindow();
        if (window == null) return;
        var text = VirtualNavigator.ReadAll(Snapshot(window), ParsePunctuation(_settings().ScreenPunctuation));
        Announce(string.IsNullOrEmpty(text) ? "Nothing to read in this window" : text, SpeechPriority.Normal);
    }

    private static void MoveFocusTo(AutomationElement window, string nodeId)
    {
        // Find the element again by runtime id so the user's keyboard focus
        // (and other assistive technology) follows the navigation.
        System.Threading.Tasks.Task.Run(() =>
        {
            try
            {
                var condition = new PropertyCondition(AutomationElement.RuntimeIdProperty, nodeId.Split('.').Select(int.Parse).ToArray());
                var element = window.FindFirst(TreeScope.Descendants, condition);
                element?.SetFocus();
            }
            catch { }
        });
    }

    private static string TargetName(NavigationTarget target) => target switch
    {
        NavigationTarget.Heading => "heading", NavigationTarget.Link => "link",
        NavigationTarget.EditableControl => "edit field", NavigationTarget.FormControl => "form control",
        NavigationTarget.Table => "table", NavigationTarget.Landmark => "landmark",
        NavigationTarget.ListItem => "list item", NavigationTarget.Image => "image",
        _ => "item"
    };

    public void NextHeading() => Navigate(NavigationTarget.Heading, forward: true);
    public void PreviousHeading() => Navigate(NavigationTarget.Heading, forward: false);
    public void NextLink() => Navigate(NavigationTarget.Link, forward: true);
    public void PreviousLink() => Navigate(NavigationTarget.Link, forward: false);
    public void NextFormControl() => Navigate(NavigationTarget.FormControl, forward: true);
    public void PreviousFormControl() => Navigate(NavigationTarget.FormControl, forward: false);
    public void ListHeadings() => ListElements(NavigationTarget.Heading);
    public void SayAll() => ReadWindow();

    public void CyclePunctuation()
    {
        var next = ParsePunctuation(_settings().ScreenPunctuation) switch
        {
            PunctuationMode.None => PunctuationMode.Some, PunctuationMode.Some => PunctuationMode.All, _ => PunctuationMode.None
        };
        try { _store?.Save(s => s.ScreenPunctuation = next.ToString()); } catch { }
        Announce($"Punctuation {next}", SpeechPriority.Critical);
    }

    public void CycleVerbosity()
    {
        var next = ParseVerbosity(_settings().ScreenVerbosity) switch
        {
            Verbosity.Short => Verbosity.Medium, Verbosity.Medium => Verbosity.Long, _ => Verbosity.Short
        };
        try { _store?.Save(s => s.ScreenVerbosity = next.ToString()); } catch { }
        Announce($"Verbosity {next}", SpeechPriority.Critical);
    }

    private SettingsStore? _store;
    internal void AttachStore(SettingsStore store) => _store = store;

    // ------------------------------------------------------------ settings parsing

    public static Verbosity ParseVerbosity(string? s) => s switch { "Short" => Verbosity.Short, "Long" => Verbosity.Long, _ => Verbosity.Medium };
    public static PunctuationMode ParsePunctuation(string? s) => s switch { "None" => PunctuationMode.None, "All" => PunctuationMode.All, _ => PunctuationMode.Some };
    public static EchoMode ParseEcho(string? s) => s switch
    {
        "Characters" => EchoMode.Characters, "Words" => EchoMode.Words,
        "CharactersAndWords" => EchoMode.CharactersAndWords, _ => EchoMode.Off
    };

    // ------------------------------------------------------------ hotkeys + keyboard echo

    public static readonly (string Id, string Chord, string Label)[] DefaultHotkeys =
    {
        ("Mute", "Ctrl+Alt+M", "Mute or resume Tobi Screen speech"),
        ("Exit", "Ctrl+Alt+X", "Stop Tobi Screen"),
        ("Toggle", "Ctrl+Alt+T", "Start or stop Tobi Screen"),
        ("NextHeading", "Ctrl+Alt+Right", "Next heading"),
        ("PreviousHeading", "Ctrl+Alt+Left", "Previous heading"),
        ("NextLink", "Ctrl+Alt+Down", "Next link"),
        ("PreviousLink", "Ctrl+Alt+Up", "Previous link"),
        ("ListHeadings", "Ctrl+Alt+H", "Headings list"),
        ("NextFormControl", "Ctrl+Alt+N", "Next form control"),
        ("PreviousFormControl", "Ctrl+Alt+B", "Previous form control"),
        ("SayAll", "Ctrl+Alt+R", "Read the current window"),
        ("Punctuation", "Ctrl+Alt+P", "Cycle punctuation mode"),
        ("Verbosity", "Ctrl+Alt+V", "Cycle verbosity"),
        // TA-MASTER-004 P1: review cursor, landmarks, tables, lists
        ("ReadLine", "Ctrl+Alt+Shift+L", "Read the line at the caret"),
        ("ReviewNext", "Ctrl+Alt+Shift+Right", "Review next word or character (in a table: next cell)"),
        ("ReviewPrevious", "Ctrl+Alt+Shift+Left", "Review previous word or character (in a table: previous cell)"),
        ("ReviewDown", "Ctrl+Alt+Shift+Down", "Next line (in a table: next row)"),
        ("ReviewUp", "Ctrl+Alt+Shift+Up", "Previous line (in a table: previous row)"),
        ("ReviewGranularity", "Ctrl+Alt+Shift+G", "Cycle the review unit: word, character, paragraph"),
        ("NextTable", "Ctrl+Alt+Y", "Next table"),
        ("PreviousTable", "Ctrl+Alt+Shift+Y", "Previous table"),
        ("ListControls", "Ctrl+Alt+L", "Controls list"),
        ("ListWindows", "Ctrl+Alt+W", "Open windows list"),
        ("NextWindow", "Ctrl+Alt+Shift+W", "Next open window"),
        ("ActivateWindow", "Ctrl+Alt+Shift+A", "Switch to the announced window"),
    };

    private void StartMessageThread()
    {
        var ready = new ManualResetEventSlim();
        _messageThread = new Thread(() =>
        {
            try
            {
                _source = new HwndSource(new HwndSourceParameters("TobiScreenHotkeys") { ParentWindow = new IntPtr(-3), Width = 0, Height = 0 });
                _source.AddHook(WndProc);
                _hotkeyHwnd = _source.Handle;
                RegisterHotkeys();
            }
            catch { }
            ready.Set();
            Dispatcher.Run();
            try { _source?.Dispose(); } catch { }
        }) { Name = "TobiScreen-hotkeys", IsBackground = true };
        _messageThread.SetApartmentState(ApartmentState.STA);
        _messageThread.Start();
        ready.Wait(TimeSpan.FromSeconds(5));
    }

    private void StopMessageThread()
    {
        try
        {
            foreach (var id in _hotkeyIds) UnregisterHotKey(_hotkeyHwnd, id);
            _hotkeyIds.Clear();
            _failedHotkeys.Clear();
            _source?.Dispatcher.BeginInvokeShutdown(DispatcherPriority.Send);
        }
        catch { }
        _source = null;
        _messageThread = null;
    }

    private void RegisterHotkeys()
    {
        var custom = _settings().ScreenHotkeys;
        for (var i = 0; i < DefaultHotkeys.Length; i++)
        {
            var (id, chord, _) = DefaultHotkeys[i];
            var effective = custom.TryGetValue(id, out var c) && !string.IsNullOrWhiteSpace(c) ? c : chord;
            var (modifiers, vk) = ParseChord(effective);
            if (vk == 0) continue;
            if (RegisterHotKey(_hotkeyHwnd, i + 1, modifiers, vk))
            {
                _hotkeyIds.Add(i + 1);
            }
            else
            {
                // Another program owns this chord. Never silent: reported in the
                // status text and spoken, because an unusable emergency chord
                // (Mute/Exit) must not be discovered in an emergency.
                _failedHotkeys.Add(effective);
            }
        }
    }

    private IntPtr WndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        const int WM_HOTKEY = 0x0312;
        if (msg == WM_HOTKEY) HandleHotkey(wParam.ToInt32());
        return IntPtr.Zero;
    }

    private void HandleHotkey(int id)
    {
        var index = id - 1;
        if (index < 0 || index >= DefaultHotkeys.Length) return;
        switch (DefaultHotkeys[index].Id)
        {
            case "Mute": ToggleMute(); break;
            case "Exit": Stop(); break;
            case "Toggle": if (IsActive) Stop(); else Start(); break;
            case "NextHeading": NextHeading(); break;
            case "PreviousHeading": PreviousHeading(); break;
            case "NextLink": NextLink(); break;
            case "PreviousLink": PreviousLink(); break;
            case "ListHeadings": ListHeadings(); break;
            case "NextFormControl": NextFormControl(); break;
            case "PreviousFormControl": PreviousFormControl(); break;
            case "SayAll": SayAll(); break;
            case "Punctuation": CyclePunctuation(); break;
            case "Verbosity": CycleVerbosity(); break;
            // TA-MASTER-004 P1
            case "ReadLine": ReadCaretLine(); break;
            case "ReviewNext": ReviewStep(forward: true, line: false); break;
            case "ReviewPrevious": ReviewStep(forward: false, line: false); break;
            case "ReviewDown": ReviewStep(forward: true, line: true); break;
            case "ReviewUp": ReviewStep(forward: false, line: true); break;
            case "ReviewGranularity": CycleReviewGranularity(); break;
            case "NextTable": Navigate(NavigationTarget.Table, forward: true); break;
            case "PreviousTable": Navigate(NavigationTarget.Table, forward: false); break;
            case "ListControls": ListElements(NavigationTarget.FormControl); break;
            case "ListWindows": OpenWindowList(); break;
            case "NextWindow": NextWindow(); break;
            case "ActivateWindow": ActivateAnnouncedWindow(); break;
        }
    }

    public static (uint Modifiers, uint Vk) ParseChord(string? chord)
    {
        if (string.IsNullOrWhiteSpace(chord)) return (0, 0);
        uint modifiers = 0; uint vk = 0;
        foreach (var part in chord.Split('+', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            switch (part.ToLowerInvariant())
            {
                case "ctrl" or "control": modifiers |= 0x0002; break;
                case "alt": modifiers |= 0x0001; break;
                case "shift": modifiers |= 0x0004; break;
                case "win" or "windows": modifiers |= 0x0008; break;
                case "left": vk = 0x25; break;
                case "up": vk = 0x26; break;
                case "right": vk = 0x27; break;
                case "down": vk = 0x28; break;
                case "space": vk = 0x20; break;
                case "home": vk = 0x24; break;
                case "end": vk = 0x23; break;
                case "pageup": vk = 0x21; break;
                case "pagedown": vk = 0x22; break;
                case "insert": vk = 0x2D; break;
                case "delete" or "del": vk = 0x2E; break;
                case "escape" or "esc": vk = 0x1B; break;
                case "enter": vk = 0x0D; break;
                default:
                    if (part.Length == 1)
                    {
                        var c = char.ToUpperInvariant(part[0]);
                        if (c is >= 'A' and <= 'Z') vk = (uint)(c - 'A' + 0x41);
                        else if (c is >= '0' and <= '9') vk = (uint)(c - '0' + 0x30);
                    }
                    else if (part.Length is 2 or 3 && part[0] is 'f' or 'F' && int.TryParse(part[1..], out var f) && f is >= 1 and <= 24)
                        vk = (uint)(0x6F + f);
                    break;
            }
        }
        return (modifiers, vk);
    }

    // ---- keyboard echo: WH_KEYBOARD_LL, transient, never persisted, re-validated per keystroke ----

    private static readonly HashSet<int> ModifierKeys = new()
    {
        0x10, 0x11, 0x12, 0x5B, 0x5C, 0x90, 0x91, 0xA0, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5
    };

    private const int WH_KEYBOARD_LL = 14;
    private const int WM_KEYDOWN = 0x0100;
    private const int WM_SYSKEYDOWN = 0x0104;

    private void InstallKeyboardHook()
    {
        if (_messageThread == null) return;
        try
        {
            _echoQueue = new BlockingCollection<(uint Vk, long QueuedAtMs)>();
            _echoThread = new Thread(EchoLoop) { IsBackground = true, Name = "TobiScreen-echo" };
            _echoThread.Start();
            _source?.Dispatcher.BeginInvoke(DispatcherPriority.Normal, new Action(() =>
            {
                _keyboardHook = SetWindowsHookEx(WH_KEYBOARD_LL, KeyboardHookProc, GetModuleHandle(null), 0);
            }));
        }
        catch { }
    }

    private void RemoveKeyboardHook()
    {
        try { if (_keyboardHook != IntPtr.Zero) UnhookWindowsHookEx(_keyboardHook); } catch { }
        _keyboardHook = IntPtr.Zero;
        var queue = _echoQueue;
        try { queue?.CompleteAdding(); } catch { }
        try { _echoThread?.Join(TimeSpan.FromSeconds(2)); } catch { }
        _echoThread = null;
        try { queue?.Dispose(); } catch { }
        _echoQueue = null;
        lock (_lock) _wordBuffer.Clear();
    }

    private IntPtr KeyboardHookProc(int nCode, IntPtr wParam, IntPtr lParam)
    {
        // The hook only queues the key code and returns immediately; the accessibility
        // calls happen on the echo thread.
        if (nCode >= 0 && (wParam.ToInt32() == WM_KEYDOWN || wParam.ToInt32() == WM_SYSKEYDOWN))
        {
            var vkCode = Marshal.ReadInt32(lParam);
            try { _echoQueue?.TryAdd(((uint)vkCode, NowMs)); } catch { }
        }
        return CallNextHookEx(_keyboardHook, nCode, wParam, lParam);
    }

    private void EchoLoop()
    {
        var queue = _echoQueue;
        if (queue == null) return;
        foreach (var (vk, queuedAt) in queue.GetConsumingEnumerable())
        {
            // Keys that waited behind a slow provider are stale: they are dropped, not replayed.
            if (NowMs - queuedAt > 1000) continue;
            try { EchoKey(vk); }
            catch { /* echo is best-effort and must never crash the thread */ }
        }
    }

    /// <summary>The control that has focus right now, or Unknown when that cannot be established.</summary>
    private static (string? Id, FocusProtection Protection) ProbeFocus()
    {
        try
        {
            var element = AutomationElement.FocusedElement;
            if (element == null) return (null, FocusProtection.Unknown);
            var (node, protection) = MapDetailed(element, withValue: false);
            return (node.Id, protection);
        }
        catch { return (null, FocusProtection.Unknown); }
    }

    /// <summary>
    /// Transient character/word echo. The key code is converted to a
    /// character, spoken (when policy allows) and DISCARDED. The only state
    /// kept is the current half-typed word in <see cref="_wordBuffer"/>,
    /// which is cleared on every focus change and after every spoken word —
    /// there is no keystroke log, history, or persistence.
    /// </summary>
    private void EchoKey(uint vk)
    {
        if (!IsActive || _muted) return;
        var mode = ParseEcho(_settings().ScreenEcho);
        if (mode == EchoMode.Off) return;
        if (ModifierKeys.Contains((int)vk)) return; // Shift/Ctrl/Alt/Win/lock keys never echo

        // TA-MASTER-004 P0-4: the control that has focus is re-established for EVERY keystroke.
        // A focus event can be lost or arrive late, so the last focus observation is never
        // trusted on its own: echo only happens when this probe and the focus guard agree that
        // the very same unprotected control is focused. Anything else fails closed and the
        // half-typed word is discarded so it can never leak into another control.
        var (focusedId, protection) = ProbeFocus();
        _focusGuard.Observe(focusedId, protection);
        if (!_focusGuard.CanEcho(focusedId))
        {
            lock (_lock) _wordBuffer.Clear();
            return;
        }

        char c;
        if (vk == 0x08) c = '\b';
        else if (vk == 0x0D) c = '\n';
        else if (vk == 0x09) c = '\t';
        else if (vk == 0x20) c = ' ';
        else
        {
            var state = new byte[256];
            GetKeyboardState(state);
            var sb = new StringBuilder(8);
            var length = ToUnicodeEx((byte)vk, 0, state, sb, sb.Capacity, 0, IntPtr.Zero);
            if (length != 1) return; // dead keys, IME composition: no echo
            c = sb[0];
        }

        var focused = new AccessibilityNode { Id = focusedId ?? "focused", Role = AccessibilityRole.EditableText, IsPassword = false };
        var punctuation = ParsePunctuation(_settings().ScreenPunctuation);

        if (mode is EchoMode.Characters or EchoMode.CharactersAndWords)
        {
            var spoken = ScreenReaderFormatter.EchoCharacter(c, focused, EchoMode.Characters);
            if (spoken != null) _speaker.SpeakAnnouncement(spoken, interrupt: true);
        }

        if (mode is EchoMode.Words or EchoMode.CharactersAndWords)
        {
            lock (_lock)
            {
                if (c == '\b')
                {
                    if (_wordBuffer.Length > 0) _wordBuffer.Length--;
                }
                else if (char.IsWhiteSpace(c))
                {
                    var word = ScreenReaderFormatter.EchoWord(_wordBuffer.ToString(), focused, EchoMode.Words);
                    _wordBuffer.Clear();
                    if (word != null) _speaker.SpeakAnnouncement(word, interrupt: true);
                }
                else if (!char.IsControl(c))
                {
                    if (_wordBuffer.Length < 64) _wordBuffer.Append(c);
                }
            }
        }
    }

    // ------------------------------------------------------------ P1: review cursor, tables, windows, notifications, foreground

    /// <summary>The text under review and the caret: the focused editable control's document text, else its value or name.</summary>
    private (string? text, int caret) FocusedText()
    {
        try
        {
            var element = AutomationElement.FocusedElement;
            if (element == null) return (null, 0);
            var (node, protection) = MapDetailed(element, withValue: false);
            if (protection != FocusProtection.Safe) return (null, 0);           // protected or unknown: never reviewed
            if (element.TryGetCurrentPattern(TextPattern.Pattern, out var tp))
            {
                var textPattern = (TextPattern)tp;
                var text = textPattern.DocumentRange.GetText(-1) ?? "";
                var caret = 0;
                var selection = textPattern.GetSelection();
                if (selection.Length > 0)
                    caret = textPattern.DocumentRange.CompareEndpoints(TextPatternRangeEndpoint.Start, selection[0], TextPatternRangeEndpoint.Start);
                return (text, Math.Clamp(caret, 0, text.Length));
            }
            var full = MapDetailed(element);
            return (full.Node.Value ?? full.Node.Name, 0);
        }
        catch { return (null, 0); }
    }

    private bool TryTableStep(TableMove move)
    {
        try
        {
            var element = AutomationElement.FocusedElement;
            if (element == null || !element.TryGetCurrentPattern(GridItemPattern.Pattern, out var gp)) return false;
            var item = (GridItemPattern)gp;
            var cell = new TableCell(item.Current.Row, item.Current.Column, item.Current.RowSpan, item.Current.ColumnSpan);
            var grid = item.Current.ContainingGrid;
            if (grid == null || !grid.TryGetCurrentPattern(GridPattern.Pattern, out var pattern)) return false;
            var gridPattern = (GridPattern)pattern;
            var rows = gridPattern.Current.RowCount;
            var columns = gridPattern.Current.ColumnCount;
            var next = TableNavigator.Move(cell, rows, columns, move);
            var target = next == cell ? null : gridPattern.GetItem(next.Row, next.Column);
            if (next == cell || target == null) { Announce(TableNavigator.DescribeEdge(move), SpeechPriority.Focus); return true; }
            target.SetFocus();
            var (node, protection) = MapDetailed(target);
            Announce(TableNavigator.Describe(next, rows, columns, protection == FocusProtection.Safe ? node.Value ?? node.Name : null), SpeechPriority.Focus);
            return true;
        }
        catch { return false; }
    }

    /// <summary>Review by word/character/paragraph (or line). In a table cell the arrows move between cells and rows instead.</summary>
    private void ReviewStep(bool forward, bool line)
    {
        if (TryTableStep(line ? (forward ? TableMove.NextRow : TableMove.PreviousRow) : (forward ? TableMove.NextColumn : TableMove.PreviousColumn))) return;
        var (text, caret) = FocusedText();
        if (string.IsNullOrEmpty(text)) { Announce("Nothing to review here.", SpeechPriority.Focus); return; }
        if (!string.Equals(text, _reviewText, StringComparison.Ordinal)) { _reviewText = text; _reviewPosition = caret; _reviewFresh = true; }
        var granularity = line ? ReviewGranularity.Line : _reviewGranularity;
        var target = _reviewPosition;
        if (!(_reviewFresh && forward))
        {
            var moved = ReviewCursor.Move(text, _reviewPosition, granularity, forward);
            if (moved == _reviewPosition)
            {
                Announce(ReviewCursor.DescribeEdge(forward, atEndOfText: _reviewPosition == text.Length || _reviewPosition == 0) + ". " + ReviewCursor.Describe(ReviewCursor.UnitAt(text, _reviewPosition, granularity)!, ParsePunctuation(_settings().ScreenPunctuation)), SpeechPriority.Focus);
                return;
            }
            target = moved;
        }
        _reviewFresh = false;
        _reviewPosition = target;
        var unit = ReviewCursor.UnitAt(text, target, granularity);
        if (unit != null) Announce(ReviewCursor.Describe(unit, ParsePunctuation(_settings().ScreenPunctuation)), SpeechPriority.Focus);
    }

    private void ReadCaretLine()
    {
        var (text, caret) = FocusedText();
        if (string.IsNullOrEmpty(text)) { Announce("Nothing to read here.", SpeechPriority.Focus); return; }
        var unit = ReviewCursor.UnitAt(text, caret, ReviewGranularity.Line);
        Announce(unit == null ? "Nothing to read here." : ReviewCursor.Describe(unit, ParsePunctuation(_settings().ScreenPunctuation)), SpeechPriority.Focus);
        if (unit != null) { _reviewText = text; _reviewPosition = caret; _reviewFresh = true; }
    }

    private void CycleReviewGranularity()
    {
        _reviewGranularity = _reviewGranularity switch
        {
            ReviewGranularity.Word => ReviewGranularity.Character,
            ReviewGranularity.Character => ReviewGranularity.Paragraph,
            _ => ReviewGranularity.Word
        };
        _reviewText = null;
        Announce("Reviewing by " + _reviewGranularity.ToString().ToLowerInvariant() + "s.", SpeechPriority.Critical);
    }

    // ---- open windows list (P1) ----

    private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

    private void OpenWindowList()
    {
        var windows = new List<AppWindow>();
        var handles = new List<IntPtr>();
        var list = (windows, handles);
        EnumWindows((hWnd, _) =>
        {
            var w = DescribeWindow(hWnd);
            if (w != null) { list.windows.Add(w); list.handles.Add(hWnd); }
            return true;
        }, IntPtr.Zero);
        _windowHandles = handles;
        var focused = FocusedWindow();
        var focusedTitle = string.Empty;
        try { focusedTitle = focused?.Current.Name ?? ""; } catch { }
        _windows.Open(windows.OrderBy(w => w.Title, StringComparer.OrdinalIgnoreCase), focusedTitle);
        Announce(_windows.DescribeAll() + ". " + _windows.Describe(), SpeechPriority.Normal);
    }

    private void NextWindow()
    {
        if (!_windows.IsOpen) { OpenWindowList(); return; }
        if (!_windows.Move(forward: true)) { _windows.Open(_windows.Items, null); Announce("Wrapped. ", SpeechPriority.Normal); }
        Announce(_windows.Describe(), SpeechPriority.Focus);
    }

    private void ActivateAnnouncedWindow()
    {
        if (!_windows.IsOpen) { Announce("No window was announced. Open the windows list first.", SpeechPriority.Focus); return; }
        var index = _windows.Index;
        if (index < 0 || index >= _windowHandles.Count) return;
        var hWnd = _windowHandles[index];
        if (IsIconic(hWnd)) ShowWindow(hWnd, SW_RESTORE);
        SetForegroundWindow(hWnd);
        Announce("Switched to " + (_windows.Current?.Title ?? "window") + ".", SpeechPriority.Focus);
    }

    /// <summary>A visible, titled, non-tool top-level window; null when the window is not listed.</summary>
    private static AppWindow? DescribeWindow(IntPtr hWnd)
    {
        try
        {
            if (!IsWindowVisible(hWnd)) return null;
            var ex = GetWindowLong(hWnd, GWL_EXSTYLE);
            if ((ex & WS_EX_TOOLWINDOW) != 0) return null;
            int cloaked = 0;
            if (DwmGetWindowAttribute(hWnd, DWMWA_CLOAKED, out cloaked, sizeof(int)) == 0 && cloaked != 0) return null;
            var title = GetWindowText(hWnd);
            if (string.IsNullOrWhiteSpace(title)) return null;
            GetWindowThreadProcessId(hWnd, out var pid);
            var app = "";
            try
            {
                using var process = System.Diagnostics.Process.GetProcessById((int)pid);
                try { app = process.MainModule?.FileVersionInfo?.FileDescription ?? ""; } catch { }
                if (string.IsNullOrWhiteSpace(app)) app = process.ProcessName;
            }
            catch { }
            var className = GetClassName(hWnd);
            return new AppWindow(title, app, className == "#32770");
        }
        catch { return null; }
    }

    // ---- notifications (P1): the taskbar's "New notification" button carries the latest notification text as its name ----

    private void StartNotificationWatch()
    {
        try
        {
            var taskbar = AutomationElement.RootElement.FindFirst(TreeScope.Children, new PropertyCondition(AutomationElement.ClassNameProperty, "Shell_TrayWnd"));
            _notificationButton = taskbar?.FindFirst(TreeScope.Descendants, new PropertyCondition(AutomationElement.AutomationIdProperty, "NewNotification"));
            if (_notificationButton == null)
            {
                _status?.Invoke("Notification announcements are not available on this version of Windows (the notification area was not found).");
                return;
            }
            Automation.AddAutomationPropertyChangedEventHandler(_notificationButton, TreeScope.Element, OnNotificationNameChanged, AutomationElement.NameProperty);
        }
        catch (Exception ex) { _status?.Invoke($"Notification announcements could not start: {ex.Message}"); }
    }

    private void StopNotificationWatch()
    {
        try { if (_notificationButton != null) Automation.RemoveAutomationPropertyChangedEventHandler(_notificationButton, OnNotificationNameChanged); } catch { }
        _notificationButton = null;
        _notificationDeduper.Clear();
    }

    private void OnNotificationNameChanged(object sender, AutomationPropertyChangedEventArgs e)
    {
        if (!IsActive || _muted) return;
        var name = e.NewValue as string;
        if (string.IsNullOrWhiteSpace(name)) return;
        var text = NotificationPolicy.Truncate(name);
        if (_notificationDeduper.IsDuplicate(NotificationPolicy.Key(null, text))) return;
        Announce("Notification: " + text, SpeechPriority.Normal);
    }

    // ---- foreground window tracking (P1): Alt+Tab between existing windows raises no WindowOpened event ----

    private delegate void WinEventDelegate(IntPtr hHook, uint eventType, IntPtr hwnd, int idObject, int idChild, uint dwEventThread, uint dwmsEventTime);

    private void InstallForegroundHook()
    {
        if (_messageThread == null || _foregroundHook != IntPtr.Zero) return;
        try
        {
            var installed = new ManualResetEventSlim();
            _source?.Dispatcher.BeginInvoke(DispatcherPriority.Normal, new Action(() =>
            {
                try
                {
                    _foregroundDelegate = OnForegroundEvent;       // must stay referenced while hooked
                    _foregroundHook = SetWinEventHook(EVENT_SYSTEM_FOREGROUND, EVENT_SYSTEM_FOREGROUND, IntPtr.Zero, _foregroundDelegate, 0, 0, WINEVENT_OUTOFCONTEXT);
                }
                catch { }
                finally { installed.Set(); }
            }));
            installed.Wait(TimeSpan.FromSeconds(5));
        }
        catch { }
    }

    private void RemoveForegroundHook()
    {
        try { if (_foregroundHook != IntPtr.Zero) UnhookWinEvent(_foregroundHook); } catch { }
        _foregroundHook = IntPtr.Zero;
        _foregroundDelegate = null;
        _lastForeground = IntPtr.Zero;
    }

    private void OnForegroundEvent(IntPtr hHook, uint eventType, IntPtr hwnd, int idObject, int idChild, uint dwEventThread, uint dwmsEventTime)
    {
        if (!IsActive || hwnd == IntPtr.Zero || hwnd == _lastForeground) return;
        _lastForeground = hwnd;
        try
        {
            var w = DescribeWindow(hwnd);
            if (w == null || hwnd == _hotkeyHwnd) return;
            if (string.Equals(w.Title, _lastForegroundTitle, StringComparison.OrdinalIgnoreCase) && string.Equals(w.Application, _lastForegroundApp, StringComparison.Ordinal)) return;
            _lastForegroundTitle = w.Title; _lastForegroundApp = w.Application;
            Announce(ScreenReaderFormatter.DescribeWindow(w.Title, w.IsDialog) + (string.IsNullOrWhiteSpace(w.Application) ? "" : ", " + w.Application), SpeechPriority.Normal, dedupKey: $"fg:{w.Title}:{w.Application}");
        }
        catch { }
    }

    private string? _lastForegroundTitle, _lastForegroundApp;

    // ---- mouse pointer announcements (optional) ----

    private void StartMouseAnnouncements()
    {
        _mouseTimer = new Timer(_ => MouseTick(), null, 500, 500);
    }

    private void StopMouseAnnouncements()
    {
        _mouseTimer?.Dispose();
        _mouseTimer = null;
    }

    private void MouseTick()
    {
        if (!IsActive || _muted) return;
        try
        {
            GetCursorPos(out var point);
            var dx = point.X - _lastMouse.X; var dy = point.Y - _lastMouse.Y;
            if (dx * dx + dy * dy < 40 * 40) return;
            _lastMouse = new System.Windows.Point(point.X, point.Y);
            var element = AutomationElement.FromPoint(new System.Windows.Point(point.X, point.Y));
            if (element == null) return;
            var node = Map(element);
            var text = ScreenReaderFormatter.DescribePointedAt(node);
            Announce(text, SpeechPriority.Focus, dedupKey: $"mouse:{node.Role}:{node.Name}");
        }
        catch { }
    }

    // ------------------------------------------------------------ P/Invoke

    private delegate IntPtr HookProc(int nCode, IntPtr wParam, IntPtr lParam);

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X; public int Y; }

    [DllImport("user32.dll", SetLastError = true)] private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);
    [DllImport("user32.dll", SetLastError = true)] private static extern bool UnregisterHotKey(IntPtr hWnd, int id);
    [DllImport("user32.dll", SetLastError = true)] private static extern IntPtr SetWindowsHookEx(int idHook, HookProc lpfn, IntPtr hMod, uint dwThreadId);
    [DllImport("user32.dll", SetLastError = true)] private static extern bool UnhookWindowsHookEx(IntPtr hhk);
    [DllImport("user32.dll")] private static extern IntPtr CallNextHookEx(IntPtr hhk, int nCode, IntPtr wParam, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool GetKeyboardState(byte[] lpKeyState);
    [DllImport("user32.dll")] private static extern int ToUnicodeEx(uint wVirtKey, uint wScanCode, byte[] lpKeyState, [Out] StringBuilder pwszBuff, int cchBuff, uint wFlags, IntPtr dwhkl);
    [DllImport("user32.dll")] private static extern bool GetCursorPos(out POINT lpPoint);
    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool SystemParametersInfo(uint uiAction, uint uiParam, ref bool pvParam, uint fWinIni);

    private static bool IsScreenReaderFlagSet()
    {
        var flag = false;
        try { SystemParametersInfo(0x0046 /* SPI_GETSCREENREADER */, 0, ref flag, 0); } catch { }
        return flag;
    }
    [DllImport("kernel32.dll", CharSet = CharSet.Auto)] private static extern IntPtr GetModuleHandle(string? lpModuleName);
    private delegate bool EnumWindowsProcImpl(IntPtr hWnd, IntPtr lParam);
    [DllImport("user32.dll", EntryPoint = "EnumWindows")] private static extern bool EnumWindowsNative(EnumWindowsProcImpl lpEnumFunc, IntPtr lParam);
    private static bool EnumWindows(Func<IntPtr, IntPtr, bool> callback, IntPtr lParam)
    {
        var kept = new EnumWindowsProcImpl((h, l) => callback(h, l));
        var gc = System.Runtime.InteropServices.GCHandle.Alloc(kept);
        try { return EnumWindowsNative(kept, lParam); } finally { gc.Free(); }
    }
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr hWnd);
    [DllImport("user32.dll")] private static extern bool IsIconic(IntPtr hWnd);
    [DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
    [DllImport("user32.dll")] private static extern bool SetForegroundWindow(IntPtr hWnd);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr hWnd, System.Text.StringBuilder text, int count);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetClassName(IntPtr hWnd, System.Text.StringBuilder text, int count);
    [DllImport("user32.dll")] private static extern int GetWindowLong(IntPtr hWnd, int index);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint processId);
    [DllImport("dwmapi.dll")] private static extern int DwmGetWindowAttribute(IntPtr hWnd, int attribute, out int value, int size);
    [DllImport("user32.dll")] private static extern IntPtr SetWinEventHook(uint eventMin, uint eventMax, IntPtr hmodWinEventProc, WinEventDelegate lpfnWinEventProc, uint idProcess, uint idThread, uint dwFlags);
    [DllImport("user32.dll")] private static extern bool UnhookWinEvent(IntPtr hWinEventHook);
    private const int GWL_EXSTYLE = -20, WS_EX_TOOLWINDOW = 0x80, DWMWA_CLOAKED = 14, SW_RESTORE = 9;
    private const uint EVENT_SYSTEM_FOREGROUND = 0x0003, WINEVENT_OUTOFCONTEXT = 0x0000;
    private static string GetWindowText(IntPtr hWnd) { var sb = new System.Text.StringBuilder(512); GetWindowText(hWnd, sb, sb.Capacity); return sb.ToString(); }
    private static string GetClassName(IntPtr hWnd) { var sb = new System.Text.StringBuilder(256); GetClassName(hWnd, sb, sb.Capacity); return sb.ToString(); }

    public void Dispose()
    {
        if (IsActive) Stop("Tobi Assistant closed.");
        _speaker.AnnouncementCompleted -= OnAnnouncementCompleted;
    }
}
