namespace TobiAssistant.Core.Screen;

/// <summary>A cell in a table (0-based row/column, spans default to 1).</summary>
public readonly record struct TableCell(int Row, int Column, int RowSpan = 1, int ColumnSpan = 1);

public enum TableMove { NextCell, PreviousCell, NextRow, PreviousRow, NextColumn, PreviousColumn }

/// <summary>
/// Table navigation for spreadsheets, Word tables and data grids (P1). Rows and
/// columns are 0-based here and announced 1-based. Moving past an edge returns
/// the same cell so the caller can say "end of row"; with <c>wrap</c> the
/// cursor continues at the next/previous row like a screen reader's table mode.
/// </summary>
public static class TableNavigator
{
    public static TableCell Move(TableCell cell, int rowCount, int columnCount, TableMove move, bool wrap = false)
    {
        if (rowCount <= 0 || columnCount <= 0) return cell;
        var (r, c) = (cell.Row, cell.Column);
        switch (move)
        {
            case TableMove.NextCell:
                c += Math.Max(1, cell.ColumnSpan);
                if (c >= columnCount) { if (!wrap) return cell; c = 0; r++; }
                break;
            case TableMove.PreviousCell:
                if (c == 0) { if (!wrap) return cell; c = columnCount - 1; r--; }
                else c--;
                break;
            case TableMove.NextRow: r += Math.Max(1, cell.RowSpan); break;        // a merged cell is left behind, not re-entered
            case TableMove.PreviousRow: r -= Math.Max(1, cell.RowSpan); break;
            case TableMove.NextColumn: c += Math.Max(1, cell.ColumnSpan); break;
            case TableMove.PreviousColumn: c--; break;
        }
        if (r < 0 || r >= rowCount || c < 0 || c >= columnCount) return cell;
        return new TableCell(r, c);
    }

    /// <summary>"row 2 of 5, column 1 of 3: Amount" — spans are announced when present.</summary>
    public static string Describe(TableCell cell, int rowCount, int columnCount, string? cellText)
    {
        var text = string.IsNullOrWhiteSpace(cellText) ? "blank" : cellText.Trim();
        var span = cell.RowSpan > 1 ? $", spanning {cell.RowSpan} rows" : "";
        span += cell.ColumnSpan > 1 ? $", spanning {cell.ColumnSpan} columns" : "";
        return $"row {cell.Row + 1} of {rowCount}, column {cell.Column + 1} of {columnCount}{span}: {text}";
    }

    /// <summary>What to say when the cursor did not move.</summary>
    public static string DescribeEdge(TableMove move) => move switch
    {
        TableMove.NextRow => "End of column",
        TableMove.PreviousRow => "Top of column",
        TableMove.NextColumn or TableMove.NextCell => "End of row",
        _ => "Start of row"
    };
}
