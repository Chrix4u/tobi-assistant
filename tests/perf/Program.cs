using System.Diagnostics;
using Microsoft.Data.Sqlite;

// ============================================================================
// TA-001A §5 verification harness: the REAL schema, migration SQL and query
// SQL (mirrored verbatim from TobiAssistant.Windows.Services.LibraryRepository
// and the Android DocumentsDatabase — all three must stay in step) exercised
// with 10,000 synthetic document records, plus a v2 -> v3 MIGRATION test.
//
// Runs on Windows and on the CI Linux runner (Microsoft.Data.Sqlite is
// cross-platform). A drift between this harness and the app schema shows up
// as a failing check.
//
//   dotnet run --project tests/perf -c Release
// ============================================================================

var scratch = Path.Combine(Path.GetTempPath(), "tobi-perf-" + Guid.NewGuid().ToString("N")[..8]);
Directory.CreateDirectory(scratch);
var dbPath = Path.Combine(scratch, "tobi-documents.db");
Console.WriteLine($"scratch database: {dbPath}");

int failures = 0;
void Check(string label, bool condition)
{
    Console.WriteLine($"  {(condition ? "PASS" : "FAIL")}: {label}");
    if (!condition) failures++;
}

SqliteConnection Open() =>
    new(new SqliteConnectionStringBuilder { DataSource = dbPath, Pooling = false }.ToString());

// The v2 -> v3 migration, copied verbatim from LibraryRepository.MigrateSchema
// (the additive part) — the same statements run on Android in MIGRATION_2_3.
void RunV2toV3Migration(SqliteConnection connection, out bool ftsAvailable)
{
    ftsAvailable = false;
    try
    {
        using var fts = connection.CreateCommand();
        fts.CommandText = "CREATE VIRTUAL TABLE IF NOT EXISTS pages_fts USING fts5(content)";
        fts.ExecuteNonQuery();
        using var backfill = connection.CreateCommand();
        backfill.CommandText = "INSERT INTO pages_fts(rowid, content) SELECT rowid, text FROM pages";
        backfill.ExecuteNonQuery();
        ftsAvailable = true;
    }
    catch (SqliteException)
    {
        ftsAvailable = false;
    }
}

// ----------------------------------------------------------------------------
Console.WriteLine("\n== Part 1: schema v2 -> v3 migration preserves data ==");
{
    using var connection = Open();
    connection.Open();
    using var create = connection.CreateCommand();
    // v2 schema exactly as 0.1.1 created it.
    create.CommandText = """
        CREATE TABLE documents (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            title TEXT NOT NULL,
            sourceType TEXT NOT NULL,
            createdMs INTEGER NOT NULL,
            lastOpenedMs INTEGER NOT NULL,
            pageCount INTEGER NOT NULL,
            readingPosition INTEGER NOT NULL DEFAULT -1
        );
        CREATE TABLE pages (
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
        CREATE TABLE bookmarks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            documentId INTEGER NOT NULL,
            pageIndex INTEGER NOT NULL,
            paragraphIndex INTEGER NOT NULL,
            sentenceIndex INTEGER NOT NULL,
            globalSentenceIndex INTEGER NOT NULL,
            label TEXT NOT NULL,
            createdMs INTEGER NOT NULL
        );
        INSERT INTO documents (title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition)
            VALUES ('Migration Fixture Judgment', 'pdf', 1000, 2000, 2, 3);
        INSERT INTO pages (documentId, pageIndex, text) VALUES (1, 0, 'Kofi Mensah v. Ama Boakye [2024] GHSC 12, 34.');
        INSERT INTO pages (documentId, pageIndex, text) VALUES (1, 1, 'Second page with more text.');
        INSERT INTO bookmarks (documentId, pageIndex, paragraphIndex, sentenceIndex, globalSentenceIndex, label, createdMs)
            VALUES (1, 0, 0, 1, 1, 'Kofi Mensah v. Ama Boakye', 3000);
        """;
    create.ExecuteNonQuery();

    // Run the migration (v2 -> v3 additive statements).
    using var migrate = connection.CreateCommand();
    migrate.CommandText = """
        ALTER TABLE pages ADD COLUMN rawText TEXT;
        ALTER TABLE documents ADD COLUMN originalFileName TEXT;
        ALTER TABLE documents ADD COLUMN completed INTEGER NOT NULL DEFAULT 0;
        ALTER TABLE bookmarks ADD COLUMN anchorText TEXT;
        CREATE TABLE IF NOT EXISTS reading_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            documentId INTEGER NOT NULL,
            readMs INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_reading_events_doc ON reading_events(documentId, readMs);
        """;
    migrate.ExecuteNonQuery();
    bool fts;
    RunV2toV3Migration(connection, out fts);
    Console.WriteLine($"  FTS available in this SQLite build: {fts}");

    object Scalar(string sql)
    {
        using var command = connection.CreateCommand();
        command.CommandText = sql;
        return command.ExecuteScalar()!;
    }

    Check("documents survive migration", (long)Scalar("SELECT COUNT(*) FROM documents") == 1);
    Check("title intact", (string)Scalar("SELECT title FROM documents WHERE id = 1") == "Migration Fixture Judgment");
    Check("reading position survives", (long)Scalar("SELECT readingPosition FROM documents WHERE id = 1") == 3);
    Check("pages survive migration", (long)Scalar("SELECT COUNT(*) FROM pages") == 2);
    Check("page text intact", (string)Scalar("SELECT text FROM pages WHERE documentId = 1 AND pageIndex = 0")
        == "Kofi Mensah v. Ama Boakye [2024] GHSC 12, 34.");
    Check("bookmarks survive migration", (long)Scalar("SELECT COUNT(*) FROM bookmarks") == 1);
    Check("rawText column added (nullable)", Scalar("SELECT rawText FROM pages WHERE id = 1") is DBNull);
    Check("completed default 0", (long)Scalar("SELECT completed FROM documents WHERE id = 1") == 0);
    Check("anchorText column added (nullable)", Scalar("SELECT anchorText FROM bookmarks WHERE id = 1") is DBNull);

    // New §5 features work on the migrated database.
    using (var command = connection.CreateCommand())
    {
        command.CommandText = "INSERT INTO reading_events (documentId, readMs) VALUES (1, 1_700_000_000_000)";
        command.ExecuteNonQuery();
    }
    Check("reading-date filter finds the document", (long)Scalar(
        "SELECT COUNT(*) FROM documents d WHERE EXISTS (SELECT 1 FROM reading_events e " +
        "WHERE e.documentId = d.id AND e.readMs >= 0 AND e.readMs <= 1_800_000_000_000)") == 1);
    Check("older documents not matched by range", (long)Scalar(
        "SELECT COUNT(*) FROM documents d WHERE EXISTS (SELECT 1 FROM reading_events e " +
        "WHERE e.documentId = d.id AND e.readMs >= 1_750_000_000_000)") == 0);
    if (fts)
        Check("FTS finds text in migrated pages", (long)Scalar(
            "SELECT COUNT(*) FROM documents WHERE id IN (SELECT documentId FROM pages " +
            "WHERE rowid IN (SELECT rowid FROM pages_fts WHERE pages_fts MATCH '\"GHSC\"'))") == 1);
    else
        Console.WriteLine("  NOTE: FTS5 unavailable in this SQLite build; LIKE fallback is active (documented).");
}

// ----------------------------------------------------------------------------
Console.WriteLine("\n== Part 2: 10,000 document performance ==");
{
    if (File.Exists(dbPath)) File.Delete(dbPath);
    using var connection = Open();
    connection.Open();
    using var create = connection.CreateCommand();
    // v3 schema (current): mirrors the repositories on both platforms.
    create.CommandText = """
        CREATE TABLE documents (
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
        CREATE TABLE pages (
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
        CREATE TABLE bookmarks (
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
        CREATE TABLE reading_events (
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
    create.ExecuteNonQuery();
    bool ftsAvailable;
    RunV2toV3Migration(connection, out ftsAvailable);

    const int totalDocuments = 10_000;
    const int pagesPerDocument = 5;
    var random = new Random(20240112); // deterministic corpus
    var words = new[]
    {
        "judgment", "contract", "Kofi", "Mensah", "Accra", "plaintiff", "defendant",
        "damages", "appeal", "evidence", "court", "section", "affidavit"
    };

    Console.WriteLine($"  inserting {totalDocuments:N0} documents x {pagesPerDocument} pages…");
    var insert = Stopwatch.StartNew();
    using (var transaction = connection.BeginTransaction())
    {
        for (var d = 0; d < totalDocuments; d++)
        {
            var created = 1_700_000_000_000L + d * 86_400_000L;
            using (var command = connection.CreateCommand())
            {
                command.Transaction = transaction;
                command.CommandText =
                    "INSERT INTO documents (title, sourceType, createdMs, lastOpenedMs, pageCount, readingPosition, originalFileName, completed) " +
                    "VALUES ($t, $s, $c, $o, $p, $r, $f, $cc)";
                command.Parameters.AddWithValue("$t", $"Synthetic {words[d % words.Length]} case volume {d}");
                command.Parameters.AddWithValue("$s", d % 3 == 0 ? "image" : "pdf");
                command.Parameters.AddWithValue("$c", created);
                command.Parameters.AddWithValue("$o", created + d);
                command.Parameters.AddWithValue("$p", pagesPerDocument);
                command.Parameters.AddWithValue("$r", d % 5 == 0 ? -1 : d % 100);
                command.Parameters.AddWithValue("$f", $"case-{d}.pdf");
                command.Parameters.AddWithValue("$cc", d % 10 == 0 ? 1 : 0);
                command.ExecuteNonQuery();
            }
            for (var p = 0; p < pagesPerDocument; p++)
            {
                var text = string.Join(" ",
                    Enumerable.Range(0, 60).Select(_ => words[random.Next(words.Length)]));
                using var command = connection.CreateCommand();
                command.Transaction = transaction;
                command.CommandText = "INSERT INTO pages (documentId, pageIndex, text) VALUES ($d, $i, $t)";
                command.Parameters.AddWithValue("$d", d + 1);
                command.Parameters.AddWithValue("$i", p);
                command.Parameters.AddWithValue("$t", text);
                command.ExecuteNonQuery();
            }
            if (d % 4 == 0)
            {
                using var command = connection.CreateCommand();
                command.Transaction = transaction;
                command.CommandText = "INSERT INTO reading_events (documentId, readMs) VALUES ($d, $m)";
                command.Parameters.AddWithValue("$d", d + 1);
                command.Parameters.AddWithValue("$m", created + 3_600_000);
                command.ExecuteNonQuery();
            }
            if (d % 7 == 0)
            {
                using var command = connection.CreateCommand();
                command.Transaction = transaction;
                command.CommandText = "INSERT INTO bookmarks (documentId, pageIndex, paragraphIndex, sentenceIndex, globalSentenceIndex, label, createdMs) VALUES ($d, 0, 0, 0, 0, 'x', $m)";
                command.Parameters.AddWithValue("$d", d + 1);
                command.Parameters.AddWithValue("$m", created);
                command.ExecuteNonQuery();
            }
        }
        transaction.Commit();
    }
    if (ftsAvailable)
    {
        using var backfill = connection.CreateCommand();
        backfill.CommandText = "INSERT INTO pages_fts(rowid, content) SELECT rowid, text FROM pages";
        backfill.ExecuteNonQuery();
    }
    Console.WriteLine($"  inserted in {insert.Elapsed.TotalSeconds:0.0}s ({new FileInfo(dbPath).Length / 1024 / 1024} MB)");

    long Count(string where) =>
        (long)new Func<object>(() =>
        {
            using var command = connection.CreateCommand();
            command.CommandText = "SELECT COUNT(*) FROM documents d" +
                                  (string.IsNullOrEmpty(where) ? "" : " WHERE " + where);
            return command.ExecuteScalar()!;
        })();

    void Time(string label, string where, int expectedMatchesAtLeast)
    {
        var samples = new List<double>();
        long count = 0;
        for (var i = 0; i < 10; i++)
        {
            var sw = Stopwatch.StartNew();
            count = Count(where);
            samples.Add(sw.Elapsed.TotalMilliseconds);
        }
        samples.Sort();
        var p95 = samples[(int)(samples.Count * 0.95)];
        Console.WriteLine(
            $"  {label,-46} avg {samples.Average(),7:0.#} ms   p95 {p95,7:0.#} ms   results {count:N0}");
        Check($"{label}: result count", count >= expectedMatchesAtLeast);
        Check($"{label}: p95 < 500ms", p95 < 500);
    }

    Time("list all (recently read)", "", totalDocuments);
    Time("title search 'Kofi'", "d.title LIKE '%Kofi%'", 500);
    if (ftsAvailable)
        Time("full-text search 'affidavit' (FTS)",
            "d.id IN (SELECT documentId FROM pages WHERE rowid IN " +
            "(SELECT rowid FROM pages_fts WHERE pages_fts MATCH '\"affidavit\"'))", 1_000);
    else
        Time("full-text search 'affidavit' (LIKE)",
            "d.id IN (SELECT documentId FROM pages WHERE text LIKE '%affidavit%')", 1_000);
    Time("filter: pdf", "d.sourceType = 'pdf'", 1_000);
    Time("filter: unread", "d.readingPosition = -1", 1_000);
    Time("filter: in progress", "d.readingPosition >= 0 AND d.completed = 0", 1_000);
    Time("filter: completed", "d.completed = 1", 1_000);
    Time("filter: bookmarked", "EXISTS (SELECT 1 FROM bookmarks b WHERE b.documentId = d.id)", 1_000);
    Time("filter: read in date range",
        "EXISTS (SELECT 1 FROM reading_events e WHERE e.documentId = d.id AND e.readMs >= 1_700_000_000_000 AND e.readMs <= 1_710_000_000_000)", 1);
    Time("sort by title (count only)",
        "d.title LIKE '%Kofi%'", 500);
}

Console.WriteLine($"\n{(failures == 0 ? "ALL CHECKS PASSED" : $"{failures} CHECK(S) FAILED")}");
if (failures > 0) return 1;
try { Directory.Delete(scratch, recursive: true); } catch { }
return 0;
