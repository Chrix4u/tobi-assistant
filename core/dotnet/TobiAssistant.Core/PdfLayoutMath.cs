namespace TobiAssistant.Core;

/// <summary>
/// Shared geometry for image-page PDF export (TA-001A P0-3): every exported
/// page is A4 portrait; the page image is fitted inside it preserving aspect
/// ratio and centered, so no part of a landscape or oddly shaped image is
/// ever cropped. Pure logic, unit-tested; Kotlin twin:
/// domain/PdfLayoutMath.kt.
/// </summary>
public static class PdfLayoutMath
{
    public const float PageWidth = 595f;   // A4 in points
    public const float PageHeight = 842f;

    public readonly record struct Placement(
        float DrawWidth, float DrawHeight, float MarginX, float MarginY);

    /// <summary>Fits an image into A4 preserving aspect ratio, centered.</summary>
    public static Placement FitPage(int imageWidth, int imageHeight)
    {
        var w = (float)imageWidth;
        var h = (float)imageHeight;
        if (w <= 0 || h <= 0) return new Placement(PageWidth, PageHeight, 0f, 0f);
        var scale = MathF.Min(PageWidth / w, PageHeight / h);
        var drawW = w * scale;
        var drawH = h * scale;
        return new Placement(drawW, drawH, (PageWidth - drawW) / 2f, (PageHeight - drawH) / 2f);
    }

    /// <summary>Minimum font size for the invisible text layer.</summary>
    public const float MinInvisibleFontSize = 4f;
    /// <summary>Maximum font size for the invisible text layer.</summary>
    public const float MaxInvisibleFontSize = 36f;
    /// <summary>Fraction of the OCR line box height used as the font size.</summary>
    public const float LineHeightFontFactor = 0.8f;

    /// <summary>
    /// Font size for one invisible OCR line, fitted to the available width.
    /// Never enlarges beyond the line-box-derived size, never below 4pt.
    /// </summary>
    public static float FitFontSize(float boxHeightScaled, float textWidthAtBase, float baseFontSize, float availableWidth)
    {
        if (textWidthAtBase <= availableWidth || textWidthAtBase <= 0) return baseFontSize;
        var fitted = baseFontSize * (availableWidth / textWidthAtBase);
        return MathF.Max(MinInvisibleFontSize, MathF.Min(fitted, baseFontSize));
    }

    /// <summary>
    /// Vertical stacking step for text that still does not fit at the
    /// minimum font size (segments continue on the line below).
    /// </summary>
    public static float StackStep(float fontSize) => fontSize * 1.2f;
}
