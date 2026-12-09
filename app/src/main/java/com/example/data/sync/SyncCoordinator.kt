package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.local.DeviceIdentityStore
import com.example.data.local.ScholarDatabase
import com.example.data.local.SyncEntityType
import com.example.data.local.SyncOperation
import com.example.data.local.SyncOutboxEntity
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.remote.CloudFileStorageProvider
import com.example.data.remote.CloudSyncRemoteDataSource
import com.example.data.remote.DriveAuthRequiredException
import com.example.model.Bookmark
import com.example.model.ConnectedDevice
import com.example.model.DownloadState
import com.example.model.DriveStorageQuota
import com.example.model.Folder
import com.example.model.PdfAnnotation
import com.example.model.PdfDoc
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode
import com.example.model.SyncPhase
import com.example.model.SyncStatusUi
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed interface ImportPdfOutcome {
    data class Imported(val document: PdfDoc) : ImportPdfOutcome
    data class Deduplicated(val existing: PdfDoc) : ImportPdfOutcome
    data class Error(val message: String) : ImportPdfOutcome
}

class SyncCoordinator(
    private val appContext: Context,
    private val database: ScholarDatabase,
    private val remote: CloudSyncRemoteDataSource,
    private val fileStorage: CloudFileStorageProvider,
    private val deviceIdentity: DeviceIdentityStore,
    private val connectivityObserver: ConnectivityObserver,
    private val pdfStorageDir: File,
    private val thumbnailGenerator: suspend (File, String) -> String?
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    private val folderDao = database.folderDao()
    private val documentDao = database.documentDao()
    private val annotationDao = database.annotationDao()
    private val bookmarkDao = database.bookmarkDao()
    private val preferencesDao = database.preferencesDao()
    private val deviceDao = database.deviceDao()
    private val outboxDao = database.syncOutboxDao()

    private val listenerLock = Any()
    private var sessionJob: Job? = null
    private var sessionHolders: Int = 0
    private val activeDocListeners = mutableMapOf<String, Pair<Int, Job>>()
    private var debouncedFlushJob: Job? = null
    private var activeUserId: String? = null

    private val _syncPhase = MutableStateFlow(SyncPhase.SYNCED)
    private val _lastSyncMs = MutableStateFlow(0L)
    private val _lastError = MutableStateFlow<String?>(null)
    private val _driveAuthorized = MutableStateFlow(false)
    private val _driveStorageQuota = MutableStateFlow<DriveStorageQuota?>(null)
    private val _syncStatus = MutableStateFlow(SyncStatusUi())
    val syncStatus: StateFlow<SyncStatusUi> = _syncStatus.asStateFlow()

    val currentDeviceId: String get() = deviceIdentity.deviceId

    fun observeFolders(userId: String): Flow<List<Folder>> =
        folderDao.observeFolders(userId).map { list -> list.map { it.toDomain() } }

    fun observeDocuments(userId: String): Flow<List<PdfDoc>> =
        documentDao.observeDocuments(userId).map { list -> list.map { it.toDomain() } }

    fun observeDocument(docId: String): Flow<PdfDoc?> =
        documentDao.observeDocument(docId).map { it?.toDomain() }

    fun observeAnnotations(userId: String, docId: String): Flow<List<PdfAnnotation>> =
        annotationDao.observeForDocument(userId, docId).map { list -> list.map { it.toDomain() } }

    fun observeAllActiveAnnotations(userId: String): Flow<List<PdfAnnotation>> =
        annotationDao.observeAllActiveForUser(userId).map { list -> list.map { it.toDomain() } }

    fun observeBookmarks(userId: String, docId: String): Flow<List<Bookmark>> =
        bookmarkDao.observeForDocument(userId, docId).map { list -> list.map { it.toDomain() } }

    fun observePreferences(userId: String): Flow<ReadingPreferences> =
        preferencesDao.observe(userId).map { it?.toDomain() ?: ReadingPreferences(userId = userId) }

    fun observeConnectedDevices(userId: String): Flow<List<ConnectedDevice>> =
        deviceDao.observeDevices(userId).map { list -> list.map { it.toDomain() } }

    fun observePendingDocumentIds(userId: String): Flow<Set<String>> =
        outboxDao.observePendingDocumentIds(userId).map { it.toSet() }

    fun acquireSession(userId: String) {
        synchronized(listenerLock) {
            if (activeUserId != userId) {
                sessionHolders = 0
            }
            sessionHolders++
        }
        startSession(userId)
    }

    fun releaseSession(userId: String) {
        val shouldStop = synchronized(listenerLock) {
            if (activeUserId != userId) return
            sessionHolders = (sessionHolders - 1).coerceAtLeast(0)
            sessionHolders == 0
        }
        if (shouldStop) {
            stopSession()
        }
    }

    fun startSession(userId: String) {
        if (activeUserId == userId && sessionJob?.isActive == true) return
        stopSession()
        activeUserId = userId

        sessionJob = scope.launch {
            _driveAuthorized.value = fileStorage.isAuthorized()
            ensureDefaultPreferences(userId)

            // Combine status streams for non-intrusive sync indicator
            launch {
                combine(
                    _syncPhase,
                    outboxDao.observePendingCount(userId),
                    _lastSyncMs,
                    _lastError,
                    _driveAuthorized,
                    connectivityObserver.networkState,
                    _driveStorageQuota
                ) { values ->
                    val phase = values[0] as SyncPhase
                    val pending = values[1] as Int
                    val lastSync = values[2] as Long
                    val err = values[3] as String?
                    val driveOk = values[4] as Boolean
                    val net = values[5] as NetworkState
                    val quota = values[6] as DriveStorageQuota?
                    val effectivePhase = when {
                        !net.isOnline -> SyncPhase.OFFLINE
                        phase == SyncPhase.SYNCING -> SyncPhase.SYNCING
                        err != null -> SyncPhase.SYNC_FAILED
                        phase == SyncPhase.OFFLINE -> SyncPhase.OFFLINE
                        else -> SyncPhase.SYNCED
                    }
                    SyncStatusUi(
                        phase = effectivePhase,
                        pendingCount = pending,
                        lastSyncMs = lastSync,
                        lastError = err,
                        driveAuthorized = driveOk,
                        isOnline = net.isOnline,
                        driveStorageQuota = quota
                    )
                }.collect { _syncStatus.value = it }
            }

            // Automatically trigger sync when connectivity returns
            launch {
                var wasOnline = connectivityObserver.readCurrentState().isOnline
                connectivityObserver.networkState.collect { net ->
                    if (net.isOnline && !wasOnline) {
                        syncNow(userId)
                    }
                    wasOnline = net.isOnline
                }
            }

            // Real-time Firestore listener: folders
            launch {
                remote.observeFolders(userId)
                    .resilientObserve("folders")
                    .collect { remoteFolders ->
                        for (rf in remoteFolders) {
                            val local = folderDao.getById(rf.id)?.toDomain()
                            val pending = outboxDao.hasPending(userId, SyncEntityType.FOLDER, rf.id)
                            val resolved = ConflictResolver.resolveFolder(local, rf, pending)
                            folderDao.upsert(resolved.toEntity())
                        }
                    }
            }

            // Real-time Firestore listener: documents
            launch {
                remote.observeDocuments(userId)
                    .resilientObserve("documents")
                    .collect { remoteDocs ->
                        val prefs = preferencesDao.get(userId)?.toDomain() ?: ReadingPreferences(userId)
                        for (rd in remoteDocs) {
                            val local = documentDao.getById(rd.id)?.toDomain()
                            val pending = outboxDao.hasPending(userId, SyncEntityType.DOCUMENT, rd.id)
                            if (local?.syncPaused == true) {
                                val remoteResumed = !rd.syncPaused &&
                                    (rd.version > local.version ||
                                        (rd.version == local.version && rd.updatedAtClientMs > local.updatedAtClientMs))
                                if (!remoteResumed) continue
                            }
                            val resolved = ConflictResolver.resolveDocument(local, rd, pending)
                            documentDao.upsert(resolved.toEntity())

                            // Pull initial annotations & bookmarks if newly discovered or resumed from pause
                            if (!resolved.deleted && !resolved.syncPaused && (local == null || local.syncPaused)) {
                                launch { pullDocumentDetails(userId, resolved.id) }
                            }
                            if (!resolved.deleted &&
                                !resolved.syncPaused &&
                                resolved.localFilePath.isNullOrBlank() &&
                                !resolved.driveFileId.isNullOrBlank() &&
                                prefs.autoDownloadCloudPdfs
                            ) {
                                launch { downloadPdfIfPermitted(resolved) }
                            }
                        }
                    }
            }

            // Real-time Firestore listener: global reading preferences
            launch {
                remote.observePreferences(userId)
                    .resilientObserve("preferences")
                    .collect { remotePrefs ->
                        if (remotePrefs != null) {
                            val local = preferencesDao.get(userId)?.toDomain()
                            val pending = outboxDao.hasPending(userId, SyncEntityType.PREFERENCES, userId)
                            val resolved = ConflictResolver.resolvePreferences(local, remotePrefs, pending)
                            preferencesDao.upsert(resolved.toEntity())
                        }
                    }
            }

            // Real-time Firestore listener: connected devices
            launch {
                remote.observeDevices(userId)
                    .resilientObserve("devices")
                    .collect { devices ->
                        deviceDao.upsertAll(devices.map { it.toEntity() })
                    }
            }

            // Perform initial full sync & device registration
            syncNow(userId)
        }
    }

    fun stopSession() {
        synchronized(listenerLock) {
            activeDocListeners.values.forEach { it.second.cancel() }
            activeDocListeners.clear()
            sessionHolders = 0
        }
        debouncedFlushJob?.cancel()
        debouncedFlushJob = null
        sessionJob?.cancel()
        sessionJob = null
        activeUserId = null
    }

    internal fun shutdown() {
        stopSession()
        scope.cancel()
        connectivityObserver.unregister()
    }

    fun acquireOpenDocument(userId: String, docId: String) {
        synchronized(listenerLock) {
            val existing = activeDocListeners[docId]
            if (existing != null && existing.second.isActive) {
                activeDocListeners[docId] = (existing.first + 1) to existing.second
                return
            }
            val job = launchDocListeners(userId, docId)
            activeDocListeners[docId] = 1 to job
        }
    }

    fun releaseOpenDocument(docId: String) {
        synchronized(listenerLock) {
            val existing = activeDocListeners[docId] ?: return
            val nextCount = existing.first - 1
            if (nextCount <= 0) {
                existing.second.cancel()
                activeDocListeners.remove(docId)
            } else {
                activeDocListeners[docId] = nextCount to existing.second
            }
        }
    }

    fun setActiveOpenDocument(userId: String, docId: String?) {
        if (docId == null) {
            synchronized(listenerLock) {
                activeDocListeners.values.forEach { it.second.cancel() }
                activeDocListeners.clear()
            }
        } else {
            acquireOpenDocument(userId, docId)
        }
    }

    private fun launchDocListeners(userId: String, docId: String): Job = scope.launch {
        launch {
            remote.observeAnnotations(userId, docId)
                .resilientObserve("annotations/$docId")
                .collect { remoteList ->
                    if (documentDao.getById(docId)?.syncPaused == true) return@collect
                    for (ra in remoteList) {
                        val local = annotationDao.getById(ra.id)?.toDomain()
                        val pending = outboxDao.hasPending(userId, SyncEntityType.ANNOTATION, ra.id)
                        when (val outcome = ConflictResolver.resolveAnnotation(local, ra, pending, currentDeviceId)) {
                            is AnnotationMergeOutcome.KeepLocal -> annotationDao.upsert(outcome.annotation.toEntity())
                            is AnnotationMergeOutcome.TakeRemote -> annotationDao.upsert(outcome.annotation.toEntity())
                            is AnnotationMergeOutcome.MergedWithConflictCopy -> {
                                annotationDao.upsert(outcome.primary.toEntity())
                                annotationDao.upsert(outcome.conflictCopy.toEntity())
                                enqueueOutbox(userId, SyncEntityType.ANNOTATION, outcome.conflictCopy.id, docId, SyncOperation.UPSERT)
                            }
                        }
                    }
                }
        }
        launch {
            remote.observeBookmarks(userId, docId)
                .resilientObserve("bookmarks/$docId")
                .collect { remoteList ->
                    if (documentDao.getById(docId)?.syncPaused == true) return@collect
                    for (rb in remoteList) {
                        val local = bookmarkDao.getById(rb.id)?.toDomain()
                        val pending = outboxDao.hasPending(userId, SyncEntityType.BOOKMARK, rb.id)
                        val resolved = ConflictResolver.resolveBookmark(local, rb, pending)
                        bookmarkDao.upsert(resolved.toEntity())
                    }
                }
        }
    }

    private fun <T> Flow<T>.resilientObserve(label: String): Flow<T> =
        this
            .onEach {
                if (_syncPhase.value != SyncPhase.SYNC_FAILED && _lastError.value != null) {
                    _lastError.value = null
                }
            }
            .retryWhen { cause, attempt ->
                if (cause is CancellationException) throw cause
                if (isTransientSyncError(cause)) {
                    val backoffMs = (1500L shl attempt.toInt().coerceAtMost(4)).coerceAtMost(30_000L)
                    Log.w(TAG, "Transient listener error in $label (attempt $attempt): ${cause.message}")
                    delay(backoffMs)
                    true
                } else {
                    false
                }
            }
            .catch { e ->
                if (e is CancellationException) throw e
                Log.e(TAG, "Listener failed in $label", e)
                _lastError.value = e.localizedMessage ?: "Real-time sync error"
            }

    private fun isTransientSyncError(e: Throwable?): Boolean {
        val cur = e ?: return false
        return when (cur) {
            is FirebaseFirestoreException -> when (cur.code) {
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                FirebaseFirestoreException.Code.ABORTED,
                FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
                FirebaseFirestoreException.Code.INTERNAL,
                FirebaseFirestoreException.Code.UNKNOWN -> true
                else -> false
            }
            is UnknownHostException,
            is SocketTimeoutException,
            is ConnectException,
            is IOException -> true
            else -> isTransientSyncError(cur.cause)
        }
    }

    private fun isTransientNetworkOfflineError(e: Throwable?): Boolean {
        val cur = e ?: return false
        return when (cur) {
            is FirebaseFirestoreException -> cur.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                cur.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
            is UnknownHostException,
            is SocketTimeoutException,
            is ConnectException -> true
            else -> isTransientNetworkOfflineError(cur.cause)
        }
    }

    fun refreshDriveAuthorizationAsync() {
        scope.launch {
            val authorized = fileStorage.isAuthorized()
            _driveAuthorized.value = authorized
            if (!authorized) {
                _driveStorageQuota.value = null
            } else {
                refreshDriveQuota()
            }
            val uid = activeUserId
            if (authorized && uid != null) {
                syncNow(uid)
            }
        }
    }

    suspend fun refreshDriveQuota() {
        if (!connectivityObserver.readCurrentState().isOnline) return
        if (!fileStorage.isAuthorized()) {
            _driveStorageQuota.value = null
            return
        }
        fileStorage.getStorageQuota().onSuccess { quota ->
            _driveStorageQuota.value = quota
        }
    }

    private suspend fun ensureDefaultPreferences(userId: String) {
        if (preferencesDao.get(userId) == null) {
            preferencesDao.upsert(
                ReadingPreferences(
                    userId = userId,
                    updatedByDeviceId = currentDeviceId
                ).toEntity()
            )
        }
    }

    // --- Local-First Mutations (Instant Room Save + Persistent Outbox + Debounced/Immediate Sync) ---

    suspend fun createFolder(userId: String, name: String, parentFolderId: String?): Folder {
        val folder = Folder(
            id = UUID.randomUUID().toString(),
            userId = userId,
            parentFolderId = parentFolderId,
            name = name.trim().ifBlank { "New Folder" }.take(120),
            version = 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId,
            deleted = false
        )
        folderDao.upsert(folder.toEntity())
        enqueueOutbox(userId, SyncEntityType.FOLDER, folder.id, null, SyncOperation.UPSERT)
        scheduleSyncFlush(userId)
        return folder
    }

    suspend fun renameFolder(folder: Folder, newName: String) {
        val updated = folder.copy(
            name = newName.trim().ifBlank { folder.name }.take(120),
            version = folder.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        folderDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.FOLDER, updated.id, null, SyncOperation.UPSERT)
        scheduleSyncFlush(updated.userId)
    }

    suspend fun deleteFolder(folder: Folder) {
        val tomb = folder.copy(
            deleted = true,
            version = folder.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        folderDao.upsert(tomb.toEntity())
        enqueueOutbox(tomb.userId, SyncEntityType.FOLDER, tomb.id, null, SyncOperation.DELETE)
        scheduleSyncFlush(tomb.userId)
    }

    suspend fun registerImportedPdf(
        userId: String,
        title: String,
        contentHash: String,
        fileSizeBytes: Long,
        pageCount: Int,
        localFile: File,
        thumbnailPath: String?,
        folderId: String?
    ): ImportPdfOutcome {
        val existingByHash = documentDao.findByHash(userId, contentHash)?.toDomain()
        if (existingByHash != null) {
            // Avoid creating duplicate document when the same PDF is imported on multiple devices
            val needsLocalAttach = existingByHash.localFilePath.isNullOrBlank() ||
                !File(existingByHash.localFilePath).exists()
            if (needsLocalAttach) {
                val attached = existingByHash.copy(
                    localFilePath = localFile.absolutePath,
                    thumbnailPath = existingByHash.thumbnailPath ?: thumbnailPath,
                    downloadState = if (existingByHash.driveFileId.isNullOrBlank()) {
                        DownloadState.LOCAL_ONLY
                    } else {
                        DownloadState.UPLOADED
                    }
                )
                documentDao.upsert(attached.toEntity())
                return ImportPdfOutcome.Deduplicated(attached)
            } else {
                if (localFile.absolutePath != existingByHash.localFilePath) {
                    localFile.delete()
                }
                return ImportPdfOutcome.Deduplicated(existingByHash)
            }
        }

        val prefs = preferencesDao.get(userId)?.toDomain() ?: ReadingPreferences(userId)
        val doc = PdfDoc(
            id = UUID.randomUUID().toString(),
            userId = userId,
            folderId = folderId,
            title = title.trim().ifBlank { "Untitled PDF" }.take(240),
            contentHash = contentHash,
            fileSizeBytes = fileSizeBytes,
            pageCount = pageCount,
            driveFileId = null,
            localFilePath = localFile.absolutePath,
            thumbnailPath = thumbnailPath,
            downloadState = DownloadState.LOCAL_ONLY,
            lastReadPage = 0,
            lastZoomScale = 1.0f,
            scrollMode = prefs.defaultScrollMode,
            rotationDegrees = 0,
            version = 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId,
            deleted = false,
            syncPaused = false
        )
        documentDao.upsert(doc.toEntity())
        // Do NOT enqueue DOCUMENT_BINARY on import — uploading the PDF file to Google Drive is user-initiated.
        enqueueOutbox(userId, SyncEntityType.DOCUMENT, doc.id, doc.id, SyncOperation.UPSERT)
        scheduleSyncFlush(userId, doc.id)
        return ImportPdfOutcome.Imported(doc)
    }

    suspend fun toggleDocumentSyncPaused(docId: String): Result<Boolean> {
        val current = documentDao.getById(docId)?.toDomain()
            ?: return Result.failure(IllegalStateException("Document not found."))
        val nextPaused = !current.syncPaused
        val updated = current.copy(
            syncPaused = nextPaused,
            version = current.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        documentDao.upsert(updated.toEntity())
        val pushRes = if (connectivityObserver.readCurrentState().isOnline) {
            remote.upsertDocument(updated)
        } else {
            Result.failure(IllegalStateException("Offline"))
        }
        if (pushRes.isFailure) {
            enqueueOutbox(
                userId = updated.userId,
                entityType = SyncEntityType.DOCUMENT,
                entityId = updated.id,
                documentId = updated.id,
                operation = SyncOperation.UPSERT_PAUSE_STATE
            )
        } else if (!nextPaused) {
            outboxDao.deleteForEntity(updated.userId, SyncEntityType.DOCUMENT, updated.id)
        }
        if (!nextPaused) {
            scheduleSyncFlush(current.userId)
        }
        return Result.success(nextPaused)
    }

    suspend fun toggleFavorite(docId: String): Result<Boolean> {
        val current = documentDao.getById(docId)?.toDomain()
            ?: return Result.failure(IllegalStateException("Document not found."))
        val updated = current.copy(
            favorite = !current.favorite,
            version = current.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        documentDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
        scheduleSyncFlush(updated.userId, updated.id)
        return Result.success(updated.favorite)
    }

    suspend fun renameDocument(doc: PdfDoc, newTitle: String) {
        val updated = doc.copy(
            title = newTitle.trim().ifBlank { doc.title }.take(240),
            version = doc.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        documentDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
        scheduleSyncFlush(updated.userId, updated.id)
    }

    suspend fun moveDocument(doc: PdfDoc, targetFolderId: String?) {
        val updated = doc.copy(
            folderId = targetFolderId,
            version = doc.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        documentDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
        scheduleSyncFlush(updated.userId, updated.id)
    }

    suspend fun deleteDocument(doc: PdfDoc) {
        val tomb = doc.copy(
            deleted = true,
            version = doc.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        documentDao.upsert(tomb.toEntity())
        enqueueOutbox(tomb.userId, SyncEntityType.DOCUMENT, tomb.id, tomb.id, SyncOperation.DELETE)
        scheduleSyncFlush(tomb.userId, tomb.id)
    }

    suspend fun updateReadingProgress(
        docId: String,
        lastReadPage: Int,
        lastZoomScale: Float,
        scrollMode: ScrollMode,
        rotationDegrees: Int
    ) {
        val current = documentDao.getById(docId)?.toDomain() ?: return
        val clampedZoom = lastZoomScale.coerceIn(1.0f, 10.0f)
        if (current.lastReadPage == lastReadPage &&
            kotlin.math.abs(current.lastZoomScale - clampedZoom) < 0.01f &&
            current.scrollMode == scrollMode &&
            current.rotationDegrees == rotationDegrees
        ) {
            return
        }
        if (current.syncPaused) {
            // Keep reading progress local without syncing while syncing is paused for this PDF
            documentDao.upsert(
                current.copy(
                    lastReadPage = lastReadPage.coerceAtLeast(0),
                    lastZoomScale = clampedZoom,
                    scrollMode = scrollMode,
                    rotationDegrees = rotationDegrees
                ).toEntity()
            )
            return
        }
        val updated = current.copy(
            lastReadPage = lastReadPage.coerceAtLeast(0),
            lastZoomScale = clampedZoom,
            scrollMode = scrollMode,
            rotationDegrees = rotationDegrees,
            version = current.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        documentDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
        scheduleDebouncedSyncFlush(updated.userId, delayMs = 900L, docId = updated.id)
    }

    suspend fun saveAnnotation(annotation: PdfAnnotation) {
        val existing = annotationDao.getById(annotation.id)?.toDomain()
        val nextVersion = (existing?.version ?: 0L) + 1L
        val updated = annotation.copy(
            version = maxOf(annotation.version, nextVersion),
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId,
            deleted = false
        )
        annotationDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.ANNOTATION, updated.id, updated.documentId, SyncOperation.UPSERT)
        scheduleDebouncedSyncFlush(updated.userId, delayMs = 600L, docId = updated.documentId)
    }

    suspend fun deleteAnnotation(annotation: PdfAnnotation) {
        val existing = annotationDao.getById(annotation.id)?.toDomain() ?: annotation
        val tomb = existing.copy(
            deleted = true,
            version = existing.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        annotationDao.upsert(tomb.toEntity())
        enqueueOutbox(tomb.userId, SyncEntityType.ANNOTATION, tomb.id, tomb.documentId, SyncOperation.DELETE)
        scheduleDebouncedSyncFlush(tomb.userId, delayMs = 400L, docId = tomb.documentId)
    }

    suspend fun saveBookmark(bookmark: Bookmark) {
        val existing = bookmarkDao.getById(bookmark.id)?.toDomain()
        val nextVersion = (existing?.version ?: 0L) + 1L
        val updated = bookmark.copy(
            version = maxOf(bookmark.version, nextVersion),
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId,
            deleted = false
        )
        bookmarkDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.BOOKMARK, updated.id, updated.documentId, SyncOperation.UPSERT)
        scheduleSyncFlush(updated.userId, updated.documentId)
    }

    suspend fun deleteBookmark(bookmark: Bookmark) {
        val existing = bookmarkDao.getById(bookmark.id)?.toDomain() ?: bookmark
        val tomb = existing.copy(
            deleted = true,
            version = existing.version + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        bookmarkDao.upsert(tomb.toEntity())
        enqueueOutbox(tomb.userId, SyncEntityType.BOOKMARK, tomb.id, tomb.documentId, SyncOperation.DELETE)
        scheduleSyncFlush(tomb.userId, tomb.documentId)
    }

    suspend fun updatePreferences(prefs: ReadingPreferences) {
        val existing = preferencesDao.get(prefs.userId)?.toDomain()
        val updated = prefs.copy(
            version = (existing?.version ?: 0L) + 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId
        )
        preferencesDao.upsert(updated.toEntity())
        enqueueOutbox(updated.userId, SyncEntityType.PREFERENCES, updated.userId, null, SyncOperation.UPSERT)
        scheduleSyncFlush(updated.userId)
    }

    suspend fun ensurePdfDownloaded(doc: PdfDoc): Result<File> {
        var latestDoc = documentDao.getById(doc.id)?.toDomain() ?: doc
        val existingPath = latestDoc.localFilePath?.let { File(it) }
        if (existingPath != null && existingPath.exists() && existingPath.length() > 0L) {
            return Result.success(existingPath)
        }

        var driveId = latestDoc.driveFileId
        val net = connectivityObserver.readCurrentState()
        if (driveId.isNullOrBlank() && net.isOnline) {
            // Check latest remote Firestore metadata first in case driveFileId just arrived
            remote.fetchAllDocuments(latestDoc.userId).onSuccess { remoteDocs ->
                val remoteMatch = remoteDocs.firstOrNull { it.id == latestDoc.id }
                if (remoteMatch?.driveFileId != null) {
                    driveId = remoteMatch.driveFileId
                    latestDoc = latestDoc.copy(driveFileId = driveId, downloadState = DownloadState.CLOUD_ONLY)
                    documentDao.upsert(latestDoc.toEntity())
                }
            }
        }

        if (driveId.isNullOrBlank() && net.isOnline) {
            if (!fileStorage.isAuthorized()) {
                return Result.failure(
                    DriveAuthRequiredException("Connect Google Drive to check if \"${latestDoc.title}\" is available on Google Drive.")
                )
            }
            val foundDriveId = fileStorage.findPdfByHash(latestDoc.contentHash).getOrNull()
                ?: fileStorage.findPdfByName("${latestDoc.id}_${latestDoc.title}.pdf").getOrNull()
                ?: fileStorage.findPdfByName("${latestDoc.title}.pdf").getOrNull()
            if (!foundDriveId.isNullOrBlank()) {
                driveId = foundDriveId
                latestDoc = latestDoc.copy(driveFileId = foundDriveId, downloadState = DownloadState.CLOUD_ONLY)
                documentDao.upsert(latestDoc.toEntity())
                if (!latestDoc.syncPaused) {
                    enqueueOutbox(latestDoc.userId, SyncEntityType.DOCUMENT, latestDoc.id, latestDoc.id, SyncOperation.UPSERT)
                }
            }
        }

        val resolvedDriveId = driveId
            ?: return Result.failure(IllegalStateException("This PDF exists only on another device and has not been uploaded to Google Drive yet."))

        return downloadPdfFromDrive(latestDoc, resolvedDriveId)
    }

    suspend fun uploadDocumentToDrive(docId: String): Result<Unit> = syncMutex.withLock {
        val doc = documentDao.getById(docId)?.toDomain()
            ?: return Result.failure(IllegalStateException("Document not found."))
        if (doc.deleted) {
            return Result.failure(IllegalStateException("Document has been deleted."))
        }
        if (doc.syncPaused) {
            return Result.failure(IllegalStateException("Syncing is paused for \"${doc.title}\". Resume syncing first to upload to Google Drive."))
        }
        if (!doc.driveFileId.isNullOrBlank()) {
            return Result.success(Unit)
        }
        val net = connectivityObserver.readCurrentState()
        if (!net.isOnline) {
            _syncPhase.value = SyncPhase.OFFLINE
            return Result.failure(IllegalStateException("Device is offline. Connect to internet to upload to Google Drive."))
        }
        val authorized = fileStorage.isAuthorized()
        _driveAuthorized.value = authorized
        if (!authorized) {
            return Result.failure(DriveAuthRequiredException("Connect Google Drive first to upload this PDF."))
        }
        val localPath = doc.localFilePath
        val localFile = localPath?.let { File(it) }
        if (localFile == null || !localFile.exists() || localFile.length() <= 0L) {
            return Result.failure(IllegalStateException("Local PDF file is missing on this device."))
        }

        _syncPhase.value = SyncPhase.SYNCING
        _lastError.value = null
        documentDao.upsert(doc.copy(downloadState = DownloadState.UPLOADING).toEntity())

        val uploadResult = fileStorage.uploadPdf(
            localFile = localFile,
            remoteName = "${doc.id}_${doc.title}.pdf",
            contentHash = doc.contentHash,
            existingRemoteFileId = doc.driveFileId
        )
        return uploadResult.fold(
            onSuccess = { driveId ->
                val latest = documentDao.getById(doc.id)?.toDomain() ?: doc
                val updated = latest.copy(
                    driveFileId = driveId,
                    downloadState = DownloadState.UPLOADED,
                    version = maxOf(latest.version, doc.version) + 1L,
                    updatedAtClientMs = System.currentTimeMillis(),
                    updatedByDeviceId = currentDeviceId
                )
                documentDao.upsert(updated.toEntity())
                outboxDao.deleteForEntity(doc.userId, SyncEntityType.DOCUMENT_BINARY, doc.id)
                val metaResult = remote.upsertDocument(updated)
                refreshDriveQuota()
                if (metaResult.isFailure) {
                    enqueueOutbox(doc.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
                    val err = metaResult.exceptionOrNull()
                    _lastError.value = err?.localizedMessage ?: "Metadata sync failed"
                    _syncPhase.value = SyncPhase.SYNC_FAILED
                    Result.failure(err ?: IllegalStateException("Metadata sync failed"))
                } else {
                    outboxDao.deleteForEntity(doc.userId, SyncEntityType.DOCUMENT, updated.id)
                    _lastError.value = null
                    _lastSyncMs.value = System.currentTimeMillis()
                    _syncPhase.value = SyncPhase.SYNCED
                    Result.success(Unit)
                }
            },
            onFailure = { err ->
                if (err is DriveAuthRequiredException) {
                    _driveAuthorized.value = false
                } else {
                    _lastError.value = err.localizedMessage ?: "Drive upload failed"
                    _syncPhase.value = SyncPhase.SYNC_FAILED
                }
                val latest = documentDao.getById(doc.id)?.toDomain() ?: doc
                documentDao.upsert(latest.copy(downloadState = DownloadState.LOCAL_ONLY).toEntity())
                Result.failure(err)
            }
        )
    }

    private suspend fun downloadPdfIfPermitted(doc: PdfDoc) {
        if (doc.syncPaused) return
        val prefs = preferencesDao.get(doc.userId)?.toDomain() ?: ReadingPreferences(doc.userId)
        val net = connectivityObserver.readCurrentState()
        if (!net.isOnline) return
        if (prefs.wifiOnlySync && !net.isUnmetered) return
        if (!fileStorage.isAuthorized()) return
        val driveId = doc.driveFileId ?: return
        downloadPdfFromDrive(doc, driveId)
    }

    private suspend fun downloadPdfFromDrive(doc: PdfDoc, driveFileId: String): Result<File> {
        pdfStorageDir.mkdirs()
        val destFile = File(pdfStorageDir, "${doc.id}.pdf")
        documentDao.upsert(doc.copy(downloadState = DownloadState.DOWNLOADING).toEntity())

        val dlResult = fileStorage.downloadPdf(driveFileId, destFile)
        return if (dlResult.isSuccess) {
            val thumbPath = thumbnailGenerator(destFile, doc.id)
            val refreshed = (documentDao.getById(doc.id)?.toDomain() ?: doc).copy(
                localFilePath = destFile.absolutePath,
                thumbnailPath = thumbPath ?: doc.thumbnailPath,
                downloadState = DownloadState.UPLOADED
            )
            documentDao.upsert(refreshed.toEntity())
            _driveAuthorized.value = true
            Result.success(destFile)
        } else {
            val err = dlResult.exceptionOrNull()
            if (err is DriveAuthRequiredException) {
                _driveAuthorized.value = false
            }
            documentDao.upsert(
                (documentDao.getById(doc.id)?.toDomain() ?: doc)
                    .copy(downloadState = DownloadState.CLOUD_ONLY)
                    .toEntity()
            )
            Result.failure(err ?: IllegalStateException("Download failed"))
        }
    }

    private suspend fun enqueueOutbox(
        userId: String,
        entityType: String,
        entityId: String,
        documentId: String?,
        operation: String
    ) {
        outboxDao.deleteForEntity(userId, entityType, entityId)
        outboxDao.enqueue(
            SyncOutboxEntity(
                opId = UUID.randomUUID().toString(),
                userId = userId,
                entityType = entityType,
                entityId = entityId,
                documentId = documentId,
                operation = operation,
                createdAtMs = System.currentTimeMillis()
            )
        )
    }

    private fun scheduleDebouncedSyncFlush(userId: String, delayMs: Long, docId: String? = null) {
        debouncedFlushJob?.cancel()
        debouncedFlushJob = scope.launch {
            delay(delayMs)
            if (docId != null && documentDao.getById(docId)?.syncPaused == true) return@launch
            syncNow(userId)
        }
    }

    private fun scheduleSyncFlush(userId: String, docId: String? = null) {
        scope.launch {
            if (docId != null && documentDao.getById(docId)?.syncPaused == true) return@launch
            syncNow(userId)
        }
    }

    private fun enqueueBackgroundWorker(userId: String, wifiOnly: Boolean) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                "scholarink_sync_$userId",
                ExistingWorkPolicy.REPLACE,
                req
            )
        } catch (e: Exception) {
            Log.w(TAG, "WorkManager schedule skipped: ${e.message}")
        }
    }

    suspend fun syncNow(userId: String): Result<Unit> = syncMutex.withLock {
        val prefs = preferencesDao.get(userId)?.toDomain() ?: ReadingPreferences(userId)
        val net = connectivityObserver.readCurrentState()
        if (!net.isOnline) {
            _syncPhase.value = SyncPhase.OFFLINE
            enqueueBackgroundWorker(userId, prefs.wifiOnlySync)
            return Result.failure(IllegalStateException("Device is offline; changes queued."))
        }
        if (prefs.wifiOnlySync && !net.isUnmetered) {
            enqueueBackgroundWorker(userId, wifiOnly = true)
            return Result.success(Unit)
        }

        val driveAuthorizedNow = fileStorage.isAuthorized()
        _syncPhase.value = SyncPhase.SYNCING
        _lastError.value = null
        _driveAuthorized.value = driveAuthorizedNow

        var anyError: Throwable? = null
        try {
            if (driveAuthorizedNow) {
                refreshDriveQuota()
            } else {
                _driveStorageQuota.value = null
            }

            // 1. Push all queued local outbox items (skipping paused PDFs, except pause-state toggles)
            val pending = outboxDao.getPendingForUser(userId)
            for (op in pending) {
                val targetDocId = op.documentId
                val isPauseStateOp = op.entityType == SyncEntityType.DOCUMENT &&
                    op.operation == SyncOperation.UPSERT_PAUSE_STATE
                if (targetDocId != null && !isPauseStateOp && documentDao.getById(targetDocId)?.syncPaused == true) {
                    continue
                }
                if (op.entityType == SyncEntityType.DOCUMENT_BINARY && !_driveAuthorized.value) {
                    // Wait cleanly until the user connects Google Drive App Folder instead of looping errors
                    continue
                }
                val pushResult = pushOutboxOperation(userId, op)
                if (pushResult.isSuccess) {
                    outboxDao.deleteByOpId(op.opId)
                } else {
                    val err = pushResult.exceptionOrNull()
                    if (err is CancellationException) throw err
                    if (err is DriveAuthRequiredException) {
                        _driveAuthorized.value = false
                    } else {
                        outboxDao.recordFailure(op.opId, err?.message)
                        anyError = err
                    }
                }
            }

            // 2. Pull remote collections and merge cleanly into Room
            remote.fetchAllFolders(userId).onSuccess { remoteFolders ->
                val remoteFolderIds = remoteFolders.map { it.id }.toSet()
                for (rf in remoteFolders) {
                    val local = folderDao.getById(rf.id)?.toDomain()
                    val hasPending = outboxDao.hasPending(userId, SyncEntityType.FOLDER, rf.id)
                    folderDao.upsert(ConflictResolver.resolveFolder(local, rf, hasPending).toEntity())
                }
                for (lf in folderDao.getAllForUser(userId)) {
                    if (!lf.deleted && lf.id !in remoteFolderIds &&
                        !outboxDao.hasPending(userId, SyncEntityType.FOLDER, lf.id)
                    ) {
                        enqueueOutbox(userId, SyncEntityType.FOLDER, lf.id, null, SyncOperation.UPSERT)
                        remote.upsertFolder(lf.toDomain()).onSuccess {
                            outboxDao.deleteForEntity(userId, SyncEntityType.FOLDER, lf.id)
                        }
                    }
                }
            }.onFailure { if (it is CancellationException) throw it; anyError = anyError ?: it }

            remote.fetchAllDocuments(userId).onSuccess { remoteDocs ->
                val remoteDocIds = remoteDocs.map { it.id }.toSet()
                for (rd in remoteDocs) {
                    val local = documentDao.getById(rd.id)?.toDomain()
                    if (local?.syncPaused == true) {
                        val remoteResumed = !rd.syncPaused &&
                            (rd.version > local.version ||
                                (rd.version == local.version && rd.updatedAtClientMs > local.updatedAtClientMs))
                        if (!remoteResumed) continue
                    }
                    val hasPending = outboxDao.hasPending(userId, SyncEntityType.DOCUMENT, rd.id)
                    val resolved = ConflictResolver.resolveDocument(local, rd, hasPending)
                    documentDao.upsert(resolved.toEntity())
                    if (!resolved.deleted && !resolved.syncPaused) {
                        pullDocumentDetails(userId, resolved.id)
                    }
                }
                // Re-push any non-paused local non-deleted docs & their notes missing from Firestore
                for (ld in documentDao.getAllForUser(userId)) {
                    if (!ld.deleted && !ld.syncPaused && ld.id !in remoteDocIds) {
                        val docDomain = ld.toDomain()
                        if (!outboxDao.hasPending(userId, SyncEntityType.DOCUMENT, ld.id)) {
                            enqueueOutbox(userId, SyncEntityType.DOCUMENT, ld.id, ld.id, SyncOperation.UPSERT)
                            if (remote.upsertDocument(docDomain).isSuccess) {
                                outboxDao.deleteForEntity(userId, SyncEntityType.DOCUMENT, ld.id)
                            }
                        }
                        for (la in annotationDao.getAllForDocument(userId, ld.id)) {
                            if (!la.deleted && !outboxDao.hasPending(userId, SyncEntityType.ANNOTATION, la.id)) {
                                enqueueOutbox(userId, SyncEntityType.ANNOTATION, la.id, ld.id, SyncOperation.UPSERT)
                                if (remote.upsertAnnotation(la.toDomain()).isSuccess) {
                                    outboxDao.deleteForEntity(userId, SyncEntityType.ANNOTATION, la.id)
                                }
                            }
                        }
                        for (lb in bookmarkDao.getAllForDocument(userId, ld.id)) {
                            if (!lb.deleted && !outboxDao.hasPending(userId, SyncEntityType.BOOKMARK, lb.id)) {
                                enqueueOutbox(userId, SyncEntityType.BOOKMARK, lb.id, ld.id, SyncOperation.UPSERT)
                                if (remote.upsertBookmark(lb.toDomain()).isSuccess) {
                                    outboxDao.deleteForEntity(userId, SyncEntityType.BOOKMARK, lb.id)
                                }
                            }
                        }
                    }
                }
            }.onFailure { if (it is CancellationException) throw it; anyError = anyError ?: it }

            // Pull reading preferences snapshot so background syncs also apply remote settings
            try {
                withTimeoutOrNull(2000L) { remote.observePreferences(userId).firstOrNull() }?.let { remotePrefs ->
                    val local = preferencesDao.get(userId)?.toDomain()
                    val pending = outboxDao.hasPending(userId, SyncEntityType.PREFERENCES, userId)
                    val resolved = ConflictResolver.resolvePreferences(local, remotePrefs, pending)
                    preferencesDao.upsert(resolved.toEntity())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-fatal: real-time listener will reconcile when active
            }

            // 3. Register / heartbeat this device in connected devices list
            val now = System.currentTimeMillis()
            remote.registerDevice(
                ConnectedDevice(
                    id = currentDeviceId,
                    userId = userId,
                    deviceName = deviceIdentity.deviceName,
                    platform = "Android",
                    lastSyncMs = now
                )
            ).onFailure {
                if (it is CancellationException) throw it
                anyError = anyError ?: it
            }

            if (anyError == null) {
                _lastError.value = null
                _lastSyncMs.value = now
                _syncPhase.value = SyncPhase.SYNCED
                return Result.success(Unit)
            } else if (isTransientNetworkOfflineError(anyError)) {
                _lastError.value = null
                _syncPhase.value = SyncPhase.OFFLINE
                enqueueBackgroundWorker(userId, prefs.wifiOnlySync)
                return Result.failure(anyError)
            } else {
                _lastError.value = anyError.localizedMessage ?: "Sync partially failed"
                _syncPhase.value = SyncPhase.SYNC_FAILED
                val remaining = outboxDao.getPendingForUser(userId)
                val hasActionablePending = remaining.any { op ->
                    val paused = op.documentId?.let { documentDao.getById(it)?.syncPaused } == true
                    !paused && (op.entityType != SyncEntityType.DOCUMENT_BINARY || _driveAuthorized.value)
                }
                if (hasActionablePending) {
                    enqueueBackgroundWorker(userId, prefs.wifiOnlySync)
                }
                return Result.failure(anyError)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isTransientNetworkOfflineError(e)) {
                _lastError.value = null
                _syncPhase.value = SyncPhase.OFFLINE
            } else {
                _lastError.value = e.localizedMessage ?: "Sync failed"
                _syncPhase.value = SyncPhase.SYNC_FAILED
            }
            enqueueBackgroundWorker(userId, prefs.wifiOnlySync)
            return Result.failure(e)
        }
    }

    internal suspend fun pullDocumentDetails(userId: String, docId: String) {
        remote.fetchAnnotationsForDocument(userId, docId).onSuccess { list ->
            for (ra in list) {
                val local = annotationDao.getById(ra.id)?.toDomain()
                val pending = outboxDao.hasPending(userId, SyncEntityType.ANNOTATION, ra.id)
                when (val outcome = ConflictResolver.resolveAnnotation(local, ra, pending, currentDeviceId)) {
                    is AnnotationMergeOutcome.KeepLocal -> annotationDao.upsert(outcome.annotation.toEntity())
                    is AnnotationMergeOutcome.TakeRemote -> annotationDao.upsert(outcome.annotation.toEntity())
                    is AnnotationMergeOutcome.MergedWithConflictCopy -> {
                        annotationDao.upsert(outcome.primary.toEntity())
                        annotationDao.upsert(outcome.conflictCopy.toEntity())
                        enqueueOutbox(userId, SyncEntityType.ANNOTATION, outcome.conflictCopy.id, docId, SyncOperation.UPSERT)
                    }
                }
            }
        }
        remote.fetchBookmarksForDocument(userId, docId).onSuccess { list ->
            for (rb in list) {
                val local = bookmarkDao.getById(rb.id)?.toDomain()
                val pending = outboxDao.hasPending(userId, SyncEntityType.BOOKMARK, rb.id)
                bookmarkDao.upsert(ConflictResolver.resolveBookmark(local, rb, pending).toEntity())
            }
        }
    }

    private suspend fun pushOutboxOperation(userId: String, op: SyncOutboxEntity): Result<Unit> {
        return when (op.entityType) {
            SyncEntityType.FOLDER -> {
                val item = folderDao.getById(op.entityId)?.toDomain() ?: return Result.success(Unit)
                remote.upsertFolder(item)
            }
            SyncEntityType.DOCUMENT -> {
                val doc = documentDao.getById(op.entityId)?.toDomain() ?: return Result.success(Unit)
                if (doc.deleted && !doc.driveFileId.isNullOrBlank() && _driveAuthorized.value) {
                    val delRes = fileStorage.deletePdf(doc.driveFileId)
                    if (delRes.exceptionOrNull() is DriveAuthRequiredException) {
                        _driveAuthorized.value = false
                    }
                }
                remote.upsertDocument(doc)
            }
            SyncEntityType.DOCUMENT_BINARY -> {
                val doc = documentDao.getById(op.entityId)?.toDomain() ?: return Result.success(Unit)
                if (doc.deleted) return Result.success(Unit)
                if (!_driveAuthorized.value && !fileStorage.isAuthorized()) {
                    return Result.failure(DriveAuthRequiredException("Google Drive authorization required to upload PDFs."))
                }
                val localPath = doc.localFilePath ?: return Result.success(Unit)
                val localFile = File(localPath)
                if (!localFile.exists()) return Result.success(Unit)

                documentDao.upsert(doc.copy(downloadState = DownloadState.UPLOADING).toEntity())
                val uploadResult = fileStorage.uploadPdf(
                    localFile = localFile,
                    remoteName = "${doc.id}_${doc.title}.pdf",
                    contentHash = doc.contentHash,
                    existingRemoteFileId = doc.driveFileId
                )
                uploadResult.fold(
                    onSuccess = { driveId ->
                        val latest = documentDao.getById(doc.id)?.toDomain() ?: doc
                        val updated = latest.copy(
                            driveFileId = driveId,
                            downloadState = DownloadState.UPLOADED,
                            version = maxOf(latest.version, doc.version) + 1L,
                            updatedAtClientMs = System.currentTimeMillis(),
                            updatedByDeviceId = currentDeviceId
                        )
                        documentDao.upsert(updated.toEntity())
                        val metaResult = remote.upsertDocument(updated)
                        if (metaResult.isFailure) {
                            enqueueOutbox(userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
                            outboxDao.deleteByOpId(op.opId)
                            metaResult
                        } else {
                            Result.success(Unit)
                        }
                    },
                    onFailure = { err ->
                        val latest = documentDao.getById(doc.id)?.toDomain() ?: doc
                        documentDao.upsert(
                            latest.copy(downloadState = DownloadState.LOCAL_ONLY).toEntity()
                        )
                        Result.failure(err)
                    }
                )
            }
            SyncEntityType.ANNOTATION -> {
                val ann = annotationDao.getById(op.entityId)?.toDomain() ?: return Result.success(Unit)
                remote.upsertAnnotation(ann)
            }
            SyncEntityType.BOOKMARK -> {
                val bm = bookmarkDao.getById(op.entityId)?.toDomain() ?: return Result.success(Unit)
                remote.upsertBookmark(bm)
            }
            SyncEntityType.PREFERENCES -> {
                val prefs = preferencesDao.get(userId)?.toDomain() ?: return Result.success(Unit)
                remote.upsertPreferences(prefs)
            }
            else -> Result.success(Unit)
        }
    }

    suspend fun clearLocalPdfCache(userId: String) {
        val docs = documentDao.getAllForUser(userId).map { it.toDomain() }
        for (doc in docs) {
            if (!doc.driveFileId.isNullOrBlank() && !doc.localFilePath.isNullOrBlank()) {
                File(doc.localFilePath).delete()
                documentDao.upsert(
                    doc.copy(localFilePath = null, downloadState = DownloadState.CLOUD_ONLY).toEntity()
                )
            }
        }
    }

    suspend fun removeConnectedDevice(userId: String, deviceId: String): Result<Unit> =
        remote.removeDevice(userId, deviceId)

    private companion object {
        const val TAG = "SyncCoordinator"
    }
}
