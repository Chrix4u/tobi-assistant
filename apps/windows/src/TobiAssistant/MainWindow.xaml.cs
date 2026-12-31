using System.Windows;
using System.Windows.Media;
using Microsoft.Win32;
using TobiAssistant.Windows.Services;
using TobiAssistant.Windows.Views;

namespace TobiAssistant.Windows;

/// <summary>
/// Shell window: hosts one view at a time (Home / Documents / Reader /
/// Settings), the global spoken status region, and the light/dark palette.
/// </summary>
public partial class MainWindow : Window
{
    private readonly AppServices _services;

    public MainWindow()
    {
        InitializeComponent();
        _services = App.Services;
        ApplyTheme();
        ShowHome();

        // TA-001A P1-10: one-time roaming -> local storage migration result.
        if (_services.StorageMigrationMessage is { } message)
        {
            SetStatus(message);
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

    public void ShowHome() => Navigate(new HomeView(this, _services));
    public void ShowDocuments() => Navigate(new DocumentsView(this, _services));
    public void ShowSettings() => Navigate(new SettingsView(this, _services));
    public void ShowHelp() => Navigate(new Views.HelpView(this, _services));

    public void ShowReader(long documentId)
    {
        _services.Speaker.StopReading();
        Navigate(new ReaderView(this, _services, documentId));
    }

    private void Navigate(System.Windows.Controls.Control view)
    {
        NavHost.Content = view;
        // Move keyboard focus into the view for screen-reader users.
        view.Focus();
    }

    /// <summary>Light/dark palette. Windows "dark mode" is detected via the
    /// personalization registry key; High Contrast stays under Windows' own
    /// control (colors come from the system when it is active).</summary>
    public void ApplyTheme()
    {
        var theme = _services.Settings.Settings.Theme;
        var dark = theme switch
        {
            ThemeMode.Light => false,
            ThemeMode.Dark => true,
            _ => IsSystemDarkMode()
        };

        Background = dark ? new SolidColorBrush(Color.FromRgb(0x10, 0x13, 0x18))
                          : new SolidColorBrush(Colors.White);
        Foreground = dark ? new SolidColorBrush(Color.FromRgb(0xE1, 0xE2, 0xE8))
                          : new SolidColorBrush(Color.FromRgb(0x19, 0x1C, 0x20));
        var barBrush = dark ? new SolidColorBrush(Color.FromRgb(0x16, 0x1A, 0x20))
                            : new SolidColorBrush(Color.FromRgb(0xF0, 0xF2, 0xF5));
        StatusBar.Background = barBrush;
        StatusBar.Foreground = Foreground;
    }

    private static bool IsSystemDarkMode()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(
                @"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            return key?.GetValue("AppsUseLightTheme") is int value && value == 0;
        }
        catch
        {
            return false;
        }
    }

    private void MainWindow_OnClosing(object sender, System.ComponentModel.CancelEventArgs e)
    {
        _services.Speaker.StopReading();
    }
}
