using System.Windows;
using TobiAssistant.Windows.Services;

namespace TobiAssistant.Windows;

/// <summary>
/// Tobi Assistant for Windows: offline OCR, reading and export for blind and
/// partially sighted professionals. Everything runs on this machine; the app
/// never makes a network call.
/// </summary>
public partial class App : Application
{
    public static AppServices Services { get; private set; } = null!;

    /// <summary>Started by Windows at sign-in ("--background"): the main window stays hidden while Tobi Screen runs (TA-MASTER-004 P1).</summary>
    public static bool StartInBackground { get; private set; }

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        Services = new AppServices();
        StartInBackground = e.Args.Any(a => a.Equals("--background", StringComparison.OrdinalIgnoreCase));

        // Surface every unhandled error aloud and on screen instead of dying silently.
        DispatcherUnhandledException += (_, args) =>
        {
            MessageBox.Show(
                args.Exception.Message,
                "Tobi Assistant",
                MessageBoxButton.OK,
                MessageBoxImage.Error);
            try { Services.Speaker.Say("Something went wrong. Please try again."); } catch { }
            args.Handled = true;
        };
    }

    protected override void OnExit(ExitEventArgs e)
    {
        Services?.Dispose();
        base.OnExit(e);
    }
}
