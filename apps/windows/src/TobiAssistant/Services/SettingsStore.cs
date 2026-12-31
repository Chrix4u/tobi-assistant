using System.Text.Json;

using System.IO;

namespace TobiAssistant.Windows.Services;

public enum ThemeMode { System, Light, Dark }

public sealed class TobiSettings
{
    public ThemeMode Theme { get; set; } = ThemeMode.System;
    public double FontScale { get; set; } = 1.0;        // 0.85 .. 2.0
    public double SpeechRate { get; set; } = 1.0;       // 0.5 .. 3.0 (maps to engine rate)
    public double SpeechPitch { get; set; } = 0.0;      // -5 .. 5 (engine units)
    public string? VoiceName { get; set; }              // null = system default
    public bool SpeakStatusMessages { get; set; } = true;
}

/// <summary>JSON settings persisted next to the database. No account, no network.</summary>
public sealed class SettingsStore
{
    private static readonly JsonSerializerOptions JsonOptions =
        new() { WriteIndented = true };

    public TobiSettings Settings { get; private set; } = new();

    public event Action<TobiSettings>? Changed;

    public void Load()
    {
        try
        {
            if (File.Exists(StoragePaths.SettingsFile))
            {
                Settings = JsonSerializer.Deserialize<TobiSettings>(
                    File.ReadAllText(StoragePaths.SettingsFile)) ?? new TobiSettings();
            }
        }
        catch
        {
            Settings = new TobiSettings(); // corrupt settings must never block startup
        }
    }

    public void Save(Action<TobiSettings> mutate)
    {
        mutate(Settings);
        try
        {
            File.WriteAllText(StoragePaths.SettingsFile, JsonSerializer.Serialize(Settings, JsonOptions));
        }
        catch { /* best effort; settings also live in memory */ }
        Changed?.Invoke(Settings);
    }
}
