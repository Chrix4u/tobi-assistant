using System.Text;

namespace TobiAssistant.Core;

/// <summary>
/// Minimal TrueType font reader used to embed a Unicode font in exported
/// PDFs (TA-001A P0-4). Parses the tables PDF text placement needs:
/// head (units/em, bounding box), hhea/hmtx (advance widths), cmap
/// (character → glyph mapping, formats 4 and 12). Pure managed code, no
/// third-party dependency; unit-tested against DejaVuSans.
/// </summary>
public sealed class TrueTypeFont
{
    private readonly Dictionary<int, int> _charToGlyph = new();
    private readonly Dictionary<int, float> _glyphWidth1000 = new(); // gid -> advance in 1000/em

    public byte[] FontBytes { get; }
    public float UnitsPerEm { get; }
    public float Ascent1000 { get; }
    public float Descent1000 { get; }
    public float BBoxMinX1000 { get; }
    public float BBoxMinY1000 { get; }
    public float BBoxMaxX1000 { get; }
    public float BBoxMaxY1000 { get; }
    public int GlyphCount { get; }

    public TrueTypeFont(byte[] ttfData)
    {
        FontBytes = ttfData ?? throw new ArgumentNullException(nameof(ttfData));
        if (ttfData.Length < 12) throw new ArgumentException("Not a TrueType font.", nameof(ttfData));

        var version = ReadUInt32(0);
        if (version is not (0x00010000 or 0x74727565)) // 0x00010000 or 'true'
            throw new ArgumentException("Unsupported font format (expected TrueType).", nameof(ttfData));

        var numTables = ReadUInt16(4);
        var tables = new Dictionary<string, (int offset, int length)>();
        for (var i = 0; i < numTables; i++)
        {
            var rec = 12 + 16 * i;
            var tag = Encoding.ASCII.GetString(FontBytes, rec, 4);
            tables[tag] = ((int)ReadUInt32(rec + 8), (int)ReadUInt32(rec + 12));
        }

        if (!tables.TryGetValue("head", out var head) ||
            !tables.TryGetValue("hhea", out var hhea) ||
            !tables.TryGetValue("maxp", out var maxp) ||
            !tables.TryGetValue("hmtx", out var hmtx) ||
            !tables.TryGetValue("cmap", out var cmap))
        {
            throw new ArgumentException("Font is missing required tables.", nameof(ttfData));
        }

        UnitsPerEm = ReadUInt16(head.offset + 18);
        if (UnitsPerEm <= 0) throw new ArgumentException("Invalid unitsPerEm.", nameof(ttfData));
        BBoxMinX1000 = ReadInt16(head.offset + 36) * 1000f / UnitsPerEm;
        BBoxMinY1000 = ReadInt16(head.offset + 38) * 1000f / UnitsPerEm;
        BBoxMaxX1000 = ReadInt16(head.offset + 40) * 1000f / UnitsPerEm;
        BBoxMaxY1000 = ReadInt16(head.offset + 42) * 1000f / UnitsPerEm;

        Ascent1000 = ReadInt16(hhea.offset + 4) * 1000f / UnitsPerEm;
        Descent1000 = ReadInt16(hhea.offset + 6) * 1000f / UnitsPerEm;
        GlyphCount = ReadUInt16(maxp.offset + 4);
        var numberOfHMetrics = ReadUInt16(hhea.offset + 34);

        // hmtx: advance widths per glyph.
        for (var gid = 0; gid < GlyphCount; gid++)
        {
            int advance;
            if (gid < numberOfHMetrics)
            {
                advance = ReadUInt16(hmtx.offset + 4 * gid);
            }
            else if (numberOfHMetrics > 0)
            {
                advance = ReadUInt16(hmtx.offset + 4 * (numberOfHMetrics - 1));
            }
            else
            {
                advance = 500;
            }
            _glyphWidth1000[gid] = advance * 1000f / UnitsPerEm;
        }

        // cmap: prefer Unicode subtables.
        var subtableCount = ReadUInt16(cmap.offset + 2);
        int bestScore = -1;
        (int offset, int format) best = (0, 0);
        for (var i = 0; i < subtableCount; i++)
        {
            var rec = cmap.offset + 4 + 8 * i;
            var platform = ReadUInt16(rec);
            var encoding = ReadUInt16(rec + 2);
            var subOffset = cmap.offset + (int)ReadUInt32(rec + 4);
            var format = ReadUInt16(subOffset);
            // (3,10) and (0,4/6) are full Unicode; (3,1)/(0,3) BMP Unicode.
            var score = (platform, encoding, format) switch
            {
                (3, 10, 12) => 100,
                (0, 4, 12) => 99,
                (0, 6, 12) => 98,
                (3, 1, 4) => 90,
                (0, 3, 4) => 89,
                (0, 0, 4) => 80,
                _ => -1
            };
            if (score > bestScore)
            {
                bestScore = score;
                best = (subOffset, format);
            }
        }

        switch (best.format)
        {
            case 4: ParseCmapFormat4(best.offset); break;
            case 12: ParseCmapFormat12(best.offset); break;
            default: throw new ArgumentException("No usable Unicode cmap subtable.", nameof(ttfData));
        }
    }

    public bool TryGetGlyph(int codePoint, out int glyphId, out float width1000)
    {
        if (_charToGlyph.TryGetValue(codePoint, out var gid) && gid < GlyphCount)
        {
            glyphId = gid;
            width1000 = _glyphWidth1000.GetValueOrDefault(gid, 500f);
            return true;
        }
        glyphId = 0;
        width1000 = 0;
        return false;
    }

    private void ParseCmapFormat4(int offset)
    {
        var segCountX2 = ReadUInt16(offset + 6);
        var segCount = segCountX2 / 2;
        var endCodesOffset = offset + 14;
        var startCodesOffset = endCodesOffset + segCountX2 + 2;
        var idDeltasOffset = startCodesOffset + segCountX2;
        var idRangeOffsetsOffset = idDeltasOffset + segCountX2;
        for (var i = 0; i < segCount; i++)
        {
            var endCode = ReadUInt16(endCodesOffset + 2 * i);
            var startCode = ReadUInt16(startCodesOffset + 2 * i);
            var idDelta = ReadInt16(idDeltasOffset + 2 * i);
            var idRangeOffset = ReadUInt16(idRangeOffsetsOffset + 2 * i);
            for (var cp = startCode; cp <= endCode && cp != 0xFFFF; cp++)
            {
                int gid;
                if (idRangeOffset == 0)
                {
                    gid = (cp + idDelta) & 0xFFFF;
                }
                else
                {
                    var glyphOffset = idRangeOffsetsOffset + 2 * i + idRangeOffset + 2 * (cp - startCode);
                    if (glyphOffset + 2 > FontBytes.Length) continue;
                    gid = ReadUInt16(glyphOffset);
                    if (gid != 0) gid = (gid + idDelta) & 0xFFFF;
                }
                if (gid != 0) _charToGlyph[cp] = gid;
            }
        }
    }

    private void ParseCmapFormat12(int offset)
    {
        var nGroups = ReadUInt32(offset + 12);
        for (var i = 0; i < nGroups; i++)
        {
            // Format 12 groups are 12 bytes: start, end, startGid (uint32 each).
            var rec = offset + 16 + 12 * i;
            if (rec + 12 > FontBytes.Length) break;
            var start = ReadUInt32(rec);
            var end = ReadUInt32(rec + 4);
            var startGid = ReadUInt32(rec + 8);
            for (var cp = (int)start; cp <= (int)end && cp <= 0x10FFFF; cp++)
            {
                if ((uint)(cp - start) + startGid < GlyphCount)
                    _charToGlyph[cp] = (int)((uint)(cp - start) + startGid);
            }
        }
    }

    private ushort ReadUInt16(int offset)
    {
        if (offset < 0 || offset + 2 > FontBytes.Length) throw new ArgumentException("Font table out of range.");
        return (ushort)((FontBytes[offset] << 8) | FontBytes[offset + 1]);
    }

    private short ReadInt16(int offset) => (short)ReadUInt16(offset);

    private uint ReadUInt32(int offset)
    {
        if (offset < 0 || offset + 4 > FontBytes.Length) throw new ArgumentException("Font table out of range.");
        return (uint)((FontBytes[offset] << 24) | (FontBytes[offset + 1] << 16) |
                      (FontBytes[offset + 2] << 8) | FontBytes[offset + 3]);
    }
}
