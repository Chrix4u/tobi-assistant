using System.Text;
using System.Globalization;

namespace TobiAssistant.Core.Braille;

/// <summary>
/// Pure, offline text↔Braille translator (TA-004). No native dependency.
/// Codes: Unified English Braille Grade 1 (uncontracted) and the North
/// American Braille Computer Code (8-dot). The dot patterns come from the
/// generated <see cref="BrailleTables"/>; the rules implemented here are the
/// UEB mechanics that the reference translator (liblouis, en-ueb-g1.ctb)
/// applies — number sign and numeric mode, the capital sign rules and the
/// letter indicator after digits — and are verified against that reference
/// by <c>BrailleTranslatorTests</c> over a committed corpus.
/// </summary>
public sealed class BrailleTranslator : IBrailleTranslator
{
    /// <summary>Dots 3456 — number sign.</summary>
    public const int NumberSign = 0x3C;
    /// <summary>Dots 6 — capital sign.</summary>
    public const int CapitalSign = 0x20;
    /// <summary>Dots 3 — second cell of the capitals terminator (6-3).</summary>
    public const int CapTerminatorSecond = 0x04;
    /// <summary>Dots 56 — letter / grade 1 symbol indicator.</summary>
    public const int LetterIndicator = 0x30;
    /// <summary>Dots 2 — numeric comma (comma inside a number).</summary>
    public const int NumericComma = 0x02;
    /// <summary>Dots 256 — decimal point inside a number.</summary>
    public const int DecimalPoint = 0x32;

    /// <summary>Digits 0–9 use the cells of j, a, b … i (UEB numeric mode), read from the table.</summary>
    public static readonly int[] DigitCells = BuildDigitCells();

    private static readonly Dictionary<int, char> DigitByCell = BuildDigitMap();
    private static readonly Dictionary<int, string> PrintByCell = BuildPrintByCell();
    private static readonly Dictionary<string, string> PrintBySequence = BuildPrintBySequence();
    private static readonly Dictionary<int, char> BrailleAsciiByCell = BuildBrailleAscii();

    public string Name => "Tobi Braille — UEB Grade 1 and computer Braille (built in)";

    public BrailleTranslation Translate(string text, BrailleMode mode)
    {
        if (string.IsNullOrEmpty(text))
            return new BrailleTranslation { Cells = Array.Empty<int>(), Unicode = "", Unmapped = Array.Empty<char>() };
        var cells = new List<int>(text.Length + 8);
        var unmapped = new List<char>();
        var paragraphStarts = new List<int> { 0 };
        if (mode == BrailleMode.Computer8Dot) TranslateComputer(text, cells, unmapped, paragraphStarts);
        else TranslateUeb(text, cells, unmapped, paragraphStarts);
        var sb = new StringBuilder(cells.Count + paragraphStarts.Count);
        var nextBreak = 1; // ParagraphStarts[0] is always 0
        for (var i = 0; i <= cells.Count; i++)
        {
            while (nextBreak < paragraphStarts.Count && paragraphStarts[nextBreak] == i)
            {
                sb.Append('\n');
                nextBreak++;
            }
            if (i < cells.Count) sb.Append(ToUnicode(cells[i]));
        }
        return new BrailleTranslation
        {
            Cells = cells,
            Unicode = sb.ToString(),
            Unmapped = unmapped.Distinct().OrderBy(c => c).ToList(),
            ParagraphStarts = paragraphStarts
        };
    }

    public string BackTranslate(string brailleUnicode, BrailleMode mode)
    {
        // Paragraph breaks in the Braille string become paragraph breaks in print.
        var parts = brailleUnicode.Split('\n');
        var sb = new StringBuilder(brailleUnicode.Length);
        for (var p = 0; p < parts.Length; p++)
        {
            if (p > 0) sb.Append('\n');
            var cells = new List<int>(parts[p].Length);
            foreach (var c in parts[p])
            {
                if (c == '\r') continue;
                if (c >= 0x2800 && c <= 0x28FF) cells.Add(c - 0x2800);
            }
            sb.Append(mode == BrailleMode.Computer8Dot ? BackComputer(cells) : BackUeb(cells));
        }
        return sb.ToString();
    }

    // ---------------------------------------------------------------- helpers

    public static char ToUnicode(int mask) => (char)(0x2800 + (mask & 0xFF));
    public static int FromUnicode(char c) => c >= 0x2800 && c <= 0x28FF ? c - 0x2800 : -1;

    /// <summary>Braille ASCII (the BRF encoding): the ASCII character whose NABCC cell is <paramref name="mask"/>.</summary>
    public static char ToBrailleAscii(int mask) => BrailleAsciiByCell.TryGetValue(mask, out var c) ? c : '?';

    private static bool IsLetter(char c) => char.IsLetter(c) && BrailleTables.UebGrade1.ContainsKey(c);

    private static bool IsDigit(char c) => c >= '0' && c <= '9';

    private static void AppendCells(List<int> cells, char c)
    {
        foreach (var m in BrailleTables.UebGrade1[Char.ToLowerInvariant(c)]) cells.Add(m);
    }

    // ---------------------------------------------------------------- forward

    private static void TranslateComputer(string text, List<int> cells, List<char> unmapped, List<int> paragraphStarts)
    {
        for (var i = 0; i < text.Length; i++)
        {
            var c = text[i];
            if (c == '\r') continue;
            if (c == '\n') { paragraphStarts.Add(cells.Count); continue; }
            if (BrailleTables.Computer8Dot.TryGetValue(c, out var seq)) cells.AddRange(seq);
            else unmapped.Add(c);
        }
    }

    private static void TranslateUeb(string text, List<int> cells, List<char> unmapped, List<int> paragraphStarts)
    {
        var n = text.Length;
        var i = 0;
        var inNumeric = false; // a number sign is active: a–j cells would read as digits
        var (passageStarts, passageLastWords) = FindCapitalsPassages(text);
        var inPassage = false;
        var terminatorPending = false;
        while (i < n)
        {
            var c = text[i];
            if (c == '\r') { i++; continue; }
            if (c == '\n' || c == ' ' || c == '\t')
            {
                if (terminatorPending) { cells.Add(CapitalSign); cells.Add(CapTerminatorSecond); terminatorPending = false; inPassage = false; }
            }
            if (c == '\n') { paragraphStarts.Add(cells.Count); inNumeric = false; i++; continue; }
            if (c == '\t') c = ' '; // tabs read as a single blank cell
            if (IsLetter(c))
            {
                // Letter indicator when the numeric mode would turn a–j into digits. A capital
                // letter needs none: its capital sign already ends the numeric mode.
                if (inNumeric && c is >= 'a' and <= 'j') cells.Add(LetterIndicator);
                inNumeric = false;
                var end = i;
                while (end < n && IsLetter(text[end])) end++;
                if (passageStarts.Contains(i))
                {
                    // UEB capitals passage: three or more consecutive capitalised words take the
                    // passage sign (6-6-6) and one terminator (6-3) after the last word's punctuation.
                    cells.Add(CapitalSign); cells.Add(CapitalSign); cells.Add(CapitalSign);
                    inPassage = true;
                }
                if (inPassage)
                {
                    for (var k = i; k < end; k++) AppendCells(cells, char.ToUpperInvariant(text[k]));
                    if (passageLastWords.Contains(i)) terminatorPending = true;
                }
                else EmitWord(text, i, end, cells);
                i = end;
                continue;
            }
            if (IsDigit(c))
            {
                if (!inNumeric) cells.Add(NumberSign);
                inNumeric = true;
                while (i < n)
                {
                    var d = text[i];
                    if (IsDigit(d)) { cells.Add(DigitCells[d - '0']); i++; continue; }
                    // separators inside a number keep the numeric mode
                    if ((d == ',' || d == '.') && i + 1 < n && IsDigit(text[i + 1]))
                    {
                        cells.Add(d == ',' ? NumericComma : DecimalPoint);
                        i++;
                        continue;
                    }
                    break;
                }
                continue;
            }
            inNumeric = false;
            if (c == '?' && i > 0 && (IsLetter(text[i - 1]) || IsDigit(text[i - 1])) && !(i + 1 < n && IsLetter(text[i + 1])))
            {
                cells.Add(0x26); // after a letter or digit the question mark is dots 236 alone
                i++;
                continue;
            }
            if (c == '"')
            {
                // UEB: an opening quotation mark is dots 2356, a closing one dots 356.
                var opens = i == 0 || text[i - 1] is ' ' or '(' or '[' or '{' or '\n' or '\t' or '\u2014';
                cells.Add(opens ? 0x26 : 0x34);
                i++;
                continue;
            }
            if (BrailleTables.UebGrade1.TryGetValue(c, out var seq)) cells.AddRange(seq);
            else unmapped.Add(c);
            i++;
        }
        if (terminatorPending) { cells.Add(CapitalSign); cells.Add(CapTerminatorSecond); }
    }

    /// <summary>Finds capitals passages: runs of three or more consecutive words whose letters are
    /// all upper-case (punctuation between or after them does not interrupt the run).</summary>
    private static (HashSet<int> PassageStarts, HashSet<int> PassageLastWords) FindCapitalsPassages(string text)
    {
        var words = new List<(int Start, bool AllCaps)>();
        for (var i = 0; i < text.Length;)
        {
            if (!IsLetter(text[i])) { i++; continue; }
            var end = i;
            var allCaps = true;
            while (end < text.Length && IsLetter(text[end])) { if (!char.IsUpper(text[end])) allCaps = false; end++; }
            words.Add((i, allCaps));
            i = end;
        }
        var starts = new HashSet<int>();
        var lastWords = new HashSet<int>();
        var runStart = -1;
        var runLength = 0;
        for (var w = 0; w <= words.Count; w++)
        {
            var caps = w < words.Count && words[w].AllCaps;
            if (caps)
            {
                if (runLength == 0) runStart = w;
                runLength++;
                continue;
            }
            if (runLength >= 3)
            {
                starts.Add(words[runStart].Start);
                lastWords.Add(words[w - 1].Start);
            }
            runLength = 0;
        }
        return (starts, lastWords);
    }

    /// <summary>UEB capitalisation: one capital letter gets the single capital sign; a run of
    /// two or more capitals gets the capitals-word sign (6-6) and, when lower-case letters
    /// follow inside the same word, the terminator (6-3).</summary>
    private static void EmitWord(string text, int start, int end, List<int> cells)
    {
        var k = start;
        while (k < end)
        {
            if (char.IsUpper(text[k]))
            {
                var runEnd = k;
                while (runEnd < end && char.IsUpper(text[runEnd])) runEnd++;
                var multiple = runEnd - k > 1;
                cells.Add(CapitalSign);
                if (multiple) cells.Add(CapitalSign);
                for (var m = k; m < runEnd; m++) AppendCells(cells, text[m]);
                if (multiple && runEnd < end)
                {
                    cells.Add(CapitalSign);
                    cells.Add(CapTerminatorSecond);
                }
                k = runEnd;
            }
            else
            {
                AppendCells(cells, text[k]);
                k++;
            }
        }
    }

    // ---------------------------------------------------------------- backward

    private static string BackComputer(List<int> cells)
    {
        var sb = new StringBuilder(cells.Count);
        var reverse = BuildComputerReverse();
        foreach (var m in cells) sb.Append(reverse.TryGetValue(m, out var c) ? c : '\uFFFD');
        return sb.ToString();
    }

    private static string BackUeb(List<int> cells)
    {
        var sb = new StringBuilder(cells.Count);
        var inNumeric = false;
        var capNext = false;
        var capWord = false;
        var i = 0;
        while (i < cells.Count)
        {
            var m = cells[i];
            if (m == NumberSign) { inNumeric = true; i++; continue; }
            if (m == LetterIndicator) { inNumeric = false; i++; continue; }
            if (m == CapitalSign)
            {
                if (i + 2 < cells.Count && cells[i + 1] == CapitalSign && cells[i + 2] == CapitalSign) { capWord = true; i += 3; continue; } // passage 6-6-6
                if (i + 1 < cells.Count && cells[i + 1] == CapitalSign) { capWord = true; i += 2; continue; }
                if (i + 1 < cells.Count && cells[i + 1] == CapTerminatorSecond) { capWord = false; i += 2; continue; }
                capNext = true; i++; continue;
            }
            if (m == 0) capWord = false; // a capitals word never crosses a blank cell (a passage ends with 6-3)
            if (inNumeric)
            {
                if (DigitByCell.TryGetValue(m, out var digit)) { sb.Append(digit); i++; continue; }
                if (m == NumericComma) { sb.Append(','); i++; continue; }
                if (m == DecimalPoint) { sb.Append('.'); i++; continue; }
                inNumeric = false;
            }
            // longest multi-cell symbol first, then single cells
            string? found = null;
            var foundLen = 0;
            for (var len = Math.Min(3, cells.Count - i); len >= 2; len--)
            {
                var key = string.Join(',', cells.Skip(i).Take(len));
                if (PrintBySequence.TryGetValue(key, out var p)) { found = p; foundLen = len; break; }
            }
            if (found == null && PrintByCell.TryGetValue(m, out var single)) { found = single; foundLen = 1; }
            if (found == null) { sb.Append('\uFFFD'); i++; continue; }
            if ((capNext || capWord) && found.Length > 0 && char.IsLetter(found[0]))
                found = char.ToUpperInvariant(found[0]) + found.Substring(1);
            capNext = false;
            sb.Append(found);
            i += foundLen;
        }
        return sb.ToString();
    }

    // ---------------------------------------------------------------- tables

    private static int[] BuildDigitCells()
    {
        var cells = new int[10];
        for (var d = 1; d < 10; d++) cells[d] = BrailleTables.UebGrade1[(char)('a' + d - 1)][0];
        cells[0] = BrailleTables.UebGrade1['j'][0];
        return cells;
    }

    private static Dictionary<int, char> BuildDigitMap()
    {
        var d = new Dictionary<int, char>();
        for (var i = 0; i < 10; i++) d[DigitCells[i]] = (char)('0' + i);
        return d;
    }

    /// <summary>Cell → print, preferring the letter reading (the other readings depend on mode).</summary>
    private static Dictionary<int, string> BuildPrintByCell()
    {
        var d = new Dictionary<int, string>();
        foreach (var (c, seq) in BrailleTables.UebGrade1)
        {
            if (seq.Length != 1) continue;
            var mask = seq[0];
            var isLowerLetter = char.IsLetter(c) && !char.IsUpper(c) && IsAsciiLetter(c);
            if (d.TryGetValue(mask, out var existing))
            {
                var existingIsLetter = existing.Length == 1 && char.IsLetter(existing[0]) && !char.IsUpper(existing[0]);
                if (existingIsLetter && !isLowerLetter) continue;        // letters win for letter cells
                if (!existingIsLetter && isLowerLetter) { d[mask] = c.ToString(); continue; }
                if (c == ' ') continue;                                   // blank cell stays a space
                if (!IsAsciiPrint(c) && IsAsciiPrint(existing[0])) continue; // ASCII symbols preferred
            }
            d[mask] = c.ToString();
        }
        return d;
    }

    private static Dictionary<string, string> BuildPrintBySequence()
    {
        var d = new Dictionary<string, string>();
        foreach (var (c, seq) in BrailleTables.UebGrade1)
        {
            if (seq.Length < 2) continue;
            if (char.IsUpper(c) && d.ContainsKey(string.Join(',', seq))) continue;
            d[string.Join(',', seq)] = c.ToString();
        }
        return d;
    }

    private static Dictionary<int, char> BuildBrailleAscii()
    {
        var d = new Dictionary<int, char>();
        foreach (var (c, seq) in BrailleTables.Computer8Dot)
            if (seq.Length == 1) d.TryAdd(seq[0], c);
        return d;
    }

    private static Dictionary<int, char>? _computerReverse;

    private static Dictionary<int, char> BuildComputerReverse()
    {
        if (_computerReverse != null) return _computerReverse;
        var d = new Dictionary<int, char>();
        foreach (var (c, seq) in BrailleTables.Computer8Dot)
            if (seq.Length == 1) d[seq[0]] = c;
        _computerReverse = d;
        return d;
    }

    private static bool IsAsciiLetter(char c) => (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    private static bool IsAsciiPrint(char c) => c >= 0x20 && c < 0x7F;
}
