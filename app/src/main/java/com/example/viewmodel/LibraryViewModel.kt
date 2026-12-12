package com.example.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.remote.DriveAuthRequiredException
import com.example.data.sync.ImportPdfOutcome
import com.example.data.sync.SyncCoordinator
import com.example.model.ConnectedDevice
import com.example.model.DownloadState
import com.example.model.Folder
import com.example.model.PdfDoc
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode
import com.example.model.SyncStatusUi
import com.example.pdf.DeviceLocalPdf
import com.example.pdf.PdfDocumentManager
import com.example.pdf.SourceDeleteResult
import com.example.ui.theme.ScholarAppTheme
import com.example.ui.theme.ThemeAppearanceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibrarySortOption(val label: String) {
    LAST_READ("Recent"),
    TITLE("Title"),
    PAGE_COUNT("Length")
}

enum class LibraryFilterOption(val label: String) {
    ALL("All"),
    LOCAL_UNUPLOADED("Local Only"),
    FAVORITES("Favorites"),
    LOCAL_FILES("Local Files"),
    UNSYNCED("Unsynced"),
    OTHER_DEVICES("Other Devices"),
    OFFLINE_READY("Offline Ready"),
    CLOUD_ONLY("Cloud Only"),
    ANNOTATED("Annotated")
}

data class FolderStats(
    val directFileCount: Int = 0,
    val totalFileCount: Int = 0,
    val directSubfolderCount: Int = 0,
    val totalSubfolderCount: Int = 0,
    val totalSizeBytes: Long = 0L,
    val offlineReadyCount: Int = 0,
    val cloudSyncedCount: Int = 0,
    val totalAnnotationCount: Int = 0
)

data class LibraryUiState(
    val currentFolderId: String? = null,
    val breadcrumbs: List<Folder> = emptyList(),
    val childFolders: List<Folder> = emptyList(),
    val allFolders: List<Folder> = emptyList(),
    val folderStats: Map<String, FolderStats> = emptyMap(),
    val documents: List<PdfDoc> = emptyList(),
    val deviceLocalPdfs: List<DeviceLocalPdf> = emptyList(),
    val linkedLocalFolders: List<Pair<String, String>> = emptyList(),
    val isScanningLocalFiles: Boolean = false,
    val annotationCounts: Map<String, Int> = emptyMap(),
    val unsyncedDocIds: Set<String> = emptySet(),
    val locallyHiddenDocIds: Set<String> = emptySet(),
    val searchQuery: String = "",
    val sortOption: LibrarySortOption = LibrarySortOption.LAST_READ,
    val filterOption: LibraryFilterOption = LibraryFilterOption.ALL,
    val syncStatus: SyncStatusUi = SyncStatusUi(),
    val preferences: ReadingPreferences = ReadingPreferences(""),
    val appTheme: ScholarAppTheme = ScholarAppTheme.RETRO_AMBER_SLATE,
    val themeAppearance: ThemeAppearanceMode = ThemeAppearanceMode.AUTO,
    val syncViewingSettings: Boolean = false,
    val connectedDevices: List<ConnectedDevice> = emptyList(),
    val isImporting: Boolean = false,
    val openingDocId: String? = null
)

sealed interface DriveAuthRequest {
    data class Upload(val doc: PdfDoc) : DriveAuthRequest
    data class Open(val doc: PdfDoc, val onReadyToOpen: (String) -> Unit) : DriveAuthRequest
}

class LibraryViewModel(
    private val userId: String,
    private val syncCoordinator: SyncCoordinator,
    private val pdfManager: PdfDocumentManager
) : ViewModel() {

    private val currentFolderId = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private val sortOption = MutableStateFlow(LibrarySortOption.LAST_READ)
    private val filterOption = MutableStateFlow(LibraryFilterOption.ALL)
    private val isImporting = MutableStateFlow(false)
    private val openingDocId = MutableStateFlow<String?>(null)
    private val deviceLocalPdfs = MutableStateFlow<List<DeviceLocalPdf>>(emptyList())
    private val linkedLocalFolders = MutableStateFlow(pdfManager.getLinkedLocalFolders())
    private val isScanningLocalFiles = MutableStateFlow(false)
    private var localScanJob: Job? = null
    private var localScanSeq: Long = 0L

    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _driveAuthRequests = MutableSharedFlow<DriveAuthRequest>(extraBufferCapacity = 1)
    val driveAuthRequests: SharedFlow<DriveAuthRequest> = _driveAuthRequests.asSharedFlow()

    private val annotationCountsFlow = syncCoordinator.observeAllActiveAnnotations(userId)
        .map { list -> list.groupingBy { it.documentId }.eachCount() }

    private data class FilterTuple(
        val folderId: String?,
        val query: String,
        val sort: LibrarySortOption,
        val filter: LibraryFilterOption,
        val importing: Boolean,
        val openingId: String?
    )

    private data class LocalScanSnapshot(
        val pdfs: List<DeviceLocalPdf>,
        val folders: List<Pair<String, String>>,
        val scanning: Boolean,
        val syncViewing: Boolean,
        val appTheme: ScholarAppTheme,
        val themeAppearance: ThemeAppearanceMode
    )

    private val filterTupleFlow = combine(
        currentFolderId,
        searchQuery,
        sortOption,
        filterOption,
        isImporting
    ) { fId, q, sort, filt, imp ->
        FilterTuple(fId, q, sort, filt, imp, null)
    }.combine(openingDocId) { tuple, openId ->
        tuple.copy(openingId = openId)
    }

    private val themeConfigFlow = combine(
        pdfManager.appTheme,
        pdfManager.themeAppearance
    ) { theme, appearance -> theme to appearance }

    private val localScanSnapshotFlow = combine(
        deviceLocalPdfs,
        linkedLocalFolders,
        isScanningLocalFiles,
        syncCoordinator.observeSyncViewingSettings(userId),
        themeConfigFlow
    ) { pdfs, folders, scanning, syncViewing, themeCfg ->
        LocalScanSnapshot(
            pdfs = pdfs,
            folders = folders,
            scanning = scanning,
            syncViewing = syncViewing,
            appTheme = themeCfg.first,
            themeAppearance = themeCfg.second
        )
    }

    init {
        refreshDeviceLocalPdfs()
    }

    private val cloudMetaFlow = combine(
        syncCoordinator.observeAllCloudBackedDocuments(userId),
        syncCoordinator.observeLocallyHiddenDocumentIds(userId)
    ) { cloudDocs, hiddenIds -> cloudDocs to hiddenIds }

    val uiState: StateFlow<LibraryUiState> = combine(
        syncCoordinator.observeFolders(userId),
        syncCoordinator.observeDocuments(userId),
        annotationCountsFlow,
        syncCoordinator.syncStatus,
        syncCoordinator.observePreferences(userId),
        syncCoordinator.observeConnectedDevices(userId),
        filterTupleFlow,
        syncCoordinator.observePendingDocumentIds(userId),
        localScanSnapshotFlow,
        cloudMetaFlow
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val allFolders = arr[0] as List<Folder>
        @Suppress("UNCHECKED_CAST")
        val allDocs = arr[1] as List<PdfDoc>
        @Suppress("UNCHECKED_CAST")
        val counts = arr[2] as Map<String, Int>
        val syncStatus = arr[3] as SyncStatusUi
        val prefs = arr[4] as ReadingPreferences
        @Suppress("UNCHECKED_CAST")
        val devices = arr[5] as List<ConnectedDevice>
        val filters = arr[6] as FilterTuple
        @Suppress("UNCHECKED_CAST")
        val pendingDocIds = arr[7] as Set<String>
        val localSnapshot = arr[8] as LocalScanSnapshot
        @Suppress("UNCHECKED_CAST")
        val cloudMeta = arr[9] as Pair<List<PdfDoc>, Set<String>>
        val allCloudDocs = cloudMeta.first
        val locallyHiddenDocIds = cloudMeta.second

        val folderMap = allFolders.associateBy { it.id }
        val folderStats = computeFolderStats(allFolders, allDocs, counts)
        val breadcrumbs = buildBreadcrumbs(filters.folderId, folderMap)
        val trimmedQ = filters.query.trim()

        val childFolders = when {
            filters.filter != LibraryFilterOption.ALL -> emptyList()
            trimmedQ.isBlank() -> allFolders.filter { it.parentFolderId == filters.folderId }
            else -> allFolders.filter { it.name.contains(trimmedQ, ignoreCase = true) }
        }

        val unsyncedIds = allDocs
            .filter { doc ->
                !doc.isRemoteUnuploaded() && !doc.isUnopenedLocalOnly() && (
                    doc.id in pendingDocIds ||
                        doc.syncPaused ||
                        doc.downloadState == DownloadState.SYNC_ERROR
                    )
            }
            .map { it.id }
            .toSet()

        val sourceDocs = if (filters.filter == LibraryFilterOption.CLOUD_ONLY) allCloudDocs else allDocs

        val visibleDocs = sourceDocs
            .filter { doc ->
                if (trimmedQ.isBlank()) {
                    if (filters.filter == LibraryFilterOption.CLOUD_ONLY ||
                        filters.filter == LibraryFilterOption.LOCAL_FILES
                    ) {
                        true
                    } else if (filters.filter == LibraryFilterOption.ALL ||
                        filters.filter == LibraryFilterOption.OFFLINE_READY ||
                        filters.filter == LibraryFilterOption.ANNOTATED
                    ) {
                        doc.folderId == filters.folderId
                    } else {
                        filters.folderId == null || doc.folderId == filters.folderId
                    }
                } else {
                    doc.title.contains(trimmedQ, ignoreCase = true)
                }
            }
            .filter { doc ->
                when (filters.filter) {
                    LibraryFilterOption.ALL -> !doc.isRemoteUnuploaded() && !doc.isUnopenedLocalOnly()
                    LibraryFilterOption.LOCAL_FILES -> false
                    LibraryFilterOption.FAVORITES -> doc.favorite && !doc.isRemoteUnuploaded() && !doc.isUnopenedLocalOnly()
                    LibraryFilterOption.LOCAL_UNUPLOADED -> !doc.localFilePath.isNullOrBlank() && doc.driveFileId.isNullOrBlank() && !doc.isUnopenedLocalOnly()
                    LibraryFilterOption.UNSYNCED -> doc.id in unsyncedIds
                    LibraryFilterOption.OTHER_DEVICES -> doc.isRemoteUnuploaded()
                    LibraryFilterOption.OFFLINE_READY -> !doc.localFilePath.isNullOrBlank() && !doc.isUnopenedLocalOnly()
                    LibraryFilterOption.CLOUD_ONLY -> !doc.driveFileId.isNullOrBlank()
                    LibraryFilterOption.ANNOTATED -> (counts[doc.id] ?: 0) > 0 && !doc.isRemoteUnuploaded() && !doc.isUnopenedLocalOnly()
                }
            }
            .let { list ->
                when (filters.sort) {
                    LibrarySortOption.LAST_READ -> list.sortedByDescending { it.updatedAtClientMs }
                    LibrarySortOption.TITLE -> list.sortedBy { it.title.lowercase() }
                    LibrarySortOption.PAGE_COUNT -> list.sortedByDescending { it.pageCount }
                }
            }

        val existingLocalDocs = allDocs.filter { !it.localFilePath.isNullOrBlank() }
        val existingLocalKeys = existingLocalDocs
            .map { it.title.lowercase() to it.fileSizeBytes }
            .toSet()
        val existingLocalUris = existingLocalDocs
            .mapNotNull { it.sourceUri?.takeIf { u -> u.isNotBlank() } }
            .toSet()

        val visibleDevicePdfs = if (filters.filter == LibraryFilterOption.LOCAL_FILES) {
            localSnapshot.pdfs
                .filter { item ->
                    val matchesImportedBySize = item.fileSizeBytes > 0L &&
                        (item.title.lowercase() to item.fileSizeBytes) in existingLocalKeys
                    val keepInLocalFiles = item.fromLinkedFolder ||
                        (!matchesImportedBySize && item.uriString !in existingLocalUris)
                    val matchesSearch = trimmedQ.isBlank() || item.title.contains(trimmedQ, ignoreCase = true)
                    keepInLocalFiles && matchesSearch
                }
                .let { list ->
                    when (filters.sort) {
                        LibrarySortOption.TITLE -> list.sortedBy { it.title.lowercase() }
                        else -> list.sortedByDescending { it.modifiedMs }
                    }
                }
        } else {
            emptyList()
        }

        LibraryUiState(
            currentFolderId = filters.folderId,
            breadcrumbs = breadcrumbs,
            childFolders = childFolders,
            allFolders = allFolders,
            folderStats = folderStats,
            documents = visibleDocs,
            deviceLocalPdfs = visibleDevicePdfs,
            linkedLocalFolders = localSnapshot.folders,
            isScanningLocalFiles = localSnapshot.scanning,
            annotationCounts = counts,
            unsyncedDocIds = unsyncedIds,
            locallyHiddenDocIds = locallyHiddenDocIds,
            searchQuery = filters.query,
            sortOption = filters.sort,
            filterOption = filters.filter,
            syncStatus = syncStatus,
            preferences = prefs,
            appTheme = localSnapshot.appTheme,
            themeAppearance = localSnapshot.themeAppearance,
            syncViewingSettings = localSnapshot.syncViewing,
            connectedDevices = devices,
            isImporting = filters.importing,
            openingDocId = filters.openingId
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = LibraryUiState()
    )

    private fun PdfDoc.isRemoteUnuploaded(): Boolean =
        localFilePath.isNullOrBlank() && driveFileId.isNullOrBlank()

    private fun PdfDoc.isUnopenedLocalOnly(): Boolean =
        !hasOpened && driveFileId.isNullOrBlank() && !localFilePath.isNullOrBlank()

    private fun buildBreadcrumbs(folderId: String?, folderMap: Map<String, Folder>): List<Folder> {
        val chain = mutableListOf<Folder>()
        var cursor = folderId
        val visited = mutableSetOf<String>()
        while (cursor != null && visited.add(cursor)) {
            val folder = folderMap[cursor] ?: break
            chain.add(folder)
            cursor = folder.parentFolderId
        }
        return chain.reversed()
    }

    private fun computeFolderStats(
        allFolders: List<Folder>,
        allDocs: List<PdfDoc>,
        annotationCounts: Map<String, Int>
    ): Map<String, FolderStats> {
        if (allFolders.isEmpty()) return emptyMap()
        val countableDocs = allDocs.filter { !it.isRemoteUnuploaded() && !it.isUnopenedLocalOnly() }
        val docsByFolder = countableDocs.groupBy { it.folderId }
        val childrenByParent = allFolders.groupBy { it.parentFolderId }
        val memo = HashMap<String, FolderStats>(allFolders.size)

        fun compute(folderId: String, visiting: MutableSet<String>): FolderStats {
            memo[folderId]?.let { return it }
            if (!visiting.add(folderId)) return FolderStats()

            val directDocs = docsByFolder[folderId].orEmpty()
            val directChildren = childrenByParent[folderId].orEmpty()

            var totalFiles = directDocs.size
            var totalSubfolders = directChildren.size
            var totalSize = directDocs.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
            var offlineCount = directDocs.count { !it.localFilePath.isNullOrBlank() }
            var cloudCount = directDocs.count { !it.driveFileId.isNullOrBlank() }
            var totalAnns = directDocs.sumOf { annotationCounts[it.id] ?: 0 }

            for (child in directChildren) {
                val cs = compute(child.id, visiting)
                totalFiles += cs.totalFileCount
                totalSubfolders += cs.totalSubfolderCount
                totalSize += cs.totalSizeBytes
                offlineCount += cs.offlineReadyCount
                cloudCount += cs.cloudSyncedCount
                totalAnns += cs.totalAnnotationCount
            }

            visiting.remove(folderId)
            val stats = FolderStats(
                directFileCount = directDocs.size,
                totalFileCount = totalFiles,
                directSubfolderCount = directChildren.size,
                totalSubfolderCount = totalSubfolders,
                totalSizeBytes = totalSize,
                offlineReadyCount = offlineCount,
                cloudSyncedCount = cloudCount,
                totalAnnotationCount = totalAnns
            )
            memo[folderId] = stats
            return stats
        }

        val visiting = mutableSetOf<String>()
        for (folder in allFolders) {
            compute(folder.id, visiting)
        }
        return memo
    }

    fun openFolder(folderId: String?) {
        currentFolderId.value = folderId
    }

    fun navigateUpFolder(): Boolean {
        val curId = currentFolderId.value ?: return false
        val parent = uiState.value.allFolders.firstOrNull { it.id == curId }?.parentFolderId
        currentFolderId.value = parent
        return true
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun setSortOption(option: LibrarySortOption) {
        sortOption.value = option
    }

    fun setFilterOption(option: LibraryFilterOption) {
        filterOption.value = option
        if (option == LibraryFilterOption.LOCAL_FILES) {
            refreshDeviceLocalPdfs()
        }
    }

    fun refreshDeviceLocalPdfs() {
        localScanJob?.cancel()
        val token = ++localScanSeq
        isScanningLocalFiles.value = true
        linkedLocalFolders.value = pdfManager.getLinkedLocalFolders()
        localScanJob = viewModelScope.launch {
            try {
                deviceLocalPdfs.value = pdfManager.scanDeviceLocalPdfs()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep previously scanned results if a transient provider failure occurs
            } finally {
                if (localScanSeq == token) {
                    isScanningLocalFiles.value = false
                }
            }
        }
    }

    suspend fun loadLocalPdfThumbnail(uriString: String, existingPath: String?): String? {
        if (!existingPath.isNullOrBlank() && java.io.File(existingPath).exists()) {
            return existingPath
        }
        return pdfManager.getOrGenerateLocalThumbnail(uriString)
    }

    fun addLinkedLocalFolder(treeUri: Uri) {
        pdfManager.addLinkedLocalFolder(treeUri)
        linkedLocalFolders.value = pdfManager.getLinkedLocalFolders()
        refreshDeviceLocalPdfs()
    }

    fun removeLinkedLocalFolder(treeUriString: String) {
        pdfManager.removeLinkedLocalFolder(treeUriString)
        linkedLocalFolders.value = pdfManager.getLinkedLocalFolders()
        refreshDeviceLocalPdfs()
    }

    fun setAppTheme(theme: ScholarAppTheme) {
        pdfManager.setAppTheme(theme)
    }

    fun setThemeAppearance(mode: ThemeAppearanceMode) {
        pdfManager.setThemeAppearance(mode)
        when (mode) {
            ThemeAppearanceMode.LIGHT -> updatePreferences { it.copy(darkStudyTheme = false) }
            ThemeAppearanceMode.DARK -> updatePreferences { it.copy(darkStudyTheme = true) }
            ThemeAppearanceMode.AUTO -> updatePreferences { it.copy(darkStudyTheme = false) }
        }
    }

    fun setSyncViewingSettings(enabled: Boolean) {
        syncCoordinator.setSyncViewingSettings(userId, enabled)
        viewModelScope.launch {
            _events.emit(
                if (enabled) "Viewing settings sync enabled across devices"
                else "Viewing settings kept separate per device"
            )
        }
    }

    fun importPdf(uri: Uri) {
        importPdfs(listOf(uri))
    }

    fun importPdfs(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            isImporting.value = true
            val importedTitles = mutableListOf<String>()
            val dedupTitles = mutableListOf<String>()
            var failedCount = 0
            var lastErrorMsg: String? = null
            try {
                for (uri in uris) {
                    val imported = pdfManager.importFromUri(uri)
                    imported.fold(
                        onSuccess = { meta ->
                            when (val outcome = syncCoordinator.registerImportedPdf(
                                userId = userId,
                                title = meta.title,
                                contentHash = meta.contentHash,
                                fileSizeBytes = meta.fileSizeBytes,
                                pageCount = meta.pageCount,
                                localFile = meta.localFile,
                                thumbnailPath = meta.thumbnailPath,
                                folderId = currentFolderId.value,
                                thumbnailBase64 = meta.thumbnailBase64,
                                markOpened = true,
                                sourceUri = meta.sourceUri,
                                sourceLocation = meta.sourceLocation
                            )) {
                                is ImportPdfOutcome.Imported -> importedTitles += outcome.document.title
                                is ImportPdfOutcome.Deduplicated -> dedupTitles += outcome.existing.title
                                is ImportPdfOutcome.Error -> {
                                    failedCount++
                                    lastErrorMsg = outcome.message
                                }
                            }
                        },
                        onFailure = { err ->
                            failedCount++
                            lastErrorMsg = err.localizedMessage ?: "Failed to import PDF"
                        }
                    )
                }
            } finally {
                isImporting.value = false
            }

            if (importedTitles.isNotEmpty() || dedupTitles.isNotEmpty()) {
                refreshDeviceLocalPdfs()
            }

            val message = when {
                uris.size == 1 && importedTitles.size == 1 ->
                    "Imported \"${importedTitles.first()}\" (stored locally)"
                uris.size == 1 && dedupTitles.size == 1 ->
                    "Linked existing synced PDF \"${dedupTitles.first()}\""
                uris.size == 1 ->
                    lastErrorMsg ?: "Failed to import PDF"
                else -> buildString {
                    val parts = mutableListOf<String>()
                    if (importedTitles.isNotEmpty()) {
                        parts += "Imported ${importedTitles.size} PDF${if (importedTitles.size == 1) "" else "s"}"
                    }
                    if (dedupTitles.isNotEmpty()) {
                        parts += "${dedupTitles.size} already in library"
                    }
                    if (failedCount > 0) {
                        parts += "$failedCount failed"
                    }
                    append(parts.joinToString(" • ").ifBlank { lastErrorMsg ?: "Failed to import PDFs" })
                }
            }
            _events.emit(message)
        }
    }

    private suspend fun findExistingImportedMatch(item: DeviceLocalPdf): PdfDoc? {
        val docs = syncCoordinator.observeDocuments(userId).first()
        return docs.firstOrNull { doc ->
            !doc.localFilePath.isNullOrBlank() &&
                java.io.File(doc.localFilePath).exists() &&
                (
                    doc.sourceUri == item.uriString ||
                        (item.fileSizeBytes > 0L &&
                            doc.fileSizeBytes == item.fileSizeBytes &&
                            doc.title.equals(item.title, ignoreCase = true))
                    )
        }
    }

    fun openDeviceLocalPdf(item: DeviceLocalPdf, onReadyToOpen: (String) -> Unit) {
        viewModelScope.launch {
            val existingMatch = findExistingImportedMatch(item)
            if (existingMatch != null) {
                syncCoordinator.markDocumentOpened(existingMatch.id)
                onReadyToOpen(existingMatch.id)
                return@launch
            }
            isImporting.value = true
            val imported = pdfManager.importFromUri(Uri.parse(item.uriString))
            imported.fold(
                onSuccess = { meta ->
                    val outcome = syncCoordinator.registerImportedPdf(
                        userId = userId,
                        title = meta.title,
                        contentHash = meta.contentHash,
                        fileSizeBytes = meta.fileSizeBytes,
                        pageCount = meta.pageCount,
                        localFile = meta.localFile,
                        thumbnailPath = meta.thumbnailPath,
                        folderId = null,
                        thumbnailBase64 = meta.thumbnailBase64,
                        markOpened = true,
                        sourceUri = meta.sourceUri,
                        sourceLocation = meta.sourceLocation
                    )
                    isImporting.value = false
                    when (outcome) {
                        is ImportPdfOutcome.Imported -> {
                            refreshDeviceLocalPdfs()
                            onReadyToOpen(outcome.document.id)
                        }
                        is ImportPdfOutcome.Deduplicated -> {
                            refreshDeviceLocalPdfs()
                            onReadyToOpen(outcome.existing.id)
                        }
                        is ImportPdfOutcome.Error -> _events.emit(outcome.message)
                    }
                },
                onFailure = { err ->
                    isImporting.value = false
                    _events.emit(err.localizedMessage ?: "Unable to open local PDF")
                }
            )
        }
    }

    fun uploadDeviceLocalPdfToDrive(item: DeviceLocalPdf) {
        viewModelScope.launch {
            val existingMatch = findExistingImportedMatch(item)
            if (existingMatch != null) {
                uploadDocumentToDrive(existingMatch)
                return@launch
            }
            isImporting.value = true
            val imported = pdfManager.importFromUri(Uri.parse(item.uriString))
            imported.fold(
                onSuccess = { meta ->
                    val outcome = syncCoordinator.registerImportedPdf(
                        userId = userId,
                        title = meta.title,
                        contentHash = meta.contentHash,
                        fileSizeBytes = meta.fileSizeBytes,
                        pageCount = meta.pageCount,
                        localFile = meta.localFile,
                        thumbnailPath = meta.thumbnailPath,
                        folderId = null,
                        thumbnailBase64 = meta.thumbnailBase64,
                        markOpened = true,
                        sourceUri = meta.sourceUri,
                        sourceLocation = meta.sourceLocation
                    )
                    isImporting.value = false
                    val targetDoc = when (outcome) {
                        is ImportPdfOutcome.Imported -> outcome.document
                        is ImportPdfOutcome.Deduplicated -> outcome.existing
                        is ImportPdfOutcome.Error -> {
                            _events.emit(outcome.message)
                            return@fold
                        }
                    }
                    refreshDeviceLocalPdfs()
                    uploadDocumentToDrive(targetDoc)
                },
                onFailure = { err ->
                    isImporting.value = false
                    _events.emit(err.localizedMessage ?: "Failed to prepare PDF for Google Drive")
                }
            )
        }
    }

    fun createFolder(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            syncCoordinator.createFolder(userId, name, currentFolderId.value)
        }
    }

    fun renameFolder(folder: Folder, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            syncCoordinator.renameFolder(folder, newName)
        }
    }

    fun deleteFolder(folder: Folder) {
        viewModelScope.launch {
            syncCoordinator.deleteFolder(folder)
            if (currentFolderId.value == folder.id) {
                currentFolderId.value = folder.parentFolderId
            }
        }
    }

    fun renameDocument(doc: PdfDoc, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            syncCoordinator.renameDocument(doc, newTitle)
        }
    }

    fun moveDocument(doc: PdfDoc, targetFolderId: String?) {
        viewModelScope.launch {
            syncCoordinator.moveDocument(doc, targetFolderId)
        }
    }

    fun removeFromAppLocally(doc: PdfDoc) {
        if (doc.isRemoteUnuploaded()) return
        viewModelScope.launch {
            syncCoordinator.removeDocumentFromAppLocally(doc)
            refreshDeviceLocalPdfs()
            val msg = if (!doc.driveFileId.isNullOrBlank()) {
                "Removed \"${doc.title}\" from app and deleted local copy on this device (kept on other devices and Drive)"
            } else {
                "Removed \"${doc.title}\" from app (original file kept on device)"
            }
            _events.emit(msg)
        }
    }

    fun removeFromAppEverywhere(doc: PdfDoc) {
        if (doc.isRemoteUnuploaded()) return
        viewModelScope.launch {
            syncCoordinator.removeDocumentFromAppEverywhere(doc)
            refreshDeviceLocalPdfs()
            val msg = if (!doc.driveFileId.isNullOrBlank()) {
                "Removed \"${doc.title}\" and its offline copies from all devices (kept in Google Drive)"
            } else {
                "Removed \"${doc.title}\" from app (original file kept on device)"
            }
            _events.emit(msg)
        }
    }

    fun deleteDocumentLocally(doc: PdfDoc) {
        if (doc.isRemoteUnuploaded()) return
        viewModelScope.launch {
            val result = syncCoordinator.deleteDocumentFromDevice(doc)
            refreshDeviceLocalPdfs()
            val msg = when (result) {
                SourceDeleteResult.DELETED -> if (!doc.driveFileId.isNullOrBlank()) {
                    "Deleted \"${doc.title}\" from this device (kept on other devices and Drive)"
                } else {
                    "Deleted \"${doc.title}\" from this device and app"
                }
                SourceDeleteResult.NO_SOURCE_URI ->
                    "Removed \"${doc.title}\" from app. Original file path wasn't saved for this older import — delete it from your file manager if still present."
                SourceDeleteResult.PERMISSION_DENIED ->
                    "Removed \"${doc.title}\" from app, but Android blocked deleting the original file. Please delete it using your file manager."
            }
            _events.emit(msg)
        }
    }

    fun deleteDocumentFromDriveOnly(doc: PdfDoc) {
        if (doc.driveFileId.isNullOrBlank()) return
        viewModelScope.launch {
            syncCoordinator.deleteDocumentFromDriveOnly(doc)
            refreshDeviceLocalPdfs()
            _events.emit("Deleted \"${doc.title}\" from Google Drive (local copies kept)")
        }
    }

    fun deleteDocument(doc: PdfDoc) {
        if (doc.isRemoteUnuploaded()) return
        viewModelScope.launch {
            val isCloudSynced = !doc.driveFileId.isNullOrBlank()
            val result = if (isCloudSynced) {
                syncCoordinator.deleteDocumentEverywhereWithSource(doc)
            } else {
                syncCoordinator.deleteDocumentFromDevice(doc)
            }
            refreshDeviceLocalPdfs()
            val msg = when (result) {
                SourceDeleteResult.DELETED -> if (isCloudSynced) {
                    "Deleted \"${doc.title}\" from this device, other devices, and Google Drive"
                } else {
                    "Deleted \"${doc.title}\" from device storage"
                }
                SourceDeleteResult.NO_SOURCE_URI -> if (isCloudSynced) {
                    "Deleted \"${doc.title}\" from all devices and Drive. Original device path wasn't saved for this older import — delete it from your file manager if still present."
                } else {
                    "Removed \"${doc.title}\" from app. Original file path wasn't saved for this older import — delete it from your file manager if still present."
                }
                SourceDeleteResult.PERMISSION_DENIED -> if (isCloudSynced) {
                    "Deleted \"${doc.title}\" from all devices and Drive, but Android blocked deleting the original file from storage."
                } else {
                    "Removed \"${doc.title}\" from app, but Android blocked deleting the original file from storage."
                }
            }
            _events.emit(msg)
        }
    }

    fun deleteDeviceLocalPdf(item: DeviceLocalPdf) {
        viewModelScope.launch {
            val result = pdfManager.deleteSourceDocument(item.uriString)
            refreshDeviceLocalPdfs()
            val msg = when (result) {
                SourceDeleteResult.DELETED -> "Deleted \"${item.title}\" from device storage"
                SourceDeleteResult.NO_SOURCE_URI,
                SourceDeleteResult.PERMISSION_DENIED ->
                    "Android blocked deleting \"${item.title}\". Please delete it from your file manager."
            }
            _events.emit(msg)
        }
    }

    fun resolveDeviceLocalLocation(item: DeviceLocalPdf): String {
        return runCatching {
            pdfManager.resolveHumanReadableLocation(Uri.parse(item.uriString), "${item.title}.pdf")
        }.getOrElse { item.sourceLabel }
    }

    fun restoreDocument(doc: PdfDoc) {
        viewModelScope.launch {
            syncCoordinator.restoreCloudDocument(doc.id)
            _events.emit("Restored \"${doc.title}\" to your library")
        }
    }

    fun openDocument(doc: PdfDoc, onReadyToOpen: (String) -> Unit) {
        viewModelScope.launch {
            if (!doc.localFilePath.isNullOrBlank() && java.io.File(doc.localFilePath).exists()) {
                if (doc.deleted || doc.id in uiState.value.locallyHiddenDocIds) {
                    syncCoordinator.restoreCloudDocument(doc.id)
                }
                syncCoordinator.markDocumentOpened(doc.id)
                onReadyToOpen(doc.id)
                return@launch
            }
            openingDocId.value = doc.id
            val result = syncCoordinator.ensurePdfDownloaded(doc)
            openingDocId.value = null
            result.fold(
                onSuccess = {
                    if (doc.deleted || doc.id in uiState.value.locallyHiddenDocIds) {
                        syncCoordinator.restoreCloudDocument(doc.id)
                    }
                    syncCoordinator.markDocumentOpened(doc.id)
                    onReadyToOpen(doc.id)
                },
                onFailure = { err ->
                    if (err is DriveAuthRequiredException) {
                        _driveAuthRequests.emit(DriveAuthRequest.Open(doc, onReadyToOpen))
                    } else {
                        _events.emit(err.localizedMessage ?: "Download failed. Connect Google Drive in Sync Settings.")
                    }
                }
            )
        }
    }

    fun emitMessage(message: String) {
        viewModelScope.launch {
            _events.emit(message)
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            val res = syncCoordinator.syncNow(userId)
            res.onFailure { err ->
                _events.emit(err.localizedMessage ?: "Sync paused")
            }
        }
    }

    fun toggleDocumentSyncPaused(doc: PdfDoc) {
        viewModelScope.launch {
            syncCoordinator.toggleDocumentSyncPaused(doc.id).fold(
                onSuccess = { paused ->
                    _events.emit(
                        if (paused) "Paused syncing for \"${doc.title}\""
                        else "Resumed syncing for \"${doc.title}\""
                    )
                },
                onFailure = { err ->
                    _events.emit(err.localizedMessage ?: "Unable to update sync setting")
                }
            )
        }
    }

    fun toggleFavorite(doc: PdfDoc) {
        viewModelScope.launch {
            syncCoordinator.toggleFavorite(doc.id).fold(
                onSuccess = { fav ->
                    _events.emit(
                        if (fav) "Added \"${doc.title}\" to Favorites"
                        else "Removed \"${doc.title}\" from Favorites"
                    )
                },
                onFailure = { err ->
                    _events.emit(err.localizedMessage ?: "Unable to update favorite")
                }
            )
        }
    }

    fun uploadDocumentToDrive(doc: PdfDoc) {
        viewModelScope.launch {
            _events.emit("Uploading \"${doc.title}\" to Google Drive…")
            syncCoordinator.uploadDocumentToDrive(doc.id).fold(
                onSuccess = {
                    _events.emit("Uploaded \"${doc.title}\" to Google Drive")
                },
                onFailure = { err ->
                    if (err is DriveAuthRequiredException) {
                        _driveAuthRequests.emit(DriveAuthRequest.Upload(doc))
                    } else {
                        _events.emit(err.localizedMessage ?: "Failed to upload PDF to Google Drive")
                    }
                }
            )
        }
    }

    fun updatePreferences(transform: (ReadingPreferences) -> ReadingPreferences) {
        viewModelScope.launch {
            val current = uiState.value.preferences.copy(userId = userId)
            syncCoordinator.updatePreferences(transform(current))
        }
    }

    fun toggleDefaultScrollMode() {
        updatePreferences { prefs ->
            val next = if (prefs.defaultScrollMode == ScrollMode.VERTICAL_CONTINUOUS) {
                ScrollMode.HORIZONTAL_PAGER
            } else {
                ScrollMode.VERTICAL_CONTINUOUS
            }
            prefs.copy(defaultScrollMode = next)
        }
    }

    fun clearLocalCache() {
        viewModelScope.launch {
            syncCoordinator.clearLocalPdfCache(userId)
            _events.emit("Cleared local PDF cache (cloud copies preserved)")
        }
    }

    fun removeConnectedDevice(deviceId: String) {
        viewModelScope.launch {
            syncCoordinator.removeConnectedDevice(userId, deviceId)
        }
    }
}
