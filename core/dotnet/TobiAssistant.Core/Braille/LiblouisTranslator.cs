using System.Runtime.InteropServices;
using System.Text;

namespace TobiAssistant.Core.Braille;

/// <summary>Offline dynamically loaded Liblouis engine. Native functions use the
/// runtime-reported widechar size; Unicode Braille is exchanged as dot patterns,
/// not an ASCII computer-Braille approximation. Only vetted UEB tables are exposed.</summary>
public sealed class LiblouisTranslator : IBrailleTranslator, IDisposable
{
    private const int UnicodeDots = 4 | 64; // dotsIO | ucBrl, both directions
    private const int MaximumCharacters = 50_000;
    private static readonly object NativeGate = new(); // liblouis caches tables globally

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate int TranslateDelegate([MarshalAs(UnmanagedType.LPUTF8Str)] string tableList,
        IntPtr input, ref int inputLength, IntPtr output, ref int outputLength,
        IntPtr typeform, IntPtr spacing, int mode);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate int CheckTableDelegate([MarshalAs(UnmanagedType.LPUTF8Str)] string tableList);
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate int CharSizeDelegate();
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate IntPtr VersionDelegate();
    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    private delegate void FreeDelegate();

    public static readonly (string File, string Label)[] KnownTables =
    {
        ("en-ueb-g1.ctb", "English UEB Grade 1 / linear maths (uncontracted)"),
        ("en-ueb-g2.ctb", "English UEB Grade 2 (contracted)")
    };

    private IntPtr _handle;
    private readonly int _width;
    private readonly TranslateDelegate _translate;
    private readonly TranslateDelegate _backTranslate;
    private readonly FreeDelegate _free;
    private readonly string _directory;
    private readonly string[] _tables;
    public string Version { get; }
    public string Name => "Liblouis " + Version;
    public IReadOnlyList<string> Tables => _tables;

    private LiblouisTranslator(IntPtr handle, string directory)
    {
        _handle = handle;
        _directory = Path.GetFullPath(Path.Combine(directory, "tables"));
        _width = Marshal.GetDelegateForFunctionPointer<CharSizeDelegate>(NativeLibrary.GetExport(handle, "lou_charSize"))();
        if (_width is not (2 or 4)) throw new InvalidOperationException("Unsupported Liblouis widechar size.");
        _translate = Marshal.GetDelegateForFunctionPointer<TranslateDelegate>(NativeLibrary.GetExport(handle, "lou_translateString"));
        _backTranslate = Marshal.GetDelegateForFunctionPointer<TranslateDelegate>(NativeLibrary.GetExport(handle, "lou_backTranslateString"));
        var check = Marshal.GetDelegateForFunctionPointer<CheckTableDelegate>(NativeLibrary.GetExport(handle, "lou_checkTable"));
        _free = Marshal.GetDelegateForFunctionPointer<FreeDelegate>(NativeLibrary.GetExport(handle, "lou_free"));
        Version = Marshal.PtrToStringUTF8(Marshal.GetDelegateForFunctionPointer<VersionDelegate>(NativeLibrary.GetExport(handle, "lou_version"))()) ?? "unknown";
        _tables = KnownTables.Where(t => File.Exists(Path.Combine(_directory, t.File)) &&
            check(Path.Combine(_directory, t.File)) != 0).Select(t => t.File).ToArray();
    }

    public static LiblouisTranslator? Load(string directory)
    {
        if (string.IsNullOrWhiteSpace(directory) || !Directory.Exists(directory) || directory.Contains(',') ||
            !Directory.Exists(Path.Combine(directory, "tables"))) return null;
        var lib = new[] { "liblouis.dll", "liblouis.so", "liblouis.dylib", "liblouis-3.dll", "liblouis-2.dll" }
            .Select(f => Path.GetFullPath(Path.Combine(directory, f))).FirstOrDefault(File.Exists);
        if (lib == null) return null;
        lock (NativeGate)
        {
            IntPtr handle = IntPtr.Zero;
            try
            {
                handle = NativeLibrary.Load(lib);
                var engine = new LiblouisTranslator(handle, directory);
                if (engine._tables.Length == 0) { engine.Dispose(); return null; }
                return engine;
            }
            catch
            {
                if (handle != IntPtr.Zero) NativeLibrary.Free(handle);
                return null;
            }
        }
    }

    public static LiblouisTranslator? LoadDefault()
    {
        var env = Environment.GetEnvironmentVariable("TOBI_LIBLOUIS");
        return Load(string.IsNullOrWhiteSpace(env) ? Path.Combine(AppContext.BaseDirectory, "liblouis") : env);
    }

    public BrailleTranslation Translate(string text, string table)
    {
        var path = TablePath(table);
        CheckLength(text);
        // The qualified UEB input domain is the existing validated repertoire.
        // Never silently drop characters unsupported by that domain or claim
        // language-specific tables that have not been validated.
        var unsupported = new BrailleTranslator().Translate(text, BrailleMode.UebGrade1).Unmapped;
        if (unsupported.Count != 0)
            return new BrailleTranslation { Cells = Array.Empty<int>(), Unicode = "", Unmapped = unsupported };
        lock (NativeGate)
        {
            VerifyAlive();
            var lines = text.Replace("\r\n","\n").Replace('\r','\n').Split('\n');
            var result = new StringBuilder();
            var cells = new List<int>();
            var starts = new List<int> { 0 };
            for (int i = 0; i < lines.Length; i++)
            {
                if (i > 0) { result.Append('\n'); starts.Add(cells.Count); }
                var output = ConvertLine(lines[i], path, _translate);
                if (output.Any(c => c < 0x2800 || c > 0x28ff))
                    throw new InvalidOperationException("Liblouis returned non-Braille output.");
                foreach (var c in output) { result.Append((char)c); cells.Add(c - 0x2800); }
            }
            return new BrailleTranslation { Unicode = result.ToString(), Cells = cells, Unmapped = Array.Empty<char>(), ParagraphStarts = starts };
        }
    }

    public string BackTranslate(string brailleUnicode, string table)
    {
        var path = TablePath(table);
        CheckLength(brailleUnicode);
        if (brailleUnicode.Any(c => c != '\r' && c != '\n' && c != ' ' && (c < 0x2800 || c > 0x283f)))
            throw new ArgumentException("Enter six-dot Unicode Braille for the selected UEB code.");
        lock (NativeGate)
        {
            VerifyAlive();
            var lines = brailleUnicode.Replace(' ', '\u2800').Replace("\r\n","\n").Replace('\r','\n').Split('\n');
            return string.Join("\n", lines.Select(line => ToPrint(ConvertLine(line, path, _backTranslate))));
        }
    }

    private string TablePath(string table)
    {
        if (!_tables.Contains(table, StringComparer.Ordinal)) throw new ArgumentException("The requested Braille table is unavailable.");
        return Path.Combine(_directory, table);
    }

    private static void CheckLength(string input)
    {
        ArgumentNullException.ThrowIfNull(input);
        if (input.Length > MaximumCharacters) throw new ArgumentException("Convert up to 50,000 characters at a time.");
    }

    private void VerifyAlive() { if (_handle == IntPtr.Zero) throw new ObjectDisposedException(nameof(LiblouisTranslator)); }

    private int[] ConvertLine(string line, string path, TranslateDelegate function)
    {
        if (line.Length == 0) return Array.Empty<int>();
        var input = _width == 4 ? line.EnumerateRunes().Select(r => r.Value).ToArray() : line.Select(c => (int)c).ToArray();
        var capacity = checked(input.Length * 16 + 256);
        var inPtr = Marshal.AllocHGlobal(checked(input.Length * _width));
        IntPtr outPtr = IntPtr.Zero;
        try
        {
            outPtr = Marshal.AllocHGlobal(checked(capacity * _width));
            if (_width == 4) Marshal.Copy(input, 0, inPtr, input.Length);
            else Marshal.Copy(input.Select(c => unchecked((short)c)).ToArray(), 0, inPtr, input.Length);
            var inLength = input.Length; var outLength = capacity;
            if (function(path, inPtr, ref inLength, outPtr, ref outLength, IntPtr.Zero, IntPtr.Zero, UnicodeDots) == 0 ||
                inLength != input.Length || outLength < 0 || outLength > capacity)
                throw new InvalidOperationException("Liblouis did not complete the conversion. No partial export was produced.");
            if (_width == 4) { var result = new int[outLength]; Marshal.Copy(outPtr, result, 0, outLength); return result; }
            var shortResult = new short[outLength]; Marshal.Copy(outPtr, shortResult, 0, outLength);
            return shortResult.Select(c => (int)unchecked((ushort)c)).ToArray();
        }
        finally { Marshal.FreeHGlobal(inPtr); if (outPtr != IntPtr.Zero) Marshal.FreeHGlobal(outPtr); }
    }

    private string ToPrint(IEnumerable<int> result)
    {
        var builder = new StringBuilder();
        foreach (var value in result)
        {
            if (_width == 2) builder.Append((char)value);
            else if (Rune.TryCreate(value, out var rune)) builder.Append(rune.ToString());
            else throw new InvalidOperationException("Liblouis returned invalid Unicode.");
        }
        return builder.ToString();
    }

    BrailleTranslation IBrailleTranslator.Translate(string text, BrailleMode mode) => mode == BrailleMode.Computer8Dot
        ? new BrailleTranslator().Translate(text, mode) : Translate(text, "en-ueb-g1.ctb");
    string IBrailleTranslator.BackTranslate(string brailleUnicode, BrailleMode mode) => mode == BrailleMode.Computer8Dot
        ? new BrailleTranslator().BackTranslate(brailleUnicode, mode) : BackTranslate(brailleUnicode, "en-ueb-g1.ctb");

    public void Dispose()
    {
        lock (NativeGate)
        {
            if (_handle == IntPtr.Zero) return;
            _free();
            NativeLibrary.Free(_handle);
            _handle = IntPtr.Zero;
        }
        GC.SuppressFinalize(this);
    }
}
