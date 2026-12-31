using TobiAssistant.Core;
using Xunit;

namespace TobiAssistant.Core.Tests;

/// <summary>
/// TA-001A P0-1 regression tests: mixed-content page classification and
/// native/image text merging without duplicates.
/// </summary>
public class ImportPolicyTests
{
    [Theory]
    [InlineData(500, false, PageKind.NativeText)]   // pure text page
    [InlineData(500, true, PageKind.Hybrid)]        // text + embedded chart -> merge
    [InlineData(0, true, PageKind.ScannedImage)]    // image-only page -> OCR
    [InlineData(0, false, PageKind.Empty)]          // blank page -> nothing to do
    public void Classification_covers_all_page_kinds(int nativeChars, bool hasContentImage, PageKind expected)
    {
        Assert.Equal(expected, ImportPolicy.Classify(nativeChars, hasContentImage));
    }

    [Theory]
    [InlineData(149, 149, false)]   // small logo
    [InlineData(10, 10, false)]     // bullet
    [InlineData(150, 150, true)]    // content image by side
    [InlineData(200, 200, true)]
    [InlineData(80, 1000, true)]    // thin strip but big area
    public void Content_image_detection_ignores_logos_bullets_and_rules(int w, int h, bool expected)
    {
        Assert.Equal(expected, ImportPolicy.IsContentImage(w, h));
    }

    [Fact]
    public void Low_confidence_requires_valid_confidence_data()
    {
        Assert.True(ImportPolicy.IsLowConfidence(10, 3));    // data present, some low
        Assert.False(ImportPolicy.IsLowConfidence(0, 0));    // engine gave no confidences
        Assert.False(ImportPolicy.IsLowConfidence(10, 0));   // all confidences fine
    }
}

public class NativeOcrMergerTests
{
    private const string Native =
        "IN THE HIGH COURT OF GHANA\n\nThe plaintiff sued for breach of contract. Judgment was entered for the plaintiff.";

    [Fact]
    public void Image_text_not_in_native_text_is_appended()
    {
        var imageText = NativeOcrMerger.ExtractImageText(Native, new[]
        {
            "The plaintiff sued for breach of contract.",  // duplicate of native
            "Figure 1: revenue growth 2019-2026",          // image-only text
            "The plaintiff sued for breach",               // partial duplicate
            "Figure 1: revenue growth 2019-2026",          // duplicate OCR line
            "a"                                            // too short to trust
        });
        var merged = NativeOcrMerger.Merge(Native, imageText);
        Assert.Single(imageText);
        Assert.Equal("Figure 1: revenue growth 2019-2026", imageText[0]);
        Assert.StartsWith(Native, merged);                  // native text preserved first
        Assert.EndsWith("Figure 1: revenue growth 2019-2026", merged); // image text appended
    }

    [Fact]
    public void Punctuation_and_case_differences_do_not_create_duplicates()
    {
        var imageText = NativeOcrMerger.ExtractImageText("Judgment was entered, for the plaintiff.",
            new[] { "JUDGMENT WAS ENTERED FOR THE PLAINTIFF." });
        // OCR read the native text with different punctuation/case: duplicate.
        Assert.Empty(imageText);
    }

    [Fact]
    public void Normalization_strips_everything_but_letters_and_digits()
    {
        Assert.Equal("theplaintiffsued", NativeOcrMerger.NormalizeForCompare("The plaintiff sued!"));
        Assert.Equal("", NativeOcrMerger.NormalizeForCompare("— ..."));
    }

    [Fact]
    public void Merge_with_no_image_text_returns_native_unchanged()
    {
        Assert.Equal(Native, NativeOcrMerger.Merge(Native, new List<string>()));
    }
}

public class OrientationPolicyTests
{
    [Fact]
    public void Retry_only_when_first_pass_recognized_too_little()
    {
        Assert.True(OrientationPolicy.NeedsRetry(0));
        Assert.True(OrientationPolicy.NeedsRetry(39));
        Assert.False(OrientationPolicy.NeedsRetry(40));
        Assert.False(OrientationPolicy.NeedsRetry(500));
    }

    [Fact]
    public void Picks_the_rotation_with_the_most_text()
    {
        var best = OrientationPolicy.PickBest(0, new[]
        {
            (0, 5), (90, 312), (180, 8), (270, 12)
        });
        Assert.Equal(90, best);
    }

    [Fact]
    public void Ties_prefer_rotation_closest_to_base()
    {
        Assert.Equal(0, OrientationPolicy.PickBest(0, new[] { (0, 10), (90, 10), (270, 10) }));
        Assert.Equal(180, OrientationPolicy.PickBest(180, new[] { (0, 10), (180, 10) }));
    }
}

public class PdfLayoutMathTests
{
    [Fact]
    public void Portrait_image_fills_width_and_is_centered()
    {
        var fit = PdfLayoutMath.FitPage(1650, 2200);
        Assert.Equal(595, fit.DrawWidth, 1);
        Assert.Equal(793.3f, fit.DrawHeight, 1);
        Assert.Equal(0, fit.MarginX, 0.1f);
        Assert.Equal(842f / 2f - fit.DrawHeight / 2f, fit.MarginY, 0.1f);
    }

    // P0-3 regression: landscape images used to be drawn outside the page
    // bounds (top cropped). They must now fit fully inside A4, centered.
    [Fact]
    public void Landscape_image_fits_entirely_inside_the_page()
    {
        var fit = PdfLayoutMath.FitPage(2200, 1650);
        // Landscape fits by WIDTH: 2200px -> 595pt, height 1650px -> ~446pt.
        Assert.Equal(595, fit.DrawWidth, 1);
        Assert.True(fit.DrawHeight < 842, "landscape must not stretch to page height");
        Assert.Equal(446.25f, fit.DrawHeight, 2);
        // The image rectangle lies inside the page, centered.
        Assert.Equal(0, fit.MarginX, 0.1f);
        Assert.Equal((842f - fit.DrawHeight) / 2f, fit.MarginY, 0.1f);
        Assert.True(fit.MarginX >= 0 && fit.MarginY >= 0);
        Assert.True(fit.MarginX + fit.DrawWidth <= 595.01f);
        Assert.True(fit.MarginY + fit.DrawHeight <= 842.01f);
    }

    [Fact]
    public void Extreme_aspect_ratios_stay_inside_the_page()
    {
        foreach (var (w, h) in new[] { (10000, 100), (100, 10000), (1, 1), (3000, 1000) })
        {
            var fit = PdfLayoutMath.FitPage(w, h);
            Assert.True(fit.MarginX >= 0 && fit.MarginY >= 0, $"{w}x{h}");
            Assert.True(fit.MarginX + fit.DrawWidth <= 595.01f, $"{w}x{h}");
            Assert.True(fit.MarginY + fit.DrawHeight <= 842.01f, $"{w}x{h}");
        }
    }

    [Fact]
    public void Font_size_never_grows_to_force_a_fit_and_never_drops_below_minimum()
    {
        // Fits already: unchanged.
        Assert.Equal(12f, PdfLayoutMath.FitFontSize(30, 100, 12, 200));
        // Too wide: shrink proportionally, but not below 4pt.
        Assert.Equal(6f, PdfLayoutMath.FitFontSize(30, 400, 12, 200));
        Assert.Equal(4f, PdfLayoutMath.FitFontSize(30, 10000, 12, 200));
    }
}
