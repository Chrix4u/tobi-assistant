package com.lightworldtech.tobiassistant.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val sourceType: String,          // "camera", "image", "pdf"
    val createdMs: Long,
    val lastOpenedMs: Long,
    val pageCount: Int,
    /** Global sentence index the reader last reached, -1 = never read. */
    val readingPosition: Int = -1,
    /** Original file name from the source (SAF name), for search (§5). */
    val originalFileName: String? = null,
    /** Set when reading reached the end of the document (§5 status filter). */
    val completed: Boolean = false
)

@Entity(tableName = "pages")
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val text: String,
    /** TA-001A §1: raw native text layer, line-faithful, preserved verbatim
     * even when unreliable (the reading text is `text`). */
    val rawText: String? = null,
    /** Stored page image path (relative to filesDir), null for text pages. */
    val imagePath: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    /** Layout (line boxes + blocks) as JSON, for highlight and export. */
    val layoutJson: String? = null,
    val fromOcr: Boolean = false,
    /** Low-confidence recognition flag (TA-001A P0-6; schema v2). */
    val lowConfidence: Boolean = false
)

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val paragraphIndex: Int,
    val sentenceIndex: Int,
    val globalSentenceIndex: Int,
    val label: String,
    val createdMs: Long,
    /** TA-001A §1: anchor sentence text, used to relocate the bookmark when
     * the document is reprocessed and sentence indexes shift. */
    val anchorText: String? = null
)

/** TA-001A §5: one row per DAY a document was actually read, so a document
 * is discoverable from ANY historical reading date. */
@Entity(tableName = "reading_events")
data class ReadingEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    /** Start of the reading day, UTC milliseconds. */
    val readMs: Long
)

@Dao
interface DocumentDao {
    @Insert
    suspend fun insertDocument(entity: DocumentEntity): Long

    @Update
    suspend fun updateDocument(entity: DocumentEntity)

    @Query("SELECT * FROM documents ORDER BY lastOpenedMs DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getById(id: Long): DocumentEntity?

    @Query("UPDATE documents SET lastOpenedMs = :nowMs, readingPosition = :position WHERE id = :id")
    suspend fun updateProgress(id: Long, nowMs: Long, position: Int)

    @Query("UPDATE documents SET completed = 1 WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteDocument(id: Long)

    @Query("DELETE FROM documents")
    suspend fun deleteAllDocuments()
}

@Dao
interface PageDao {
    @Insert
    suspend fun insertPages(pages: List<PageEntity>)

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC")
    suspend fun forDocument(documentId: Long): List<PageEntity>

    @Query("DELETE FROM pages WHERE documentId = :documentId")
    suspend fun deleteForDocument(documentId: Long)

    @Query("DELETE FROM pages")
    suspend fun deleteAll()
}

@Dao
interface BookmarkDao {
    @Insert
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("SELECT * FROM bookmarks WHERE documentId = :documentId ORDER BY globalSentenceIndex ASC")
    fun observeForDocument(documentId: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE documentId = :documentId ORDER BY globalSentenceIndex ASC")
    suspend fun forDocument(documentId: Long): List<BookmarkEntity>

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bookmarks WHERE documentId = :documentId")
    suspend fun deleteForDocument(documentId: Long)

    @Query("DELETE FROM bookmarks")
    suspend fun deleteAll()
}

@Dao
interface ReadingEventDao {
    @Insert
    suspend fun insert(event: ReadingEventEntity): Long

    @Query("DELETE FROM reading_events WHERE documentId = :documentId")
    suspend fun deleteForDocument(documentId: Long)

    @Query("DELETE FROM reading_events")
    suspend fun deleteAll()
}

@Database(
    entities = [DocumentEntity::class, PageEntity::class, BookmarkEntity::class,
        ReadingEventEntity::class],
    version = 3,
    exportSchema = false
)
abstract class DocumentsDatabase : androidx.room.RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun pageDao(): PageDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun readingEventDao(): ReadingEventDao

    companion object {
        @Volatile private var instance: DocumentsDatabase? = null

        /**
         * v1 -> v2 (TA-001A P0-6): pages gained the lowConfidence flag.
         * v2 -> v3 (TA-001A §1/§5): pages gained rawText; documents gained
         * originalFileName and completed; bookmarks gained anchorText; new
         * reading_events table; FTS4 index over page text. Existing
         * documents, bookmarks and reading positions are preserved, and the
         * FTS table is back-filled from the existing pages.
         */
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN lowConfidence INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN rawText TEXT")
                db.execSQL("ALTER TABLE documents ADD COLUMN originalFileName TEXT")
                db.execSQL("ALTER TABLE documents ADD COLUMN completed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE bookmarks ADD COLUMN anchorText TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reading_events (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                        "documentId INTEGER NOT NULL, " +
                        "readMs INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_reading_events_doc ON reading_events(documentId, readMs)")
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS pages_fts USING FTS4(content TEXT)")
                db.execSQL("INSERT INTO pages_fts(rowid, content) SELECT rowid, text FROM pages")
            }
        }

        fun get(context: android.content.Context): DocumentsDatabase =
            instance ?: synchronized(this) {
                instance ?: androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    DocumentsDatabase::class.java,
                    "tobi-documents.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    // FRESH installs never run migrations: create the FTS
                    // virtual table (not an entity) here too.
                    .addCallback(object : androidx.room.RoomDatabase.Callback() {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS pages_fts USING FTS4(content TEXT)")
                        }
                    })
                    .build().also { instance = it }
            }
    }
}

/** Deletes a document and everything derived from it in one transaction. */
suspend fun deleteDocumentCascade(db: DocumentsDatabase, documentId: Long) {
    // FTS rows first: their rowids point at the pages about to disappear.
    db.openHelper.writableDatabase.execSQL(
        "DELETE FROM pages_fts WHERE rowid IN (SELECT rowid FROM pages WHERE documentId = ?)",
        arrayOf(documentId)
    )
    db.readingEventDao().deleteForDocument(documentId)
    db.bookmarkDao().deleteForDocument(documentId)
    db.pageDao().deleteForDocument(documentId)
    db.documentDao().deleteDocument(documentId)
}
