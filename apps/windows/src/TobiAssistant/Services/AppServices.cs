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
    }

    public void Dispose()
    {
        Import.Dispose();
        Speaker.Dispose();
    }
}
