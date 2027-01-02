using System.Globalization;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using TobiAssistant.Core.Reading;
using TobiAssistant.Core.Voice;
using Microsoft.Win32;
using TobiAssistant.Windows.Services;
using TobiAssistant.Windows.Views;

namespace TobiAssistant.Windows;

/// <summary>
/// Shell window (TA-001A §4 redesign): sidebar navigation, the current view,
/// and the global spoken status live region. Theme palettes live in the
/// shared design system and are applied by ThemeManager.
/// </summary>
public partial class MainWindow : Window
{
    private readonly AppServices _services;
    private long _openDocumentId = -1;
    private const string NoneSelected = "Home";

    public MainWindow()
    {
        InitializeComponent();
        _services = App.Services;
        ApplyTheme();
        VersionLabel.Text = $"Version {Assembly.GetExecutingAssembly().GetName().Version?.ToString(3)}";
        ShowHome();
        UiScale.Apply(_services.Settings.Settings.FontScale);              // first: the sidebar width follows the scale
        ApplySidebar(SidebarStates.Parse(_services.Settings.Settings.SidebarState), announce: false);

        // §4: first-run onboarding — shown once, spoken by the status flow.
        if (!_services.Settings.Settings.OnboardingDone)
        {
            MessageBox.Show(this,
                "Welcome to Tobi Assistant.\n\n" +
                "Tobi reads printed and digital documents aloud, entirely on this computer. " +
                "Import a PDF or photo with Open Document, and Tobi extracts the text and reads it with your Windows voices.\n\n" +
                "Privacy by design: Tobi makes no network calls at all. Nothing you import can ever leave this PC.",
                "Welcome to Tobi Assistant",
                MessageBoxButton.OK,
                MessageBoxImage.Information);
            _services.Settings.Save(s => s.OnboardingDone = true);
            SetStatus("Welcome to Tobi Assistant. Press Alt+O to open your first document.");
        }

        // TA-001A P1-10: one-time roaming -> local storage migration result.
        if (_services.StorageMigrationMessage is { } message)
        {
            SetStatus(message);
        }

        // TA-006: voice intents from the push-to-talk service.
        _services.VoiceIntentReceived += ExecuteVoiceIntent;
        _services.Voice.Status += message => SetStatus(message, speak: false);
        // Push-to-talk (TA-MASTER-004 P0-1): F9 held = microphone open, F9 released = microphone closed.
        PreviewKeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.F9 && !_services.Voice.IsListening) { _services.Voice.StartListening(CurrentVoiceContext()); e.Handled = true; } };
        PreviewKeyUp += (_, e) => { if (e.Key == System.Windows.Input.Key.F9) { _services.Voice.StopListening(); e.Handled = true; } };
        // UI correction 2: Ctrl+B cycles the navigation width, Ctrl+Shift+B always expands it,
        // so the hidden state is always recoverable from the keyboard.
        PreviewKeyDown += (_, e) =>
        {
            if (e.Key == System.Windows.Input.Key.B && System.Windows.Input.Keyboard.Modifiers == System.Windows.Input.ModifierKeys.Control)
            {
                ApplySidebar(e.KeyboardDevice.Modifiers.HasFlag(System.Windows.Input.ModifierKeys.Shift)
                    ? SidebarState.Expanded
                    : SidebarStates.Next(_sidebarState), announce: true);
                e.Handled = true;
            }
        };

        // TA-002: Tobi Screen resumes at launch when the user previously
        // consented (Settings -> Tobi Screen). The consent is never implied.
        // TA-MASTER-004 P1: the user chooses when it starts (Never / with Tobi / at sign-in).
        var screenSettings = _services.Settings.Settings;
        if (screenSettings.TobiScreenEnabled && screenSettings.ScreenStartup != "Never")
        {
            Loaded += (_, _) => _services.Screen.Start();
        }
        // Started at sign-in: the window stays hidden; Tobi Screen runs in the background
        // and the notification-area icon offers Open / Stop / Exit.
        if (App.StartInBackground && screenSettings.TobiScreenEnabled) HideAndKeepRunning();
    }

    // ------------------------------------------------------------ P1: background operation + notification-area recovery control

    private TrayIcon? _tray;

    private void HideAndKeepRunning()
    {
        System.Windows.Application.Current.ShutdownMode = ShutdownMode.OnExplicitShutdown;   // closing the window no longer exits Tobi
        Hide();
        if (_tray == null)
        {
            _tray = new TrayIcon(this)
            {
                OnOpen = () => { Show(); WindowState = WindowState.Normal; Activate(); },
                OnStopScreenReader = () => { if (_services.Screen.IsActive) _services.Screen.Stop("Tobi Screen stopped from the notification area."); },
                OnExit = () => { _services.Screen.Stop(""); _services.Voice.CancelListening(); _services.Speaker.StopReading(); _tray?.Dispose(); _tray = null; System.Windows.Application.Current.Shutdown(); }
            };
        }
        _tray.Show("Tobi Assistant — Tobi Screen is running (double-click to open)");
    }

    /// <summary>The window was closed: exit, or keep Tobi Screen running in the background when the user chose that (P1).</summary>
    private void MainWindow_OnClosing(object sender, System.ComponentModel.CancelEventArgs e)
    {
        // With "keep running" on and Tobi Screen active, closing the visible window hides it
        // instead of exiting; a close while already hidden (e.g. from the tray menu) exits.
        var keepRunning = _services.Settings.Settings.ScreenKeepRunning && _services.Screen.IsActive;
        if (keepRunning && IsVisible) { e.Cancel = true; HideAndKeepRunning(); return; }
        _services.Speaker.StopReading();
        _services.Voice.CancelListening();   // TA-MASTER-004 P0-1: the microphone closes with the window
        _tray?.Dispose();
        System.Windows.Application.Current.Shutdown();   // ShutdownMode may be OnExplicitShutdown
    }

    public void SetStatus(string message, bool speak = true)
    {
        StatusBar.Text = message;
        if (speak && _services.Settings.Settings.SpeakStatusMessages)
        {
            _services.Speaker.Say(message);
        }
    }

    // ------------------------------------------------------------ UI correction 2: collapsible sidebar

    private SidebarState _sidebarState = SidebarState.Expanded;
    /// <summary>The sidebar's width state (expanded / compact / hidden).</summary>
    public SidebarState SidebarWidth => _sidebarState;

    private static readonly (string Full, string Short)[] NavLabels =
    {
        ("_Home", "Home"), ("My _Documents", "Docs"), ("_Reader", "Read"),
        ("_Help", "Help"), ("_Braille", "Braille"), ("_Settings", "Settings"),
    };

    /// <summary>
    /// Applies a sidebar state. The content column takes the released space automatically
    /// (the first grid column is resized). In the compact rail the buttons show short
    /// labels but keep their full accessible names; when hidden, the sidebar is collapsed,
    /// so nothing inside it can hold or trap keyboard focus — focus moves to the content.
    /// The choice is remembered and announced.
    /// </summary>
    public void ApplySidebar(SidebarState state, bool announce)
    {
        if (SidebarColumn == null || Sidebar == null) return;
        _sidebarState = state;
        var expanded = state == SidebarState.Expanded;
        var hidden = state == SidebarState.Hidden;

        // The navigation widens with the font scale so that full labels are never clipped at 200 %.
        var scale = UiScale.Current;
        SidebarColumn.Width = new GridLength(scale * (state switch { SidebarState.Expanded => 240, SidebarState.Compact => 96, _ => 0 }));
        Sidebar.Visibility = hidden ? Visibility.Collapsed : Visibility.Visible;
        BrandPanel.Visibility = expanded ? Visibility.Visible : Visibility.Collapsed;
        SidebarFooter.Visibility = expanded ? Visibility.Visible : Visibility.Collapsed;
        NavPanel.Margin = expanded ? new Thickness(0, 8, 0, 0) : new Thickness(4, 8, 4, 0);

        var buttons = new[] { NavHome, NavDocuments, NavReader, NavHelp, NavBraille, NavSettings };
        for (var i = 0; i < buttons.Length; i++)
        {
            var button = buttons[i];
            var (full, brief) = NavLabels[i];
            if (expanded)
            {
                // full text with its access key (the underscore is drawn as Alt+key by WPF)
                if (!Equals(button.Content, full)) button.Content = full;
            }
            else
            {
                // short label on ONE line (AccessText keeps the access key working)
                if (button.Content is not AccessText { Text: var t } || t != brief)
                    button.Content = new AccessText { Text = brief, TextWrapping = TextWrapping.NoWrap, TextAlignment = TextAlignment.Center };
            }
            button.Padding = expanded ? new Thickness(16, 10, 16, 10) : new Thickness(4, 10, 4, 10);
            button.HorizontalContentAlignment = expanded ? HorizontalAlignment.Left : HorizontalAlignment.Center;
            button.FontSize = expanded ? 17 : 14;
            button.ToolTip = expanded ? null : full.Replace("_", "");
            // The accessible name never changes: "My Documents" stays "My Documents".
            System.Windows.Automation.AutomationProperties.SetName(button, full.Replace("_", ""));
        }

        System.Windows.Automation.AutomationProperties.SetItemStatus(SidebarToggle, state.ToString());
        SidebarToggle.ToolTip = state switch
        {
            SidebarState.Expanded => "Navigation is expanded. Activate to make it compact.",
            SidebarState.Compact => "Navigation is compact. Activate to hide it.",
            _ => "Navigation is hidden. Activate to expand it."
        };
        _services.Settings.Save(s => s.SidebarState = SidebarStates.Name(state));

        // Focus safety: a collapsed sidebar must never keep the keyboard focus.
        if (hidden && IsFocusedWithin(Sidebar)) MoveFocusToContent();

        if (announce) SetStatus(SidebarStates.Announce(state));
    }

    private static bool IsFocusedWithin(DependencyObject element)
    {
        if (element == null) return false;
        var focused = System.Windows.Input.Keyboard.FocusedElement as DependencyObject;
        while (focused != null)
        {
            if (ReferenceEquals(focused, element)) return true;
            focused = focused is System.Windows.Media.Visual or System.Windows.Media.Media3D.Visual3D
                ? System.Windows.Media.VisualTreeHelper.GetParent(focused)
                : LogicalTreeHelper.GetParent(focused);
        }
        return false;
    }

    private void MoveFocusToContent()
    {
        var target = NavHost.Content as System.Windows.IInputElement;
        if (target != null && NavHost.Focusable) { NavHost.MoveFocus(new System.Windows.Input.TraversalRequest(System.Windows.Input.FocusNavigationDirection.First)); return; }
        SidebarToggle.Focus();
    }

    private void SidebarToggle_Click(object sender, RoutedEventArgs e) =>
        ApplySidebar(SidebarStates.Next(_sidebarState), announce: true);

    /// <summary>The view currently shown in the content area (for UI regression checks).</summary>
    public object CurrentView => NavHost.Content;

    /// <summary>The current settings (for UI regression checks).</summary>
    public TobiSettings AppSettings => _services.Settings.Settings;

    public void ShowHome() => Navigate(new HomeView(this, _services), NavHome);
    public void ShowDocuments() => Navigate(new DocumentsView(this, _services), NavDocuments);
    public void ShowSettings() => Navigate(new SettingsView(this, _services), NavSettings);
    public void ShowHelp() => Navigate(new Views.HelpView(this, _services), NavHelp);
    public void ShowBraille() => Navigate(new Views.BrailleView(this, _services), NavBraille);

    // ---------------------------------------------------------------- TA-006 Tobi Voice

    /// <summary>The document that is open right now; destructive voice confirmations are bound to it.</summary>
    private VoiceContext CurrentVoiceContext() => new(_openDocumentId > 0 ? DocumentKey(_openDocumentId) : null);
    private static string DocumentKey(long id) => id.ToString(CultureInfo.InvariantCulture);

    private void TalkButton_Down(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        _services.Voice.StartListening(CurrentVoiceContext());
        TalkButton.CaptureMouse();
    }

    private void TalkButton_Up(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        _services.Voice.StopListening();          // releases the microphone
        TalkButton.ReleaseMouseCapture();
    }

    /// <summary>Keyboard/switch users who cannot hold a button: the first activation starts listening,
    /// the second one releases the microphone (the 30 second limit also closes it).</summary>
    private void TalkButton_Click(object sender, RoutedEventArgs e)
    {
        if (_services.Voice.IsListening) _services.Voice.StopListening();
        else _services.Voice.StartListening(CurrentVoiceContext());
    }

    /// <summary>Executes a voice intent. Destructive intents arrive here only after the engine
    /// confirmed them; the engine's decision is re-checked here against the document that is open now.</summary>
    public void ExecuteVoiceIntent(TobiAssistant.Core.Voice.VoiceIntent intent)
    {
        if (intent.Command == VoiceCommandId.None) return;
        if (intent.WasConfirmation && !intent.Confirmed) return;
        var reader = NavHost.Content as ReaderView;
        switch (intent.Command)
        {
            case VoiceCommandId.GoHome: ShowHome(); break;
            case VoiceCommandId.OpenDocuments: ShowDocuments(); break;
            case VoiceCommandId.OpenSettings: ShowSettings(); break;
            case VoiceCommandId.OpenHelp: ShowHelp(); break;
            case VoiceCommandId.OpenBraille: ShowBraille(); break;
            case VoiceCommandId.SpeakFaster:
            case VoiceCommandId.SpeakSlower:
                AdjustSpeechRate(intent.Command == VoiceCommandId.SpeakFaster ? 0.15 : -0.15);
                break;
            case VoiceCommandId.MuteScreenReader: _services.Screen.ToggleMute(); break;
            case VoiceCommandId.StopScreenReader: _services.Screen.Stop(); break;
            case VoiceCommandId.DeleteAllData:
                // TA-MASTER-004 P0-3: bulk deletion by voice is disabled. The engine never produces this
                // intent; if one ever arrived it would be refused here too, not executed.
                SetStatus("Deleting everything by voice is not available. Open Settings, Privacy, to delete all data.");
                break;
            case VoiceCommandId.DeleteDocument:
                DeleteDocumentByVoice(intent);
                break;
            default:
                if (reader == null || !reader.ExecuteVoice(intent.Command, intent.Argument))
                    SetStatus("That command works while a document is open.");
                break;
        }
    }

    /// <summary>
    /// TA-MASTER-004 P0-3: a voice deletion runs only when the engine confirmed exactly this
    /// command for exactly the document that is open at this moment. The confirmation is bound
    /// to the document id that was open when "delete this document" was spoken; if another
    /// document (or no document) is open now, nothing is deleted.
    /// </summary>
    private void DeleteDocumentByVoice(VoiceIntent intent)
    {
        var context = CurrentVoiceContext();
        if (!_services.Voice.Engine.IsConfirmationValidFor(intent, context))
        {
            SetStatus("The confirmation does not match the open document, so nothing was deleted.");
            return;
        }
        var id = _openDocumentId;
        _services.Library.DeleteDocument(id);
        SetStatus("Document deleted.");
        CloseReader();
    }

    private void AdjustSpeechRate(double delta)
    {
        _services.Settings.Save(s => s.SpeechRate = Math.Clamp(s.SpeechRate + delta, 0.5, 3.0));
        _services.Speaker.ApplySettings(_services.Settings.Settings);
        SetStatus($"Speech speed { _services.Settings.Settings.SpeechRate:0.00}.");
    }

    /// <summary>Applies the user's font scale immediately (the Settings slider calls this).</summary>
    public void ApplyFontScale()
    {
        UiScale.Apply(_services.Settings.Settings.FontScale);
        ApplySidebar(_sidebarState, announce: false);                     // the navigation width follows the scale
    }

    public void ShowReader(long documentId)
    {
        _services.Speaker.StopReading();
        _openDocumentId = documentId;
        _services.Voice.SetContext(CurrentVoiceContext());   // a confirmation bound to another document is dropped
        Navigate(new ReaderView(this, _services, documentId), NavReader);
    }

    /// <summary>Called by the reader when its document closes (Back).</summary>
    public void CloseReader()
    {
        _openDocumentId = -1;
        _services.Voice.SetContext(CurrentVoiceContext());
        NavReader.IsEnabled = false;
        ShowDocuments();
    }

    private void NavReader_Click(object sender, RoutedEventArgs e)
    {
        if (_openDocumentId > 0) ShowReader(_openDocumentId);
    }

    private void Navigate(System.Windows.Controls.Control view, System.Windows.Controls.Button navButton)
    {
        NavReader.IsEnabled = _openDocumentId > 0;
        foreach (var button in new[] { NavHome, NavDocuments, NavReader, NavHelp, NavBraille, NavSettings })
            button.FontWeight = ReferenceEquals(button, navButton) ? FontWeights.Bold : FontWeights.Normal;
        NavHost.Content = view;
        // Move keyboard focus into the view for screen-reader users WITHOUT
        // changing the sidebar selection announced earlier.
        view.Focus();
    }

    private void NavHome_Click(object sender, RoutedEventArgs e) => ShowHome();
    private void NavDocuments_Click(object sender, RoutedEventArgs e) => ShowDocuments();
    private void NavHelp_Click(object sender, RoutedEventArgs e) => ShowHelp();
    private void NavBraille_Click(object sender, RoutedEventArgs e) => ShowBraille();
    private void NavSettings_Click(object sender, RoutedEventArgs e) => ShowSettings();

    /// <summary>Applies the design-system palette for the chosen theme and
    /// honors Windows' own high-contrast mode automatically (§4).</summary>
    public void ApplyTheme()
    {
        ThemeManager.Apply(
            _services.Settings.Settings.Theme == ThemeMode.System
                ? ThemeManager.EffectiveMode(_services.Settings.Settings)
                : _services.Settings.Settings.Theme,
            ThemeManager.SystemHighContrast);
        Background = (System.Windows.Media.Brush)System.Windows.Application.Current.Resources["Tobi.Background"];
        Foreground = (System.Windows.Media.Brush)System.Windows.Application.Current.Resources["Tobi.Text"];
    }

}
