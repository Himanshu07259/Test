package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders WHERE userId = :userId AND deleted = 0 ORDER BY name COLLATE NOCASE ASC")
    fun observeFolders(userId: String): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE userId = :userId")
    suspend fun getAllForUser(userId: String): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE id = :folderId LIMIT 1")
    suspend fun getById(folderId: String): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FolderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<FolderEntity>)
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE userId = :userId AND deleted = 0 ORDER BY updatedAtClientMs DESC")
    fun observeDocuments(userId: String): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE userId = :userId AND driveFileId IS NOT NULL AND driveFileId != '' ORDER BY updatedAtClientMs DESC")
    fun observeAllCloudBackedDocuments(userId: String): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :docId LIMIT 1")
    fun observeDocument(docId: String): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :docId LIMIT 1")
    suspend fun getById(docId: String): DocumentEntity?

    @Query("SELECT * FROM documents WHERE userId = :userId AND contentHash = :hash AND deleted = 0 LIMIT 1")
    suspend fun findByHash(userId: String, hash: String): DocumentEntity?

    @Query("SELECT * FROM documents WHERE userId = :userId")
    suspend fun getAllForUser(userId: String): List<DocumentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<DocumentEntity>)
}

@Dao
interface AnnotationDao {
    @Query("SELECT * FROM annotations WHERE userId = :userId AND documentId = :docId AND deleted = 0 ORDER BY pageIndex ASC, updatedAtClientMs ASC")
    fun observeForDocument(userId: String, docId: String): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotations WHERE userId = :userId AND deleted = 0")
    fun observeAllActiveForUser(userId: String): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AnnotationEntity?

    @Query("SELECT * FROM annotations WHERE userId = :userId AND documentId = :docId")
    suspend fun getAllForDocument(userId: String, docId: String): List<AnnotationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AnnotationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<AnnotationEntity>)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE userId = :userId AND documentId = :docId AND deleted = 0 ORDER BY pageIndex ASC")
    fun observeForDocument(userId: String, docId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE userId = :userId AND documentId = :docId")
    suspend fun getAllForDocument(userId: String, docId: String): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BookmarkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<BookmarkEntity>)
}

@Dao
interface PreferencesDao {
    @Query("SELECT * FROM reading_preferences WHERE userId = :userId LIMIT 1")
    fun observe(userId: String): Flow<ReadingPreferencesEntity?>

    @Query("SELECT * FROM reading_preferences WHERE userId = :userId LIMIT 1")
    suspend fun get(userId: String): ReadingPreferencesEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReadingPreferencesEntity)
}

@Dao
interface DeviceDao {
    @Query("SELECT * FROM connected_devices WHERE userId = :userId ORDER BY lastSyncMs DESC")
    fun observeDevices(userId: String): Flow<List<ConnectedDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ConnectedDeviceEntity>)
}

@Dao
interface SyncOutboxDao {
    @Query(
        """
        SELECT * FROM sync_outbox WHERE userId = :userId
        ORDER BY CASE entityType
            WHEN 'FOLDER' THEN 0
            WHEN 'DOCUMENT' THEN 1
            WHEN 'PREFERENCES' THEN 2
            WHEN 'ANNOTATION' THEN 3
            WHEN 'BOOKMARK' THEN 4
            WHEN 'DOCUMENT_BINARY' THEN 5
            ELSE 6
        END ASC, createdAtMs ASC
        """
    )
    suspend fun getPendingForUser(userId: String): List<SyncOutboxEntity>

    @Query(
        """
        SELECT COUNT(*) FROM sync_outbox
        WHERE userId = :userId
        AND (documentId IS NULL OR documentId NOT IN (SELECT id FROM documents WHERE syncPaused = 1))
        """
    )
    fun observePendingCount(userId: String): Flow<Int>

    @Query("SELECT DISTINCT documentId FROM sync_outbox WHERE userId = :userId AND documentId IS NOT NULL")
    fun observePendingDocumentIds(userId: String): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE userId = :userId AND documentId = :docId")
    fun observePendingCountForDocument(userId: String, docId: String): Flow<Int>

    @Query(
        """
        SELECT lastError FROM sync_outbox
        WHERE userId = :userId AND documentId = :docId AND lastError IS NOT NULL AND lastError != ''
        ORDER BY createdAtMs DESC LIMIT 1
        """
    )
    fun observeLastErrorForDocument(userId: String, docId: String): Flow<String?>

    @Query("SELECT EXISTS(SELECT 1 FROM sync_outbox WHERE userId = :userId AND entityType = :entityType AND entityId = :entityId)")
    suspend fun hasPending(userId: String, entityType: String, entityId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(op: SyncOutboxEntity)

    @Query("DELETE FROM sync_outbox WHERE opId = :opId")
    suspend fun deleteByOpId(opId: String)

    @Query("DELETE FROM sync_outbox WHERE userId = :userId AND entityType = :entityType AND entityId = :entityId")
    suspend fun deleteForEntity(userId: String, entityType: String, entityId: String)

    @Query("UPDATE sync_outbox SET retryCount = retryCount + 1, lastError = :error WHERE opId = :opId")
    suspend fun recordFailure(opId: String, error: String?)
}
