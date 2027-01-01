using System.IO;
using Microsoft.Data.Sqlite;
using TobiAssistant.Core;

using System;
using System.Collections.Generic;
using System.Linq;

namespace TobiAssistant.Windows.Services;

public sealed record DocumentRow(long Id, string Title, string SourceType, long CreatedMs, long LastOpenedMs,
    int PageCount, int ReadingPosition, string? OriginalFileName = null, bool Completed = false);

public sealed record BookmarkRow(long Id, long DocumentId, int PageIndex, int ParagraphIndex, int SentenceIndex,
    int GlobalSentenceIndex, string Label, long CreatedMs, string? AnchorText = null);

/// <summary>§5 search/filter criteria (mirror of the Android DocumentQuery).</summary>
public sealed record DocumentQuery(
    string? SearchText = null,
    string? SourceType = null,
    long? ImportStartMs = null,
    long? ImportEndMs = null,
    long? OpenedStartMs = null,
    long? OpenedEndMs = null,
    long? ReadStartMs = null,
    long? ReadEndMs = null,
    bool BookmarkedOnly = false,
    string? Status = null,
    string Sort = "recently_read")
{
    public const string SortTitle = "title";
    public const string SortNewest = "newest";
    public const string SortOldest = "oldest";
    public const string SortRecentlyRead = "recently_read";
}

/// <summary>
/// SQLite-backed library (schema identical to the Android app so a future
/// sync tool can merge both). Documents live as rows; page images and OCR
/// layouts as files under %LOCALAPPDATA%.
///
/// Schema v3 (TA-001A §1/§5): pages.rawText, documents.originalFileName +
/// completed, bookmarks.anchorText, reading_events history table, FTS index
/// over page text (FTS5 when the bundled SQLite provides it — detected at
/// migration time — with a documented LIKE fallback). All migrations are
/// additive: existing documents, bookmarks and reading positions survive.
/// </summary>
public sealed class LibraryRepository
{
    private readonly string _connectionString;
    private bool _ftsAvailable;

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
                readingPosition INTEGER NOT NULL DEFAULT -1,
                originalFileName TEXT,
                completed INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS pages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                documentId INTEGER NOT NULL,
                pageIndex INTEGER NOT NULL,
                text TEXT NOT NULL,
                rawText TEXT,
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
                createdMs INTEGER NOT NULL,
                anchorText TEXT
            );
            CREATE TABLE IF NOT EXISTS reading_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                documentId INTEGER NOT NULL,
                readMs INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_pages_doc ON pages(documentId, pageIndex);
            CREATE INDEX IF NOT EXISTS idx_bookmarks_doc ON bookmarks(documentId, globalSentenceIndex);
            CREATE INDEX IF NOT EXISTS idx_reading_events_doc ON reading_events(documentId, readMs);
            CREATE INDEX IF NOT EXISTS idx_documents_created ON documents(createdMs);
            CREATE INDEX IF NOT EXISTS idx_documents_opened ON documents(lastOpenedMs);
            """;
        command.ExecuteNonQuery();
    }

    /// <summary>
    /// v1 -> v2 (P0-6): pages gained the lowConfidence flag.
    /// v2 -> v3 (§1/§5): pages.rawText; documents.originalFileName + completed;
    /// bookmarks.anchorText; reading_events; FTS index (best effort).
    /// Every step is additive; data is preserved.
    /// </summary>
    private void MigrateSchema()
    {
        using var connection = Open();

        bool ColumnExists(string table, string column)
        {
            using var check = connection.CreateCommand();
            check.CommandText = $"PRAGMA table_info({table})";
            using var reader = check.ExecuteReader();
            while (reader.Read())
                if (string.Equals(reader.GetString(1), column, StringComparison.OrdinalIgnoreCase))
                    return true;
            return false;
        }

        if (!ColumnExists("pages", "lowConfidence"))
        {
            using var alter = connection.CreateCommand();
            alter.CommandText = "ALTER TABLE pages ADD COLUMN lowConfidence INTEGER NOT NULL DEFAULT 0";
            alter.ExecuteNonQuery();
        }
        if (!ColumnExists("pages", "rawText"))
        {
            using var alter = connection.CreateCommand();
            alter.CommandText = "ALTER TABLE pages ADD COLUMN rawText TEXT";
            alter.ExecuteNonQuery();
        }
        if (!ColumnExists("documents", "originalFileName"))
        {
            using var alter = connection.CreateCommand();
            alter.CommandText = "ALTER TABLE documents ADD COLUMN originalFileName TEXT";
            alter.ExecuteNonQuery();
        }
        if (!ColumnExists("documents", "completed"))
        {
            using var alter = connection.CreateCommand();
            alter.CommandText = "ALTER TABLE documents ADD COLUMN completed INTEGER NOT NULL DEFAULT 0";
            alter.ExecuteNonQuery();
        }
        if (!ColumnExists("bookmarks", "anchorText"))
        {
            using var alter = connection.CreateCommand();
            alter.CommandText = "ALTER TABLE bookmarks ADD COLUMN anchorText TEXT";
            alter.ExecuteNonQuery();
        }

        using (var table = connection.CreateCommand())
        {
            table.CommandText = """
                CREATE TABLE IF NOT EXISTS reading_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    documentId INTEGER NOT NULL,
                    readMs INTEGER NOT NULL
                )
                """;
            table.ExecuteNonQuery();
        }
        using (var index = connection.CreateCommand())
        {
            index.CommandText = "CREATE INDEX IF NOT EXISTS idx_reading_events_doc ON reading_events(documentId, readMs)";
            index.ExecuteNonQuery();
        }

        // FTS: FTS5 when available (SQLitePCLraw bundles ship it enabled);
        // otherwise documented LIKE fallback. The index is back-filled ONCE —
        // when the table is first created — not on every open (which would
        // duplicate every row). Per-document sync keeps it current afterwards.
        _ftsAvailable = false;
        try
        {
            bool TableExists(string name)
            {
                using var check = connection.CreateCommand();
                check.CommandText = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = $n";
                check.Parameters.AddWithValue("$n", name);
                return Convert.ToInt64(check.ExecuteScalar()) > 0;
            }

            var existed = TableExists("pages_fts");
            using (var fts = connection.CreateCommand())
            {
                fts.CommandText = "CREATE VIRTUAL TABLE IF NOT EXISTS pages_fts USING fts5(content)";
                fts.ExecuteNonQuery();
            }
            if (!existed)
            {
                using var backfill = connection.CreateCommand();
                backfill.CommandText = "INSERT INTO pages_fts(rowid, content) SELECT rowid, text FROM pages";
                backfill.ExecuteNonQuery();
            }
            _ftsAvailable = true;
        }
        catch (SqliteException)
        {
            _ftsAvailable = false;
        }
    }

    /// <summary>True when full-text search runs on the FTS index.</summary>
    public bool IsFtsAvailable => _ftsAvailable;

    public long InsertDocument(string title, string sourceType, int pageCount, string? originalFileName = null)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        command.CommandText =
            "INSERT INTO documents (title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition, originalFileName) " +
            "VALUES ($t, $s, $c, $c, $p, -1, $f); SELECT last_insert_rowid();";
        command.Parameters.AddWithValue("$t", title);
        command.Parameters.AddWithValue("$s", sourceType);
        command.Parameters.AddWithValue("$c", now);
        command.Parameters.AddWithValue("$p", pageCount);
        command.Parameters.AddWithValue("$f", (object?)originalFileName ?? DBNull.Value);
        return (long)(command.ExecuteScalar() ?? 0L);
    }

    public void InsertPage(long documentId, int pageIndex, string text, string? rawText, string? imagePath,
        int imageWidth, int imageHeight, string? layoutJson, bool fromOcr, bool lowConfidence = false)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText =
            "INSERT INTO pages (documentId, pageIndex, text, rawText, imagePath, imageWidth, imageHeight, layoutJson, fromOcr, lowConfidence) " +
            "VALUES ($d, $i, $t, $rt, $ip, $iw, $ih, $lj, $o, $lc)";
        command.Parameters.AddWithValue("$d", documentId);
        command.Parameters.AddWithValue("$i", pageIndex);
        command.Parameters.AddWithValue("$t", text);
        command.Parameters.AddWithValue("$rt", (object?)rawText ?? DBNull.Value);
        command.Parameters.AddWithValue("$ip", (object?)imagePath ?? DBNull.Value);
        command.Parameters.AddWithValue("$iw", imageWidth);
        command.Parameters.AddWithValue("$ih", imageHeight);
        command.Parameters.AddWithValue("$lj", (object?)layoutJson ?? DBNull.Value);
        command.Parameters.AddWithValue("$o", fromOcr ? 1 : 0);
        command.Parameters.AddWithValue("$lc", lowConfidence ? 1 : 0);
        command.ExecuteNonQuery();
    }

    /// <summary>Keeps the FTS index in step with a document's pages (no-op on
    /// the LIKE fallback).</summary>
    public void SyncFts(long documentId)
    {
        if (!_ftsAvailable) return;
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText =
            "DELETE FROM pages_fts WHERE rowid IN (SELECT rowid FROM pages WHERE documentId = $d);" +
            "INSERT INTO pages_fts(rowid, content) SELECT rowid, text FROM pages WHERE documentId = $d";
        command.Parameters.AddWithValue("$d", documentId);
        command.ExecuteNonQuery();
    }

    public void DeleteFtsForDocument(long documentId)
    {
        if (!_ftsAvailable) return;
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "DELETE FROM pages_fts WHERE rowid IN (SELECT rowid FROM pages WHERE documentId = $d)";
        command.Parameters.AddWithValue("$d", documentId);
        command.ExecuteNonQuery();
    }

    public List<DocumentRow> ListDocuments() =>
        QueryDocuments(new DocumentQuery());

    /// <summary>§5: search + filter + sort (mirror of the Android query).</summary>
    public List<DocumentRow> QueryDocuments(DocumentQuery query)
    {
        var where = new List<string>();
        var parameters = new List<SqliteParameter>();

        var term = (query.SearchText ?? "").Trim();
        if (term.Length > 0)
        {
            var ftsTerm = string.Join(" ", term
                .Split(new[] { ' ', '\t', '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries)
                .Select(t => "\"" + t.Replace("\"", "") + "\"")) ?? "";
            where.Add(_ftsAvailable
                ? "(d.title LIKE $t OR IFNULL(d.originalFileName, '') LIKE $t OR d.id IN " +
                  "(SELECT documentId FROM pages WHERE rowid IN " +
                  "(SELECT rowid FROM pages_fts WHERE pages_fts MATCH $fts)))"
                : "(d.title LIKE $t OR IFNULL(d.originalFileName, '') LIKE $t OR d.id IN " +
                  "(SELECT documentId FROM pages WHERE text LIKE $full))");
            parameters.Add(new SqliteParameter("$t", "%" + term + "%"));
            parameters.Add(new SqliteParameter("$fts", ftsTerm));
            parameters.Add(new SqliteParameter("$full", "%" + term + "%"));
        }
        if (query.SourceType != null)
        {
            where.Add("d.sourceType = $st");
            parameters.Add(new SqliteParameter("$st", query.SourceType));
        }
        if (query.ImportStartMs is { } importStart)
        {
            where.Add("d.createdMs >= $is");
            parameters.Add(new SqliteParameter("$is", importStart));
        }
        if (query.ImportEndMs is { } importEnd)
        {
            where.Add("d.createdMs <= $ie");
            parameters.Add(new SqliteParameter("$ie", importEnd));
        }
        if (query.OpenedStartMs is { } openedStart)
        {
            where.Add("d.lastOpenedMs >= $os");
            parameters.Add(new SqliteParameter("$os", openedStart));
        }
        if (query.OpenedEndMs is { } openedEnd)
        {
            where.Add("d.lastOpenedMs <= $oe");
            parameters.Add(new SqliteParameter("$oe", openedEnd));
        }
        if (query.ReadStartMs is { } readStart)
        {
            where.Add("EXISTS (SELECT 1 FROM reading_events e WHERE e.documentId = d.id AND e.readMs >= $rs)");
            parameters.Add(new SqliteParameter("$rs", readStart));
        }
        if (query.ReadEndMs is { } readEnd)
        {
            where.Add("EXISTS (SELECT 1 FROM reading_events e WHERE e.documentId = d.id AND e.readMs <= $re)");
            parameters.Add(new SqliteParameter("$re", readEnd));
        }
        if (query.BookmarkedOnly)
            where.Add("EXISTS (SELECT 1 FROM bookmarks b WHERE b.documentId = d.id)");
        switch (query.Status)
        {
            case "unread":
                where.Add("d.readingPosition = -1");
                break;
            case "in_progress":
                where.Add("d.readingPosition >= 0 AND d.completed = 0");
                break;
            case "completed":
                where.Add("d.completed = 1");
                break;
        }

        var order = query.Sort switch
        {
            DocumentQuery.SortTitle => "d.title COLLATE NOCASE ASC",
            DocumentQuery.SortNewest => "d.createdMs DESC",
            DocumentQuery.SortOldest => "d.createdMs ASC",
            _ => "d.lastOpenedMs DESC"
        };

        var sql = "SELECT d.id, d.title, d.sourceType, d.createdMs, d.lastOpenedMs, d.pageCount, " +
                  "d.readingPosition, d.originalFileName, d.completed FROM documents d" +
                  (where.Count == 0 ? "" : " WHERE " + string.Join(" AND ", where)) +
                  " ORDER BY " + order;

        var result = new List<DocumentRow>();
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = sql;
        foreach (var parameter in parameters)
            command.Parameters.Add(parameter);
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            result.Add(new DocumentRow(
                reader.GetInt64(0), reader.GetString(1), reader.GetString(2),
                reader.GetInt64(3), reader.GetInt64(4), reader.GetInt32(5), reader.GetInt32(6),
                reader.IsDBNull(7) ? null : reader.GetString(7),
                reader.GetInt32(8) == 1));
        }
        return result;
    }

    public DocumentRow? GetDocument(long id)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT id, title, sourceType, createdMs, lastOpenedMs, pageCount, " +
                              "readingPosition, originalFileName, completed FROM documents WHERE id = $id";
        command.Parameters.AddWithValue("$id", id);
        using var reader = command.ExecuteReader();
        return reader.Read()
            ? new DocumentRow(reader.GetInt64(0), reader.GetString(1), reader.GetString(2),
                reader.GetInt64(3), reader.GetInt64(4), reader.GetInt32(5), reader.GetInt32(6),
                reader.IsDBNull(7) ? null : reader.GetString(7), reader.GetInt32(8) == 1)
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
        RecordReadingEvent(id);
    }

    /// <summary>§5: marks the document completed (reading reached the end).</summary>
    public void MarkCompleted(long id)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "UPDATE documents SET completed = 1 WHERE id = $id";
        command.Parameters.AddWithValue("$id", id);
        command.ExecuteNonQuery();
    }

    /// <summary>§5: one reading event per day (duplicate days collapse).</summary>
    public void RecordReadingEvent(long documentId)
    {
        try
        {
            var now = DateTimeOffset.UtcNow;
            var dayStart = new DateTimeOffset(now.Year, now.Month, now.Day, 0, 0, 0, TimeSpan.Zero)
                .ToUnixTimeMilliseconds();
            using var connection = Open();
            using var command = connection.CreateCommand();
            command.CommandText =
                "INSERT INTO reading_events (documentId, readMs) " +
                "SELECT $d, $m WHERE NOT EXISTS (SELECT 1 FROM reading_events WHERE documentId = $d AND readMs = $m)";
            command.Parameters.AddWithValue("$d", documentId);
            command.Parameters.AddWithValue("$m", dayStart);
            command.ExecuteNonQuery();
        }
        catch
        {
        }
    }

    public TobiDocument LoadDocument(long id)
    {
        var row = GetDocument(id) ?? throw new ArgumentException("Unknown document " + id);
        var pages = new List<TobiPage>();
        using var connection = Open();
        using var command = connection.CreateCommand();
        // NOTE: the SELECT explicitly lists lowConfidence — the 0.1.1 code read
        // a column index that was never selected and crashed on every open
        // (latent bug caught by this round's §6 sweep, never released).
        command.CommandText = "SELECT pageIndex, text, rawText, imagePath, imageWidth, imageHeight, " +
                              "layoutJson, fromOcr, lowConfidence FROM pages WHERE documentId = $id ORDER BY pageIndex";
        command.Parameters.AddWithValue("$id", id);
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            var pageIndex = reader.GetInt32(0);
            var text = reader.IsDBNull(1) ? "" : reader.GetString(1);
            var rawText = reader.IsDBNull(2) ? null : reader.GetString(2);
            var imagePath = reader.IsDBNull(3) ? null : reader.GetString(3);
            var fromOcr = reader.GetInt32(7) == 1;
            var parsed = PageLayoutJson.Parse(reader.IsDBNull(6) ? null : reader.GetString(6));

            // §1: layout-engine blocks define the paragraphs when present.
            var paragraphs = parsed is { Blocks.Count: > 0 }
                ? parsed.Blocks.Where(b => b.Kind != BlockKind.PageNumber).Select(b => b.Text).ToList()
                : fromOcr
                    ? text.Split("\n\n", StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).ToList()
                    : TextSegmenter.SplitParagraphs(text);

            pages.Add(new TobiPage
            {
                PageIndex = pageIndex,
                Text = text,
                Paragraphs = paragraphs,
                ImagePath = imagePath,
                ImageWidth = reader.GetInt32(4),
                ImageHeight = reader.GetInt32(5),
                LayoutJson = reader.IsDBNull(6) ? null : reader.GetString(6),
                FromOcr = fromOcr,
                LowConfidence = reader.GetInt32(8) == 1,
                RawText = rawText,
                Blocks = parsed?.Blocks ?? Array.Empty<LayoutBlock>(),
                Lines = parsed?.Lines ?? Array.Empty<LayoutLine>()
            });
        }
        return new TobiDocument { Id = id, Title = row.Title, Pages = pages };
    }

    public long AddBookmark(long documentId, SentenceRef reference, string? anchorText = null)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText =
            "INSERT INTO bookmarks (documentId, pageIndex, paragraphIndex, sentenceIndex, globalSentenceIndex, label, createdMs, anchorText) " +
            "VALUES ($d, $p, $par, $s, $g, $l, $n, $a); SELECT last_insert_rowid();";
        command.Parameters.AddWithValue("$d", documentId);
        command.Parameters.AddWithValue("$p", reference.PageIndex);
        command.Parameters.AddWithValue("$par", reference.ParagraphIndex);
        command.Parameters.AddWithValue("$s", reference.SentenceIndex);
        command.Parameters.AddWithValue("$g", reference.GlobalIndex);
        command.Parameters.AddWithValue("$l", reference.Text.Length > 80 ? reference.Text[..80] : reference.Text);
        command.Parameters.AddWithValue("$n", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        command.Parameters.AddWithValue("$a", (object?)anchorText ?? DBNull.Value);
        return (long)(command.ExecuteScalar() ?? 0L);
    }

    public List<BookmarkRow> ListBookmarks(long documentId)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT id, documentId, pageIndex, paragraphIndex, sentenceIndex, " +
                              "globalSentenceIndex, label, createdMs, anchorText FROM bookmarks WHERE documentId = $d " +
                              "ORDER BY globalSentenceIndex";
        command.Parameters.AddWithValue("$d", documentId);
        var result = new List<BookmarkRow>();
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            result.Add(new BookmarkRow(reader.GetInt64(0), reader.GetInt64(1), reader.GetInt32(2),
                reader.GetInt32(3), reader.GetInt32(4), reader.GetInt32(5), reader.GetString(6),
                reader.GetInt64(7), reader.IsDBNull(8) ? null : reader.GetString(8)));
        }
        return result;
    }

    public void UpdateBookmarkIndexes(long id, int globalSentenceIndex)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "UPDATE bookmarks SET globalSentenceIndex = $g WHERE id = $id";
        command.Parameters.AddWithValue("$g", globalSentenceIndex);
        command.Parameters.AddWithValue("$id", id);
        command.ExecuteNonQuery();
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
        command.CommandText = "DELETE FROM reading_events WHERE documentId=$id; " +
                              "DELETE FROM bookmarks WHERE documentId=$id; " +
                              "DELETE FROM pages WHERE documentId=$id; " +
                              "DELETE FROM documents WHERE id=$id";
        command.Parameters.AddWithValue("$id", id);
        command.ExecuteNonQuery();
        DeleteFtsForDocument(id);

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
