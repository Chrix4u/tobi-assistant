using System.Drawing;
using System.Text.Json;
using TobiAssistant.Core;

using System;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;

namespace TobiAssistant.Windows.Services;

public sealed class ImportException(string message) : Exception(message);

/// <summary>
/// Windows import pipeline (mirrors the Android one):
///   images -> decode -> auto-contrast -> Tesseract OCR -> paragraphs
///   PDFs   -> PdfPig native text; scanned pages rendered via PDFium + OCR.
/// Files are copied into the library folder; originals are never modified.
/// </summary>
public sealed class ImportService : IDisposable
{
    private const int MinNativeText = 30;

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

    public long ImportImages(string[] paths, IProgress progress)
    {
        if (paths.Length == 0) throw new ImportException("No files selected.");
        var title = Path.GetFileNameWithoutExtension(paths[0]);
        if (paths.Length > 1) title += $" (+{paths.Length - 1} more)";
        var documentId = _library.InsertDocument(title, "image", paths.Length);
        var dir = StoragePaths.DocumentDir(documentId);
        try
        {
            for (var i = 0; i < paths.Length; i++)
            {
                progress.Report($"Recognizing page {i + 1} of {paths.Length}");
                var bitmap = ImageTools.DecodeScaled(paths[i])
                    ?? throw new ImportException("The file is empty or unreadable.");
                using var toDispose = bitmap;
                var enhanced = ImageTools.EnhanceContrast(bitmap);
                var result = _ocr.Recognize(enhanced);
                var imagePath = Path.Combine(dir, $"page-{i}.jpg");
                ImageTools.SaveJpeg(enhanced, imagePath);
                _library.InsertPage(documentId, i, result.FullText,
                    $"page-{i}.jpg", result.Width, result.Height,
                    LayoutJson(result.Lines), fromOcr: true);
            }
        }
        catch (Exception e) when (e is ImportException or IOException or System.Runtime.InteropServices.ExternalException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return documentId;
    }

    public long ImportPdf(string pdfPath, IProgress progress)
    {
        var bytes = File.ReadAllBytes(pdfPath);
        if (bytes.Length == 0) throw new ImportException("The file is empty or unreadable.");
        int pageCount;
        try
        {
            pageCount = PdfPigTextExtractor.GetPageCount(bytes);
        }
        catch
        {
            throw new ImportException("The PDF appears to be damaged and could not be opened.");
        }
        if (pageCount <= 0) throw new ImportException("The PDF has no pages.");

        var title = Path.GetFileNameWithoutExtension(pdfPath);
        var documentId = _library.InsertDocument(title, "pdf", pageCount);
        var dir = StoragePaths.DocumentDir(documentId);

        // Keep the original so exports/sharing never depend on the source file.
        File.Copy(pdfPath, Path.Combine(dir, "original.pdf"), overwrite: true);

        try
        {
            for (var i = 0; i < pageCount; i++)
            {
                progress.Report($"Recognizing page {i + 1} of {pageCount}");
                var nativeText = PdfPigTextExtractor.ExtractPageText(bytes, i);
                if (nativeText.Trim().Length >= MinNativeText)
                {
                    _library.InsertPage(documentId, i, TextSegmenter.Normalize(nativeText),
                        null, 0, 0, null, fromOcr: false);
                    continue;
                }
                // Scanned page: render with PDFium, then OCR.
                using var rendered = DocnetPdfRenderer.RenderPage(pdfPath, i);
                if (rendered == null)
                {
                    _library.InsertPage(documentId, i, string.Empty, null, 0, 0, null, fromOcr: false);
                    continue;
                }
                var enhanced = ImageTools.EnhanceContrast(rendered);
                var result = _ocr.Recognize(enhanced);
                var imagePath = Path.Combine(dir, $"page-{i}.jpg");
                ImageTools.SaveJpeg(enhanced, imagePath);
                _library.InsertPage(documentId, i, result.FullText,
                    $"page-{i}.jpg", result.Width, result.Height,
                    LayoutJson(result.Lines), fromOcr: true);
            }
        }
        catch (Exception e) when (e is ImportException or IOException or System.Runtime.InteropServices.ExternalException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return documentId;
    }

    private static string LayoutJson(List<OcrLine> lines)
    {
        var payload = lines.Select(l => new
        {
            t = l.Text,
            x = l.X,
            y = l.Y,
            w = l.Width,
            h = l.Height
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
                (float)e.GetProperty("h").GetDouble())).ToList();
        }
        catch
        {
            return new List<OcrLine>();
        }
    }

    public void Dispose() => _ocr.Dispose();
}
