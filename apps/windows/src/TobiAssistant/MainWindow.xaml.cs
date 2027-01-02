using System.Reflection;
using System.Windows;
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
        PreviewKeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.F9 && !_services.Voice.IsListening) { _services.Voice.StartListening(); e.Handled = true; } };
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

    private void TalkButton_Down(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        _services.Voice.StartListening();
        TalkButton.CaptureMouse();
    }

    private void TalkButton_Up(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        _services.Voice.StopListening();
        TalkButton.ReleaseMouseCapture();
    }

    /// <summary>Keyboard/switch users: activating the button starts one utterance (ends by itself after speech).</summary>
    private void TalkButton_Click(object sender, RoutedEventArgs e)
    {
        if (!_services.Voice.IsListening) _services.Voice.StartListening();
    }

    /// <summary>Executes a voice intent. Sensitive intents arrive here only after the engine confirmed them.</summary>
    public void ExecuteVoiceIntent(TobiAssistant.Core.Voice.VoiceIntent intent)
    {
        if (intent.Command == TobiAssistant.Core.Voice.VoiceCommandId.None) return;
        if (intent.WasConfirmation && !intent.Confirmed) return;
        var reader = NavHost.Content as ReaderView;
        switch (intent.Command)
        {
            case TobiAssistant.Core.Voice.VoiceCommandId.GoHome: ShowHome(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.OpenDocuments: ShowDocuments(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.OpenSettings: ShowSettings(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.OpenHelp: ShowHelp(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.OpenBraille: ShowBraille(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.SpeakFaster:
            case TobiAssistant.Core.Voice.VoiceCommandId.SpeakSlower:
                AdjustSpeechRate(intent.Command == TobiAssistant.Core.Voice.VoiceCommandId.SpeakFaster ? 0.15 : -0.15);
                break;
            case TobiAssistant.Core.Voice.VoiceCommandId.MuteScreenReader: _services.Screen.ToggleMute(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.StopScreenReader: _services.Screen.Stop(); break;
            case TobiAssistant.Core.Voice.VoiceCommandId.DeleteAllData:
                if (intent.WasConfirmation && intent.Confirmed)
                {
                    var report = _services.Library.DeleteAllData();
                    SetStatus(report.FilesFailedToDelete > 0 ? $"Deleted everything except {report.FilesFailedToDelete} files that could not be removed." : "All documents and data deleted.");
                    ShowHome();
                }
                break;
            case TobiAssistant.Core.Voice.VoiceCommandId.DeleteDocument:
                if (intent.WasConfirmation && intent.Confirmed && _openDocumentId > 0)
                {
                    var id = _openDocumentId;
                    _services.Library.DeleteDocument(id);
                    SetStatus("Document deleted.");
                    CloseReader();
                }
                break;
            default:
                if (reader == null || !reader.ExecuteVoice(intent.Command, intent.Argument))
                    SetStatus("That command works while a document is open.");
                break;
        }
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
        Navigate(new ReaderView(this, _services, documentId), NavReader);
    }

    /// <summary>Called by the reader when its document closes (Back).</summary>
    public void CloseReader()
    {
        _openDocumentId = -1;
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
    }
}
