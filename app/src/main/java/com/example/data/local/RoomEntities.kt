package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.AnnotationPayloadCodec
import com.example.model.AnnotationType
import com.example.model.Bookmark
import com.example.model.ConnectedDevice
import com.example.model.DownloadState
import com.example.model.Folder
import com.example.model.PdfAnnotation
import com.example.model.PdfDoc
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode

@Entity(
    tableName = "folders",
    indices = [Index("userId"), Index("parentFolderId")]
)
data class FolderEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val parentFolderId: String?,
    val name: String,
    val version: Long,
    val updatedAtClientMs: Long,
    val updatedByDeviceId: String,
    val deleted: Boolean
)

@Entity(
    tableName = "documents",
    indices = [Index("userId"), Index("folderId"), Index("contentHash")]
)
data class DocumentEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val folderId: String?,
    val title: String,
    val contentHash: String,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val driveFileId: String?,
    val localFilePath: String?,
    val thumbnailPath: String?,
    val thumbnailBase64: String? = null,
    val downloadState: String,
    val lastReadPage: Int,
    val lastZoomScale: Float,
    val scrollMode: String,
    val rotationDegrees: Int,
    val version: Long,
    val updatedAtClientMs: Long,
    val updatedByDeviceId: String,
    val deleted: Boolean,
    val syncPaused: Boolean = false,
    val favorite: Boolean = false,
    val hasOpened: Boolean = true,
    val sourceUri: String? = null,
    val sourceLocation: String? = null
)

@Entity(
    tableName = "annotations",
    indices = [Index("userId"), Index("documentId"), Index("pageIndex")]
)
data class AnnotationEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val userId: String,
    val pageIndex: Int,
    val type: String,
    val colorArgb: Long,
    val strokeWidthNorm: Float,
    val opacity: Float,
    val payloadJson: String,
    val textContent: String?,
    val anchorText: String?,
    val version: Long,
    val updatedAtClientMs: Long,
    val updatedByDeviceId: String,
    val deleted: Boolean
)

@Entity(
    tableName = "bookmarks",
    indices = [Index("userId"), Index("documentId")]
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val userId: String,
    val pageIndex: Int,
    val label: String,
    val version: Long,
    val updatedAtClientMs: Long,
    val updatedByDeviceId: String,
    val deleted: Boolean
)

@Entity(tableName = "reading_preferences")
data class ReadingPreferencesEntity(
    @PrimaryKey val userId: String,
    val defaultScrollMode: String,
    val pageSpacingDp: Int,
    val wifiOnlySync: Boolean,
    val autoDownloadCloudPdfs: Boolean,
    val darkStudyTheme: Boolean,
    val openMultipleWindows: Boolean = false,
    val extendedScreenOn: Boolean = false,
    val customPaletteJson: String?,
    val version: Long,
    val updatedAtClientMs: Long,
    val updatedByDeviceId: String
)

@Entity(tableName = "connected_devices", indices = [Index("userId")])
data class ConnectedDeviceEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val deviceName: String,
    val platform: String,
    val lastSyncMs: Long
)

@Entity(
    tableName = "sync_outbox",
    indices = [Index("userId"), Index("entityType", "entityId")]
)
data class SyncOutboxEntity(
    @PrimaryKey val opId: String,
    val userId: String,
    val entityType: String,
    val entityId: String,
    val documentId: String?,
    val operation: String,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

object SyncEntityType {
    const val FOLDER = "FOLDER"
    const val DOCUMENT = "DOCUMENT"
    const val DOCUMENT_BINARY = "DOCUMENT_BINARY"
    const val ANNOTATION = "ANNOTATION"
    const val BOOKMARK = "BOOKMARK"
    const val PREFERENCES = "PREFERENCES"
}

object SyncOperation {
    const val UPSERT = "UPSERT"
    const val UPSERT_PAUSE_STATE = "UPSERT_PAUSE_STATE"
    const val REMOVE_FROM_APP = "REMOVE_FROM_APP"
    const val DELETE_DRIVE_ONLY = "DELETE_DRIVE_ONLY"
    const val DELETE = "DELETE"
    const val UPLOAD_PDF = "UPLOAD_PDF"
}

fun FolderEntity.toDomain() = Folder(
    id = id,
    userId = userId,
    parentFolderId = parentFolderId,
    name = name,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted
)

fun Folder.toEntity() = FolderEntity(
    id = id,
    userId = userId,
    parentFolderId = parentFolderId,
    name = name,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted
)

fun DocumentEntity.toDomain() = PdfDoc(
    id = id,
    userId = userId,
    folderId = folderId,
    title = title,
    contentHash = contentHash,
    fileSizeBytes = fileSizeBytes,
    pageCount = pageCount,
    driveFileId = driveFileId,
    localFilePath = localFilePath,
    thumbnailPath = thumbnailPath,
    thumbnailBase64 = thumbnailBase64,
    downloadState = DownloadState.fromRaw(downloadState),
    lastReadPage = lastReadPage,
    lastZoomScale = lastZoomScale,
    scrollMode = ScrollMode.fromRaw(scrollMode),
    rotationDegrees = rotationDegrees,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted,
    syncPaused = syncPaused,
    favorite = favorite,
    hasOpened = hasOpened,
    sourceUri = sourceUri,
    sourceLocation = sourceLocation
)

fun PdfDoc.toEntity() = DocumentEntity(
    id = id,
    userId = userId,
    folderId = folderId,
    title = title,
    contentHash = contentHash,
    fileSizeBytes = fileSizeBytes,
    pageCount = pageCount,
    driveFileId = driveFileId,
    localFilePath = localFilePath,
    thumbnailPath = thumbnailPath,
    thumbnailBase64 = thumbnailBase64,
    downloadState = downloadState.name,
    lastReadPage = lastReadPage,
    lastZoomScale = lastZoomScale,
    scrollMode = scrollMode.name,
    rotationDegrees = rotationDegrees,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted,
    syncPaused = syncPaused,
    favorite = favorite,
    hasOpened = hasOpened,
    sourceUri = sourceUri,
    sourceLocation = sourceLocation
)

fun AnnotationEntity.toDomain() = PdfAnnotation(
    id = id,
    documentId = documentId,
    userId = userId,
    pageIndex = pageIndex,
    type = AnnotationType.fromRaw(type),
    colorArgb = colorArgb,
    strokeWidthNorm = strokeWidthNorm,
    opacity = opacity,
    payload = AnnotationPayloadCodec.decode(payloadJson),
    textContent = textContent,
    anchorText = anchorText,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted
)

fun PdfAnnotation.toEntity() = AnnotationEntity(
    id = id,
    documentId = documentId,
    userId = userId,
    pageIndex = pageIndex,
    type = type.name,
    colorArgb = colorArgb,
    strokeWidthNorm = strokeWidthNorm,
    opacity = opacity,
    payloadJson = AnnotationPayloadCodec.encode(payload),
    textContent = textContent,
    anchorText = anchorText,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted
)

fun BookmarkEntity.toDomain() = Bookmark(
    id = id,
    documentId = documentId,
    userId = userId,
    pageIndex = pageIndex,
    label = label,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted
)

fun Bookmark.toEntity() = BookmarkEntity(
    id = id,
    documentId = documentId,
    userId = userId,
    pageIndex = pageIndex,
    label = label,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId,
    deleted = deleted
)

fun ReadingPreferencesEntity.toDomain() = ReadingPreferences(
    userId = userId,
    defaultScrollMode = ScrollMode.fromRaw(defaultScrollMode),
    pageSpacingDp = pageSpacingDp,
    wifiOnlySync = wifiOnlySync,
    autoDownloadCloudPdfs = autoDownloadCloudPdfs,
    darkStudyTheme = darkStudyTheme,
    openMultipleWindows = openMultipleWindows,
    extendedScreenOn = extendedScreenOn,
    customPaletteJson = customPaletteJson,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId
)

fun ReadingPreferences.toEntity() = ReadingPreferencesEntity(
    userId = userId,
    defaultScrollMode = defaultScrollMode.name,
    pageSpacingDp = pageSpacingDp,
    wifiOnlySync = wifiOnlySync,
    autoDownloadCloudPdfs = autoDownloadCloudPdfs,
    darkStudyTheme = darkStudyTheme,
    openMultipleWindows = openMultipleWindows,
    extendedScreenOn = extendedScreenOn,
    customPaletteJson = customPaletteJson,
    version = version,
    updatedAtClientMs = updatedAtClientMs,
    updatedByDeviceId = updatedByDeviceId
)

fun ConnectedDeviceEntity.toDomain() = ConnectedDevice(
    id = id,
    userId = userId,
    deviceName = deviceName,
    platform = platform,
    lastSyncMs = lastSyncMs
)

fun ConnectedDevice.toEntity() = ConnectedDeviceEntity(
    id = id,
    userId = userId,
    deviceName = deviceName,
    platform = platform,
    lastSyncMs = lastSyncMs
)
