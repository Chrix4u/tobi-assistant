using System.IO;
using Microsoft.Data.Sqlite;
using TobiAssistant.Core;

using System;

namespace TobiAssistant.Windows.Services;

public sealed record DocumentRow(long Id, string Title, string SourceType, long CreatedMs, long LastOpenedMs, int PageCount, int ReadingPosition);

public sealed record BookmarkRow(long Id, long DocumentId, int PageIndex, int ParagraphIndex, int SentenceIndex, int GlobalSentenceIndex, string Label, long CreatedMs);

/// <summary>
/// SQLite-backed library (schema identical to the Android app so a future
/// sync tool can merge both). Documents live as rows; page images and OCR
/// layouts as files under %AppData%.
/// </summary>
public sealed class LibraryRepository
{
    private readonly string _connectionString;

    public LibraryRepository()
    {
        StoragePaths.EnsureRoot();
        _connectionString = new SqliteConnectionStringBuilder { DataSource = StoragePaths.DatabaseFile }.ToString();
        Initialize();
        MigrateSchema();
    }

    private SqliteConnection Open()
    {
        var connection = new SqliteConnection(_connectionString);
        connection.Open();
        return connection;
    }

    private void Initialize()
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = """
            CREATE TABLE IF NOT EXISTS documents (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                sourceType TEXT NOT NULL,
                createdMs INTEGER NOT NULL,
                lastOpenedMs INTEGER NOT NULL,
                pageCount INTEGER NOT NULL,
                readingPosition INTEGER NOT NULL DEFAULT -1
            );
            CREATE TABLE IF NOT EXISTS pages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                documentId INTEGER NOT NULL,
                pageIndex INTEGER NOT NULL,
                text TEXT NOT NULL,
                imagePath TEXT,
                imageWidth INTEGER NOT NULL DEFAULT 0,
                imageHeight INTEGER NOT NULL DEFAULT 0,
                layoutJson TEXT,
                fromOcr INTEGER NOT NULL DEFAULT 0,
                lowConfidence INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                documentId INTEGER NOT NULL,
                pageIndex INTEGER NOT NULL,
                paragraphIndex INTEGER NOT NULL,
                sentenceIndex INTEGER NOT NULL,
                globalSentenceIndex INTEGER NOT NULL,
                label TEXT NOT NULL,
                createdMs INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_pages_doc ON pages(documentId, pageIndex);
            CREATE INDEX IF NOT EXISTS idx_bookmarks_doc ON bookmarks(documentId, globalSentenceIndex);
            """;
        command.ExecuteNonQuery();
    }

    /// <summary>
    /// v1 -> v2 (TA-001A P0-6): existing databases gain the lowConfidence
    /// flag. Documents, bookmarks and reading positions are preserved.
    /// </summary>
    private void MigrateSchema()
    {
        using var connection = Open();
        using var check = connection.CreateCommand();
        check.CommandText = "PRAGMA table_info(pages)";
        var hasLowConfidence = false;
        using (var reader = check.ExecuteReader())
        {
            while (reader.Read())
            {
                if (string.Equals(reader.GetString(1), "lowConfidence", StringComparison.OrdinalIgnoreCase))
                    hasLowConfidence = true;
            }
        }
        if (!hasLowConfidence)
        {
            using var alter = connection.CreateCommand();
            alter.CommandText = "ALTER TABLE pages ADD COLUMN lowConfidence INTEGER NOT NULL DEFAULT 0";
            alter.ExecuteNonQuery();
        }
    }

    public long InsertDocument(string title, string sourceType, int pageCount)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        command.CommandText =
            "INSERT INTO documents (title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition) " +
            "VALUES ($t, $s, $c, $c, $p, -1); SELECT last_insert_rowid();";
        command.Parameters.AddWithValue("$t", title);
        command.Parameters.AddWithValue("$s", sourceType);
        command.Parameters.AddWithValue("$c", now);
        command.Parameters.AddWithValue("$p", pageCount);
        return (long)(command.ExecuteScalar() ?? 0L);
    }

    public void InsertPage(long documentId, int pageIndex, string text, string? imagePath, int imageWidth, int imageHeight, string? layoutJson, bool fromOcr, bool lowConfidence = false)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText =
            "INSERT INTO pages (documentId, pageIndex, text, imagePath, imageWidth, imageHeight, layoutJson, fromOcr, lowConfidence) " +
            "VALUES ($d, $i, $t, $ip, $iw, $ih, $lj, $o, $lc)";
        command.Parameters.AddWithValue("$d", documentId);
        command.Parameters.AddWithValue("$i", pageIndex);
        command.Parameters.AddWithValue("$t", text);
        command.Parameters.AddWithValue("$ip", (object?)imagePath ?? DBNull.Value);
        command.Parameters.AddWithValue("$iw", imageWidth);
        command.Parameters.AddWithValue("$ih", imageHeight);
        command.Parameters.AddWithValue("$lj", (object?)layoutJson ?? DBNull.Value);
        command.Parameters.AddWithValue("$o", fromOcr ? 1 : 0);
        command.Parameters.AddWithValue("$lc", lowConfidence ? 1 : 0);
        command.ExecuteNonQuery();
    }

    public List<DocumentRow> ListDocuments()
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT id, title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition FROM documents ORDER BY lastOpenedMs DESC";
        var result = new List<DocumentRow>();
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            result.Add(new DocumentRow(
                reader.GetInt64(0), reader.GetString(1), reader.GetString(2),
                reader.GetInt64(3), reader.GetInt64(4), reader.GetInt32(5), reader.GetInt32(6)));
        }
        return result;
    }

    public DocumentRow? GetDocument(long id)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT id, title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition FROM documents WHERE id = $id";
        command.Parameters.AddWithValue("$id", id);
        using var reader = command.ExecuteReader();
        return reader.Read()
            ? new DocumentRow(reader.GetInt64(0), reader.GetString(1), reader.GetString(2),
                reader.GetInt64(3), reader.GetInt64(4), reader.GetInt32(5), reader.GetInt32(6))
            : null;
    }

    public void SaveReadingPosition(long id, int sentenceIndex)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "UPDATE documents SET readingPosition = $p, lastOpenedMs = $n WHERE id = $id";
        command.Parameters.AddWithValue("$p", sentenceIndex);
        command.Parameters.AddWithValue("$n", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        command.Parameters.AddWithValue("$id", id);
        command.ExecuteNonQuery();
    }

    public TobiDocument LoadDocument(long id)
    {
        var row = GetDocument(id) ?? throw new ArgumentException("Unknown document " + id);
        var pages = new List<TobiPage>();
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT pageIndex, text, imagePath, imageWidth, imageHeight, layoutJson, fromOcr FROM pages WHERE documentId = $id ORDER BY pageIndex";
        command.Parameters.AddWithValue("$id", id);
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            var pageIndex = reader.GetInt32(0);
            var text = reader.IsDBNull(1) ? "" : reader.GetString(1);
            var imagePath = reader.IsDBNull(2) ? null : reader.GetString(2);
            var fromOcr = reader.GetInt32(6) == 1;
            var paragraphs = fromOcr
                ? text.Split("\n\n", StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).ToList()
                : TextSegmenter.SplitParagraphs(text);
            pages.Add(new TobiPage
            {
                PageIndex = pageIndex,
                Text = text,
                Paragraphs = paragraphs,
                ImagePath = imagePath,
                ImageWidth = reader.GetInt32(3),
                ImageHeight = reader.GetInt32(4),
                LayoutJson = reader.IsDBNull(5) ? null : reader.GetString(5),
                FromOcr = fromOcr,
                LowConfidence = reader.GetInt32(7) == 1
            });
        }
        return new TobiDocument { Id = id, Title = row.Title, Pages = pages };
    }

    public long AddBookmark(long documentId, SentenceRef reference)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText =
            "INSERT INTO bookmarks (documentId, pageIndex, paragraphIndex, sentenceIndex, globalSentenceIndex, label, createdMs) " +
            "VALUES ($d, $p, $par, $s, $g, $l, $n); SELECT last_insert_rowid();";
        command.Parameters.AddWithValue("$d", documentId);
        command.Parameters.AddWithValue("$p", reference.PageIndex);
        command.Parameters.AddWithValue("$par", reference.ParagraphIndex);
        command.Parameters.AddWithValue("$s", reference.SentenceIndex);
        command.Parameters.AddWithValue("$g", reference.GlobalIndex);
        command.Parameters.AddWithValue("$l", reference.Text.Length > 80 ? reference.Text[..80] : reference.Text);
        command.Parameters.AddWithValue("$n", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        return (long)(command.ExecuteScalar() ?? 0L);
    }

    public List<BookmarkRow> ListBookmarks(long documentId)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT id, documentId, pageIndex, paragraphIndex, sentenceIndex, globalSentenceIndex, label, createdMs FROM bookmarks WHERE documentId = $d ORDER BY globalSentenceIndex";
        command.Parameters.AddWithValue("$d", documentId);
        var result = new List<BookmarkRow>();
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            result.Add(new BookmarkRow(reader.GetInt64(0), reader.GetInt64(1), reader.GetInt32(2),
                reader.GetInt32(3), reader.GetInt32(4), reader.GetInt32(5), reader.GetString(6), reader.GetInt64(7)));
        }
        return result;
    }

    public void DeleteBookmark(long id)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "DELETE FROM bookmarks WHERE id = $id";
        command.Parameters.AddWithValue("$id", id);
        command.ExecuteNonQuery();
    }

    /// <summary>Deletion outcome (TA-001A P1-11): derived files that could
    /// not be removed are REPORTED, never silent.</summary>
    public sealed record DeleteReport(int FilesFailedToDelete);

    public DeleteReport DeleteDocument(long id)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "DELETE FROM bookmarks WHERE documentId=$id; DELETE FROM pages WHERE documentId=$id; DELETE FROM documents WHERE id=$id";
        command.Parameters.AddWithValue("$id", id);
        command.ExecuteNonQuery();

        var failed = 0;
        try
        {
            var dir = StoragePaths.DocumentDir(id);
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
        catch { failed++; }
        try
        {
            var exportDir = StoragePaths.ExportDir(id);
            if (Directory.Exists(exportDir)) Directory.Delete(exportDir, recursive: true);
        }
        catch { failed++; }
        return new DeleteReport(failed);
    }

    public DeleteReport DeleteAllData()
    {
        var failed = 0;
        foreach (var document in ListDocuments())
            failed += DeleteDocument(document.Id).FilesFailedToDelete;
        try
        {
            if (Directory.Exists(StoragePaths.DocumentsRoot))
                Directory.Delete(StoragePaths.DocumentsRoot, recursive: true);
        }
        catch { failed++; }
        try
        {
            if (Directory.Exists(StoragePaths.ExportsRoot()))
                Directory.Delete(StoragePaths.ExportsRoot(), recursive: true);
        }
        catch { failed++; }
        return new DeleteReport(failed);
    }
}
