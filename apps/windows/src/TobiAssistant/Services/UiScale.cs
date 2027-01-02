using System.Windows;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Applies the user's font-scale setting to every control (the "Font scale" slider in
/// Settings). The design-system styles and views read <c>Tobi.BaseFontSize</c>,
/// <c>Tobi.Font12</c>…<c>Tobi.Font34</c> and <c>Tobi.DatePickerWidth</c> as dynamic
/// resources, so one call re-sizes every interface text (and the date fields) at once.
/// Text drawn with a special-purpose font (the Braille cells) keeps its own size.
/// </summary>
public static class UiScale
{
    public const double BaseFontSize = 18.0;
    public const double DatePickerWidth = 210.0;

    /// <summary>The fixed text sizes the interface uses (points at 100 %).</summary>
    public static readonly double[] TextSizes = { 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 24, 28, 30, 34 };

    /// <summary>The scale currently applied (1.0 until <see cref="Apply"/> runs).</summary>
    public static double Current { get; private set; } = 1.0;

    public static void Apply(double scale)
    {
        var s = double.IsNaN(scale) || scale <= 0 ? 1.0 : Math.Clamp(scale, 0.85, 2.0);
        Current = s;
        var resources = Application.Current?.Resources;
        if (resources == null) return;
        resources["Tobi.BaseFontSize"] = BaseFontSize * s;
        // 210 px at 100 %. The field grows by half of the font growth: a short date needs about
        // 225 px at 150 % and 275 px at 200 %, and two full-size fields would push a date-range
        // group past the edge of a 1280 px window (seen in the 150 % render).
        resources["Tobi.DatePickerWidth"] = DatePickerWidth + 100 * (s - 1);
        foreach (var size in TextSizes)
            resources[$"Tobi.Font{size}"] = size * s;
    }
}
