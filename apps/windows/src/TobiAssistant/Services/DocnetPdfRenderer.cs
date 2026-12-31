using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using Docnet.Core;
using Docnet.Core.Models;
using Docnet.Core.Readers;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Renders PDF pages to bitmaps (PDFium via Docnet, core/contracts:
/// IPdfRenderer v1) so scanned pages can be OCR'd like photos.
/// GetImage() returns raw BGRA bytes; they are wrapped into a GDI+ bitmap.
/// </summary>
public static class DocnetPdfRenderer
{
    public static int GetPageCount(string pdfPath)
    {
        using var docReader = DocLib.Instance.GetDocReader(File.ReadAllBytes(pdfPath),
            new PageDimensions(1, 1));
        return docReader.GetPageCount();
    }

    /// <summary>Renders one page at up to [maxSide] pixels on the long edge.</summary>
    public static Bitmap? RenderPage(string pdfPath, int pageIndex, int maxSide = 2400)
    {
        using var docReader = DocLib.Instance.GetDocReader(File.ReadAllBytes(pdfPath),
            new PageDimensions(maxSide, maxSide));
        if (pageIndex < 0 || pageIndex >= docReader.GetPageCount()) return null;

        using var pageReader = docReader.GetPageReader(pageIndex);
        var width = pageReader.GetPageWidth();
        var height = pageReader.GetPageHeight();
        if (width <= 0 || height <= 0) return null;

        var raw = pageReader.GetImage();
        if (raw == null || raw.Length < width * height * 4) return null;

        var handle = GCHandle.Alloc(raw, GCHandleType.Pinned);
        try
        {
            var stride = width * 4; // BGRA rows, tightly packed
            var bitmap = new Bitmap(width, height, stride, PixelFormat.Format32bppArgb, handle.AddrOfPinnedObject());
            // Clone to detach from the pinned managed buffer.
            var owned = new Bitmap(bitmap);
            bitmap.Dispose();
            return owned;
        }
        catch
        {
            return null;
        }
        finally
        {
            handle.Free();
        }
    }
}
