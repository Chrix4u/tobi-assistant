using System.Diagnostics;
using Microsoft.Win32;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// TA-MASTER-004 P1 — user-selectable startup behaviour for Tobi Screen.
/// <list type="bullet">
/// <item><c>WhenTobiStarts</c> (default): Tobi Screen starts whenever Tobi Assistant is started, if it is enabled.</item>
/// <item><c>Never</c>: it starts only when the user starts it (Settings or the Toggle shortcut).</item>
/// <item><c>AtSignIn</c>: additionally registers Tobi Assistant in the current user's Windows sign-in
/// items (HKCU "Run", per-user, no administrator rights) with the <c>--background</c> argument, so
/// Tobi Screen is available after sign-in without opening the window. Nothing is registered for
/// any other value, and the registration is removed again when the user leaves this mode.</item>
/// </list>
/// </summary>
public static class StartupRegistration
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string ValueName = "Tobi Assistant";

    /// <summary>Applies the registration for a startup mode. Returns an error text, or null on success.</summary>
    public static string? Apply(string? startupMode)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey, writable: true);
            if (key == null) return "Windows sign-in items could not be opened; the start-up choice was saved for Tobi Assistant only.";
            if (startupMode == "AtSignIn")
            {
                var exe = Environment.ProcessPath ?? Process.GetCurrentProcess().MainModule?.FileName;
                if (string.IsNullOrEmpty(exe)) return "The Tobi Assistant program path could not be found; start at sign-in was not registered.";
                key.SetValue(ValueName, $"\"{exe}\" --background", RegistryValueKind.String);
            }
            else
            {
                key.DeleteValue(ValueName, throwOnMissingValue: false);
            }
            return null;
        }
        catch (Exception ex)
        {
            return "The start-at-sign-in setting could not be applied: " + ex.Message;
        }
    }

    /// <summary>True when Tobi Assistant is currently registered to start at sign-in.</summary>
    public static bool IsRegistered()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey);
            return key?.GetValue(ValueName) is string s && s.Contains("--background", StringComparison.OrdinalIgnoreCase);
        }
        catch { return false; }
    }
}
