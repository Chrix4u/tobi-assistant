namespace TobiAssistant.Core;

public sealed record PageColor(string Name, int Percent);
public sealed record PageAppearance(string Orientation, int Width, int Height, int DarkPercent, int LightPercent,
                                    IReadOnlyList<PageColor> Colors)
{
    public string Describe() =>
        $"{Orientation} page, {Width} by {Height} rendered pixels. About {DarkPercent}% near-black and {LightPercent}% near-white samples. " +
        $"Main sampled colors: {string.Join(", ", Colors.Select(c => $"{c.Name} {c.Percent}%"))}. " +
        "Measured page appearance only, not object recognition, identity, scene or safety information.";
}

/// <summary>Deterministic on-device analysis of a bounded uniform pixel sample.
/// Transparency is composited on white. No scene, identity or color calibration claims.</summary>
public static class PageVision
{
    public static PageAppearance Analyze(int width, int height, IReadOnlyList<uint> pixels)
    {
        if (width <= 0 || height <= 0 || pixels.Count is < 1 or > 1024)
            throw new ArgumentException("Page appearance requires a rendered page and 1–1024 sampled pixels.");
        var colors = new Dictionary<string, int>(StringComparer.Ordinal);
        var dark = 0; var light = 0;
        foreach (var argb in pixels)
        {
            var a = (int)(argb >> 24);
            int Blend(int c) => (c * a + 255 * (255 - a) + 127) / 255;
            var r = Blend((int)(argb >> 16 & 255));
            var g = Blend((int)(argb >> 8 & 255));
            var b = Blend((int)(argb & 255));
            var max = Math.Max(r, Math.Max(g, b)); var min = Math.Min(r, Math.Min(g, b));
            if (max <= 64) dark++;
            if (min >= 192) light++;
            var name = ColorName(r,g,b,max,min);
            colors[name] = colors.GetValueOrDefault(name) + 1;
        }
        int Percent(int count) => (100 * count + pixels.Count / 2) / pixels.Count;
        return new(width == height ? "Square" : width > height ? "Landscape" : "Portrait", width, height,
            Percent(dark), Percent(light), colors.OrderByDescending(kv => kv.Value).ThenBy(kv => kv.Key, StringComparer.Ordinal)
            .Take(5).Select(kv => new PageColor(kv.Key, Percent(kv.Value))).ToList());
    }

    private static string ColorName(int r, int g, int b, int max, int min)
    {
        if (max <= 64) return "Black";
        if (min >= 192 && max - min < 32) return "White";
        if (max - min < 32) return "Gray";
        var delta = (double)(max - min);
        var hue = max == r ? 60 * ((g - b) / delta) : max == g ? 60 * ((b - r) / delta + 2) : 60 * ((r - g) / delta + 4);
        if (hue < 0) hue += 360;
        return hue switch
        {
            < 15 or >= 345 => "Red",
            < 45 => max < 150 ? "Brown" : "Orange",
            < 70 => "Yellow", < 165 => "Green", < 195 => "Cyan",
            < 255 => "Blue", < 305 => "Purple", _ => "Magenta"
        };
    }
}
