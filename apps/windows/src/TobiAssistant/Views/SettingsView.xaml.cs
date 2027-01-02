using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using TobiAssistant.Windows.Services;
using TobiAssistant.Windows.Services.Screen;

using System;

namespace TobiAssistant.Windows.Views;

public partial class SettingsView : UserControl
{
    private readonly MainWindow _window;
    private readonly AppServices _services;
    private bool _loading = true;

    public SettingsView(MainWindow window, AppServices services)
    {
        InitializeComponent();
        _window = window;
        _services = services;
        AboutText.Text = $"Tobi Assistant {Assembly.GetExecutingAssembly().GetName().Version?.ToString(3)} (Windows)\n" +
                         "Lightworld Technologies Limited\n" +
                         "Offline OCR: Tesseract (bundled English model). Speech: Windows system voices. " +
                         "Everything runs on this PC; the app never makes a network call.";
        Load();
    }

    private void Load()
    {
        var settings = _services.Settings.Settings;
        ThemeCombo.Items.Clear();
        ThemeCombo.Items.Add("Match system");
        ThemeCombo.Items.Add("Light");
        ThemeCombo.Items.Add("Dark");
        ThemeCombo.Items.Add("High contrast");
        ThemeCombo.SelectedIndex = settings.Theme switch
        {
            ThemeMode.Light => 1,
            ThemeMode.Dark => 2,
            ThemeMode.HighContrast => 3,
            _ => 0
        };

        FontScaleSlider.Value = settings.FontScale;
        RateSlider.Value = settings.SpeechRate;
        ReaderScaleSlider.Value = settings.ReaderFontScale;
        LineSpacingSlider.Value = settings.ReaderLineSpacing;
        ReaderFontCombo.SelectedIndex = settings.ReaderFontFamily switch
        {
            "Serif" => 1,
            "Monospace" => 2,
            _ => 0
        };

        VoiceCombo.Items.Clear();
        VoiceCombo.Items.Add("System default voice");
        var voices = _services.Speaker.AvailableVoices();
        foreach (var voice in voices) VoiceCombo.Items.Add(voice);
        VoiceCombo.SelectedIndex = string.IsNullOrEmpty(settings.VoiceName)
            ? 0
            : Math.Max(0, voices.IndexOf(settings.VoiceName!) + 1);

        // P0-05: gender preference radio + HONEST availability counts.
        GenderSystem.IsChecked = settings.VoiceGender == VoiceGenderPreference.SystemDefault;
        GenderMale.IsChecked = settings.VoiceGender == VoiceGenderPreference.Male;
        GenderFemale.IsChecked = settings.VoiceGender == VoiceGenderPreference.Female;
        var (male, female) = _services.Speaker.GenderCounts();
        GenderAvailability.Text = male == 0 && female == 0
            ? "No male or female voices are installed on this PC. Install a Windows language voice pack and the options above become usable."
            : $"{male} male and {female} female voice(s) report their gender on this PC. " +
              (male == 0 ? "No male voice is installed, so the Male preference is inactive. "
               : female == 0 ? "No female voice is installed, so the Female preference is inactive. "
               : "") +
              "Unavailable preferences are shown, never simulated.";

        SpeakStatusCheck.IsChecked = settings.SpeakStatusMessages;
        LoadTobiScreen(settings);
        _loading = false;
    }

    private void ThemeCombo_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        var theme = ThemeCombo.SelectedIndex switch
        {
            1 => ThemeMode.Light,
            2 => ThemeMode.Dark,
            3 => ThemeMode.HighContrast,
            _ => ThemeMode.System
        };
        _services.Settings.Save(s => s.Theme = theme);
        _window.ApplyTheme();
    }

    private void FontScaleSlider_OnValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_loading) return;
        FontScaleLabel.Text = $"{FontScaleSlider.Value * 100:0}%";
        _services.Settings.Save(s => s.FontScale = FontScaleSlider.Value);
        _window.ApplyFontScale();                // applied at once to every control, and to the navigation width
    }

    private void ReaderFontCombo_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        var tag = (ReaderFontCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "Default";
        _services.Settings.Save(s => s.ReaderFontFamily = tag);
    }

    private void ReaderScaleSlider_OnValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_loading) return;
        ReaderScaleLabel.Text = $"{ReaderScaleSlider.Value * 100:0}%";
        _services.Settings.Save(s => s.ReaderFontScale = ReaderScaleSlider.Value);
    }

    private void LineSpacingSlider_OnValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_loading) return;
        LineSpacingLabel.Text = $"{LineSpacingSlider.Value:0.0}";
        _services.Settings.Save(s => s.ReaderLineSpacing = LineSpacingSlider.Value);
    }

    private void RateSlider_OnValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_loading) return;
        RateLabel.Text = $"{RateSlider.Value:0.0}x";
        _services.Settings.Save(s => s.SpeechRate = RateSlider.Value);
        _services.Speaker.ApplySettings(_services.Settings.Settings);
    }

    private void VoiceCombo_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        var selected = VoiceCombo.SelectedIndex == 0 ? null : (string?)VoiceCombo.SelectedItem;
        _services.Settings.Save(s => s.VoiceName = selected);
        _services.Speaker.ApplySettings(_services.Settings.Settings);
    }

    // P0-05: gender preference — explicit voice selection above overrides it.
    private void GenderSystem_OnChecked(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.VoiceGender = VoiceGenderPreference.SystemDefault);
        _services.Speaker.ApplySettings(_services.Settings.Settings);
    }

    private void GenderMale_OnChecked(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.VoiceGender = VoiceGenderPreference.Male);
        _services.Speaker.ApplySettings(_services.Settings.Settings);
    }

    private void GenderFemale_OnChecked(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.VoiceGender = VoiceGenderPreference.Female);
        _services.Speaker.ApplySettings(_services.Settings.Settings);
    }

    // ------------------------------------------------------------ TA-002 Tobi Screen

    private void LoadTobiScreen(TobiSettings settings)
    {
        TobiScreenEnable.IsChecked = settings.TobiScreenEnabled;
        ScreenVerbosityCombo.ItemsSource = new[] { "Short", "Medium", "Long" };
        ScreenVerbosityCombo.SelectedItem = TobiScreenService.ParseVerbosity(settings.ScreenVerbosity).ToString();
        ScreenPunctuationCombo.ItemsSource = new[] { "None", "Some", "All" };
        ScreenPunctuationCombo.SelectedItem = TobiScreenService.ParsePunctuation(settings.ScreenPunctuation).ToString();
        ScreenEchoCombo.ItemsSource = new[] { "Off", "Characters", "Words", "CharactersAndWords" };
        ScreenEchoCombo.SelectedItem = TobiScreenService.ParseEcho(settings.ScreenEcho).ToString();
        ScreenWindowsCheck.IsChecked = settings.ScreenAnnounceWindows;
        ScreenMouseCheck.IsChecked = settings.ScreenMouseAnnouncements;
        ScreenNotificationsCheck.IsChecked = settings.ScreenAnnounceNotifications;
        ScreenStartupCombo.ItemsSource = new[] { "When Tobi starts", "Never", "When I sign in to Windows" };
        ScreenStartupCombo.SelectedIndex = settings.ScreenStartup switch { "Never" => 1, "AtSignIn" => 2, _ => 0 };
        ScreenKeepRunningCheck.IsChecked = settings.ScreenKeepRunning;
        BuildHotkeyList(settings);
        UpdateScreenStatus();
    }

    private void BuildHotkeyList(TobiSettings settings)
    {
        var panel = new StackPanel();
        foreach (var (id, chord, label) in TobiScreenService.DefaultHotkeys)
        {
            var row = new DockPanel { Margin = new Thickness(0, 2, 0, 2) };
            var text = new TextBlock { Text = label + ":", Width = 260, VerticalAlignment = VerticalAlignment.Center, TextWrapping = TextWrapping.Wrap };
            var box = new TextBox { Width = 180, Text = settings.ScreenHotkeys.TryGetValue(id, out var c) ? c : chord };
            System.Windows.Automation.AutomationProperties.SetName(box, $"Shortcut for {label}");
            box.LostFocus += (_, _) =>
            {
                var value = box.Text.Trim();
                var (modifiers, vk) = TobiScreenService.ParseChord(value);
                if (vk == 0 || modifiers == 0)
                {
                    box.Text = chord; // invalid chords fall back to the default
                    ScreenStatus.Text = "A shortcut needs a modifier (Control, Alt or Shift) plus a key or arrow.";
                    return;
                }
                _services.Settings.Save(s => s.ScreenHotkeys[id] = value);
            };
            DockPanel.SetDock(text, Dock.Left);
            row.Children.Add(text);
            row.Children.Add(box);
            panel.Children.Add(row);
        }
        HotkeyList.Items.Clear();
        HotkeyList.Items.Add(panel);
    }

    private void UpdateScreenStatus()
    {
        ScreenStartStop.Content = _services.Screen.IsActive ? "_Stop Tobi Screen now" : "_Start Tobi Screen now";
        ScreenStatus.Text = _services.Screen.IsActive
            ? (_services.Screen.IsMuted ? "Tobi Screen is running, speech muted (Control Alt M resumes)." : "Tobi Screen is running. Control Alt M mutes speech; Control Alt X stops Tobi Screen.")
            : "Tobi Screen is stopped.";
        if (_services.Screen.IsActive && _services.Screen.FailedHotkeys.Count > 0)
            ScreenStatus.Text += " Shortcuts already used by another program: " + string.Join(", ", _services.Screen.FailedHotkeys) + ".";
    }

    private void TobiScreenEnable_OnChanged(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        var enabled = TobiScreenEnable.IsChecked == true;
        _services.Settings.Save(s => s.TobiScreenEnabled = enabled);
        if (enabled) _services.Screen.Start();
        else _services.Screen.Stop("Tobi Screen turned off in Settings.");
        UpdateScreenStatus();
    }

    private void ScreenStartStop_Click(object sender, RoutedEventArgs e)
    {
        if (_services.Screen.IsActive) _services.Screen.Stop();
        else
        {
            // starting from the button IS the consent
            _services.Settings.Save(s => s.TobiScreenEnabled = true);
            _services.Screen.Start();
        }
        UpdateScreenStatus();
    }

    private void ScreenVerbosity_OnChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenVerbosity = ScreenVerbosityCombo.SelectedItem?.ToString() ?? "Medium");
    }

    private void ScreenPunctuation_OnChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenPunctuation = ScreenPunctuationCombo.SelectedItem?.ToString() ?? "Some");
    }

    private void ScreenEcho_OnChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenEcho = ScreenEchoCombo.SelectedItem?.ToString() ?? "Off");
        if (_services.Screen.IsActive)
            ScreenStatus.Text = "Keyboard echo changes take effect the next time Tobi Screen starts.";
    }

    private void ScreenWindows_OnChanged(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenAnnounceWindows = ScreenWindowsCheck.IsChecked == true);
    }

    private void ScreenMouse_OnChanged(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenMouseAnnouncements = ScreenMouseCheck.IsChecked == true);
    }

    private void ScreenNotifications_OnChanged(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenAnnounceNotifications = ScreenNotificationsCheck.IsChecked == true);
        if (_services.Screen.IsActive) _services.Screen.Restart();   // the notification watcher starts and stops with Tobi Screen
    }

    private void ScreenStartup_OnChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading || ScreenStartupCombo.SelectedIndex < 0) return;
        var value = ScreenStartupCombo.SelectedIndex switch { 1 => "Never", 2 => "AtSignIn", _ => "WhenTobiStarts" };
        _services.Settings.Save(s => s.ScreenStartup = value);
        var error = StartupRegistration.Apply(value);
        if (error != null) ScreenStatus.Text = error;
    }

    private void ScreenKeepRunning_OnChanged(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.ScreenKeepRunning = ScreenKeepRunningCheck.IsChecked == true);
    }

    /// <summary>§2 parity: a working Test Voice control that reports what was
    /// actually spoken, with the effective voice and rate for diagnosis.</summary>
    private void TestVoice_Click(object sender, RoutedEventArgs e)
    {
        _services.Speaker.ApplySettings(_services.Settings.Settings);
        TestVoiceResult.Text = "Speaking the test sentence…";
        var voice = string.IsNullOrEmpty(_services.Settings.Settings.VoiceName)
            ? "system default"
            : _services.Settings.Settings.VoiceName;
        _services.Speaker.Say("This is a test of the Tobi reading voice.");
        var timer = new System.Windows.Threading.DispatcherTimer
        {
            Interval = TimeSpan.FromSeconds(2.5)
        };
        timer.Tick += (_, _) =>
        {
            timer.Stop();
            TestVoiceResult.Text = $"Test spoken with the {voice} voice at {_services.Settings.Settings.SpeechRate:0.0}x. " +
                                   "If you heard nothing, check the speakers and the system volume mixer.";
        };
        timer.Start();
    }

    private void SpeakStatusCheck_OnChanged(object sender, RoutedEventArgs e)
    {
        if (_loading) return;
        _services.Settings.Save(s => s.SpeakStatusMessages = SpeakStatusCheck.IsChecked == true);
    }

    private void DeleteAll_Click(object sender, RoutedEventArgs e)
    {
        var confirmed = MessageBox.Show(
            "Delete ALL documents and data? Everything Tobi Assistant has stored on this computer will be permanently removed. This cannot be undone.",
            "Delete everything?",
            MessageBoxButton.YesNo,
            MessageBoxImage.Warning,
            MessageBoxResult.No);
        if (confirmed != MessageBoxResult.Yes) return;
        // DeleteReport: any files that could not be removed are announced (P1-11).
        var report = _services.Library.DeleteAllData();
        _window.SetStatus(report.FilesFailedToDelete > 0
            ? $"All library data deleted, but {report.FilesFailedToDelete} file(s) could not be removed. " +
              "Free up space and try again, or remove them manually."
            : "All data deleted.");
    }
}
