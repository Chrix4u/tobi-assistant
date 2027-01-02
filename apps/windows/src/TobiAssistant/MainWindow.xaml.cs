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
