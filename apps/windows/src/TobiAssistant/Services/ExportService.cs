using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using TobiAssistant.Core;

namespace TobiAssistant.Windows.Services;

/// <summary>Export outcome (TA-001A P0-2/P0-4): problems are reported, never silent.</summary>
public sealed record ExportResult(string FilePath, int UnrepresentableCharacters);

/// <summary>
/// Accessible exports (core/contracts: IDocumentExporter v1) using the Core
/// searchable-PDF builder with an embedded Unicode font (DejaVu Sans), so
/// Ghanaian letters (Ɛ, Ɔ), ¢ and typographic quotes survive the export
/// (TA-001A P0-4). No recognized characters are ever discarded (P0-2).
/// </summary>
public sealed class ExportService
{
    private readonly LibraryRepository _library;
    private readonly byte[] _fontData;

    public ExportService(LibraryRepository library)
    {
        _library = library;
        _fontData = LoadFont();
    }

    private static byte[] LoadFont()
    {
        var candidates = new[]
        {
            Path.Combine(AppContext.BaseDirectory, "fonts", "DejaVuSans.ttf"),
            // source-tree fallback when running via `dotnet run`
            Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "fonts", "DejaVuSans.ttf"),
            Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "..", "core", "fonts", "DejaVuSans.ttf"),
        };
        foreach (var path in candidates)
        {
            if (File.Exists(path)) return File.ReadAllBytes(path);
        }
        throw new InvalidOperationException(
            "The bundled Unicode font (DejaVuSans.ttf) is missing from the application folder.");
    }

    public string BuildPlainText(long documentId)
    {
        var document = _library.LoadDocument(documentId);
        var sb = new System.Text.StringBuilder();
        sb.AppendLine(document.Title);
        sb.AppendLine();
        foreach (var page in document.Pages)
        {
            sb.AppendLine($"Page {page.PageIndex + 1}");
            sb.AppendLine();
            sb.AppendLine(page.Text.Trim());
            sb.AppendLine();
        }
        return sb.ToString();
    }

    /// <summary>
    /// Builds the searchable PDF into the per-document export cache:
    /// scanned pages keep their image (fitted, centered, never cropped) with
    /// an invisible OCR text layer; text pages are reflowed with the
    /// embedded Unicode font. Originals are never modified.
    /// </summary>
    public ExportResult BuildSearchablePdf(long documentId)
    {
        var document = _library.LoadDocument(documentId);
        var builder = new SearchablePdfBuilder(_fontData);
        foreach (var page in document.Pages)
        {
            if (page.ImagePath is not null && page.LayoutJson is not null)
            {
                var imagePath = Path.Combine(StoragePaths.DocumentDir(documentId), page.ImagePath);
                if (File.Exists(imagePath))
                {
                    var jpeg = File.ReadAllBytes(imagePath);
                    var lines = ImportService.ParseLayoutJson(page.LayoutJson);
                    var (w, h) = SearchablePdfBuilder.JpegSize(jpeg);
                    if (w > 0 && h > 0)
                    {
                        builder.AddImagePage(jpeg, w, h, lines);
                        continue;
                    }
                }
            }
            // Empty pages still emit a page so numbering is preserved (P0-5).
            builder.AddTextPage(page.Text);
        }
        var name = SafeFileName(document.Title);
        var target = Path.Combine(StoragePaths.ExportDir(documentId), $"{name}-Tobi.pdf");
        File.WriteAllBytes(target, builder.Build());
        return new ExportResult(target, builder.UnrepresentableCharacters);
    }

    public ExportResult ExportText(long documentId, string targetPath)
    {
        File.WriteAllText(targetPath, BuildPlainText(documentId), System.Text.Encoding.UTF8);
        return new ExportResult(targetPath, 0);
    }

    /// <summary>Opens the folder containing the export (Windows "share").</summary>
    public static void RevealInExplorer(string filePath)
    {
        try
        {
            Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{filePath}\"")
            {
                UseShellExecute = true
            });
        }
        catch { }
    }

    private static string SafeFileName(string title)
    {
        foreach (var c in Path.GetInvalidFileNameChars())
            title = title.Replace(c, ' ');
        var trimmed = title.Trim();
        return trimmed.Length == 0 ? "document" : new string(trimmed.Take(60).ToArray());
    }
}
