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
///   PDFs   -> SHARED layout-engine extraction per page (TA-001A §1:
///            adaptive reconstruction of columns/tables/headings), then
///            classified: native text / hybrid (native + merged image text) /
///            unreliable (broken text layer -> rendered + OCR, raw layer
///            preserved) / scanned (rendered + OCR) / empty (stored, reported).
/// Files are copied into the library folder; originals are never modified and
/// are preserved so documents can be REPROCESSED. Every page is stored even
/// when rendering or recognition fails; failures are counted and reported,
/// never skipped silently (P0-5). Password-protected PDFs fail with an
/// explicit accessible error (P1-12).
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
        var documentId = _library.InsertDocument(title, "image", paths.Length, Path.GetFileName(paths[0]));
        var dir = StoragePaths.DocumentDir(documentId);
        var summary = new ImportSummary { TotalPages = paths.Length };
        try
        {
            for (var i = 0; i < paths.Length; i++)
            {
                progress.Report($"Recognizing page {i + 1} of {paths.Length}");
                // §6: preserve the original file untouched for reprocessing.
                PreserveOriginal(dir, i, paths[i]);
                var bitmap = ImageTools.DecodeScaled(paths[i]);
                if (bitmap == null)
                {
                    // Unreadable input: keep the page (numbering), report it (P0-5).
                    _library.InsertPage(documentId, i, string.Empty, null, null, 0, 0, null, fromOcr: false);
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
                _library.InsertPage(documentId, i, storedText, null,
                    $"page-{i}.jpg", result.Result.Width, result.Result.Height,
                    LayoutJson(result.Result.Lines), fromOcr: true, result.Result.LowConfidence);
            }
            _library.SyncFts(documentId);
        }
        catch (Exception e) when (e is ImportException or IOException or System.Runtime.InteropServices.ExternalException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return new ImportResult(documentId, summary);
    }

    /// <summary>Copies the raw source next to the processed data (§6 originals).</summary>
    private static void PreserveOriginal(string dir, int index, string sourcePath)
    {
        try
        {
            var target = Path.Combine(dir, $"original-{index}");
            if (!File.Exists(target)) File.Copy(sourcePath, target, overwrite: false);
        }
        catch
        {
            // best-effort: the processed page remains usable
        }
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

    /// <summary>
    /// TA-008: Word, Excel, PowerPoint, HTML, EPUB and plain-text files. Each extracted block
    /// (paragraph / heading / list item / table row) becomes a layout block so the reader
    /// announces its role; flowing text is paginated by the extractor.
    /// </summary>
    public ImportResult ImportTextFile(string path, IProgress progress)
    {
        if (!TobiAssistant.Core.Formats.RichTextExtractor.IsSupported(path))
            throw new ImportException("This file type is not supported.");
        progress.Report("Reading " + Path.GetFileName(path));
        var extracted = TobiAssistant.Core.Formats.RichTextExtractor.Extract(path, File.ReadAllBytes(path));
        if (extracted.Pages.Count == 0)
            throw new ImportException(extracted.Warnings.FirstOrDefault() ?? "No readable text was found in the file.");
        var documentId = _library.InsertDocument(extracted.Title, "text", extracted.Pages.Count, Path.GetFileName(path));
        var dir = StoragePaths.DocumentDir(documentId);
        var summary = new ImportSummary { TotalPages = extracted.Pages.Count };
        try
        {
            Directory.CreateDirectory(dir);
            File.Copy(path, Path.Combine(dir, "original" + Path.GetExtension(path).ToLowerInvariant()), overwrite: true);
            for (var i = 0; i < extracted.Pages.Count; i++)
            {
                var page = extracted.Pages[i];
                var blocks = page.Blocks.Select(b => new TobiAssistant.Core.LayoutBlock(b.Kind, b.Text, 0)).ToList();
                var raw = string.Join("\n\n", page.Blocks.Select(b => b.Text));
                var layout = TobiAssistant.Core.PageLayoutJson.Encode(
                    new TobiAssistant.Core.PageLayout(raw, new List<TobiAssistant.Core.LayoutLine>(), blocks), 595, 842);
                if (raw.Trim().Length == 0) summary.EmptyPages++;
                _library.InsertPage(documentId, i, raw, null, null, 0, 0, layout, fromOcr: false);
            }
            summary.Notes.AddRange(extracted.Warnings);
            _library.SyncFts(documentId);
        }
        catch (Exception e) when (e is IOException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return new ImportResult(documentId, summary);
    }

    public ImportResult ImportPdf(string pdfPath, IProgress progress) =>
        ImportOrReprocessPdf(pdfPath, null, progress);

    private ImportResult ImportOrReprocessPdf(string pdfPath, long? existingDocumentId, IProgress progress,
        bool forceOcr = false)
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

        long documentId;
        var dir = default(string);
        if (existingDocumentId is { } reprocessId)
        {
            documentId = reprocessId;
            dir = StoragePaths.DocumentDir(documentId);
            // Drop derived pages (FTS first — rowids point at pages).
            _library.DeleteFtsForDocument(documentId);
            using (var connection = new Microsoft.Data.Sqlite.SqliteConnection(
                       new Microsoft.Data.Sqlite.SqliteConnectionStringBuilder
                           { DataSource = StoragePaths.DatabaseFile }.ToString()))
            {
                connection.Open();
                using var command = connection.CreateCommand();
                command.CommandText = "DELETE FROM pages WHERE documentId = $id";
                command.Parameters.AddWithValue("$id", documentId);
                command.ExecuteNonQuery();
            }
            foreach (var stale in Directory.EnumerateFiles(dir, "page-*.jpg"))
                File.Delete(stale);
        }
        else
        {
            documentId = _library.InsertDocument(
                Path.GetFileNameWithoutExtension(pdfPath), "pdf", pageCount, Path.GetFileName(pdfPath));
            dir = StoragePaths.DocumentDir(documentId);
            // Keep the original so exports/sharing/reprocessing never depend
            // on the source file.
            File.Copy(pdfPath, Path.Combine(dir, "original.pdf"), overwrite: true);
        }

        var summary = new ImportSummary { TotalPages = pageCount };
        try
        {
            for (var i = 0; i < pageCount; i++)
            {
                progress.Report($"Recognizing page {i + 1} of {pageCount}");

                // §1: layout-aware extraction (adaptive reconstruction).
                PageLayout layout;
                try
                {
                    layout = PdfPigTextExtractor.ExtractPageLayout(bytes, i);
                }
                catch
                {
                    layout = new PageLayout(string.Empty, new List<LayoutLine>(), new List<LayoutBlock>());
                }
                var nativeReading = layout.ReadingText;
                var nativeRaw = layout.RawText;
                var reliability = TextLayerReliability.Evaluate(nativeRaw);
                var hasContentImage = PdfPigTextExtractor.HasContentImage(bytes, i);

                switch (forceOcr ? PageKind.ScannedImage
                    : ImportPolicy.Classify(nativeReading.Trim().Length, hasContentImage, reliability.Reliable))
                {
                    case PageKind.NativeText:
                        _library.InsertPage(documentId, i, nativeReading, nativeRaw, null, 0, 0,
                            PageLayoutJson.Encode(layout, PdfPageSize(bytes, i).width, PdfPageSize(bytes, i).height),
                            fromOcr: false);
                        break;

                    case PageKind.Hybrid:
                    {
                        summary.HybridPages++;
                        var rendered = DocnetPdfRenderer.RenderPage(pdfPath, i);
                        if (rendered == null)
                        {
                            _library.InsertPage(documentId, i, nativeReading, nativeRaw, null, 0, 0, null, fromOcr: false);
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
                                _library.InsertPage(documentId, i, nativeReading, nativeRaw, null, 0, 0, null, fromOcr: false);
                                summary.UnreadablePages++;
                                break;
                            }
                            // P0-03: keep the image-only OCR lines WITH their
                            // boxes, merge their text, and encode BOTH the
                            // native blocks and image-only blocks into the
                            // layout — the reader previously preferred the
                            // native-only blocks, so merged OCR content was
                            // stored but invisible in Reading view.
                            var imageLines = NativeOcrMerger.ExtractImageLines(nativeReading, result.Lines);
                            var merged = NativeOcrMerger.Merge(
                                nativeReading, imageLines.Select(l => l.Text).ToList());
                            var size = PdfPageSize(bytes, i);
                            _library.InsertPage(documentId, i, merged, nativeRaw, null, 0, 0,
                                PageLayoutJson.EncodeHybrid(layout, imageLines, result.Width, result.Height, size.width, size.height),
                                fromOcr: false, result.LowConfidence);
                            if (result.LowConfidence) summary.LowConfidencePages++;
                        }
                        break;
                    }

                    case PageKind.UnreliableText:
                    {
                        // §1: broken text layer — re-read with OCR, PRESERVE the raw layer.
                        summary.RepairedPages++;
                        var rendered = DocnetPdfRenderer.RenderPage(pdfPath, i);
                        if (rendered == null)
                        {
                            _library.InsertPage(documentId, i, string.Empty, nativeRaw, null, 0, 0, null, fromOcr: false);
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
                                _library.InsertPage(documentId, i, string.Empty, nativeRaw, null, 0, 0, null, fromOcr: false);
                                summary.UnreadablePages++;
                                break;
                            }
                            var size = PdfPageSize(bytes, i);
                            _library.InsertPage(documentId, i, result.Text ?? string.Empty, nativeRaw, null, 0, 0,
                                PageLayoutJson.EncodeOcrLines(result.Lines, result.Width, result.Height, size.width, size.height),
                                fromOcr: true, result.LowConfidence);
                            if ((result.Text ?? "").Trim().Length == 0) summary.EmptyPages++;
                            if (result.LowConfidence) summary.LowConfidencePages++;
                        }
                        break;
                    }

                    case PageKind.ScannedImage:
                    {
                        var rendered = DocnetPdfRenderer.RenderPage(pdfPath, i);
                        if (rendered == null)
                        {
                            _library.InsertPage(documentId, i, string.Empty, forceOcr && nativeRaw.Length > 0 ? nativeRaw : null,
                                null, 0, 0, null, fromOcr: false);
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
                                _library.InsertPage(documentId, i, string.Empty, forceOcr && nativeRaw.Length > 0 ? nativeRaw : null,
                                    null, 0, 0, null, fromOcr: false);
                                summary.UnreadablePages++;
                                break;
                            }
                            var imagePath = Path.Combine(dir, $"page-{i}.jpg");
                            ImageTools.SaveJpeg(enhanced, imagePath);
                            var storedText = result.Text ?? string.Empty;
                            if (storedText.Trim().Length == 0) summary.EmptyPages++;
                            if (result.LowConfidence) summary.LowConfidencePages++;
                            var size = PdfPageSize(bytes, i);
                            _library.InsertPage(documentId, i, storedText,
                                // P0-03: keep the embedded layer for transparency when OCR was forced
                                forceOcr && nativeRaw.Length > 0 ? nativeRaw : null,
                                $"page-{i}.jpg", result.Width, result.Height,
                                PageLayoutJson.EncodeOcrLines(result.Lines, result.Width, result.Height, size.width, size.height),
                                fromOcr: true, result.LowConfidence);
                        }
                        break;
                    }

                    case PageKind.Empty:
                        // Blank page: stored so numbering is preserved (P0-5).
                        _library.InsertPage(documentId, i, string.Empty, null, null, 0, 0, null, fromOcr: false);
                        summary.EmptyPages++;
                        break;
                }
            }
            _library.SyncFts(documentId);
        }
        catch (Exception e) when (existingDocumentId == null &&
                                  e is ImportException or IOException or System.Runtime.InteropServices.ExternalException)
        {
            _library.DeleteDocument(documentId);
            throw;
        }
        return new ImportResult(documentId, summary);
    }

    private static (double width, double height) PdfPageSize(byte[] pdfBytes, int pageIndex)
    {
        try
        {
            using var document = UglyToad.PdfPig.PdfDocument.Open(pdfBytes);
            var page = document.GetPage(pageIndex + 1);
            var rotation = page.Rotation.Value;
            return rotation == 90 || rotation == 270
                ? (page.Height, page.Width)
                : (page.Width, page.Height);
        }
        catch
        {
            return (595, 842);
        }
    }

    /// <summary>
    /// TA-001A §1: Reprocess Document — re-runs extraction on an existing
    /// PDF with the current engine, keeping files, reading history and the
    /// completed flag. Bookmarks are relocated by anchor text; downgrades
    /// (page-level fallback) are counted and reported.
    /// TA-001B P0-03: [forceOcr] re-reads every page with OCR regardless of
    /// the embedded layer (user-selectable for unreliable text layers),
    /// while preserving the raw embedded text.
    /// </summary>
    public (ImportSummary Summary, int DowngradedBookmarks) ReprocessPdf(long documentId, IProgress progress,
        bool forceOcr = false)
    {
        var original = Path.Combine(StoragePaths.DocumentDir(documentId), "original.pdf");
        if (!File.Exists(original))
            throw new ImportException("This document has no stored original file, so it cannot be reprocessed.");

        // capture bookmarks (with anchors) before the text changes
        var bookmarks = _library.ListBookmarks(documentId);
        foreach (var bookmark in bookmarks.Where(b => string.IsNullOrEmpty(b.AnchorText)))
        {
            // 0.1.1 bookmarks predate anchors; their label IS the sentence text.
            _library.AddBookmark(documentId,
                new SentenceRef(bookmark.GlobalSentenceIndex, bookmark.PageIndex, bookmark.ParagraphIndex,
                    bookmark.SentenceIndex, bookmark.Label), anchorText: bookmark.Label);
            _library.DeleteBookmark(bookmark.Id);
        }
        var current = _library.ListBookmarks(documentId);

        var result = ImportOrReprocessPdf(original, documentId, progress, forceOcr);

        // relocate bookmarks against the NEW sentence index
        var document = _library.LoadDocument(documentId);
        var index = TextSegmenter.BuildSentenceIndex(document);
        var downgraded = 0;
        foreach (var bookmark in current)
        {
            var relocated = BookmarkRelocator.Relocate(bookmark.AnchorText ?? bookmark.Label, bookmark.PageIndex, index);
            if (!relocated.Relocated) downgraded++;
            _library.UpdateBookmarkIndexes(bookmark.Id, relocated.GlobalSentenceIndex);
        }
        return (result.Summary, downgraded);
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
