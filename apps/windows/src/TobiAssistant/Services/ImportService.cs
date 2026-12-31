using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Text.Json;
using TobiAssistant.Core;

namespace TobiAssistant.Windows.Services;

public sealed class ImportException(string message) : Exception(message);

/// <summary>Import outcome: document id plus per-page statistics (TA-001A P0-5/P0-6).</summary>
public sealed record ImportResult(long DocumentId, ImportSummary Summary);

/// <summary>
/// Windows import pipeline (mirrors the Android one):
///   images -> decode (EXIF-oriented) -> auto-contrast -> Tesseract OCR
///            (with 90/180/270 retry when the first pass finds nothing)
///   PDFs   -> PdfPig native text per page, classified (TA-001A P0-1):
///            native text / hybrid (native + merged image text) / scanned
///            (rendered via PDFium + OCR) / empty (stored, reported).
/// Files are copied into the library folder; originals are never modified.
/// Every page is stored even when rendering or recognition fails; failures
/// are counted and reported, never skipped silently (P0-5). Password-
/// protected PDFs fail with an explicit accessible error (P1-12).
/// </summary>
public sealed class ImportService : IDisposable
{
    private readonly LibraryRepository _library;
    private readonly TesseractOcrEngine _ocr;

    public ImportService(LibraryRepository library)
    {
        _library = library;
        var tessdata = Path.Combine(AppContext.BaseDirectory, "tessdata");
        if (!Directory.Exists(tessdata))
        {
            // fall back to the source tree when running via `dotnet run`
            tessdata = Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "tessdata");
        }
        _ocr = new TesseractOcrEngine(tessdata);
    }

    public interface IProgress
    {
        void Report(string message);
    }

    // ------------------------------------------------------------------ images

    public ImportResult ImportImages(string[] paths, IProgress progress)
    {
        if (paths.Length == 0) throw new ImportException("No files selected.");
        var title = Path.GetFileNameWithoutExtension(paths[0]);
        if (paths.Length > 1) title += $" (+{paths.Length - 1} more)";
        var documentId = _library.InsertDocument(title, "image", paths.Length);
        var dir = StoragePaths.DocumentDir(documentId);
        var summary = new ImportSummary { TotalPages = paths.Length };
        try
        {
            for (var i = 0; i < paths.Length; i++)
            {
                progress.Report($"Recognizing page {i + 1} of {paths.Length}");
                var bitmap = ImageTools.DecodeScaled(paths[i]);
                if (bitmap == null)
                {
                    // Unreadable input: keep the page (numbering), report it (P0-5).
                    _library.InsertPage(documentId, i, string.Empty, null, 0, 0, null, fromOcr: false);
                    summary.UnreadablePages++;
                    continue;
                }
                using var toDispose = bitmap;
                var oriented = ImageTools.ApplyExifOrientation(bitmap);
                var enhanced = ImageTools.EnhanceContrast(oriented);
                var result = RecognizeWithOrientationRetry(enhanced, summary);

                var imagePath = Path.Combine(dir, $"page-{i}.jpg");
                ImageTools.SaveJpeg(result.FinalBitmap, imagePath);
                var storedText = result.Result.Text ?? string.Empty;
                if (storedText.Trim().Length == 0) summary.EmptyPages++;
                if (result.Result.LowConfidence) summary.LowConfidencePages++;
                _library.InsertPage(documentId, i, storedText,
                    $"page-{i}.jpg", result.Result.Width, result.Result.Height,
                    LayoutJson(result.Result.Lines), fromOcr: true, result.Result.LowConfidence);
            }
        }
        catch (Exception e) when (e is ImportException or IOException or System.Runtime.InteropServices.ExternalException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return new ImportResult(documentId, summary);
    }

    private sealed record OcrAttempt(OcrPageResult Result, Bitmap FinalBitmap);

    /// <summary>
    /// First pass at the EXIF-corrected orientation; when almost nothing is
    /// recognized the photo may be sideways — retry the remaining rotations
    /// and keep the pass with the most text (TA-001A P1-13).
    /// </summary>
    private OcrAttempt RecognizeWithOrientationRetry(Bitmap baseImage, ImportSummary summary)
    {
        var first = _ocr.Recognize(baseImage);
        if (!OrientationPolicy.NeedsRetry((first.Text ?? string.Empty).Trim().Length))
        {
            return new OcrAttempt(first, baseImage);
        }

        var bestResult = first;
        var bestBitmap = baseImage;
        var bestChars = (first.Text ?? string.Empty).Trim().Length;
        foreach (var rotation in OrientationPolicy.RetryRotations)
        {
            Bitmap? rotated = null;
            try
            {
                rotated = ImageTools.RotateImage(baseImage, rotation);
                var candidate = _ocr.Recognize(rotated);
                var chars = (candidate.Text ?? string.Empty).Trim().Length;
                if (chars > bestChars)
                {
                    if (bestBitmap != baseImage) bestBitmap.Dispose();
                    bestResult = candidate;
                    bestBitmap = rotated;
                    bestChars = chars;
                }
                else
                {
                    rotated.Dispose();
                }
            }
            catch (Exception)
            {
                rotated?.Dispose();
            }
        }
        return new OcrAttempt(bestResult, bestBitmap);
    }

    // ------------------------------------------------------------------ PDFs

    public ImportResult ImportPdf(string pdfPath, IProgress progress)
    {
        var bytes = File.ReadAllBytes(pdfPath);
        if (bytes.Length == 0) throw new ImportException("The file is empty or unreadable.");

        int pageCount;
        try
        {
            pageCount = PdfPigTextExtractor.GetPageCount(bytes);
        }
        catch (UglyToad.PdfPig.Exceptions.PdfDocumentEncryptedException)
        {
            // TA-001A P1-12: explicit, accessible error for protected PDFs.
            throw new ImportException(
                "This PDF is password-protected. Password-protected PDFs cannot be opened in this version. " +
                "Remove the password and try again.");
        }
        catch (Exception)
        {
            throw new ImportException("The PDF appears to be damaged and could not be opened.");
        }
        if (pageCount <= 0) throw new ImportException("The PDF has no pages.");

        var title = Path.GetFileNameWithoutExtension(pdfPath);
        var documentId = _library.InsertDocument(title, "pdf", pageCount);
        var dir = StoragePaths.DocumentDir(documentId);

        // Keep the original so exports/sharing never depend on the source file.
        File.Copy(pdfPath, Path.Combine(dir, "original.pdf"), overwrite: true);

        var summary = new ImportSummary { TotalPages = pageCount };
        try
        {
            for (var i = 0; i < pageCount; i++)
            {
                progress.Report($"Recognizing page {i + 1} of {pageCount}");

                var nativeText = TryNativeText(bytes, i);
                var hasContentImage = PdfPigTextExtractor.HasContentImage(bytes, i);

                switch (ImportPolicy.Classify(nativeText.Trim().Length, hasContentImage))
                {
                    case PageKind.NativeText:
                        _library.InsertPage(documentId, i, TextSegmenter.Normalize(nativeText),
                            null, 0, 0, null, fromOcr: false);
                        break;

                    case PageKind.Hybrid:
                    {
                        summary.HybridPages++;
                        var rendered = DocnetPdfRenderer.RenderPage(pdfPath, i);
                        if (rendered == null)
                        {
                            // Native text is intact; the image text could not be read.
                            _library.InsertPage(documentId, i, TextSegmenter.Normalize(nativeText),
                                null, 0, 0, null, fromOcr: false);
                            summary.UnreadablePages++;
                            break;
                        }
                        using (rendered)
                        {
                            var enhanced = ImageTools.EnhanceContrast(rendered);
                            OcrPageResult? result;
                            try
                            {
                                result = _ocr.Recognize(enhanced);
                            }
                            catch (Exception)
                            {
                                _library.InsertPage(documentId, i, TextSegmenter.Normalize(nativeText),
                                    null, 0, 0, null, fromOcr: false);
                                summary.UnreadablePages++;
                                break;
                            }
                            // Native text first, then unique image text (P0-1).
                            var imageText = NativeOcrMerger.ExtractImageText(
                                nativeText, result.Lines.Select(l => l.Text));
                            var merged = NativeOcrMerger.Merge(
                                TextSegmenter.Normalize(nativeText), imageText);
                            _library.InsertPage(documentId, i, merged, null, 0, 0, null,
                                fromOcr: false, result.LowConfidence);
                            if (result.LowConfidence) summary.LowConfidencePages++;
                        }
                        break;
                    }

                    case PageKind.ScannedImage:
                    {
                        var rendered = DocnetPdfRenderer.RenderPage(pdfPath, i);
                        if (rendered == null)
                        {
                            _library.InsertPage(documentId, i, string.Empty, null, 0, 0, null, fromOcr: false);
                            summary.UnreadablePages++;
                            break;
                        }
                        using (rendered)
                        {
                            var enhanced = ImageTools.EnhanceContrast(rendered);
                            OcrPageResult result;
                            try
                            {
                                result = _ocr.Recognize(enhanced);
                            }
                            catch (Exception)
                            {
                                _library.InsertPage(documentId, i, string.Empty, null, 0, 0, null, fromOcr: false);
                                summary.UnreadablePages++;
                                break;
                            }
                            var imagePath = Path.Combine(dir, $"page-{i}.jpg");
                            ImageTools.SaveJpeg(enhanced, imagePath);
                            var storedText = result.Text ?? string.Empty;
                            if (storedText.Trim().Length == 0) summary.EmptyPages++;
                            if (result.LowConfidence) summary.LowConfidencePages++;
                            _library.InsertPage(documentId, i, storedText,
                                $"page-{i}.jpg", result.Width, result.Height,
                                LayoutJson(result.Lines), fromOcr: true, result.LowConfidence);
                        }
                        break;
                    }

                    case PageKind.Empty:
                        // Blank page: stored so numbering is preserved (P0-5).
                        _library.InsertPage(documentId, i, string.Empty, null, 0, 0, null, fromOcr: false);
                        summary.EmptyPages++;
                        break;
                }
            }
        }
        catch (Exception e) when (e is ImportException or IOException or System.Runtime.InteropServices.ExternalException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return new ImportResult(documentId, summary);
    }

    private static string TryNativeText(byte[] pdfBytes, int pageIndex)
    {
        try
        {
            return PdfPigTextExtractor.ExtractPageText(pdfBytes, pageIndex);
        }
        catch
        {
            return string.Empty;
        }
    }

    private static string LayoutJson(List<OcrLine> lines)
    {
        var payload = lines.Select(l => new
        {
            t = l.Text,
            x = l.X,
            y = l.Y,
            w = l.Width,
            h = l.Height,
            c = l.Confidence
        });
        return JsonSerializer.Serialize(payload);
    }

    public static List<OcrLine> ParseLayoutJson(string json)
    {
        try
        {
            using var document = System.Text.Json.JsonDocument.Parse(json);
            return document.RootElement.EnumerateArray().Select(e => new OcrLine(
                e.GetProperty("t").GetString() ?? "",
                (float)e.GetProperty("x").GetDouble(),
                (float)e.GetProperty("y").GetDouble(),
                (float)e.GetProperty("w").GetDouble(),
                (float)e.GetProperty("h").GetDouble(),
                e.TryGetProperty("c", out var c) && c.ValueKind == JsonValueKind.Number
                    ? (float)c.GetDouble()
                    : null)).ToList();
        }
        catch
        {
            return new List<OcrLine>();
        }
    }

    public void Dispose() => _ocr.Dispose();
}
