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
import com.example.pdf.PdfDocumentManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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
    FAVORITES("Favorites"),
    LOCAL_UNUPLOADED("Local Only"),
    UNSYNCED("Unsynced"),
    OTHER_DEVICES("Other Devices"),
    OFFLINE_READY("Offline Ready"),
    CLOUD_ONLY("Cloud Only"),
    ANNOTATED("Annotated")
}

data class LibraryUiState(
    val currentFolderId: String? = null,
    val breadcrumbs: List<Folder> = emptyList(),
    val childFolders: List<Folder> = emptyList(),
    val allFolders: List<Folder> = emptyList(),
    val documents: List<PdfDoc> = emptyList(),
    val annotationCounts: Map<String, Int> = emptyMap(),
    val unsyncedDocIds: Set<String> = emptySet(),
    val searchQuery: String = "",
    val sortOption: LibrarySortOption = LibrarySortOption.LAST_READ,
    val filterOption: LibraryFilterOption = LibraryFilterOption.ALL,
    val syncStatus: SyncStatusUi = SyncStatusUi(),
    val preferences: ReadingPreferences = ReadingPreferences(""),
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

    val uiState: StateFlow<LibraryUiState> = combine(
        syncCoordinator.observeFolders(userId),
        syncCoordinator.observeDocuments(userId),
        annotationCountsFlow,
        syncCoordinator.syncStatus,
        syncCoordinator.observePreferences(userId),
        syncCoordinator.observeConnectedDevices(userId),
        filterTupleFlow,
        syncCoordinator.observePendingDocumentIds(userId)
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

        val folderMap = allFolders.associateBy { it.id }
        val breadcrumbs = buildBreadcrumbs(filters.folderId, folderMap)
        val trimmedQ = filters.query.trim()

        val childFolders = when {
            filters.filter != LibraryFilterOption.ALL -> emptyList()
            trimmedQ.isBlank() -> allFolders.filter { it.parentFolderId == filters.folderId }
            else -> allFolders.filter { it.name.contains(trimmedQ, ignoreCase = true) }
        }

        val unsyncedIds = allDocs
            .filter { doc ->
                !doc.isRemoteUnuploaded() && (
                    doc.id in pendingDocIds ||
                        doc.syncPaused ||
                        doc.downloadState == DownloadState.SYNC_ERROR
                    )
            }
            .map { it.id }
            .toSet()

        val visibleDocs = allDocs
            .filter { doc ->
                if (trimmedQ.isBlank()) {
                    if (filters.filter == LibraryFilterOption.ALL ||
                        filters.filter == LibraryFilterOption.OFFLINE_READY ||
                        filters.filter == LibraryFilterOption.CLOUD_ONLY ||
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
                    LibraryFilterOption.ALL -> !doc.isRemoteUnuploaded()
                    LibraryFilterOption.FAVORITES -> doc.favorite && !doc.isRemoteUnuploaded()
                    LibraryFilterOption.LOCAL_UNUPLOADED -> !doc.localFilePath.isNullOrBlank() && doc.driveFileId.isNullOrBlank()
                    LibraryFilterOption.UNSYNCED -> doc.id in unsyncedIds
                    LibraryFilterOption.OTHER_DEVICES -> doc.isRemoteUnuploaded()
                    LibraryFilterOption.OFFLINE_READY -> !doc.localFilePath.isNullOrBlank()
                    LibraryFilterOption.CLOUD_ONLY -> doc.localFilePath.isNullOrBlank() && !doc.driveFileId.isNullOrBlank()
                    LibraryFilterOption.ANNOTATED -> (counts[doc.id] ?: 0) > 0 && !doc.isRemoteUnuploaded()
                }
            }
            .let { list ->
                when (filters.sort) {
                    LibrarySortOption.LAST_READ -> list.sortedByDescending { it.updatedAtClientMs }
                    LibrarySortOption.TITLE -> list.sortedBy { it.title.lowercase() }
                    LibrarySortOption.PAGE_COUNT -> list.sortedByDescending { it.pageCount }
                }
            }

        LibraryUiState(
            currentFolderId = filters.folderId,
            breadcrumbs = breadcrumbs,
            childFolders = childFolders,
            allFolders = allFolders,
            documents = visibleDocs,
            annotationCounts = counts,
            unsyncedDocIds = unsyncedIds,
            searchQuery = filters.query,
            sortOption = filters.sort,
            filterOption = filters.filter,
            syncStatus = syncStatus,
            preferences = prefs,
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
    }

    fun importPdf(uri: Uri) {
        viewModelScope.launch {
            isImporting.value = true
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
                        folderId = currentFolderId.value
                    )) {
                        is ImportPdfOutcome.Imported -> _events.emit("Imported \"${outcome.document.title}\"")
                        is ImportPdfOutcome.Deduplicated -> _events.emit("Linked existing synced PDF \"${outcome.existing.title}\"")
                        is ImportPdfOutcome.Error -> _events.emit(outcome.message)
                    }
                },
                onFailure = { err ->
                    _events.emit(err.localizedMessage ?: "Failed to import PDF")
                }
            )
            isImporting.value = false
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

    fun deleteDocument(doc: PdfDoc) {
        viewModelScope.launch {
            syncCoordinator.deleteDocument(doc)
        }
    }

    fun openDocument(doc: PdfDoc, onReadyToOpen: (String) -> Unit) {
        viewModelScope.launch {
            if (!doc.localFilePath.isNullOrBlank() && java.io.File(doc.localFilePath).exists()) {
                onReadyToOpen(doc.id)
                return@launch
            }
            openingDocId.value = doc.id
            val result = syncCoordinator.ensurePdfDownloaded(doc)
            openingDocId.value = null
            result.fold(
                onSuccess = { onReadyToOpen(doc.id) },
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
