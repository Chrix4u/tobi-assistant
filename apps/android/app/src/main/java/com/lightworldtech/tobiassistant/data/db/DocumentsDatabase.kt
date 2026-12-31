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
    val readingPosition: Int = -1
)

@Entity(tableName = "pages")
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val text: String,
    /** Stored page image path (relative to filesDir), null for text pages. */
    val imagePath: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    /** JSON list of recognized lines with boxes, for searchable PDF export. */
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
    val createdMs: Long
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

@Database(
    entities = [DocumentEntity::class, PageEntity::class, BookmarkEntity::class],
    version = 2,
    exportSchema = false
)
abstract class DocumentsDatabase : androidx.room.RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun pageDao(): PageDao
    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        @Volatile private var instance: DocumentsDatabase? = null

        /**
         * v1 -> v2: pages gained the lowConfidence flag (TA-001A P0-6).
         * Existing documents, bookmarks and reading positions are preserved.
         */
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN lowConfidence INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(context: android.content.Context): DocumentsDatabase =
            instance ?: synchronized(this) {
                instance ?: androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    DocumentsDatabase::class.java,
                    "tobi-documents.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}

/** Deletes a document and everything derived from it in one transaction. */
suspend fun deleteDocumentCascade(db: DocumentsDatabase, documentId: Long) {
    db.bookmarkDao().deleteForDocument(documentId)
    db.pageDao().deleteForDocument(documentId)
    db.documentDao().deleteDocument(documentId)
}
