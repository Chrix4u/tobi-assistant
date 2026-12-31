using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using Tesseract;
using TobiAssistant.Core;

namespace TobiAssistant.Windows.Services;

public sealed record OcrPageResult(int Width, int Height, string Text, List<OcrLine> Lines)
{
    public string FullText => Text;
}

/// <summary>
/// Offline OCR using Tesseract with the bundled English fast model
/// (core/contracts: IOcrEngine v1). Recognized line boxes are kept for the
/// searchable-PDF export. The netstandard build of the wrapper has no
/// Bitmap→Pix converter, so bitmaps go through a temporary JPEG.
/// </summary>
public sealed class TesseractOcrEngine : IDisposable
{
    private readonly TesseractEngine _engine;
    private readonly object _lock = new();

    public TesseractOcrEngine(string tessdataFolder)
    {
        _engine = new TesseractEngine(tessdataFolder, "eng", EngineMode.Default)
        {
            DefaultPageSegMode = PageSegMode.Auto
        };
    }

    public OcrPageResult RecognizeFile(string imagePath)
    {
        using var pix = Pix.LoadFromFile(imagePath);
        return Recognize(pix);
    }

    public OcrPageResult Recognize(Bitmap bitmap)
    {
        var temp = Path.Combine(Path.GetTempPath(), $"tobi-ocr-{Guid.NewGuid():N}.jpg");
        try
        {
            ImageTools.SaveJpeg(bitmap, temp);
            return RecognizeFile(temp);
        }
        finally
        {
            try { File.Delete(temp); } catch { }
        }
    }

    private OcrPageResult Recognize(Pix pix)
    {
        lock (_lock)
        {
            using var page = _engine.Process(pix, null);
            var text = page.GetText() ?? string.Empty;
            var lines = new List<OcrLine>();

            using var iterator = page.GetIterator();
            if (iterator != null)
            {
                iterator.Begin(); // positions at the first text block (void in 5.2.0)
                while (true)
                {
                    var lineText = iterator.GetText(PageIteratorLevel.TextLine);
                    if (!string.IsNullOrWhiteSpace(lineText) &&
                        iterator.TryGetBoundingBox(PageIteratorLevel.TextLine, out var box))
                    {
                        lines.Add(new OcrLine(
                            lineText.Trim(),
                            box.X1, box.Y1,
                            box.X2 - box.X1, box.Y2 - box.Y1));
                    }
                    if (!iterator.Next(PageIteratorLevel.TextLine)) break;
                }
            }
            return new OcrPageResult(pix.Width, pix.Height, text, lines);
        }
    }

    public void Dispose() => _engine.Dispose();
}

/// <summary>Bitmap decode, auto-contrast and JPEG storage helpers.</summary>
public static class ImageTools
{
    public const int MaxSide = 2400;

    public static Bitmap? DecodeScaled(string path)
    {
        if (!File.Exists(path) || new FileInfo(path).Length == 0) return null;
        try
        {
            using var raw = new Bitmap(path);
            var scale = Math.Min(1.0, (double)MaxSide / Math.Max(raw.Width, raw.Height));
            if (scale >= 0.999) return new Bitmap(raw);
            return new Bitmap(raw, (int)(raw.Width * scale), (int)(raw.Height * scale));
        }
        catch
        {
            return null; // corrupt/unsupported image
        }
    }

    /// <summary>Grayscale percentile contrast stretch for faint scans.</summary>
    public static Bitmap EnhanceContrast(Bitmap source)
    {
        if (source.Width * source.Height > 4_000_000) return source;

        var data = source.LockBits(
            new Rectangle(0, 0, source.Width, source.Height),
            ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);

        var pixels = new byte[data.Stride * data.Height];
        System.Runtime.InteropServices.Marshal.Copy(data.Scan0, pixels, 0, pixels.Length);

        // Luma histogram over BGRA bytes.
        var histogram = new int[256];
        for (var i = 0; i < pixels.Length; i += 4)
        {
            var y = (pixels[i + 2] * 299 + pixels[i + 1] * 587 + pixels[i] * 114) / 1000;
            histogram[y]++;
        }
        var total = source.Width * source.Height;
        var low = Percentile(histogram, total, 0.01);
        var high = Percentile(histogram, total, 0.99);
        if (high - low >= 110) // already healthy contrast
        {
            source.UnlockBits(data);
            return source;
        }
        var range = Math.Max(1, high - low);
        for (var i = 0; i < pixels.Length; i += 4)
        {
            var y = (pixels[i + 2] * 299 + pixels[i + 1] * 587 + pixels[i] * 114) / 1000;
            var stretched = Math.Clamp((y - low) * 255 / range, 0, 255);
            pixels[i] = (byte)stretched;
            pixels[i + 1] = (byte)stretched;
            pixels[i + 2] = (byte)stretched;
        }
        System.Runtime.InteropServices.Marshal.Copy(pixels, 0, data.Scan0, pixels.Length);
        source.UnlockBits(data);
        return source;
    }

    private static int Percentile(int[] histogram, int total, double fraction)
    {
        var acc = 0;
        var target = (int)(total * fraction);
        for (var i = 0; i < histogram.Length; i++)
        {
            acc += histogram[i];
            if (acc >= target) return i;
        }
        return 255;
    }

    public static string SaveJpeg(Bitmap bitmap, string targetPath, long quality = 85)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(targetPath)!);
        var codec = ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == System.Drawing.Imaging.ImageFormat.Jpeg.Guid);
        var parameters = new EncoderParameters(1);
        parameters.Param[0] = new EncoderParameter(Encoder.Quality, quality);
        bitmap.Save(targetPath, codec, parameters);
        return targetPath;
    }
}
