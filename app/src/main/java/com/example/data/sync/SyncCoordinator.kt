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
import com.example.model.AnnotationType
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
import com.example.pdf.PdfDocumentManager
import com.example.pdf.SourceDeleteResult
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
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
import kotlinx.coroutines.withTimeout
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
    private val thumbnailGenerator: suspend (File, String) -> String?,
    private val sourceDeleteHandler: (String?) -> SourceDeleteResult = { uri ->
        PdfDocumentManager(appContext).deleteSourceDocument(uri)
    }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val localDocMutex = Mutex()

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
    private val _stickyImageVersion = MutableStateFlow(0)
    val stickyImageVersion: StateFlow<Int> = _stickyImageVersion.asStateFlow()

    private val localDeletePrefs by lazy {
        appContext.applicationContext.getSharedPreferences("scholarink_local_deletes", Context.MODE_PRIVATE)
    }
    private val deviceLocalPrefs by lazy {
        appContext.applicationContext.getSharedPreferences("scholarink_device_prefs", Context.MODE_PRIVATE)
    }
    private val _locallyHiddenDocsByUser = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val _syncViewingSettingsByUser = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    val currentDeviceId: String get() = deviceIdentity.deviceId

    private fun hiddenPrefsKey(userId: String): String = "${userId}_${currentDeviceId}_${pdfStorageDir.name}"

    private fun syncViewingPrefsKey(userId: String): String =
        "sync_viewing_${userId}_${currentDeviceId}_${pdfStorageDir.name}"

    fun isSyncViewingSettingsEnabled(userId: String): Boolean {
        _syncViewingSettingsByUser.value[userId]?.let { return it }
        val stored = deviceLocalPrefs.getBoolean(syncViewingPrefsKey(userId), false)
        _syncViewingSettingsByUser.value = _syncViewingSettingsByUser.value + (userId to stored)
        return stored
    }

    fun observeSyncViewingSettings(userId: String): Flow<Boolean> {
        // Ensure initial value is seeded
        isSyncViewingSettingsEnabled(userId)
        return _syncViewingSettingsByUser.map { it[userId] ?: false }
    }

    fun setSyncViewingSettings(userId: String, enabled: Boolean) {
        deviceLocalPrefs.edit().putBoolean(syncViewingPrefsKey(userId), enabled).apply()
        _syncViewingSettingsByUser.value = _syncViewingSettingsByUser.value + (userId to enabled)
        if (enabled) {
            scope.launch {
                val localPrefs = preferencesDao.get(userId)?.toDomain()
                if (localPrefs != null) {
                    enqueueOutbox(userId, SyncEntityType.PREFERENCES, userId, null, SyncOperation.UPSERT)
                }
                syncNow(userId)
            }
        }
    }

    private fun getHiddenSet(userId: String): Set<String> {
        _locallyHiddenDocsByUser.value[userId]?.let { return it }
        val loaded = localDeletePrefs.getStringSet(hiddenPrefsKey(userId), emptySet())?.toSet() ?: emptySet()
        _locallyHiddenDocsByUser.value = _locallyHiddenDocsByUser.value + (userId to loaded)
        return loaded
    }

    private fun markDocLocallyHidden(userId: String, docId: String) {
        val next = getHiddenSet(userId) + docId
        localDeletePrefs.edit().putStringSet(hiddenPrefsKey(userId), next).apply()
        _locallyHiddenDocsByUser.value = _locallyHiddenDocsByUser.value + (userId to next)
    }

    private fun unmarkDocLocallyHidden(userId: String, docId: String) {
        val current = getHiddenSet(userId)
        if (docId in current) {
            val next = current - docId
            localDeletePrefs.edit().putStringSet(hiddenPrefsKey(userId), next).apply()
            _locallyHiddenDocsByUser.value = _locallyHiddenDocsByUser.value + (userId to next)
        }
    }

    fun observeFolders(userId: String): Flow<List<Folder>> =
        folderDao.observeFolders(userId).map { list -> list.map { it.toDomain() } }

    fun observeDocuments(userId: String): Flow<List<PdfDoc>> =
        combine(
            documentDao.observeDocuments(userId),
            _locallyHiddenDocsByUser
        ) { list, hiddenMap ->
            val hidden = hiddenMap[userId] ?: getHiddenSet(userId)
            list.map { it.toDomain() }
                .filter { doc ->
                    doc.id !in hidden || !doc.localFilePath.isNullOrBlank()
                }
        }

    fun observeAllCloudBackedDocuments(userId: String): Flow<List<PdfDoc>> =
        documentDao.observeAllCloudBackedDocuments(userId).map { list -> list.map { it.toDomain() } }

    fun observeLocallyHiddenDocumentIds(userId: String): Flow<Set<String>> =
        _locallyHiddenDocsByUser.map { it[userId] ?: getHiddenSet(userId) }

    suspend fun restoreCloudDocument(docId: String) {
        val restored = localDocMutex.withLock {
            val current = documentDao.getById(docId)?.toDomain() ?: return
            unmarkDocLocallyHidden(current.userId, current.id)
            if (current.deleted) {
                val r = current.copy(
                    deleted = false,
                    hasOpened = true,
                    downloadState = if (!current.localFilePath.isNullOrBlank() && File(current.localFilePath).exists()) {
                        DownloadState.UPLOADED
                    } else {
                        DownloadState.CLOUD_ONLY
                    },
                    version = current.version + 1L,
                    updatedAtClientMs = System.currentTimeMillis(),
                    updatedByDeviceId = currentDeviceId
                )
                documentDao.upsert(r.toEntity())
                enqueueOutbox(r.userId, SyncEntityType.DOCUMENT, r.id, r.id, SyncOperation.UPSERT)
                r
            } else {
                null
            }
        }
        if (restored != null) {
            scheduleSyncFlush(restored.userId, restored.id)
        }
    }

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

    fun observePendingCountForDocument(userId: String, docId: String): Flow<Int> =
        outboxDao.observePendingCountForDocument(userId, docId)

    fun observeLastErrorForDocument(userId: String, docId: String): Flow<String?> =
        outboxDao.observeLastErrorForDocument(userId, docId)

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
                            val resolvedOutcome = localDocMutex.withLock {
                                val local = documentDao.getById(rd.id)?.toDomain()
                                val pending = outboxDao.hasPending(userId, SyncEntityType.DOCUMENT, rd.id)
                                if (local?.syncPaused == true) {
                                    val remoteResumed = !rd.syncPaused &&
                                        (rd.version > local.version ||
                                            (rd.version == local.version && rd.updatedAtClientMs > local.updatedAtClientMs))
                                    if (!remoteResumed) return@withLock null
                                }
                                val resolvedRaw = ConflictResolver.resolveDocument(local, rd, pending)
                                val resolved = if (!isSyncViewingSettingsEnabled(userId)) {
                                    resolvedRaw.copy(
                                        scrollMode = local?.scrollMode ?: prefs.defaultScrollMode,
                                        lastZoomScale = local?.lastZoomScale ?: 1.0f,
                                        rotationDegrees = local?.rotationDegrees ?: 0
                                    )
                                } else {
                                    resolvedRaw
                                }
                                if (resolved.deleted) {
                                    local?.localFilePath?.let { File(it).delete() }
                                    local?.thumbnailPath?.let { File(it).delete() }
                                }
                                documentDao.upsert(resolved.toEntity())
                                Triple(local, resolved, pending)
                            } ?: continue
                            val (local, resolved, _) = resolvedOutcome

                            // Pull initial annotations & bookmarks if newly discovered or resumed from pause.
                            // Never auto-download PDF binaries here; downloads occur only when the user opens a file.
                            if (!resolved.deleted && !resolved.syncPaused && (local == null || local.syncPaused)) {
                                launch { pullDocumentDetails(userId, resolved.id) }
                            }
                        }
                    }
            }

            // Real-time Firestore listener: global reading preferences (only applied when syncViewingSettings is enabled)
            launch {
                remote.observePreferences(userId)
                    .resilientObserve("preferences")
                    .collect { remotePrefs ->
                        if (remotePrefs != null && isSyncViewingSettingsEnabled(userId)) {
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
        settleSyncPhaseIfSyncing()
    }

    private fun settleSyncPhaseIfSyncing() {
        if (_syncPhase.value == SyncPhase.SYNCING) {
            _syncPhase.value = when {
                !connectivityObserver.readCurrentState().isOnline -> SyncPhase.OFFLINE
                _lastError.value != null -> SyncPhase.SYNC_FAILED
                else -> SyncPhase.SYNCED
            }
        }
    }

    private suspend fun <T> runWithRemoteTimeout(
        timeoutMs: Long = 25_000L,
        block: suspend () -> Result<T>
    ): Result<T> {
        return try {
            withTimeout(timeoutMs) { block() }
        } catch (t: TimeoutCancellationException) {
            Result.failure(t)
        }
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
                    mergeRemoteAnnotations(userId, docId, remoteList)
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
            is ConnectException,
            is TimeoutCancellationException -> true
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

    suspend fun ensureStickyImageLocal(entry: String): Result<Unit> {
        val parsed = PdfDocumentManager.parseDriveImageRef(entry) ?: return Result.success(Unit)
        val destFile = PdfDocumentManager.localStickyImageFile(appContext, entry)
            ?: return Result.failure(IOException("Invalid sticky image reference."))
        if (destFile.exists() && destFile.length() > 0L) return Result.success(Unit)
        if (!connectivityObserver.readCurrentState().isOnline) {
            return Result.failure(IllegalStateException("Device is offline."))
        }
        if (!fileStorage.isAuthorized()) {
            _driveAuthorized.value = false
            return Result.failure(DriveAuthRequiredException("Connect Google Drive to load sticky note images."))
        }
        val dl = fileStorage.downloadStickyImage(parsed.driveFileId, destFile)
        return dl.onSuccess {
            _driveAuthorized.value = true
            _stickyImageVersion.value = _stickyImageVersion.value + 1
        }.onFailure { err ->
            if (err is DriveAuthRequiredException) {
                _driveAuthorized.value = false
            }
        }
    }

    suspend fun ensureStickyImagesForDocument(userId: String, docId: String) {
        val annotations = annotationDao.getAllForDocument(userId, docId).map { it.toDomain() }
        val refs = annotations.filter { !it.deleted }.flatMap { it.payload.images }
        downloadMissingStickyImages(refs)
    }

    private suspend fun ensureAllMissingStickyImagesDownloaded(userId: String) {
        val docs = documentDao.getAllForUser(userId)
        val refs = buildList {
            for (doc in docs) {
                if (doc.deleted || doc.syncPaused) continue
                val anns = annotationDao.getAllForDocument(userId, doc.id)
                for (entity in anns) {
                    if (!entity.deleted) {
                        addAll(entity.toDomain().payload.images)
                    }
                }
            }
        }
        downloadMissingStickyImages(refs)
    }

    private suspend fun migrateLegacyStickyImagesToDrive(userId: String) {
        if (!_driveAuthorized.value) return
        val docs = documentDao.getAllForUser(userId)
        for (doc in docs) {
            if (doc.deleted || doc.syncPaused) continue
            val localAnns = annotationDao.getAllForDocument(userId, doc.id)
            for (entity in localAnns) {
                if (entity.deleted) continue
                val domain = entity.toDomain()
                if (domain.payload.images.any { !it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) } &&
                    !outboxDao.hasPending(userId, SyncEntityType.ANNOTATION, domain.id)
                ) {
                    enqueueOutbox(userId, SyncEntityType.ANNOTATION, domain.id, domain.documentId, SyncOperation.UPSERT)
                }
            }
        }
    }

    suspend fun refreshDriveQuota() {
        if (!connectivityObserver.readCurrentState().isOnline) return
        if (!fileStorage.isAuthorized()) {
            _driveStorageQuota.value = null
            return
        }
        withTimeoutOrNull(8_000L) {
            fileStorage.getStorageQuota()
        }?.onSuccess { quota ->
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
        folderId: String?,
        thumbnailBase64: String? = null,
        markOpened: Boolean = true,
        sourceUri: String? = null,
        sourceLocation: String? = null
    ): ImportPdfOutcome {
        val resolvedThumbBase64 = thumbnailBase64?.takeIf { it.isNotBlank() }
            ?: PdfDocumentManager.encodeThumbnailBase64(thumbnailPath)
        val existingByHash = documentDao.findByHash(userId, contentHash)?.toDomain()
        if (existingByHash != null) {
            unmarkDocLocallyHidden(userId, existingByHash.id)
            val shouldPromoteOpened = markOpened && !existingByHash.hasOpened
            val needsSourceUpdate = (!sourceUri.isNullOrBlank() && existingByHash.sourceUri != sourceUri) ||
                (!sourceLocation.isNullOrBlank() && existingByHash.sourceLocation != sourceLocation)
            // Avoid creating duplicate document when the same PDF is imported on multiple devices
            val needsLocalAttach = existingByHash.localFilePath.isNullOrBlank() ||
                !File(existingByHash.localFilePath).exists()
            if (needsLocalAttach || shouldPromoteOpened || needsSourceUpdate) {
                val attached = existingByHash.copy(
                    localFilePath = if (needsLocalAttach) localFile.absolutePath else existingByHash.localFilePath,
                    thumbnailPath = existingByHash.thumbnailPath ?: thumbnailPath,
                    thumbnailBase64 = existingByHash.thumbnailBase64 ?: resolvedThumbBase64,
                    downloadState = if (existingByHash.driveFileId.isNullOrBlank()) {
                        DownloadState.LOCAL_ONLY
                    } else {
                        DownloadState.UPLOADED
                    },
                    hasOpened = existingByHash.hasOpened || markOpened,
                    sourceUri = sourceUri?.takeIf { it.isNotBlank() } ?: existingByHash.sourceUri,
                    sourceLocation = sourceLocation?.takeIf { it.isNotBlank() } ?: existingByHash.sourceLocation
                )
                if (!needsLocalAttach && localFile.absolutePath != existingByHash.localFilePath) {
                    localFile.delete()
                }
                documentDao.upsert(attached.toEntity())
                if (shouldPromoteOpened && !attached.syncPaused) {
                    enqueueOutbox(userId, SyncEntityType.DOCUMENT, attached.id, attached.id, SyncOperation.UPSERT)
                    scheduleSyncFlush(userId, attached.id)
                }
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
            thumbnailBase64 = resolvedThumbBase64,
            downloadState = DownloadState.LOCAL_ONLY,
            lastReadPage = 0,
            lastZoomScale = 1.0f,
            scrollMode = prefs.defaultScrollMode,
            rotationDegrees = 0,
            version = 1L,
            updatedAtClientMs = System.currentTimeMillis(),
            updatedByDeviceId = currentDeviceId,
            deleted = false,
            syncPaused = false,
            hasOpened = markOpened,
            sourceUri = sourceUri?.takeIf { it.isNotBlank() },
            sourceLocation = sourceLocation?.takeIf { it.isNotBlank() }
        )
        documentDao.upsert(doc.toEntity())
        // Do NOT enqueue DOCUMENT_BINARY on import — uploading the PDF file to Google Drive is user-initiated.
        // Also keep unopened local files purely local until opened or uploaded.
        if (markOpened) {
            enqueueOutbox(userId, SyncEntityType.DOCUMENT, doc.id, doc.id, SyncOperation.UPSERT)
            scheduleSyncFlush(userId, doc.id)
        }
        return ImportPdfOutcome.Imported(doc)
    }

    suspend fun markDocumentOpened(docId: String) {
        val promoted = localDocMutex.withLock {
            val current = documentDao.getById(docId)?.toDomain() ?: return
            if (current.hasOpened) return
            val updated = current.copy(
                hasOpened = true,
                version = if (current.syncPaused) current.version else current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(updated.toEntity())
            if (!updated.syncPaused) {
                enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
                updated
            } else {
                null
            }
        }
        if (promoted != null) {
            scheduleSyncFlush(promoted.userId, promoted.id)
        }
    }

    suspend fun toggleDocumentSyncPaused(docId: String): Result<Boolean> {
        val updated = localDocMutex.withLock {
            val current = documentDao.getById(docId)?.toDomain()
                ?: return Result.failure(IllegalStateException("Document not found."))
            val nextPaused = !current.syncPaused
            val u = current.copy(
                syncPaused = nextPaused,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(u.toEntity())
            u
        }
        val nextPaused = updated.syncPaused
        val pushRes = if (connectivityObserver.readCurrentState().isOnline) {
            remote.upsertDocument(updated)
        } else {
            Result.failure(IllegalStateException("Offline"))
        }
        localDocMutex.withLock {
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
        }
        if (!nextPaused) {
            scheduleSyncFlush(updated.userId)
        }
        return Result.success(nextPaused)
    }

    suspend fun toggleFavorite(docId: String): Result<Boolean> {
        val updated = localDocMutex.withLock {
            val current = documentDao.getById(docId)?.toDomain()
                ?: return Result.failure(IllegalStateException("Document not found."))
            val u = current.copy(
                favorite = !current.favorite,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(u.toEntity())
            enqueueOutbox(u.userId, SyncEntityType.DOCUMENT, u.id, u.id, SyncOperation.UPSERT)
            u
        }
        scheduleSyncFlush(updated.userId, updated.id)
        return Result.success(updated.favorite)
    }

    suspend fun renameDocument(doc: PdfDoc, newTitle: String) {
        val updated = localDocMutex.withLock {
            val current = documentDao.getById(doc.id)?.toDomain() ?: doc
            val u = current.copy(
                title = newTitle.trim().ifBlank { current.title }.take(240),
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(u.toEntity())
            enqueueOutbox(u.userId, SyncEntityType.DOCUMENT, u.id, u.id, SyncOperation.UPSERT)
            u
        }
        scheduleSyncFlush(updated.userId, updated.id)
    }

    suspend fun moveDocument(doc: PdfDoc, targetFolderId: String?) {
        val updated = localDocMutex.withLock {
            val current = documentDao.getById(doc.id)?.toDomain() ?: doc
            val u = current.copy(
                folderId = targetFolderId,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(u.toEntity())
            enqueueOutbox(u.userId, SyncEntityType.DOCUMENT, u.id, u.id, SyncOperation.UPSERT)
            u
        }
        scheduleSyncFlush(updated.userId, updated.id)
    }

    suspend fun removeDocumentFromAppLocally(doc: PdfDoc) {
        val isLocalOnly = localDocMutex.withLock {
            (documentDao.getById(doc.id)?.toDomain() ?: doc).driveFileId.isNullOrBlank()
        }
        if (isLocalOnly) {
            // Local offline files only exist on this device; removing from app hides it here and on other devices too.
            tombstoneDocumentEverywhere(doc, deleteFromDrive = false)
            return
        }
        localDocMutex.withLock {
            val current = documentDao.getById(doc.id)?.toDomain() ?: doc
            current.localFilePath?.let { path ->
                runCatching { File(path).delete() }
            }
            current.thumbnailPath?.let { thumb ->
                runCatching { File(thumb).delete() }
            }
            documentDao.upsert(
                current.copy(
                    localFilePath = null,
                    thumbnailPath = null,
                    downloadState = DownloadState.CLOUD_ONLY
                ).toEntity()
            )
            markDocLocallyHidden(current.userId, current.id)
        }
    }

    suspend fun removeDocumentFromAppEverywhere(doc: PdfDoc) {
        // Clears offline copies on all devices and hides from app across all devices, keeping the Google Drive copy intact.
        tombstoneDocumentEverywhere(doc, deleteFromDrive = false)
    }

    private suspend fun tombstoneDocumentEverywhere(doc: PdfDoc, deleteFromDrive: Boolean) {
        val tomb = localDocMutex.withLock {
            val current = documentDao.getById(doc.id)?.toDomain() ?: doc
            current.localFilePath?.let { path -> runCatching { File(path).delete() } }
            current.thumbnailPath?.let { thumb -> runCatching { File(thumb).delete() } }
            unmarkDocLocallyHidden(current.userId, current.id)
            val t = current.copy(
                deleted = true,
                syncPaused = false,
                driveFileId = if (deleteFromDrive) null else current.driveFileId,
                localFilePath = null,
                thumbnailPath = null,
                thumbnailBase64 = null,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            if (deleteFromDrive && !current.driveFileId.isNullOrBlank()) {
                localDeletePrefs.edit().putString(pendingDriveDeleteKey(t.id), current.driveFileId).apply()
            }
            documentDao.upsert(t.toEntity())
            val op = if (deleteFromDrive) SyncOperation.DELETE else SyncOperation.REMOVE_FROM_APP
            enqueueOutbox(t.userId, SyncEntityType.DOCUMENT, t.id, t.id, op)
            t
        }
        scheduleSyncFlush(tomb.userId, tomb.id)
    }

    suspend fun deleteDocumentFromDevice(doc: PdfDoc): SourceDeleteResult {
        val (sourceUri, isLocalOnly) = localDocMutex.withLock {
            val current = documentDao.getById(doc.id)?.toDomain() ?: doc
            current.sourceUri to current.driveFileId.isNullOrBlank()
        }
        if (isLocalOnly) {
            tombstoneDocumentEverywhere(doc, deleteFromDrive = false)
        } else {
            removeDocumentFromAppLocally(doc)
        }
        return sourceDeleteHandler(sourceUri)
    }

    suspend fun deleteDocumentEverywhereWithSource(doc: PdfDoc): SourceDeleteResult {
        val sourceUri = localDocMutex.withLock {
            (documentDao.getById(doc.id)?.toDomain() ?: doc).sourceUri
        }
        tombstoneDocumentEverywhere(doc, deleteFromDrive = true)
        return sourceDeleteHandler(sourceUri)
    }

    suspend fun deleteDocumentLocally(doc: PdfDoc) {
        removeDocumentFromAppLocally(doc)
    }

    suspend fun deleteDocument(doc: PdfDoc) {
        tombstoneDocumentEverywhere(doc, deleteFromDrive = true)
    }

    suspend fun deleteDocumentFromDriveOnly(doc: PdfDoc) {
        val updated = localDocMutex.withLock {
            val current = documentDao.getById(doc.id)?.toDomain() ?: doc
            val driveId = current.driveFileId?.takeIf { it.isNotBlank() } ?: return@withLock null
            outboxDao.deleteForEntity(current.userId, SyncEntityType.DOCUMENT_BINARY, current.id)
            localDeletePrefs.edit().putString(pendingDriveDeleteKey(current.id), driveId).apply()
            val next = current.copy(
                driveFileId = null,
                downloadState = DownloadState.LOCAL_ONLY,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(next.toEntity())
            enqueueOutbox(next.userId, SyncEntityType.DOCUMENT, next.id, next.id, SyncOperation.DELETE_DRIVE_ONLY)
            next
        } ?: return
        scheduleSyncFlush(updated.userId, updated.id)
    }

    suspend fun updateReadingProgress(
        docId: String,
        lastReadPage: Int,
        lastZoomScale: Float,
        scrollMode: ScrollMode,
        rotationDegrees: Int
    ) {
        val syncTarget = localDocMutex.withLock {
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
                hasOpened = true,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(updated.toEntity())
            enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
            updated
        }
        scheduleDebouncedSyncFlush(syncTarget.userId, delayMs = 900L, docId = syncTarget.id)
    }

    suspend fun updatePageProgressOnly(docId: String, lastReadPage: Int) {
        val syncTarget = localDocMutex.withLock {
            val current = documentDao.getById(docId)?.toDomain() ?: return
            val clampedPage = lastReadPage.coerceAtLeast(0)
            if (current.lastReadPage == clampedPage && current.hasOpened) {
                return
            }
            if (current.syncPaused) {
                documentDao.upsert(
                    current.copy(
                        lastReadPage = clampedPage,
                        hasOpened = true
                    ).toEntity()
                )
                return
            }
            val updated = current.copy(
                lastReadPage = clampedPage,
                hasOpened = true,
                version = current.version + 1L,
                updatedAtClientMs = System.currentTimeMillis(),
                updatedByDeviceId = currentDeviceId
            )
            documentDao.upsert(updated.toEntity())
            enqueueOutbox(updated.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
            updated
        }
        scheduleDebouncedSyncFlush(syncTarget.userId, delayMs = 900L, docId = syncTarget.id)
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
        val prepared = prepareAnnotationForLocalStorage(updated)
        annotationDao.upsert(prepared.toEntity())
        enqueueOutbox(prepared.userId, SyncEntityType.ANNOTATION, prepared.id, prepared.documentId, SyncOperation.UPSERT)
        scheduleDebouncedSyncFlush(prepared.userId, delayMs = 600L, docId = prepared.documentId)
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
        if (isSyncViewingSettingsEnabled(updated.userId)) {
            enqueueOutbox(updated.userId, SyncEntityType.PREFERENCES, updated.userId, null, SyncOperation.UPSERT)
            scheduleSyncFlush(updated.userId)
        }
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

        try {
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
                        hasOpened = true,
                        version = maxOf(latest.version, doc.version) + 1L,
                        updatedAtClientMs = System.currentTimeMillis(),
                        updatedByDeviceId = currentDeviceId
                    )
                    documentDao.upsert(updated.toEntity())
                    outboxDao.deleteForEntity(doc.userId, SyncEntityType.DOCUMENT_BINARY, doc.id)
                    val metaResult = runWithRemoteTimeout { remote.upsertDocument(updated) }
                    refreshDriveQuota()
                    if (metaResult.isFailure) {
                        enqueueOutbox(doc.userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
                        val err = metaResult.exceptionOrNull()
                        _lastError.value = err?.localizedMessage ?: "Metadata sync failed"
                        _syncPhase.value = if (isTransientNetworkOfflineError(err)) SyncPhase.OFFLINE else SyncPhase.SYNC_FAILED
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
                        _lastError.value = null
                        _syncPhase.value = SyncPhase.SYNCED
                    } else if (isTransientNetworkOfflineError(err)) {
                        _lastError.value = null
                        _syncPhase.value = SyncPhase.OFFLINE
                    } else {
                        _lastError.value = err.localizedMessage ?: "Drive upload failed"
                        _syncPhase.value = SyncPhase.SYNC_FAILED
                    }
                    val latest = documentDao.getById(doc.id)?.toDomain() ?: doc
                    documentDao.upsert(latest.copy(downloadState = DownloadState.LOCAL_ONLY).toEntity())
                    Result.failure(err)
                }
            )
        } finally {
            settleSyncPhaseIfSyncing()
        }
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
            val currentDoc = documentDao.getById(doc.id)?.toDomain() ?: doc
            val thumbB64 = currentDoc.thumbnailBase64?.takeIf { it.isNotBlank() }
                ?: PdfDocumentManager.encodeThumbnailBase64(thumbPath)
            val refreshed = currentDoc.copy(
                localFilePath = destFile.absolutePath,
                thumbnailPath = thumbPath ?: currentDoc.thumbnailPath,
                thumbnailBase64 = thumbB64,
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

            backfillLocalThumbnails(userId)
            if (driveAuthorizedNow) {
                migrateLegacyStickyImagesToDrive(userId)
            }

            // 1. Push all queued local outbox items (skipping paused PDFs, except pause-state toggles)
            val syncViewing = isSyncViewingSettingsEnabled(userId)
            val pending = outboxDao.getPendingForUser(userId)
            for (op in pending) {
                if (op.entityType == SyncEntityType.PREFERENCES && !syncViewing) {
                    outboxDao.deleteByOpId(op.opId)
                    continue
                }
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
                if (op.entityType == SyncEntityType.ANNOTATION && !_driveAuthorized.value) {
                    val annPending = annotationDao.getById(op.entityId)?.toDomain()
                    if (annPending != null && !annPending.deleted &&
                        annPending.payload.images.any { !it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) }
                    ) {
                        continue
                    }
                }
                val pushResult = pushOutboxOperation(userId, op)
                if (pushResult.isSuccess) {
                    outboxDao.deleteByOpId(op.opId)
                } else {
                    val err = pushResult.exceptionOrNull()
                    if (err is CancellationException && err !is TimeoutCancellationException) throw err
                    if (err is DriveAuthRequiredException) {
                        _driveAuthorized.value = false
                    } else {
                        outboxDao.recordFailure(op.opId, err?.message)
                        anyError = err
                    }
                }
            }

            // 2. Pull remote collections and merge cleanly into Room
            runWithRemoteTimeout { remote.fetchAllFolders(userId) }.onSuccess { remoteFolders ->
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
            }.onFailure { if (it is CancellationException && it !is TimeoutCancellationException) throw it; anyError = anyError ?: it }

            runWithRemoteTimeout { remote.fetchAllDocuments(userId) }.onSuccess { remoteDocs ->
                val remoteDocIds = remoteDocs.map { it.id }.toSet()
                for (rd in remoteDocs) {
                    val resolved = localDocMutex.withLock {
                        val local = documentDao.getById(rd.id)?.toDomain()
                        if (local?.syncPaused == true) {
                            val remoteResumed = !rd.syncPaused &&
                                (rd.version > local.version ||
                                    (rd.version == local.version && rd.updatedAtClientMs > local.updatedAtClientMs))
                            if (!remoteResumed) return@withLock null
                        }
                        val hasPending = outboxDao.hasPending(userId, SyncEntityType.DOCUMENT, rd.id)
                        val rRaw = ConflictResolver.resolveDocument(local, rd, hasPending)
                        val r = if (!isSyncViewingSettingsEnabled(userId)) {
                            rRaw.copy(
                                scrollMode = local?.scrollMode ?: prefs.defaultScrollMode,
                                lastZoomScale = local?.lastZoomScale ?: 1.0f,
                                rotationDegrees = local?.rotationDegrees ?: 0
                            )
                        } else {
                            rRaw
                        }
                        if (r.deleted) {
                            local?.localFilePath?.let { runCatching { File(it).delete() } }
                            local?.thumbnailPath?.let { runCatching { File(it).delete() } }
                        }
                        documentDao.upsert(r.toEntity())
                        r
                    } ?: continue
                    if (!resolved.deleted && !resolved.syncPaused) {
                        withTimeoutOrNull(20_000L) { pullDocumentDetails(userId, resolved.id) }
                    }
                }
                // Re-push any non-paused opened/Drive-backed local non-deleted docs & their notes missing from Firestore
                for (ld in documentDao.getAllForUser(userId)) {
                    if (!ld.deleted && !ld.syncPaused && (ld.hasOpened || !ld.driveFileId.isNullOrBlank()) && ld.id !in remoteDocIds) {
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
                                if (pushAnnotationWithDriveImages(la.toDomain()).isSuccess) {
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
            }.onFailure { if (it is CancellationException && it !is TimeoutCancellationException) throw it; anyError = anyError ?: it }

            // Pull reading preferences snapshot when viewing-settings sync is enabled
            if (isSyncViewingSettingsEnabled(userId)) {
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
            }

            // 3. Register / heartbeat this device in connected devices list
            val now = System.currentTimeMillis()
            runWithRemoteTimeout {
                remote.registerDevice(
                    ConnectedDevice(
                        id = currentDeviceId,
                        userId = userId,
                        deviceName = deviceIdentity.deviceName,
                        platform = "Android",
                        lastSyncMs = now
                    )
                )
            }.onFailure {
                if (it is CancellationException && it !is TimeoutCancellationException) throw it
                anyError = anyError ?: it
            }

            if (_driveAuthorized.value) {
                ensureAllMissingStickyImagesDownloaded(userId)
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
                    val waitingForDriveImages = op.entityType == SyncEntityType.ANNOTATION && !_driveAuthorized.value &&
                        (annotationDao.getById(op.entityId)?.toDomain()?.let { a ->
                            !a.deleted && a.payload.images.any { !it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) }
                        } == true)
                    !paused && (op.entityType != SyncEntityType.DOCUMENT_BINARY || _driveAuthorized.value) && !waitingForDriveImages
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
        } finally {
            settleSyncPhaseIfSyncing()
        }
    }

    private suspend fun backfillLocalThumbnails(userId: String) {
        val docs = documentDao.getAllForUser(userId)
        for (entity in docs) {
            if (entity.deleted || entity.syncPaused || !entity.thumbnailBase64.isNullOrBlank()) continue
            if (!entity.hasOpened && entity.driveFileId.isNullOrBlank()) continue
            val thumbPath = entity.thumbnailPath?.takeIf { File(it).exists() }
                ?: entity.localFilePath?.takeIf { File(it).exists() }?.let { localPath ->
                    thumbnailGenerator(File(localPath), entity.id)
                }
            val b64 = PdfDocumentManager.encodeThumbnailBase64(thumbPath) ?: continue
            localDocMutex.withLock {
                val latest = documentDao.getById(entity.id) ?: return@withLock
                if (latest.deleted || latest.syncPaused || !latest.thumbnailBase64.isNullOrBlank()) return@withLock
                val updated = latest.toDomain().copy(
                    thumbnailPath = thumbPath ?: latest.thumbnailPath,
                    thumbnailBase64 = b64,
                    version = latest.version + 1L,
                    updatedAtClientMs = System.currentTimeMillis(),
                    updatedByDeviceId = currentDeviceId
                )
                documentDao.upsert(updated.toEntity())
                enqueueOutbox(userId, SyncEntityType.DOCUMENT, updated.id, updated.id, SyncOperation.UPSERT)
            }
        }
    }

    internal suspend fun pullDocumentDetails(userId: String, docId: String) {
        remote.fetchAnnotationsForDocument(userId, docId).onSuccess { list ->
            mergeRemoteAnnotations(userId, docId, list)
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
                val pendingDriveId = localDeletePrefs.getString(pendingDriveDeleteKey(doc.id), null)
                val isDriveOnlyDelete = op.operation == SyncOperation.DELETE_DRIVE_ONLY ||
                    (!doc.deleted && doc.driveFileId.isNullOrBlank() && !pendingDriveId.isNullOrBlank())
                val isFullDelete = doc.deleted && op.operation == SyncOperation.DELETE
                val driveIdToDelete = pendingDriveId ?: doc.driveFileId
                if ((isFullDelete || isDriveOnlyDelete) && !driveIdToDelete.isNullOrBlank()) {
                    val canUseDrive = _driveAuthorized.value || fileStorage.isAuthorized()
                    if (canUseDrive) {
                        _driveAuthorized.value = true
                        val delRes = fileStorage.deletePdf(driveIdToDelete)
                        if (delRes.isSuccess) {
                            localDeletePrefs.edit().remove(pendingDriveDeleteKey(doc.id)).apply()
                        } else {
                            if (delRes.exceptionOrNull() is DriveAuthRequiredException) {
                                _driveAuthorized.value = false
                            }
                            if (isDriveOnlyDelete) return delRes
                        }
                    } else if (isDriveOnlyDelete) {
                        return Result.failure(DriveAuthRequiredException("Google Drive authorization required to delete from Drive."))
                    }
                }
                val clearRemoteDriveId = doc.driveFileId.isNullOrBlank() && (doc.deleted || isDriveOnlyDelete)
                remote.upsertDocument(doc, clearDriveFileId = clearRemoteDriveId)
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
                pushAnnotationWithDriveImages(ann)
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

    private fun prepareAnnotationForLocalStorage(ann: PdfAnnotation): PdfAnnotation {
        val imgs = ann.payload.images
        if (imgs.isEmpty()) return ann
        val refs = imgs.map { PdfDocumentManager.persistStickyImageToFile(appContext, it) }
        return if (refs == imgs) ann else ann.copy(payload = ann.payload.copy(images = refs))
    }

    private fun chunkCountPrefsKey(annId: String): String = "img_chunks_$annId"

    private fun pendingDriveDeleteKey(docId: String): String = "pending_drive_del_$docId"

    private suspend fun cleanupLegacyFirestoreImageChunks(ann: PdfAnnotation, prevChunkCount: Int) {
        if (prevChunkCount <= 0) return
        for (idx in 1..prevChunkCount) {
            remote.upsertAnnotation(
                PdfAnnotation(
                    id = "${ann.id}_ic_$idx",
                    documentId = ann.documentId,
                    userId = ann.userId,
                    pageIndex = ann.pageIndex,
                    type = AnnotationType.STICKY_NOTE,
                    colorArgb = ann.colorArgb,
                    strokeWidthNorm = 0f,
                    opacity = 0f,
                    payload = com.example.model.AnnotationPayload(),
                    anchorText = "$IMAGE_CHUNK_PREFIX${ann.id}:$idx:0:${ann.version}",
                    version = ann.version + 1L,
                    updatedAtClientMs = ann.updatedAtClientMs,
                    updatedByDeviceId = ann.updatedByDeviceId,
                    deleted = true
                )
            )
        }
        localDeletePrefs.edit().remove(chunkCountPrefsKey(ann.id)).apply()
    }

    private suspend fun pushAnnotationWithDriveImages(ann: PdfAnnotation): Result<Unit> {
        val prevChunkCount = localDeletePrefs.getInt(chunkCountPrefsKey(ann.id), 0)

        if (ann.deleted || ann.payload.images.isEmpty()) {
            val baseAnn = ann.copy(payload = ann.payload.copy(images = emptyList()))
            val mainRes = remote.upsertAnnotation(baseAnn)
            if (mainRes.isFailure) return mainRes
            cleanupLegacyFirestoreImageChunks(ann, prevChunkCount)
            return Result.success(Unit)
        }

        val needsDriveUpload = ann.payload.images.any { !it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) }
        if (needsDriveUpload && !_driveAuthorized.value && !fileStorage.isAuthorized()) {
            _driveAuthorized.value = false
            return Result.failure(DriveAuthRequiredException("Connect Google Drive to sync sticky note images."))
        }

        val driveRefs = mutableListOf<String>()
        for (entry in ann.payload.images) {
            if (entry.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX)) {
                driveRefs += entry
                continue
            }
            val (localFile, sha256) = PdfDocumentManager.ensureLocalStickyImageFile(appContext, entry)
                ?: return Result.failure(IOException("Sticky note image file is missing on this device."))
            val uploadRes = fileStorage.uploadStickyImage(
                localFile = localFile,
                remoteName = "scholarink_img_$sha256.img",
                contentHash = sha256
            )
            if (uploadRes.isFailure) {
                val err = uploadRes.exceptionOrNull()
                if (err is DriveAuthRequiredException) {
                    _driveAuthorized.value = false
                }
                return Result.failure(err ?: IOException("Failed to upload sticky note image to Google Drive."))
            }
            val driveId = uploadRes.getOrThrow()
            driveRefs += PdfDocumentManager.formatDriveImageRef(driveId, "$sha256.img")
        }

        val remoteAnn = ann.copy(payload = ann.payload.copy(images = driveRefs))
        val mainRes = remote.upsertAnnotation(remoteAnn)
        if (mainRes.isFailure) return mainRes

        if (driveRefs != ann.payload.images) {
            val latestLocal = annotationDao.getById(ann.id)?.toDomain()
            if (latestLocal != null && !latestLocal.deleted && latestLocal.version <= ann.version) {
                annotationDao.upsert(latestLocal.copy(payload = remoteAnn.payload).toEntity())
            }
        }

        cleanupLegacyFirestoreImageChunks(ann, prevChunkCount)
        return Result.success(Unit)
    }

    private suspend fun downloadMissingStickyImages(entries: List<String>) {
        if (entries.isEmpty()) return
        val parsedMissing = entries.asSequence()
            .filter { it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) }
            .mapNotNull { entry ->
                val ref = PdfDocumentManager.parseDriveImageRef(entry) ?: return@mapNotNull null
                val dest = PdfDocumentManager.localStickyImageFile(appContext, entry) ?: return@mapNotNull null
                if (dest.exists() && dest.length() > 0L) return@mapNotNull null
                ref to dest
            }
            .distinctBy { it.first.driveFileId }
            .toList()
        if (parsedMissing.isEmpty()) return
        if (!connectivityObserver.readCurrentState().isOnline) return
        if (!_driveAuthorized.value && !fileStorage.isAuthorized()) {
            _driveAuthorized.value = false
            return
        }

        var downloadedAny = false
        for ((ref, destFile) in parsedMissing) {
            val res = fileStorage.downloadStickyImage(ref.driveFileId, destFile)
            if (res.isSuccess) {
                downloadedAny = true
            } else if (res.exceptionOrNull() is DriveAuthRequiredException) {
                _driveAuthorized.value = false
                break
            }
        }
        if (downloadedAny) {
            _driveAuthorized.value = true
            _stickyImageVersion.value = _stickyImageVersion.value + 1
        }
    }

    private data class ParsedImageChunk(
        val parentId: String,
        val index: Int,
        val totalOverflow: Int,
        val parentVersion: Long,
        val ann: PdfAnnotation
    )

    private fun parseImageChunk(ann: PdfAnnotation): ParsedImageChunk? {
        val anchor = ann.anchorText ?: return null
        if (!anchor.startsWith(IMAGE_CHUNK_PREFIX)) return null
        val parts = anchor.removePrefix(IMAGE_CHUNK_PREFIX).split(':')
        if (parts.size < 4) return null
        val parentId = parts[0]
        val index = parts[1].toIntOrNull() ?: return null
        val total = parts[2].toIntOrNull() ?: return null
        val version = parts[3].toLongOrNull() ?: return null
        return ParsedImageChunk(parentId, index, total, version, ann)
    }

    private fun unpackImagesFromWire(wireEntries: List<String>): List<String> {
        if (wireEntries.none { it.startsWith(IMAGE_PART_PREFIX) }) return wireEntries
        val ordered = mutableListOf<Pair<Int, String>>()
        data class PartBucket(val firstPos: Int, val total: Int, val parts: MutableMap<Int, String> = mutableMapOf())
        val buckets = mutableMapOf<String, PartBucket>()
        wireEntries.forEachIndexed { pos, entry ->
            if (!entry.startsWith(IMAGE_PART_PREFIX)) {
                ordered.add(pos to entry)
            } else {
                val rest = entry.removePrefix(IMAGE_PART_PREFIX)
                val c1 = rest.indexOf(':')
                val c2 = if (c1 > 0) rest.indexOf(':', c1 + 1) else -1
                val c3 = if (c2 > 0) rest.indexOf(':', c2 + 1) else -1
                if (c1 > 0 && c2 > c1 && c3 > c2) {
                    val key = rest.substring(0, c1)
                    val partIdx = rest.substring(c1 + 1, c2).toIntOrNull()
                    val total = rest.substring(c2 + 1, c3).toIntOrNull()
                    val slice = rest.substring(c3 + 1)
                    if (partIdx != null && total != null && total > 0 && partIdx in 0 until total) {
                        val bucket = buckets.getOrPut(key) { PartBucket(pos, total) }
                        bucket.parts[partIdx] = slice
                    }
                }
            }
        }
        for ((_, bucket) in buckets) {
            if (bucket.parts.size == bucket.total) {
                val joined = buildString {
                    for (i in 0 until bucket.total) {
                        append(bucket.parts[i].orEmpty())
                    }
                }
                ordered.add(bucket.firstPos to joined)
            }
        }
        return ordered.sortedBy { it.first }.map { it.second }
    }

    private suspend fun mergeRemoteAnnotations(userId: String, docId: String, remoteList: List<PdfAnnotation>) {
        val chunksByParent = mutableMapOf<String, MutableList<ParsedImageChunk>>()
        val regularDocs = mutableListOf<PdfAnnotation>()
        for (ra in remoteList) {
            val parsed = parseImageChunk(ra)
            if (parsed != null) {
                if (!ra.deleted) {
                    chunksByParent.getOrPut(parsed.parentId) { mutableListOf() }.add(parsed)
                }
            } else {
                regularDocs.add(ra)
            }
        }

        val driveRefsToDownload = mutableListOf<String>()
        for (rawRemote in regularDocs) {
            val rawChunks = chunksByParent[rawRemote.id].orEmpty()
            val mergedRemote = if (!rawRemote.deleted && (rawChunks.isNotEmpty() || rawRemote.payload.images.any { it.startsWith(IMAGE_PART_PREFIX) })) {
                val activeChunks = if (rawChunks.isNotEmpty()) {
                    val matchingVersion = rawChunks.filter { it.parentVersion == rawRemote.version }
                    (matchingVersion.ifEmpty {
                        val latestVer = rawChunks.maxOf { it.parentVersion }
                        rawChunks.filter { it.parentVersion == latestVer }
                    }).sortedBy { it.index }
                } else {
                    emptyList()
                }
                val combinedWire = rawRemote.payload.images + activeChunks.flatMap { it.ann.payload.images }
                val reassembledImages = unpackImagesFromWire(combinedWire)
                localDeletePrefs.edit().putInt(chunkCountPrefsKey(rawRemote.id), activeChunks.size).apply()
                prepareAnnotationForLocalStorage(rawRemote.copy(payload = rawRemote.payload.copy(images = reassembledImages)))
            } else {
                prepareAnnotationForLocalStorage(rawRemote)
            }

            if (!mergedRemote.deleted) {
                driveRefsToDownload += mergedRemote.payload.images.filter {
                    it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX)
                }
            }

            val local = annotationDao.getById(mergedRemote.id)?.toDomain()
            val pending = outboxDao.hasPending(userId, SyncEntityType.ANNOTATION, mergedRemote.id)
            when (val outcome = ConflictResolver.resolveAnnotation(local, mergedRemote, pending, currentDeviceId)) {
                is AnnotationMergeOutcome.KeepLocal -> {
                    // Preserve newly resolved image refs when parent annotation version matches
                    val keepAnn = if (!pending && local != null && local.version == mergedRemote.version &&
                        (mergedRemote.payload.images.size > local.payload.images.size ||
                            (mergedRemote.payload.images.isNotEmpty() && mergedRemote.payload.images != local.payload.images))
                    ) {
                        mergedRemote
                    } else {
                        outcome.annotation
                    }
                    annotationDao.upsert(prepareAnnotationForLocalStorage(keepAnn).toEntity())
                }
                is AnnotationMergeOutcome.TakeRemote ->
                    annotationDao.upsert(prepareAnnotationForLocalStorage(outcome.annotation).toEntity())
                is AnnotationMergeOutcome.MergedWithConflictCopy -> {
                    annotationDao.upsert(prepareAnnotationForLocalStorage(outcome.primary).toEntity())
                    annotationDao.upsert(prepareAnnotationForLocalStorage(outcome.conflictCopy).toEntity())
                    enqueueOutbox(userId, SyncEntityType.ANNOTATION, outcome.conflictCopy.id, docId, SyncOperation.UPSERT)
                }
            }
        }
        downloadMissingStickyImages(driveRefsToDownload)
    }

    private companion object {
        const val TAG = "SyncCoordinator"
        const val IMAGE_CHUNK_PREFIX = "__scholar_img_chunk__:"
        const val IMAGE_PART_PREFIX = "__imgpart__:"
    }
}
