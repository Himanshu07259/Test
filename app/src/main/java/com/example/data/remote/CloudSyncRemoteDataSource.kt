package com.example.data.remote

import android.content.Context
import androidx.annotation.Keep
import com.example.R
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
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

interface CloudSyncRemoteDataSource {
    fun observeFolders(userId: String): Flow<List<Folder>>
    fun observeDocuments(userId: String): Flow<List<PdfDoc>>
    fun observeAnnotations(userId: String, docId: String): Flow<List<PdfAnnotation>>
    fun observeBookmarks(userId: String, docId: String): Flow<List<Bookmark>>
    fun observePreferences(userId: String): Flow<ReadingPreferences?>
    fun observeDevices(userId: String): Flow<List<ConnectedDevice>>

    suspend fun fetchAllFolders(userId: String): Result<List<Folder>>
    suspend fun fetchAllDocuments(userId: String): Result<List<PdfDoc>>
    suspend fun fetchAnnotationsForDocument(userId: String, docId: String): Result<List<PdfAnnotation>>
    suspend fun fetchBookmarksForDocument(userId: String, docId: String): Result<List<Bookmark>>

    suspend fun upsertFolder(folder: Folder): Result<Unit>
    suspend fun upsertDocument(doc: PdfDoc, clearDriveFileId: Boolean = false): Result<Unit>
    suspend fun upsertAnnotation(annotation: PdfAnnotation): Result<Unit>
    suspend fun upsertBookmark(bookmark: Bookmark): Result<Unit>
    suspend fun upsertPreferences(prefs: ReadingPreferences): Result<Unit>
    suspend fun registerDevice(device: ConnectedDevice): Result<Unit>
    suspend fun removeDevice(userId: String, deviceId: String): Result<Unit>
}

@Keep
@IgnoreExtraProperties
data class FsFolder(
    @DocumentId val id: String = "",
    val userId: String = "",
    val parentFolderId: String? = null,
    val name: String = "",
    val version: Long = 1L,
    val updatedAtClientMs: Long = 0L,
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain() = Folder(
        id = id,
        userId = userId,
        parentFolderId = parentFolderId,
        name = name,
        version = version,
        updatedAtClientMs = updatedAtClientMs,
        updatedByDeviceId = updatedByDeviceId,
        deleted = deleted
    )
}

@Keep
@IgnoreExtraProperties
data class FsDocument(
    @DocumentId val id: String = "",
    val userId: String = "",
    val folderId: String? = null,
    val title: String = "",
    val contentHash: String = "",
    val fileSizeBytes: Long = 0L,
    val pageCount: Long = 0L,
    val driveFileId: String? = null,
    val lastReadPage: Long = 0L,
    val lastZoomScale: Double = 1.0,
    val scrollMode: String = ScrollMode.VERTICAL_CONTINUOUS.name,
    val rotationDegrees: Long = 0L,
    val version: Long = 1L,
    val updatedAtClientMs: Long = 0L,
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false,
    val syncPaused: Boolean = false,
    val favorite: Boolean = false,
    val thumbnailBase64: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain() = PdfDoc(
        id = id,
        userId = userId,
        folderId = folderId,
        title = title,
        contentHash = contentHash,
        fileSizeBytes = fileSizeBytes,
        pageCount = pageCount.toInt(),
        driveFileId = driveFileId,
        localFilePath = null,
        thumbnailPath = null,
        thumbnailBase64 = thumbnailBase64,
        downloadState = if (driveFileId.isNullOrBlank()) DownloadState.LOCAL_ONLY else DownloadState.CLOUD_ONLY,
        lastReadPage = lastReadPage.toInt(),
        lastZoomScale = lastZoomScale.toFloat().coerceIn(1.0f, 10.0f),
        scrollMode = ScrollMode.fromRaw(scrollMode),
        rotationDegrees = rotationDegrees.toInt(),
        version = version,
        updatedAtClientMs = updatedAtClientMs,
        updatedByDeviceId = updatedByDeviceId,
        deleted = deleted,
        syncPaused = syncPaused,
        favorite = favorite
    )
}

@Keep
@IgnoreExtraProperties
data class FsAnnotation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val documentId: String = "",
    val pageIndex: Long = 0L,
    val type: String = AnnotationType.FREEHAND_PEN.name,
    val colorArgb: Long = 0L,
    val strokeWidthNorm: Double = 0.004,
    val opacity: Double = 1.0,
    val payloadJson: String = "{}",
    val textContent: String? = null,
    val anchorText: String? = null,
    val version: Long = 1L,
    val updatedAtClientMs: Long = 0L,
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain() = PdfAnnotation(
        id = id,
        documentId = documentId,
        userId = userId,
        pageIndex = pageIndex.toInt(),
        type = AnnotationType.fromRaw(type),
        colorArgb = colorArgb,
        strokeWidthNorm = strokeWidthNorm.toFloat(),
        opacity = opacity.toFloat(),
        payload = AnnotationPayloadCodec.decode(payloadJson),
        textContent = textContent,
        anchorText = anchorText,
        version = version,
        updatedAtClientMs = updatedAtClientMs,
        updatedByDeviceId = updatedByDeviceId,
        deleted = deleted
    )
}

@Keep
@IgnoreExtraProperties
data class FsBookmark(
    @DocumentId val id: String = "",
    val userId: String = "",
    val documentId: String = "",
    val pageIndex: Long = 0L,
    val label: String = "",
    val version: Long = 1L,
    val updatedAtClientMs: Long = 0L,
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain() = Bookmark(
        id = id,
        documentId = documentId,
        userId = userId,
        pageIndex = pageIndex.toInt(),
        label = label,
        version = version,
        updatedAtClientMs = updatedAtClientMs,
        updatedByDeviceId = updatedByDeviceId,
        deleted = deleted
    )
}

@Keep
@IgnoreExtraProperties
data class FsReadingPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val defaultScrollMode: String = ScrollMode.VERTICAL_CONTINUOUS.name,
    val pageSpacingDp: Long = 12L,
    val wifiOnlySync: Boolean = false,
    val autoDownloadCloudPdfs: Boolean = true,
    val darkStudyTheme: Boolean = false,
    val openMultipleWindows: Boolean = false,
    val extendedScreenOn: Boolean = false,
    val customPaletteJson: String? = null,
    val version: Long = 1L,
    val updatedAtClientMs: Long = 0L,
    val updatedByDeviceId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain() = ReadingPreferences(
        userId = userId,
        defaultScrollMode = ScrollMode.fromRaw(defaultScrollMode),
        pageSpacingDp = pageSpacingDp.toInt(),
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
}

@Keep
@IgnoreExtraProperties
data class FsDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val platform: String = "Android",
    val lastSyncMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain() = ConnectedDevice(
        id = id,
        userId = userId,
        deviceName = deviceName,
        platform = platform,
        lastSyncMs = lastSyncMs
    )
}

class FirestoreRemoteDataSource(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : CloudSyncRemoteDataSource {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUserId) { "Authenticated user mismatch; refusing cross-user access." }
        return uid
    }

    private inline fun <T> Flow<T>.handleObserveError(uid: String, path: String): Flow<T> =
        catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val exceptionToLog = firestoreError ?: (error as? Exception)
            if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                handleFirestoreError(exceptionToLog, OperationType.LIST, path)
            }
            throw error
        }

    override fun observeFolders(userId: String): Flow<List<Folder>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/folders"
        emitAll(
            db.collection("users").document(uid).collection("folders")
                .snapshots()
                .map { snap ->
                    snap.toObjects(FsFolder::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .map { it.toDomain() }
                }
                .handleObserveError(uid, path)
        )
    }

    override fun observeDocuments(userId: String): Flow<List<PdfDoc>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/documents"
        emitAll(
            db.collection("users").document(uid).collection("documents")
                .snapshots()
                .map { snap ->
                    snap.toObjects(FsDocument::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .map { it.toDomain() }
                }
                .handleObserveError(uid, path)
        )
    }

    override fun observeAnnotations(userId: String, docId: String): Flow<List<PdfAnnotation>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/documents/$docId/annotations"
        emitAll(
            db.collection("users").document(uid).collection("documents")
                .document(docId).collection("annotations")
                .snapshots()
                .map { snap ->
                    snap.toObjects(FsAnnotation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .map { it.toDomain() }
                }
                .handleObserveError(uid, path)
        )
    }

    override fun observeBookmarks(userId: String, docId: String): Flow<List<Bookmark>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/documents/$docId/bookmarks"
        emitAll(
            db.collection("users").document(uid).collection("documents")
                .document(docId).collection("bookmarks")
                .snapshots()
                .map { snap ->
                    snap.toObjects(FsBookmark::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .map { it.toDomain() }
                }
                .handleObserveError(uid, path)
        )
    }

    override fun observePreferences(userId: String): Flow<ReadingPreferences?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/preferences/reading"
        emitAll(
            db.collection("users").document(uid).collection("preferences")
                .document("reading")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(FsReadingPreferences::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDomain()
                }
                .handleObserveError(uid, path)
        )
    }

    override fun observeDevices(userId: String): Flow<List<ConnectedDevice>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/devices"
        emitAll(
            db.collection("users").document(uid).collection("devices")
                .snapshots()
                .map { snap ->
                    snap.toObjects(FsDevice::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .map { it.toDomain() }
                }
                .handleObserveError(uid, path)
        )
    }

    override suspend fun fetchAllFolders(userId: String): Result<List<Folder>> {
        val path = "users/$userId/folders"
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid).collection("folders").get().await()
            Result.success(
                snap.toObjects(FsFolder::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .map { it.toDomain() }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    override suspend fun fetchAllDocuments(userId: String): Result<List<PdfDoc>> {
        val path = "users/$userId/documents"
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid).collection("documents").get().await()
            Result.success(
                snap.toObjects(FsDocument::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .map { it.toDomain() }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    override suspend fun fetchAnnotationsForDocument(userId: String, docId: String): Result<List<PdfAnnotation>> {
        val path = "users/$userId/documents/$docId/annotations"
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid).collection("documents")
                .document(docId).collection("annotations").get().await()
            Result.success(
                snap.toObjects(FsAnnotation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .map { it.toDomain() }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    override suspend fun fetchBookmarksForDocument(userId: String, docId: String): Result<List<Bookmark>> {
        val path = "users/$userId/documents/$docId/bookmarks"
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid).collection("documents")
                .document(docId).collection("bookmarks").get().await()
            Result.success(
                snap.toObjects(FsBookmark::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .map { it.toDomain() }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    private suspend fun upsertPreservingCreatedAt(
        ref: com.google.firebase.firestore.DocumentReference,
        createMap: Map<String, Any>,
        updateMap: Map<String, Any>
    ) {
        try {
            ref.update(updateMap).await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND ||
                e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
            ) {
                try {
                    ref.set(createMap).await()
                } catch (raceEx: FirebaseFirestoreException) {
                    // If another device created the doc concurrently, update with existing createdAt intact
                    if (raceEx.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        raceEx.code == FirebaseFirestoreException.Code.ALREADY_EXISTS
                    ) {
                        if (ref.get().await().exists()) {
                            ref.update(updateMap).await()
                        } else {
                            throw raceEx
                        }
                    } else {
                        throw raceEx
                    }
                }
            } else {
                throw e
            }
        }
    }

    override suspend fun upsertFolder(folder: Folder): Result<Unit> {
        val path = "users/${folder.userId}/folders/${folder.id}"
        return try {
            val uid = requireUserId(folder.userId)
            require(folder.id.isNotBlank()) { "Folder ID cannot be blank" }
            val safeName = folder.name.trim().ifBlank { "Untitled Folder" }.take(120)
            val ref = db.collection("users").document(uid).collection("folders").document(folder.id)

            val createMap = buildMap<String, Any> {
                put("userId", uid)
                folder.parentFolderId?.takeIf { it.isNotBlank() }?.let { put("parentFolderId", it) }
                put("name", safeName)
                put("version", folder.version.coerceAtLeast(1L))
                put("updatedAtClientMs", folder.updatedAtClientMs.coerceAtLeast(0L))
                put("updatedByDeviceId", folder.updatedByDeviceId.ifBlank { "android" }.take(128))
                put("deleted", folder.deleted)
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            val updateMap = mutableMapOf<String, Any>(
                "name" to safeName,
                "version" to folder.version.coerceAtLeast(1L),
                "updatedAtClientMs" to folder.updatedAtClientMs.coerceAtLeast(0L),
                "updatedByDeviceId" to folder.updatedByDeviceId.ifBlank { "android" }.take(128),
                "deleted" to folder.deleted,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val parent = folder.parentFolderId?.takeIf { it.isNotBlank() }
            updateMap["parentFolderId"] = parent ?: FieldValue.delete()

            upsertPreservingCreatedAt(ref, createMap, updateMap)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun upsertDocument(doc: PdfDoc, clearDriveFileId: Boolean): Result<Unit> {
        val path = "users/${doc.userId}/documents/${doc.id}"
        return try {
            val uid = requireUserId(doc.userId)
            require(doc.id.isNotBlank()) { "Document ID cannot be blank" }
            val safeTitle = doc.title.trim().ifBlank { "Untitled PDF" }.take(240)
            val validRotation = if (doc.rotationDegrees in listOf(0, 90, 180, 270)) doc.rotationDegrees else 0
            val safeZoom = doc.lastZoomScale.toDouble().coerceIn(1.0, 10.0)
            val ref = db.collection("users").document(uid).collection("documents").document(doc.id)

            val createMap = buildMap<String, Any> {
                put("userId", uid)
                doc.folderId?.takeIf { it.isNotBlank() }?.let { put("folderId", it) }
                put("title", safeTitle)
                put("contentHash", doc.contentHash.take(128))
                put("fileSizeBytes", doc.fileSizeBytes.coerceAtLeast(0L))
                put("pageCount", doc.pageCount.coerceAtLeast(0).toLong())
                doc.driveFileId?.takeIf { it.isNotBlank() }?.let { put("driveFileId", it.take(256)) }
                put("lastReadPage", doc.lastReadPage.coerceAtLeast(0).toLong())
                put("lastZoomScale", safeZoom)
                put("scrollMode", doc.scrollMode.name)
                put("rotationDegrees", validRotation.toLong())
                put("version", doc.version.coerceAtLeast(1L))
                put("updatedAtClientMs", doc.updatedAtClientMs.coerceAtLeast(0L))
                put("updatedByDeviceId", doc.updatedByDeviceId.ifBlank { "android" }.take(128))
                put("deleted", doc.deleted)
                put("syncPaused", doc.syncPaused)
                put("favorite", doc.favorite)
                if (!doc.deleted) {
                    doc.thumbnailBase64?.takeIf { it.isNotBlank() }?.let { put("thumbnailBase64", it.take(40000)) }
                }
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            val updateMap = mutableMapOf<String, Any>(
                "title" to safeTitle,
                "pageCount" to doc.pageCount.coerceAtLeast(0).toLong(),
                "lastReadPage" to doc.lastReadPage.coerceAtLeast(0).toLong(),
                "lastZoomScale" to safeZoom,
                "scrollMode" to doc.scrollMode.name,
                "rotationDegrees" to validRotation.toLong(),
                "version" to doc.version.coerceAtLeast(1L),
                "updatedAtClientMs" to doc.updatedAtClientMs.coerceAtLeast(0L),
                "updatedByDeviceId" to doc.updatedByDeviceId.ifBlank { "android" }.take(128),
                "deleted" to doc.deleted,
                "syncPaused" to doc.syncPaused,
                "favorite" to doc.favorite,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val folderVal = doc.folderId?.takeIf { it.isNotBlank() }
            updateMap["folderId"] = folderVal ?: FieldValue.delete()
            val driveVal = doc.driveFileId?.takeIf { it.isNotBlank() }?.take(256)
            if (driveVal != null) {
                updateMap["driveFileId"] = driveVal
            } else if (doc.deleted || clearDriveFileId) {
                updateMap["driveFileId"] = FieldValue.delete()
            }
            if (doc.deleted) {
                updateMap["thumbnailBase64"] = FieldValue.delete()
            } else {
                doc.thumbnailBase64?.takeIf { it.isNotBlank() }?.let {
                    updateMap["thumbnailBase64"] = it.take(40000)
                }
            }

            upsertPreservingCreatedAt(ref, createMap, updateMap)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun upsertAnnotation(annotation: PdfAnnotation): Result<Unit> {
        val path = "users/${annotation.userId}/documents/${annotation.documentId}/annotations/${annotation.id}"
        return try {
            val uid = requireUserId(annotation.userId)
            require(annotation.id.isNotBlank() && annotation.documentId.isNotBlank())
            val payloadJson = AnnotationPayloadCodec.encode(annotation.payload).take(300000)
            val safeWidth = annotation.strokeWidthNorm.toDouble().coerceIn(0.0, 0.5)
            val safeOpacity = annotation.opacity.toDouble().coerceIn(0.0, 1.0)
            val ref = db.collection("users").document(uid).collection("documents")
                .document(annotation.documentId).collection("annotations").document(annotation.id)

            val createMap = buildMap<String, Any> {
                put("userId", uid)
                put("documentId", annotation.documentId)
                put("pageIndex", annotation.pageIndex.coerceAtLeast(0).toLong())
                put("type", annotation.type.name)
                put("colorArgb", annotation.colorArgb)
                put("strokeWidthNorm", safeWidth)
                put("opacity", safeOpacity)
                put("payloadJson", payloadJson)
                annotation.textContent?.let { put("textContent", it.take(10000)) }
                annotation.anchorText?.let { put("anchorText", it.take(4000)) }
                put("version", annotation.version.coerceAtLeast(1L))
                put("updatedAtClientMs", annotation.updatedAtClientMs.coerceAtLeast(0L))
                put("updatedByDeviceId", annotation.updatedByDeviceId.ifBlank { "android" }.take(128))
                put("deleted", annotation.deleted)
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            val updateMap = mutableMapOf<String, Any>(
                "pageIndex" to annotation.pageIndex.coerceAtLeast(0).toLong(),
                "type" to annotation.type.name,
                "colorArgb" to annotation.colorArgb,
                "strokeWidthNorm" to safeWidth,
                "opacity" to safeOpacity,
                "payloadJson" to payloadJson,
                "version" to annotation.version.coerceAtLeast(1L),
                "updatedAtClientMs" to annotation.updatedAtClientMs.coerceAtLeast(0L),
                "updatedByDeviceId" to annotation.updatedByDeviceId.ifBlank { "android" }.take(128),
                "deleted" to annotation.deleted,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            updateMap["textContent"] = annotation.textContent?.take(10000) ?: FieldValue.delete()
            updateMap["anchorText"] = annotation.anchorText?.take(4000) ?: FieldValue.delete()

            upsertPreservingCreatedAt(ref, createMap, updateMap)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun upsertBookmark(bookmark: Bookmark): Result<Unit> {
        val path = "users/${bookmark.userId}/documents/${bookmark.documentId}/bookmarks/${bookmark.id}"
        return try {
            val uid = requireUserId(bookmark.userId)
            val safeLabel = bookmark.label.trim().ifBlank { "Page ${bookmark.pageIndex + 1}" }.take(200)
            val ref = db.collection("users").document(uid).collection("documents")
                .document(bookmark.documentId).collection("bookmarks").document(bookmark.id)

            val createMap = mapOf<String, Any>(
                "userId" to uid,
                "documentId" to bookmark.documentId,
                "pageIndex" to bookmark.pageIndex.coerceAtLeast(0).toLong(),
                "label" to safeLabel,
                "version" to bookmark.version.coerceAtLeast(1L),
                "updatedAtClientMs" to bookmark.updatedAtClientMs.coerceAtLeast(0L),
                "updatedByDeviceId" to bookmark.updatedByDeviceId.ifBlank { "android" }.take(128),
                "deleted" to bookmark.deleted,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val updateMap = mapOf<String, Any>(
                "pageIndex" to bookmark.pageIndex.coerceAtLeast(0).toLong(),
                "label" to safeLabel,
                "version" to bookmark.version.coerceAtLeast(1L),
                "updatedAtClientMs" to bookmark.updatedAtClientMs.coerceAtLeast(0L),
                "updatedByDeviceId" to bookmark.updatedByDeviceId.ifBlank { "android" }.take(128),
                "deleted" to bookmark.deleted,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            upsertPreservingCreatedAt(ref, createMap, updateMap)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun upsertPreferences(prefs: ReadingPreferences): Result<Unit> {
        val path = "users/${prefs.userId}/preferences/reading"
        return try {
            val uid = requireUserId(prefs.userId)
            val ref = db.collection("users").document(uid).collection("preferences").document("reading")
            val safeSpacing = prefs.pageSpacingDp.coerceIn(0, 64).toLong()

            val createMap = buildMap<String, Any> {
                put("userId", uid)
                put("defaultScrollMode", prefs.defaultScrollMode.name)
                put("pageSpacingDp", safeSpacing)
                put("wifiOnlySync", prefs.wifiOnlySync)
                put("autoDownloadCloudPdfs", prefs.autoDownloadCloudPdfs)
                put("darkStudyTheme", prefs.darkStudyTheme)
                put("openMultipleWindows", prefs.openMultipleWindows)
                put("extendedScreenOn", prefs.extendedScreenOn)
                prefs.customPaletteJson?.let { put("customPaletteJson", it.take(4000)) }
                put("version", prefs.version.coerceAtLeast(1L))
                put("updatedAtClientMs", prefs.updatedAtClientMs.coerceAtLeast(0L))
                put("updatedByDeviceId", prefs.updatedByDeviceId.ifBlank { "android" }.take(128))
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            val updateMap = mutableMapOf<String, Any>(
                "defaultScrollMode" to prefs.defaultScrollMode.name,
                "pageSpacingDp" to safeSpacing,
                "wifiOnlySync" to prefs.wifiOnlySync,
                "autoDownloadCloudPdfs" to prefs.autoDownloadCloudPdfs,
                "darkStudyTheme" to prefs.darkStudyTheme,
                "openMultipleWindows" to prefs.openMultipleWindows,
                "extendedScreenOn" to prefs.extendedScreenOn,
                "version" to prefs.version.coerceAtLeast(1L),
                "updatedAtClientMs" to prefs.updatedAtClientMs.coerceAtLeast(0L),
                "updatedByDeviceId" to prefs.updatedByDeviceId.ifBlank { "android" }.take(128),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            updateMap["customPaletteJson"] = prefs.customPaletteJson?.take(4000) ?: FieldValue.delete()

            upsertPreservingCreatedAt(ref, createMap, updateMap)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun registerDevice(device: ConnectedDevice): Result<Unit> {
        val path = "users/${device.userId}/devices/${device.id}"
        return try {
            val uid = requireUserId(device.userId)
            val ref = db.collection("users").document(uid).collection("devices").document(device.id)
            val safeName = device.deviceName.trim().ifBlank { "Android Device" }.take(120)
            val safePlatform = device.platform.trim().ifBlank { "Android" }.take(40)

            val createMap = mapOf<String, Any>(
                "userId" to uid,
                "deviceName" to safeName,
                "platform" to safePlatform,
                "lastSyncMs" to device.lastSyncMs.coerceAtLeast(0L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val updateMap = mapOf<String, Any>(
                "deviceName" to safeName,
                "platform" to safePlatform,
                "lastSyncMs" to device.lastSyncMs.coerceAtLeast(0L),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            upsertPreservingCreatedAt(ref, createMap, updateMap)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun removeDevice(userId: String, deviceId: String): Result<Unit> {
        val path = "users/$userId/devices/$deviceId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid).collection("devices").document(deviceId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
