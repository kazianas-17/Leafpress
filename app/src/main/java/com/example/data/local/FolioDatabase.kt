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
    val isDemo: Boolean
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
    isDemo = isDemo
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

    @Query("DELETE FROM recent_documents WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM recent_documents")
    suspend fun count(): Int
}

@Database(
    entities = [RecentDocumentEntity::class],
    version = 1,
    exportSchema = false
)
abstract class FolioDatabase : RoomDatabase() {
    abstract fun recentDocumentDao(): RecentDocumentDao

    companion object {
        @Volatile
        private var instance: FolioDatabase? = null

        fun getInstance(context: Context): FolioDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FolioDatabase::class.java,
                    "folio_recent_db"
                ).build().also { instance = it }
            }
        }
    }
}
