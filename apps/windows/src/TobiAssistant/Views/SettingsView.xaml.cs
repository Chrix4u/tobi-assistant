using System.Windows;
using System.Windows.Controls;
using TobiAssistant.Windows.Services;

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
        Load();
    }

    private void Load()
    {
        var settings = _services.Settings.Settings;
        ThemeCombo.Items.Clear();
        ThemeCombo.Items.Add("Match system");
        ThemeCombo.Items.Add("Light");
        ThemeCombo.Items.Add("Dark");
        ThemeCombo.SelectedIndex = settings.Theme switch
        {
            ThemeMode.Light => 1,
            ThemeMode.Dark => 2,
            _ => 0
        };

        FontScaleSlider.Value = settings.FontScale;
        RateSlider.Value = settings.SpeechRate;

        VoiceCombo.Items.Clear();
        VoiceCombo.Items.Add("System default voice");
        var voices = _services.Speaker.AvailableVoices();
        foreach (var voice in voices) VoiceCombo.Items.Add(voice);
        VoiceCombo.SelectedIndex = string.IsNullOrEmpty(settings.VoiceName)
            ? 0
            : Math.Max(0, voices.IndexOf(settings.VoiceName!) + 1);

        SpeakStatusCheck.IsChecked = settings.SpeakStatusMessages;
        _loading = false;
    }

    private void ThemeCombo_OnSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading) return;
        var theme = ThemeCombo.SelectedIndex switch
        {
            1 => ThemeMode.Light,
            2 => ThemeMode.Dark,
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

    private void Back_Click(object sender, RoutedEventArgs e) => _window.ShowHome();
}
