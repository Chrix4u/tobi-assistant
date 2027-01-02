namespace TobiAssistant.Core.Braille;

/// <summary>Physical keys a refreshable Braille display can send (subset every display shares).</summary>
public enum DisplayKey
{
    PanLeft = 900, PanRight, LineFront, LineBack,
    Dot1 = 910, Dot2, Dot3, Dot4, Dot5, Dot6, Dot7, Dot8,
    Space = 920, Enter, Backspace,
    RoutingKey0 = 1000, // … RoutingKey79 = 1079: routing keys by cell position
}

/// <summary>
/// TA-005: the contract every Braille display adapter implements. Adapters
/// translate a device's own protocol (HID, BRLTTY, Bluetooth serial …) into
/// this shape; the router and editor only ever see the contract. The only
/// implementation shipped is <see cref="SimulatedBrailleDisplay"/> — no
/// physical display compatibility is claimed until a device has been tested.
/// </summary>
public interface IBrailleDisplay : IDisposable
{
    string Name { get; }
    int CellCount { get; }
    bool IsConnected { get; }
    event Action<DisplayKey>? KeyPressed;
    /// <summary>Writes one cell per position (missing trailing cells are blank).</summary>
    void Write(IReadOnlyList<int> cells, int? cursorCell);
    void Connect();
    void Disconnect();
}

/// <summary>
/// An in-memory display: shows the cells it was given, raises keys on demand.
/// Used by the automated tests and by the Windows/Android UIs as a "practice
/// display" when no hardware is attached.
/// </summary>
public sealed class SimulatedBrailleDisplay : IBrailleDisplay
{
    private readonly List<int> _cells;
    private bool _connected;

    public SimulatedBrailleDisplay(int cellCount = 20)
    {
        if (cellCount < 8) cellCount = 8;
        CellCount = cellCount;
        _cells = Enumerable.Repeat(0, cellCount).ToList();
    }

    public string Name => $"Simulated {CellCount}-cell Braille display";
    public int CellCount { get; }
    public bool IsConnected => _connected;
    public IReadOnlyList<int> Cells => _cells;
    public int? CursorCell { get; private set; }
    public int WriteCount { get; private set; }
    public event Action<DisplayKey>? KeyPressed;

    public void Write(IReadOnlyList<int> cells, int? cursorCell)
    {
        for (var i = 0; i < CellCount; i++) _cells[i] = i < cells.Count ? cells[i] & 0xFF : 0;
        CursorCell = cursorCell;
        WriteCount++;
    }

    public void Connect() => _connected = true;
    public void Disconnect() => _connected = false;
    public void Press(DisplayKey key) => KeyPressed?.Invoke(key);
    public void Dispose() => _connected = false;

    public string Unicode => new(_cells.Select(BrailleTranslator.ToUnicode).ToArray());
}

/// <summary>
/// Keeps a window of a Braille cell stream on a display and turns display
/// keys into navigation or editing. Mirrors what commercial screen readers
/// do: a line of text, pan keys to move the window, routing keys to move the
/// text cursor, dot keys to type Braille.
/// </summary>
public sealed class BrailleDisplayRouter : IDisposable
{
    private readonly IBrailleDisplay _display;
    private readonly BrailleEditorModel? _editor;
    private IReadOnlyList<int> _cells = Array.Empty<int>();
    private int _windowStart;
    private int _cursor;

    public BrailleDisplayRouter(IBrailleDisplay display, BrailleEditorModel? editor = null)
    {
        _display = display;
        _editor = editor;
        _display.KeyPressed += OnKey;
    }

    public int WindowStart => _windowStart;
    public int Cursor => _cursor;
    public IBrailleDisplay Display => _display;

    /// <summary>Shows a cell stream (e.g. a translation or the editor's cells) from its beginning.</summary>
    public void Show(IReadOnlyList<int> cells, int cursor = 0)
    {
        _cells = cells;
        _cursor = Math.Clamp(cursor, 0, Math.Max(0, cells.Count));
        _windowStart = Math.Max(0, Math.Min(_cursor - _display.CellCount / 2, Math.Max(0, cells.Count - _display.CellCount)));
        Render();
    }

    public void LineForward()
    {
        _windowStart = Math.Min(_windowStart + _display.CellCount, Math.Max(0, _cells.Count - _display.CellCount));
        Render();
    }

    public void LineBack()
    {
        _windowStart = Math.Max(0, _windowStart - _display.CellCount);
        Render();
    }

    public void MoveCursor(int cell)
    {
        _cursor = Math.Clamp(cell, 0, Math.Max(0, _cells.Count));
        if (_cursor < _windowStart) _windowStart = Math.Max(0, _cursor - 1);
        else if (_cursor >= _windowStart + _display.CellCount) _windowStart = _cursor - _display.CellCount + 1;
        Render();
    }

    private void Render()
    {
        var window = _cells.Skip(_windowStart).Take(_display.CellCount).ToList();
        var cursorOnWindow = _cursor >= _windowStart && _cursor < _windowStart + _display.CellCount ? _cursor - _windowStart : (int?)null;
        _display.Write(window, cursorOnWindow);
    }

    private void OnKey(DisplayKey key)
    {
        switch (key)
        {
            case DisplayKey.PanRight or DisplayKey.LineBack: LineForward(); break;
            case DisplayKey.PanLeft or DisplayKey.LineFront: LineBack(); break;
            case DisplayKey.Enter:
                if (_editor != null) { _editor.Commit(); Show(_editor.Cells, _editor.Cells.Count); }
                break;
            case DisplayKey.Backspace:
                if (_editor != null) { _editor.Backspace(); Show(_editor.Cells, _editor.Cells.Count); }
                break;
            case DisplayKey.Space:
                if (_editor != null) { _editor.Commit(); Show(_editor.Cells, _editor.Cells.Count); }
                break;
            case >= DisplayKey.Dot1 and <= DisplayKey.Dot8:
                if (_editor != null)
                {
                    _editor.PressDot((int)key - (int)DisplayKey.Dot1 + 1);
                    // the dots being held show as the next cell, like a real display
                    var preview = _editor.Cells.ToList();
                    if (_editor.Chord.Mask != 0) preview.Add(_editor.Chord.Mask);
                    Show(preview, preview.Count);
                }
                break;
            case >= DisplayKey.RoutingKey0:
                MoveCursor((int)key - (int)DisplayKey.RoutingKey0 + _windowStart);
                break;
        }
    }

    public void Dispose() => _display.KeyPressed -= OnKey;
}
