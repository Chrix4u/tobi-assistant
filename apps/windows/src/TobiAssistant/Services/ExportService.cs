using System.Diagnostics;
using System.IO;
using TobiAssistant.Core;

using System;
using System.Linq;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Accessible exports (core/contracts: IDocumentExporter v1) using the same
/// Core searchable-PDF builder as the rest of the product.
/// </summary>
public sealed class ExportService
{
    private readonly LibraryRepository _library;

    public ExportService(LibraryRepository library) => _library = library;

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
    /// Builds the searchable PDF: scanned pages keep their image with an
    /// invisible OCR text layer; text pages are reflowed text.
    /// </summary>
    public string BuildSearchablePdf(long documentId)
    {
        var document = _library.LoadDocument(documentId);
        var builder = new SearchablePdfBuilder();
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
            builder.AddTextPage(page.Text);
        }
        var name = SafeFileName(document.Title);
        var target = Path.Combine(StoragePaths.ExportsDir(), $"{name}-Tobi.pdf");
        File.WriteAllBytes(target, builder.Build());
        return target;
    }

    public string ExportText(long documentId, string targetPath)
    {
        File.WriteAllText(targetPath, BuildPlainText(documentId), System.Text.Encoding.UTF8);
        return targetPath;
    }

    public void ExportSearchablePdf(long documentId, string targetPath)
    {
        var built = BuildSearchablePdf(documentId);
        File.Copy(built, targetPath, overwrite: true);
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
