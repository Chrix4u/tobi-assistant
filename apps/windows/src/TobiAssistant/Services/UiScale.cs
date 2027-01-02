using System.Windows;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Applies the user's font-scale setting to every control (the "Font scale" slider in
/// Settings). The design-system styles read <c>Tobi.BaseFontSize</c> as a dynamic resource,
/// so one assignment re-sizes buttons, text boxes, check boxes, combo boxes and text.
/// </summary>
public static class UiScale
{
    public const double BaseFontSize = 18.0;

    public static void Apply(double scale)
    {
        if (Application.Current?.Resources == null) return;
        var s = double.IsNaN(scale) || scale <= 0 ? 1.0 : Math.Clamp(scale, 0.85, 2.0);
        Application.Current.Resources["Tobi.BaseFontSize"] = BaseFontSize * s;
    }
}
