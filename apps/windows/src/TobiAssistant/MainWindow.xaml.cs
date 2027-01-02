using System.Globalization;
using System.Reflection;
using System.Windows;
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

        // TA-002: Tobi Screen resumes at launch when the user previously
        // consented (Settings -> Tobi Screen). The consent is never implied.
        if (_services.Settings.Settings.TobiScreenEnabled)
        {
            Loaded += (_, _) => _services.Screen.Start();
        }
    }

    public void SetStatus(string message, bool speak = true)
    {
        StatusBar.Text = message;
        if (speak && _services.Settings.Settings.SpeakStatusMessages)
        {
            _services.Speaker.Say(message);
        }
    }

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

    private void MainWindow_OnClosing(object sender, System.ComponentModel.CancelEventArgs e)
    {
        _services.Speaker.StopReading();
        _services.Voice.CancelListening();   // TA-MASTER-004 P0-1: the microphone closes with the window
    }
}
