namespace TobiAssistant.Windows.Services;

/// <summary>
/// Composition root for the Windows app: one instance per process, wired in
/// App.OnStartup. Every UI dependency comes through here so services stay
/// unit-testable in isolation.
/// </summary>
public sealed class AppServices : IDisposable
{
    public SettingsStore Settings { get; } = new();
    public LibraryRepository Library { get; }
    public ImportService Import { get; }
    public ExportService Export { get; }
    public SpeakerService Speaker { get; } = new();
    /// <summary>TA-002: the Windows screen reader (UIA adapter + shared core).
    /// Starts only with the user's consent recorded in Settings.</summary>
    public Services.Screen.TobiScreenService Screen { get; private set; } = null!;

    /// <summary>Storage migration message (TA-001A P1-10), announced at startup.</summary>
    public string? StorageMigrationMessage => StoragePaths.MigrationMessage;

    public AppServices()
    {
        StoragePaths.EnsureRoot();
        Settings.Load();
        Library = new LibraryRepository();
        Import = new ImportService(Library);
        Export = new ExportService(Library);
        Speaker.ApplySettings(Settings.Settings);
        Screen = new Services.Screen.TobiScreenService(Speaker, () => Settings.Settings);
        Screen.AttachStore(Settings);
    }

    public void Dispose()
    {
        Screen.Dispose();
        Import.Dispose();
        Speaker.Dispose();
    }
}
