package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.domain.model.BookBookmark
import com.example.domain.model.BookNoteHighlight
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "recent_documents")
data class RecentDocumentEntity(
    @PrimaryKey val id: String,
    val uriString: String,
    val localFilePath: String?,
    val displayName: String,
    val type: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val lastOpenedMillis: Long,
    val lastPageIndex: Int = 0,
    val scrollFraction: Float = 0f,
    val author: String? = null,
    val coverImagePath: String? = null,
    val lastChapterTitle: String? = null,
    val isFavorite: Boolean = false,
    val isDemo: Boolean = false
)

@Entity(tableName = "book_bookmarks")
data class BookBookmarkEntity(
    @PrimaryKey val id: String,
    val documentUri: String,
    val unitIndex: Int,
    val scrollFraction: Float,
    val label: String,
    val createdAtMillis: Long
)

@Entity(tableName = "book_notes")
data class BookNoteEntity(
    @PrimaryKey val id: String,
    val documentUri: String,
    val unitIndex: Int,
    val quotedText: String,
    val noteText: String,
    val colorArgb: Long,
    val createdAtMillis: Long
)

fun RecentDocumentEntity.toDomain(): RecentDocument = RecentDocument(
    id = id,
    uriString = uriString,
    localFilePath = localFilePath,
    displayName = displayName,
    type = runCatching { DocumentType.valueOf(type) }.getOrDefault(DocumentType.PDF),
    pageCount = pageCount,
    sizeBytes = sizeBytes,
    lastOpenedMillis = lastOpenedMillis,
    lastPageIndex = lastPageIndex,
    scrollFraction = scrollFraction,
    author = author,
    coverImagePath = coverImagePath,
    lastChapterTitle = lastChapterTitle,
    isFavorite = isFavorite,
    isDemo = isDemo
)

fun RecentDocument.toEntity(): RecentDocumentEntity = RecentDocumentEntity(
    id = id,
    uriString = uriString,
    localFilePath = localFilePath,
    displayName = displayName,
    type = type.name,
    pageCount = pageCount,
    sizeBytes = sizeBytes,
    lastOpenedMillis = lastOpenedMillis,
    lastPageIndex = lastPageIndex,
    scrollFraction = scrollFraction,
    author = author,
    coverImagePath = coverImagePath,
    lastChapterTitle = lastChapterTitle,
    isFavorite = isFavorite,
    isDemo = isDemo
)

fun BookBookmarkEntity.toDomain(): BookBookmark = BookBookmark(
    id = id,
    documentUri = documentUri,
    unitIndex = unitIndex,
    scrollFraction = scrollFraction,
    label = label,
    createdAtMillis = createdAtMillis
)

fun BookBookmark.toEntity(): BookBookmarkEntity = BookBookmarkEntity(
    id = id,
    documentUri = documentUri,
    unitIndex = unitIndex,
    scrollFraction = scrollFraction,
    label = label,
    createdAtMillis = createdAtMillis
)

fun BookNoteEntity.toDomain(): BookNoteHighlight = BookNoteHighlight(
    id = id,
    documentUri = documentUri,
    unitIndex = unitIndex,
    quotedText = quotedText,
    noteText = noteText,
    colorArgb = colorArgb,
    createdAtMillis = createdAtMillis
)

fun BookNoteHighlight.toEntity(): BookNoteEntity = BookNoteEntity(
    id = id,
    documentUri = documentUri,
    unitIndex = unitIndex,
    quotedText = quotedText,
    noteText = noteText,
    colorArgb = colorArgb,
    createdAtMillis = createdAtMillis
)

@Dao
interface RecentDocumentDao {
    @Query("SELECT * FROM recent_documents ORDER BY lastOpenedMillis DESC")
    fun observeAll(): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): RecentDocumentEntity?

    @Query("SELECT * FROM recent_documents WHERE uriString = :uriString LIMIT 1")
    suspend fun getByUri(uriString: String): RecentDocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecentDocumentEntity)

    @Query(
        """
        UPDATE recent_documents
        SET lastPageIndex = :pageIndex,
            scrollFraction = :scrollFraction,
            lastChapterTitle = COALESCE(:chapterTitle, lastChapterTitle),
            lastOpenedMillis = :timestamp
        WHERE uriString = :uriString
        """
    )
    suspend fun updateReadingProgress(
        uriString: String,
        pageIndex: Int,
        scrollFraction: Float,
        chapterTitle: String?,
        timestamp: Long
    )

    @Query("UPDATE recent_documents SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun setFavorite(id: String, isFavorite: Boolean)

    @Query(
        """
        UPDATE recent_documents
        SET pageCount = :pageCount,
            author = COALESCE(:author, author),
            coverImagePath = COALESCE(:coverImagePath, coverImagePath)
        WHERE uriString = :uriString
        """
    )
    suspend fun updateBookMetadata(
        uriString: String,
        pageCount: Int,
        author: String?,
        coverImagePath: String?
    )

    @Query("DELETE FROM recent_documents WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM recent_documents")
    suspend fun count(): Int
}

@Dao
interface BookAnnotationsDao {
    @Query("SELECT * FROM book_bookmarks WHERE documentUri = :documentUri ORDER BY unitIndex ASC, createdAtMillis DESC")
    fun observeBookmarks(documentUri: String): Flow<List<BookBookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookmark(entity: BookBookmarkEntity)

    @Query("DELETE FROM book_bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: String)

    @Query("DELETE FROM book_bookmarks WHERE documentUri = :documentUri AND unitIndex = :unitIndex")
    suspend fun deleteBookmarksAtUnit(documentUri: String, unitIndex: Int)

    @Query("SELECT * FROM book_notes WHERE documentUri = :documentUri ORDER BY unitIndex ASC, createdAtMillis DESC")
    fun observeNotes(documentUri: String): Flow<List<BookNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(entity: BookNoteEntity)

    @Query("DELETE FROM book_notes WHERE id = :id")
    suspend fun deleteNote(id: String)

    @Query("DELETE FROM book_bookmarks WHERE documentUri = :documentUri")
    suspend fun deleteAllBookmarksForDocument(documentUri: String)

    @Query("DELETE FROM book_notes WHERE documentUri = :documentUri")
    suspend fun deleteAllNotesForDocument(documentUri: String)
}

@Database(
    entities = [
        RecentDocumentEntity::class,
        BookBookmarkEntity::class,
        BookNoteEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class LeafpressDatabase : RoomDatabase() {
    abstract fun recentDocumentDao(): RecentDocumentDao
    abstract fun bookAnnotationsDao(): BookAnnotationsDao

    companion object {
        @Volatile
        private var instance: LeafpressDatabase? = null

        fun getInstance(context: Context): LeafpressDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LeafpressDatabase::class.java,
                    "folio_recent_db" // Legacy DB filename retained to preserve existing installs' data
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
