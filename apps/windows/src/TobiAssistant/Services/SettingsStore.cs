using System.Text.Json;

using System.IO;

namespace TobiAssistant.Windows.Services;

public enum ThemeMode { System, Light, Dark, HighContrast }

/// <summary>
/// TA-001B P0-05: voice-gender preference. Windows reports VERIFIED gender
/// metadata for every installed voice (System.Speech VoiceInfo.Gender), so
/// Male/Female selection resolves to real voices — never pitch tricks.
/// </summary>
public enum VoiceGenderPreference { SystemDefault, Male, Female }

public sealed class TobiSettings
{
    public ThemeMode Theme { get; set; } = ThemeMode.System;
    public double FontScale { get; set; } = 1.0;        // 0.85 .. 2.0
    public double SpeechRate { get; set; } = 1.0;       // 0.5 .. 3.0 (maps to engine rate)
    public double SpeechPitch { get; set; } = 0.0;      // -5 .. 5 (engine units)
    public string? VoiceName { get; set; }              // explicit voice (overrides gender)
    /// <summary>P0-05: preferred voice gender when no explicit voice chosen.</summary>
    public VoiceGenderPreference VoiceGender { get; set; } = VoiceGenderPreference.SystemDefault;

    // ---- TA-002 Tobi Screen (Windows system-wide screen reader) ----
    /// <summary>Consent switch: Tobi Screen runs only when the user turned it on.</summary>
    public bool TobiScreenEnabled { get; set; } = false;
    public string ScreenVerbosity { get; set; } = "Medium";      // Short | Medium | Long
    public string ScreenPunctuation { get; set; } = "Some";       // None | Some | All
    public string ScreenEcho { get; set; } = "Off";               // Off | Characters | Words | CharactersAndWords
    /// <summary>Announce window changes (titles) while Tobi Screen runs.</summary>
    public bool ScreenAnnounceWindows { get; set; } = true;
    /// <summary>Mouse-pointer announcements (Ctrl+Alt+P toggles at runtime too).</summary>
    public bool ScreenMouseAnnouncements { get; set; } = false;
    /// <summary>User-customizable shortcuts: action id -> "Ctrl+Alt+T" style chord.</summary>
    public Dictionary<string, string> ScreenHotkeys { get; set; } = new();
    // ---- TA-MASTER-004 P1 ----
    /// <summary>Speak notifications from other applications (public content only, bounded, de-duplicated). Off by default.</summary>
    public bool ScreenAnnounceNotifications { get; set; } = false;
    /// <summary>Keep Tobi Screen running after the main window is closed; Tobi stays in the notification area.</summary>
    public bool ScreenKeepRunning { get; set; } = false;
    /// <summary>When Tobi Screen starts: WhenTobiStarts (with the app, if enabled) | Never | AtSignIn (also registered to start with Windows).</summary>
    public string ScreenStartup { get; set; } = "WhenTobiStarts";
    // ---- Windows UI corrections 2 / 3 ----
    /// <summary>Sidebar width the user chose: Expanded | Compact | Hidden (remembered between sessions).</summary>
    public string SidebarState { get; set; } = "Expanded";
    /// <summary>Reader: the playback panel is collapsed to the compact play/pause bar.</summary>
    public bool ReaderPlaybackCollapsed { get; set; } = false;
    /// <summary>Reader: the Original-view page and zoom controls are collapsed.</summary>
    public bool ReaderOriginalControlsCollapsed { get; set; } = false;
    public bool SpeakStatusMessages { get; set; } = true;
    /// <summary>§1 Accessible Reading View: text scale applied in the reader.</summary>
    public double ReaderFontScale { get; set; } = 1.0;
    /// <summary>§1: reading font family (Default/Serif/Monospace).</summary>
    public string ReaderFontFamily { get; set; } = "Default";
    /// <summary>§1: reading line spacing multiplier.</summary>
    public double ReaderLineSpacing { get; set; } = 1.0;
    /// <summary>§4: first-run onboarding shown?</summary>
    public bool OnboardingDone { get; set; } = false;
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
