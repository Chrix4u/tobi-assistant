using System.Windows;
using System.Windows.Media;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// TA-001A §4: the Tobi design system palette. One set of semantic keys is
/// referenced with DynamicResource everywhere; switching themes replaces the
/// VALUES, so every control restyles instantly. High-contrast mode uses the
/// strongest possible contrast (black/white/yellow) and is also applied
/// automatically when Windows itself runs in high contrast.
/// </summary>
public static class ThemeManager
{
    public static readonly string[] PaletteKeys =
    {
        "Tobi.Background", "Tobi.Surface", "Tobi.SurfaceAlt", "Tobi.Border",
        "Tobi.Text", "Tobi.TextSubtle", "Tobi.Primary", "Tobi.OnPrimary",
        "Tobi.PrimaryHover", "Tobi.PrimarySoft", "Tobi.Accent",
        "Tobi.Highlight", "Tobi.HighlightText", "Tobi.Danger", "Tobi.Shadow"
    };

    public static void Apply(ThemeMode mode, bool systemHighContrast)
    {
        if (systemHighContrast || mode == ThemeMode.HighContrast)
        {
            SetPalette(
                background: Color.FromRgb(0x00, 0x00, 0x00),
                surface: Color.FromRgb(0x00, 0x00, 0x00),
                surfaceAlt: Color.FromRgb(0x11, 0x11, 0x11),
                border: Color.FromRgb(0xFF, 0xFF, 0xFF),
                text: Color.FromRgb(0xFF, 0xFF, 0xFF),
                textSubtle: Color.FromRgb(0xE0, 0xE0, 0xE0),
                primary: Color.FromRgb(0xFF, 0xD4, 0x00),
                onPrimary: Color.FromRgb(0x00, 0x00, 0x00),
                primaryHover: Color.FromRgb(0xFF, 0xE3, 0x3F),
                primarySoft: Color.FromRgb(0x33, 0x2B, 0x00),
                accent: Color.FromRgb(0xFF, 0xD4, 0x00),
                highlight: Color.FromRgb(0xFF, 0xD4, 0x00),
                highlightText: Color.FromRgb(0x00, 0x00, 0x00),
                danger: Color.FromRgb(0xFF, 0x6B, 0x6B));
        }
        else if (mode == ThemeMode.Dark)
        {
            SetPalette(
                background: Color.FromRgb(0x14, 0x16, 0x1C),
                surface: Color.FromRgb(0x1D, 0x20, 0x28),
                surfaceAlt: Color.FromRgb(0x26, 0x2A, 0x34),
                border: Color.FromRgb(0x34, 0x39, 0x46),
                text: Color.FromRgb(0xEC, 0xEE, 0xF4),
                textSubtle: Color.FromRgb(0xA8, 0xAF, 0xBF),
                primary: Color.FromRgb(0x8F, 0xB1, 0xFF),
                onPrimary: Color.FromRgb(0x11, 0x18, 0x2E),
                primaryHover: Color.FromRgb(0xAD, 0xC5, 0xFF),
                primarySoft: Color.FromRgb(0x24, 0x2E, 0x4A),
                accent: Color.FromRgb(0x8F, 0xB1, 0xFF),
                highlight: Color.FromRgb(0x4A, 0x3F, 0x0F),
                highlightText: Color.FromRgb(0xFF, 0xE2, 0x9A),
                danger: Color.FromRgb(0xFF, 0x8A, 0x80));
        }
        else
        {
            SetPalette(
                background: Color.FromRgb(0xF6, 0xF7, 0xFB),
                surface: Color.FromRgb(0xFF, 0xFF, 0xFF),
                surfaceAlt: Color.FromRgb(0xEE, 0xF0, 0xF6),
                border: Color.FromRgb(0xE2, 0xE6, 0xEF),
                text: Color.FromRgb(0x1B, 0x1E, 0x28),
                textSubtle: Color.FromRgb(0x5A, 0x61, 0x72),
                primary: Color.FromRgb(0x2F, 0x6F, 0xED),
                onPrimary: Color.FromRgb(0xFF, 0xFF, 0xFF),
                primaryHover: Color.FromRgb(0x24, 0x5B, 0xCF),
                primarySoft: Color.FromRgb(0xE3, 0xEB, 0xFD),
                accent: Color.FromRgb(0x2F, 0x6F, 0xED),
                highlight: Color.FromRgb(0xFF, 0xE1, 0x82),
                highlightText: Color.FromRgb(0x1B, 0x1E, 0x28),
                danger: Color.FromRgb(0xC6, 0x28, 0x28));
        }
    }

    private static void SetPalette(
        Color background, Color surface, Color surfaceAlt, Color border,
        Color text, Color textSubtle, Color primary, Color onPrimary,
        Color primaryHover, Color primarySoft, Color accent,
        Color highlight, Color highlightText, Color danger)
    {
        var resources = Application.Current.Resources;
        resources["Tobi.Background"] = new SolidColorBrush(background);
        resources["Tobi.Surface"] = new SolidColorBrush(surface);
        resources["Tobi.SurfaceAlt"] = new SolidColorBrush(surfaceAlt);
        resources["Tobi.Border"] = new SolidColorBrush(border);
        resources["Tobi.Text"] = new SolidColorBrush(text);
        resources["Tobi.TextSubtle"] = new SolidColorBrush(textSubtle);
        resources["Tobi.Primary"] = new SolidColorBrush(primary);
        resources["Tobi.OnPrimary"] = new SolidColorBrush(onPrimary);
        resources["Tobi.PrimaryHover"] = new SolidColorBrush(primaryHover);
        resources["Tobi.PrimarySoft"] = new SolidColorBrush(primarySoft);
        resources["Tobi.Accent"] = new SolidColorBrush(accent);
        resources["Tobi.Highlight"] = new SolidColorBrush(highlight);
        resources["Tobi.HighlightText"] = new SolidColorBrush(highlightText);
        resources["Tobi.Danger"] = new SolidColorBrush(danger);
        resources["Tobi.Shadow"] = new SolidColorBrush(Color.FromArgb(0x22, 0x00, 0x00, 0x00));
    }

    /// <summary>Resolves System theme to the effective Light/Dark choice.</summary>
    public static ThemeMode EffectiveMode(TobiSettings settings)
    {
        if (settings.Theme == ThemeMode.HighContrast) return ThemeMode.HighContrast;
        if (settings.Theme == ThemeMode.System)
        {
            try
            {
                // Registry read of the apps-use-light-theme key (no WPF API).
                using var key = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(
                    @"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
                if (key?.GetValue("AppsUseLightTheme") is int value && value == 0)
                    return ThemeMode.Dark;
            }
            catch { }
            return ThemeMode.Light;
        }
        return settings.Theme;
    }

    public static bool SystemHighContrast =>
        System.Windows.SystemParameters.HighContrast;
}
