using System.Runtime.InteropServices;
using System.Text;

namespace TobiAssistant.Core.Braille;

/// <summary>
/// Optional native engine: liblouis (the reference open-source Braille
/// translator, LGPL-2.1-or-later). NOT bundled with Tobi — the owner decides
/// whether to ship it (see docs/BRAILLE-EVALUATION.md). When the library and
/// its tables are present in the app's <c>liblouis</c> folder (or the folder
/// named by the <c>TOBI_LIBLOUIS</c> environment variable), this adapter adds
/// contracted Grade 2, UEB math and every other liblouis table on top of the
/// built-in Grade 1 translator.
/// </summary>
public sealed class LiblouisTranslator : IBrailleTranslator, IDisposable
{
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate int TranslateDelegate(string tableList, ushort[] inbuf, ref int inlen, [Out] ushort[] outbuf, ref int outlen, IntPtr typeform, IntPtr spacing, int mode);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate int SetDataPathDelegate([MarshalAs(UnmanagedType.LPStr)] string path);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate int CheckTableDelegate([MarshalAs(UnmanagedType.LPStr)] string tableList);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate void FreeDelegate();
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate void SetLogLevelDelegate(int level);

    public static readonly (string File, string Label)[] KnownTables =
    {
        ("en-ueb-g1.ctb", "English (UEB) Grade 1 — uncontracted"),
        ("en-ueb-g2.ctb", "English (UEB) Grade 2 — contracted"),
        ("en-ueb-math.ctb", "English (UEB) with math symbols"),
        ("en-GB-g2.ctb", "English (Standard English Braille) Grade 2"),
        ("en-nabcc.utb", "Computer Braille (8-dot)"),
    };

    private readonly IntPtr _handle;
    private readonly TranslateDelegate _translate;
    private readonly TranslateDelegate _backTranslate;
    private readonly CheckTableDelegate _checkTable;
    private readonly FreeDelegate _free;
    private readonly string[] _tables;

    public string Name => "liblouis (native, optional)";
    public IReadOnlyList<string> Tables => _tables;

    private LiblouisTranslator(IntPtr handle, string dataPath)
    {
        _handle = handle;
        _translate = Marshal.GetDelegateForFunctionPointer<TranslateDelegate>(NativeLibrary.GetExport(handle, "lou_translateString"));
        _backTranslate = Marshal.GetDelegateForFunctionPointer<TranslateDelegate>(NativeLibrary.GetExport(handle, "lou_backTranslateString"));
        _checkTable = Marshal.GetDelegateForFunctionPointer<CheckTableDelegate>(NativeLibrary.GetExport(handle, "lou_checkTable"));
        _free = Marshal.GetDelegateForFunctionPointer<FreeDelegate>(NativeLibrary.GetExport(handle, "lou_free"));
        Marshal.GetDelegateForFunctionPointer<SetLogLevelDelegate>(NativeLibrary.GetExport(handle, "lou_setLogLevel"))(45000); // errors only
        Marshal.GetDelegateForFunctionPointer<SetDataPathDelegate>(NativeLibrary.GetExport(handle, "lou_setDataPath"))(dataPath);
        _tables = KnownTables.Where(t => _checkTable(t.File) != 0).Select(t => t.File).ToArray();
    }

    /// <summary>Tries to load liblouis from <paramref name="directory"/> (library file directly inside,
    /// tables in a <c>tables</c> sub-folder). Returns null when anything is missing.</summary>
    public static LiblouisTranslator? Load(string directory)
    {
        if (string.IsNullOrWhiteSpace(directory) || !Directory.Exists(directory)) return null;
        var lib = new[] { "liblouis.dll", "liblouis.so", "liblouis.dylib", "liblouis-3.dll", "liblouis-2.dll" }
            .Select(f => Path.Combine(directory, f)).FirstOrDefault(File.Exists);
        if (lib == null || !Directory.Exists(Path.Combine(directory, "tables"))) return null;
        try
        {
            var handle = NativeLibrary.Load(lib);
            var t = new LiblouisTranslator(handle, directory);
            if (t._tables.Length == 0) { t.Dispose(); return null; }
            return t;
        }
        catch { return null; }
    }

    /// <summary>Default lookup: TOBI_LIBLOUIS environment variable, then <c>liblouis</c> beside the app.</summary>
    public static LiblouisTranslator? LoadDefault()
    {
        var env = Environment.GetEnvironmentVariable("TOBI_LIBLOUIS");
        if (!string.IsNullOrWhiteSpace(env)) return Load(env);
        var appDir = AppContext.BaseDirectory;
        return Load(Path.Combine(appDir, "liblouis"));
    }

    /// <summary>Forward translation with a liblouis table. Output is converted from liblouis's
    /// Braille-ASCII encoding to cells through the computer-Braille table.</summary>
    public BrailleTranslation Translate(string text, string table)
    {
        var input = new ushort[text.Length + 1];
        for (var i = 0; i < text.Length; i++) input[i] = text[i];
        var inLen = text.Length;
        var output = new ushort[text.Length * 4 + 64];
        var outLen = output.Length;
        if (_translate(table, input, ref inLen, output, ref outLen, IntPtr.Zero, IntPtr.Zero, 0) == 0 || outLen <= 0)
            return new BrailleTranslation { Cells = Array.Empty<int>(), Unicode = "", Unmapped = text.ToList() };
        var cells = new List<int>(outLen);
        var unmapped = new List<char>();
        var sb = new StringBuilder(outLen + 8);
        var reverse = ComputerReverse();
        for (var i = 0; i < outLen; i++)
        {
            var ch = (char)output[i];
            if (ch == '\n') { sb.Append('\n'); continue; }
            if (reverse.TryGetValue(ch, out var m)) { cells.Add(m); sb.Append(BrailleTranslator.ToUnicode(m)); }
            else unmapped.Add(ch);
        }
        return new BrailleTranslation { Cells = cells, Unicode = sb.ToString(), Unmapped = unmapped.Distinct().ToList() };
    }

    public string BackTranslate(string brailleUnicode, string table)
    {
        var ascii = new StringBuilder(brailleUnicode.Length);
        foreach (var c in brailleUnicode)
            ascii.Append(BrailleTranslator.FromUnicode(c) is >= 0 ? BrailleTranslator.ToBrailleAscii(BrailleTranslator.FromUnicode(c)) : c);
        var s = ascii.ToString();
        var input = new ushort[s.Length + 1];
        for (var i = 0; i < s.Length; i++) input[i] = s[i];
        var inLen = s.Length;
        var output = new ushort[s.Length * 4 + 64];
        var outLen = output.Length;
        if (_backTranslate(table, input, ref inLen, output, ref outLen, IntPtr.Zero, IntPtr.Zero, 0) == 0 || outLen <= 0) return "";
        return new string(output.Take(outLen).Select(u => (char)u).ToArray());
    }

    // IBrailleTranslator: Grade 1 and computer Braille map onto liblouis tables.
    BrailleTranslation IBrailleTranslator.Translate(string text, BrailleMode mode) =>
        Translate(text, mode == BrailleMode.Computer8Dot ? "en-nabcc.utb" : "en-ueb-g1.ctb");

    string IBrailleTranslator.BackTranslate(string brailleUnicode, BrailleMode mode) =>
        BackTranslate(brailleUnicode, mode == BrailleMode.Computer8Dot ? "en-nabcc.utb" : "en-ueb-g1.ctb");

    private static Dictionary<char, int>? _computerReverse;
    private static Dictionary<char, int> ComputerReverse()
    {
        if (_computerReverse != null) return _computerReverse;
        var d = new Dictionary<char, int>();
        foreach (var (c, seq) in BrailleTables.Computer8Dot) if (seq.Length == 1) d[c] = seq[0];
        _computerReverse = d;
        return d;
    }

    public void Dispose()
    {
        try { _free(); } catch { }
        if (_handle != IntPtr.Zero) { try { NativeLibrary.Free(_handle); } catch { } }
        GC.SuppressFinalize(this);
    }
}
