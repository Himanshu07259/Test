package com.example.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.sync.SyncCoordinator
import com.example.model.AnnotationPayload
import com.example.model.AnnotationTool
import com.example.model.AnnotationType
import com.example.model.Bookmark
import com.example.model.DownloadState
import com.example.model.NormPoint
import com.example.model.NormRect
import com.example.model.PdfAnnotation
import com.example.model.PdfDoc
import com.example.model.PdfOutlineItem
import com.example.model.PdfSearchResult
import com.example.model.ReaderColorMode
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode
import com.example.model.SyncPhase
import com.example.model.SyncStatusUi
import com.example.pdf.PdfDocumentManager
import com.example.pdf.PdfPageDimension
import com.example.pdf.PdfPageTextData
import com.example.pdf.PdfRenderSession
import com.example.pdf.PdfTextEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface ReaderCommand {
    data class Created(val annotation: PdfAnnotation) : ReaderCommand
    data class Modified(val before: PdfAnnotation, val after: PdfAnnotation) : ReaderCommand
    data class Deleted(val snapshot: PdfAnnotation) : ReaderCommand
}

data class TextSelectionState(
    val pageIndex: Int,
    val startCharIndex: Int,
    val endCharIndex: Int,
    val rects: List<NormRect>,
    val selectedText: String,
    val startHandleRect: NormRect? = rects.firstOrNull(),
    val endHandleRect: NormRect? = rects.lastOrNull()
)

enum class FitPreset {
    FIT_WIDTH,
    FIT_PAGE
}

data class ReaderUiState(
    val document: PdfDoc? = null,
    val isLoadingPdf: Boolean = true,
    val loadError: String? = null,
    val pageCount: Int = 0,
    val currentPage: Int = 0,
    val zoomScale: Float = 1.0f, // 1.0f == Fit-to-Width minimum
    val isMoveLocked: Boolean = false,
    val fitPreset: FitPreset = FitPreset.FIT_WIDTH,
    val scrollMode: ScrollMode = ScrollMode.VERTICAL_CONTINUOUS,
    val rotationDegrees: Int = 0,
    val colorMode: ReaderColorMode = ReaderColorMode.DAY,
    val isPageBarEnabled: Boolean = true,
    val isToolsBarEnabled: Boolean = true,
    val pageSpacingDp: Int = 12,
    val isFullscreen: Boolean = false,
    val activeTool: AnnotationTool = AnnotationTool.READ_PAN,
    val penColorArgb: Long = 0xFF1E293BL,
    val penWidthNorm: Float = 0.0042f,
    val highlighterColorArgb: Long = 0xFFFDE047,
    val highlighterWidthNorm: Float = 0.022f,
    val highlighterOpacity: Float = 0.42f,
    val eraserRadiusNorm: Float = 0.025f,
    val textNoteSizeNorm: Float = 0.032f,
    val annotations: List<PdfAnnotation> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val outline: List<PdfOutlineItem> = emptyList(),
    val textSelection: TextSelectionState? = null,
    val selectedAnnotationId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<PdfSearchResult> = emptyList(),
    val activeSearchIndex: Int = 0,
    val extendedScreenOn: Boolean = false,
    val syncStatus: SyncStatusUi = SyncStatusUi()
)

class ReaderViewModel(
    private val userId: String,
    private val docId: String,
    private val syncCoordinator: SyncCoordinator,
    private val pdfManager: PdfDocumentManager
) : ViewModel() {

    private var renderSession: PdfRenderSession? = null
    private var textEngine: PdfTextEngine? = null
    private var localPdfFile: File? = null
    private var searchJob: Job? = null
    private var selectionDragJob: Job? = null
    private var selectionDragAnchorCharIndex: Int? = null

    private val undoStack = ArrayDeque<ReaderCommand>()
    private val redoStack = ArrayDeque<ReaderCommand>()
    private val pendingErasedIds = mutableSetOf<String>()

    private val _isLoadingPdf = MutableStateFlow(true)
    private val _loadError = MutableStateFlow<String?>(null)
    private val _currentPage = MutableStateFlow(0)
    private val _zoomScale = MutableStateFlow(pdfManager.getLocalZoomScale(docId) ?: 1.0f)
    private val _isMoveLocked = MutableStateFlow(pdfManager.isMoveLocked(docId))
    private val _fitPreset = MutableStateFlow(
        pdfManager.getFitPresetName(docId)
            ?.let { runCatching { FitPreset.valueOf(it) }.getOrNull() }
            ?: FitPreset.FIT_WIDTH
    )
    private val _scrollMode = MutableStateFlow(pdfManager.getLocalScrollMode(docId) ?: ScrollMode.VERTICAL_CONTINUOUS)
    private val _rotationDegrees = MutableStateFlow(pdfManager.getLocalRotationDegrees(docId) ?: 0)
    private val _colorMode = MutableStateFlow(pdfManager.getReaderColorMode(docId))
    private val _isPageBarEnabled = MutableStateFlow(pdfManager.isPageBarEnabled(docId))
    private val _isToolsBarEnabled = MutableStateFlow(pdfManager.isToolsBarEnabled(docId))
    private val _isFullscreen = MutableStateFlow(false)
    private val _activeTool = MutableStateFlow(AnnotationTool.READ_PAN)
    private val _penColorArgb = MutableStateFlow(0xFF1E293B)
    private val _penWidthNorm = MutableStateFlow(0.0042f)
    private val _highlighterColorArgb = MutableStateFlow(0xFFFDE047)
    private val _highlighterWidthNorm = MutableStateFlow(0.022f)
    private val _highlighterOpacity = MutableStateFlow(0.42f)
    private val _eraserRadiusNorm = MutableStateFlow(0.025f)
    private val _textNoteSizeNorm = MutableStateFlow(0.032f)
    private val _outline = MutableStateFlow<List<PdfOutlineItem>>(emptyList())
    private val _textSelection = MutableStateFlow<TextSelectionState?>(null)
    private val _selectedAnnotationId = MutableStateFlow<String?>(null)
    private val _undoRedoFlags = MutableStateFlow(false to false)
    private val _searchQuery = MutableStateFlow("")
    private val _isSearching = MutableStateFlow(false)
    private val _searchResults = MutableStateFlow<List<PdfSearchResult>>(emptyList())
    private val _activeSearchIndex = MutableStateFlow(0)
    private val _pageDimensionVersion = MutableStateFlow(0)
    val pageDimensionVersion: StateFlow<Int> = _pageDimensionVersion.asStateFlow()
    val stickyImageVersion: StateFlow<Int> = syncCoordinator.stickyImageVersion
    private val _pageNavigationRequest = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val pageNavigationRequest: SharedFlow<Int> = _pageNavigationRequest.asSharedFlow()

    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var initializedFromDoc = false
    private var autoReturnToReadPanOnClear = false

    private data class ToolConfigBundle(
        val tool: AnnotationTool,
        val penColorArgb: Long,
        val penWidthNorm: Float,
        val highlighterColorArgb: Long,
        val highlighterWidthNorm: Float,
        val highlighterOpacity: Float,
        val eraserRadiusNorm: Float,
        val textNoteSizeNorm: Float,
        val undoRedoFlags: Pair<Boolean, Boolean>
    )

    private val toolConfigFlow = combine(
        _activeTool,
        _penColorArgb,
        _penWidthNorm,
        _highlighterColorArgb,
        _highlighterWidthNorm
    ) { tool, pCol, pW, hCol, hW ->
        listOf(tool, pCol, pW, hCol, hW)
    }.combine(
        combine(_highlighterOpacity, _eraserRadiusNorm, _textNoteSizeNorm, _undoRedoFlags) { hOp, eRad, tSize, ur ->
            listOf(hOp, eRad, tSize, ur)
        }
    ) { list, extra ->
        @Suppress("UNCHECKED_CAST")
        ToolConfigBundle(
            tool = list[0] as AnnotationTool,
            penColorArgb = list[1] as Long,
            penWidthNorm = list[2] as Float,
            highlighterColorArgb = list[3] as Long,
            highlighterWidthNorm = list[4] as Float,
            highlighterOpacity = extra[0] as Float,
            eraserRadiusNorm = extra[1] as Float,
            textNoteSizeNorm = extra[2] as Float,
            undoRedoFlags = extra[3] as Pair<Boolean, Boolean>
        )
    }

    private val searchAndNavFlow = combine(
        _searchQuery,
        _isSearching,
        _searchResults,
        _activeSearchIndex,
        _outline
    ) { q, searching, res, idx, out ->
        listOf(q, searching, res, idx, out)
    }

    private data class ReaderChromeFlags(
        val isFullscreen: Boolean,
        val isMoveLocked: Boolean,
        val colorMode: ReaderColorMode,
        val isPageBarEnabled: Boolean,
        val isToolsBarEnabled: Boolean
    )

    private val chromeFlagsFlow = combine(
        _isFullscreen,
        _isMoveLocked,
        _colorMode,
        _isPageBarEnabled,
        _isToolsBarEnabled
    ) { fs, locked, mode, pageBar, toolsBar ->
        ReaderChromeFlags(fs, locked, mode, pageBar, toolsBar)
    }

    private val viewportFlow = combine(
        _currentPage,
        _zoomScale,
        _fitPreset,
        _scrollMode,
        _rotationDegrees
    ) { page, zoom, fit, mode, rot ->
        listOf(page, zoom, fit, mode, rot)
    }.combine(chromeFlagsFlow) { list, flags -> list to flags }

    private val docSyncStatusFlow = combine(
        syncCoordinator.observeDocument(docId),
        syncCoordinator.observePendingCountForDocument(userId, docId),
        syncCoordinator.observeLastErrorForDocument(userId, docId),
        syncCoordinator.syncStatus
    ) { doc, pendingForDoc, docError, globalStatus ->
        computeDocumentSyncStatus(doc, pendingForDoc, docError, globalStatus)
    }

    val uiState: StateFlow<ReaderUiState> = combine(
        syncCoordinator.observeDocument(docId),
        syncCoordinator.observeAnnotations(userId, docId),
        syncCoordinator.observeBookmarks(userId, docId),
        syncCoordinator.observePreferences(userId),
        docSyncStatusFlow,
        combine(_isLoadingPdf, _loadError, _textSelection, _selectedAnnotationId) { l, e, sel, annId ->
            listOf(l, e, sel, annId)
        },
        viewportFlow,
        toolConfigFlow,
        searchAndNavFlow
    ) { arr ->
        val doc = arr[0] as PdfDoc?
        @Suppress("UNCHECKED_CAST")
        val annotations = arr[1] as List<PdfAnnotation>
        @Suppress("UNCHECKED_CAST")
        val bookmarks = arr[2] as List<Bookmark>
        val prefs = arr[3] as ReadingPreferences
        val docSyncStatus = arr[4] as SyncStatusUi
        @Suppress("UNCHECKED_CAST")
        val loadAndSel = arr[5] as List<Any?>
        @Suppress("UNCHECKED_CAST")
        val vpPair = arr[6] as Pair<List<Any>, ReaderChromeFlags>
        val toolCfg = arr[7] as ToolConfigBundle
        @Suppress("UNCHECKED_CAST")
        val searchList = arr[8] as List<Any>

        val vp = vpPair.first
        val chromeFlags = vpPair.second

        ReaderUiState(
            document = doc,
            isLoadingPdf = loadAndSel[0] as Boolean,
            loadError = loadAndSel[1] as String?,
            pageCount = renderSession?.pageCount ?: (doc?.pageCount ?: 0),
            currentPage = vp[0] as Int,
            zoomScale = vp[1] as Float,
            isMoveLocked = chromeFlags.isMoveLocked,
            fitPreset = vp[2] as FitPreset,
            scrollMode = vp[3] as ScrollMode,
            rotationDegrees = vp[4] as Int,
            colorMode = chromeFlags.colorMode,
            isPageBarEnabled = chromeFlags.isPageBarEnabled,
            isToolsBarEnabled = chromeFlags.isToolsBarEnabled,
            pageSpacingDp = prefs.pageSpacingDp,
            isFullscreen = chromeFlags.isFullscreen,
            activeTool = toolCfg.tool,
            penColorArgb = toolCfg.penColorArgb,
            penWidthNorm = toolCfg.penWidthNorm,
            highlighterColorArgb = toolCfg.highlighterColorArgb,
            highlighterWidthNorm = toolCfg.highlighterWidthNorm,
            highlighterOpacity = toolCfg.highlighterOpacity,
            eraserRadiusNorm = toolCfg.eraserRadiusNorm,
            textNoteSizeNorm = toolCfg.textNoteSizeNorm,
            annotations = annotations,
            bookmarks = bookmarks,
            outline = searchList[4] as List<PdfOutlineItem>,
            textSelection = loadAndSel[2] as TextSelectionState?,
            selectedAnnotationId = loadAndSel[3] as String?,
            canUndo = toolCfg.undoRedoFlags.first,
            canRedo = toolCfg.undoRedoFlags.second,
            searchQuery = searchList[0] as String,
            isSearching = searchList[1] as Boolean,
            searchResults = searchList[2] as List<PdfSearchResult>,
            activeSearchIndex = searchList[3] as Int,
            extendedScreenOn = prefs.extendedScreenOn,
            syncStatus = docSyncStatus
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = ReaderUiState()
    )

    private fun computeDocumentSyncStatus(
        doc: PdfDoc?,
        docPendingCount: Int,
        docLastError: String?,
        globalStatus: SyncStatusUi
    ): SyncStatusUi {
        if (doc == null) {
            return globalStatus.copy(pendingCount = 0, lastError = null)
        }
        if (doc.syncPaused) {
            return globalStatus.copy(
                phase = SyncPhase.OFFLINE,
                pendingCount = 0,
                lastError = null,
                isPaused = true,
                isLocalOnly = false,
                statusLabelOverride = "Paused"
            )
        }
        if (doc.downloadState == DownloadState.UPLOADING || doc.downloadState == DownloadState.DOWNLOADING) {
            return globalStatus.copy(
                phase = SyncPhase.SYNCING,
                pendingCount = docPendingCount.coerceAtLeast(1),
                lastError = null,
                isPaused = false,
                isLocalOnly = false,
                statusLabelOverride = if (doc.downloadState == DownloadState.UPLOADING) "Uploading…" else "Downloading…"
            )
        }
        if (doc.driveFileId.isNullOrBlank() && docPendingCount == 0 && docLastError.isNullOrBlank()) {
            return globalStatus.copy(
                phase = SyncPhase.OFFLINE,
                pendingCount = 0,
                lastError = null,
                isPaused = false,
                isLocalOnly = true,
                statusLabelOverride = "Local only"
            )
        }
        if (!globalStatus.isOnline) {
            return globalStatus.copy(
                phase = SyncPhase.OFFLINE,
                pendingCount = docPendingCount,
                lastError = null,
                isPaused = false,
                isLocalOnly = doc.driveFileId.isNullOrBlank(),
                statusLabelOverride = if (docPendingCount > 0) "Offline • $docPendingCount" else "Offline"
            )
        }
        if (doc.downloadState == DownloadState.SYNC_ERROR || !docLastError.isNullOrBlank()) {
            return globalStatus.copy(
                phase = SyncPhase.SYNC_FAILED,
                pendingCount = docPendingCount,
                lastError = docLastError ?: globalStatus.lastError,
                isPaused = false,
                isLocalOnly = false,
                statusLabelOverride = null
            )
        }
        if (docPendingCount > 0) {
            return if (globalStatus.phase == SyncPhase.SYNCING) {
                globalStatus.copy(
                    phase = SyncPhase.SYNCING,
                    pendingCount = docPendingCount,
                    lastError = null,
                    isPaused = false,
                    isLocalOnly = false,
                    statusLabelOverride = null
                )
            } else {
                globalStatus.copy(
                    phase = SyncPhase.SYNCED,
                    pendingCount = docPendingCount,
                    lastError = null,
                    isPaused = false,
                    isLocalOnly = doc.driveFileId.isNullOrBlank(),
                    statusLabelOverride = "Pending ($docPendingCount)"
                )
            }
        }
        return globalStatus.copy(
            phase = SyncPhase.SYNCED,
            pendingCount = 0,
            lastError = null,
            isPaused = false,
            isLocalOnly = false,
            statusLabelOverride = "Synced"
        )
    }

    init {
        syncCoordinator.acquireOpenDocument(userId, docId)
        viewModelScope.launch {
            syncCoordinator.ensureStickyImagesForDocument(userId, docId)
        }
        loadDocument()
    }

    private fun loadDocument() {
        viewModelScope.launch {
            _isLoadingPdf.value = true
            _loadError.value = null
            syncCoordinator.observeDocument(docId).collect { currentDoc ->
                if (currentDoc == null) {
                    if (renderSession == null) {
                        _loadError.value = "Document could not be found in your library."
                        _isLoadingPdf.value = false
                    }
                    return@collect
                }
                if (currentDoc.deleted) {
                    _loadError.value = "This document was deleted."
                    _isLoadingPdf.value = false
                    return@collect
                }
                if (!initializedFromDoc) {
                    initializedFromDoc = true
                    _currentPage.value = currentDoc.lastReadPage.coerceAtLeast(0)
                    if (syncCoordinator.isSyncViewingSettingsEnabled(userId)) {
                        _zoomScale.value = currentDoc.lastZoomScale.coerceIn(1.0f, 5.0f)
                        _scrollMode.value = currentDoc.scrollMode
                        _rotationDegrees.value = currentDoc.rotationDegrees
                    } else {
                        val defaultMode = syncCoordinator.observePreferences(userId).first().defaultScrollMode
                        _zoomScale.value = pdfManager.getLocalZoomScale(docId) ?: 1.0f
                        _scrollMode.value = pdfManager.getLocalScrollMode(docId) ?: defaultMode
                        _rotationDegrees.value = pdfManager.getLocalRotationDegrees(docId) ?: 0
                    }
                    if (!currentDoc.hasOpened) {
                        syncCoordinator.markDocumentOpened(docId)
                    }
                }
                if (renderSession == null) {
                    val fileResult = syncCoordinator.ensurePdfDownloaded(currentDoc)
                    fileResult.fold(
                        onSuccess = { file ->
                            try {
                                localPdfFile = file
                                val (session, engine) = withContext(Dispatchers.IO) {
                                    val pdfBoxTempDir = File(pdfManager.exportDir, "pdfbox_tmp")
                                    PdfRenderSession(file) to PdfTextEngine(file, pdfBoxTempDir)
                                }
                                renderSession = session
                                textEngine = engine
                                launch {
                                    session.dimensionVersion.collect { v ->
                                        _pageDimensionVersion.value = v
                                    }
                                }
                                launch {
                                    session.preloadAllPageDimensions()
                                }
                                val safePage = _currentPage.value.coerceIn(0, (session.pageCount - 1).coerceAtLeast(0))
                                _currentPage.value = safePage
                                _loadError.value = null
                                _isLoadingPdf.value = false
                                _pageNavigationRequest.tryEmit(safePage)
                                if (file.length() <= 100L * 1024L * 1024L) {
                                    launch {
                                        _outline.value = engine.extractOutline()
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                _loadError.value = "Unable to open PDF (corrupted or unsupported format): ${t.localizedMessage ?: t.message}"
                                _isLoadingPdf.value = false
                            }
                        },
                        onFailure = { err ->
                            _loadError.value = err.localizedMessage ?: "PDF unavailable offline"
                            _isLoadingPdf.value = false
                        }
                    )
                }
            }
        }
    }

    fun retryLoad() {
        renderSession?.close()
        renderSession = null
        _pageDimensionVersion.value = 0
        loadDocument()
    }

    fun getPageDimension(pageIndex: Int): PdfPageDimension =
        renderSession?.getPageDimension(pageIndex, _rotationDegrees.value) ?: PdfPageDimension(612, 792)

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? =
        renderSession?.renderPage(pageIndex, targetWidthPx, _rotationDegrees.value)

    fun onPageChanged(pageIndex: Int) {
        val maxPage = ((renderSession?.pageCount ?: 1) - 1).coerceAtLeast(0)
        val clamped = pageIndex.coerceIn(0, maxPage)
        if (_currentPage.value != clamped) {
            _currentPage.value = clamped
            persistProgress()
        }
    }

    fun jumpToPage(pageIndex: Int) {
        val maxPage = ((renderSession?.pageCount ?: 1) - 1).coerceAtLeast(0)
        val clamped = pageIndex.coerceIn(0, maxPage)
        _currentPage.value = clamped
        _pageNavigationRequest.tryEmit(clamped)
        persistProgress()
    }

    /**
     * ReadEra-style zoom clamping: 1.0f (fit-to-width) is strictly enforced as the minimum zoom.
     */
    fun updateZoomScale(newScale: Float) {
        val clamped = newScale.coerceIn(1.0f, 5.0f)
        if (kotlin.math.abs(_zoomScale.value - clamped) > 0.005f) {
            _zoomScale.value = clamped
            pdfManager.setLocalZoomScale(docId, clamped)
            persistProgress()
        }
    }

    fun toggleMoveLock() {
        val next = !_isMoveLocked.value
        _isMoveLocked.value = next
        pdfManager.setMoveLocked(docId, next)
        viewModelScope.launch {
            _events.emit(if (next) "Horizontal movement locked" else "Horizontal movement unlocked")
        }
    }

    fun setColorMode(mode: ReaderColorMode) {
        _colorMode.value = mode
        pdfManager.setReaderColorMode(docId, mode)
    }

    fun togglePageBar() {
        val next = !_isPageBarEnabled.value
        _isPageBarEnabled.value = next
        pdfManager.setPageBarEnabled(docId, next)
    }

    fun toggleToolsBar() {
        val next = !_isToolsBarEnabled.value
        _isToolsBarEnabled.value = next
        pdfManager.setToolsBarEnabled(docId, next)
        if (!next && _activeTool.value != AnnotationTool.READ_PAN) {
            _activeTool.value = AnnotationTool.READ_PAN
            _selectedAnnotationId.value = null
        }
    }

    fun setFitPreset(preset: FitPreset) {
        _fitPreset.value = preset
        pdfManager.setFitPresetName(docId, preset.name)
        if (preset == FitPreset.FIT_WIDTH) {
            _zoomScale.value = 1.0f
            pdfManager.setLocalZoomScale(docId, 1.0f)
            persistProgress()
        }
    }

    fun toggleScrollMode() {
        val next = if (_scrollMode.value == ScrollMode.VERTICAL_CONTINUOUS) {
            ScrollMode.HORIZONTAL_PAGER
        } else {
            ScrollMode.VERTICAL_CONTINUOUS
        }
        _scrollMode.value = next
        pdfManager.setLocalScrollMode(docId, next)
        _pageNavigationRequest.tryEmit(_currentPage.value)
        persistProgress()
    }

    fun rotatePages() {
        val next = (_rotationDegrees.value + 90) % 360
        _rotationDegrees.value = next
        pdfManager.setLocalRotationDegrees(docId, next)
        persistProgress()
    }

    fun toggleFullscreen() {
        _isFullscreen.value = !_isFullscreen.value
    }

    fun setActiveTool(tool: AnnotationTool) {
        autoReturnToReadPanOnClear = false
        _activeTool.value = tool
        if (tool != AnnotationTool.READ_PAN) {
            _textSelection.value = null
        }
        if (tool != AnnotationTool.SELECT_MOVE) {
            _selectedAnnotationId.value = null
        }
    }

    fun setPenColor(argb: Long) { _penColorArgb.value = argb }
    fun setPenWidth(norm: Float) { _penWidthNorm.value = norm.coerceIn(0.0015f, 0.03f) }
    fun setHighlighterColor(argb: Long) { _highlighterColorArgb.value = argb }
    fun setHighlighterWidth(norm: Float) { _highlighterWidthNorm.value = norm.coerceIn(0.008f, 0.06f) }
    fun setHighlighterOpacity(opacity: Float) { _highlighterOpacity.value = opacity.coerceIn(0.15f, 0.85f) }
    fun setEraserRadius(norm: Float) { _eraserRadiusNorm.value = norm.coerceIn(0.01f, 0.08f) }
    fun setTextNoteSizeNorm(norm: Float) { _textNoteSizeNorm.value = norm.coerceIn(0.014f, 0.16f) }

    private fun persistProgress() {
        viewModelScope.launch {
            if (syncCoordinator.isSyncViewingSettingsEnabled(userId)) {
                syncCoordinator.updateReadingProgress(
                    docId = docId,
                    lastReadPage = _currentPage.value,
                    lastZoomScale = _zoomScale.value,
                    scrollMode = _scrollMode.value,
                    rotationDegrees = _rotationDegrees.value
                )
            } else {
                syncCoordinator.updatePageProgressOnly(
                    docId = docId,
                    lastReadPage = _currentPage.value
                )
            }
        }
    }

    // --- Text Selection & Edge-Style Highlighting ---

    fun startWordSelection(pageIndex: Int, normX: Float, normY: Float) {
        selectionDragAnchorCharIndex = null
        selectionDragJob?.cancel()
        viewModelScope.launch {
            val engine = textEngine ?: return@launch
            val pageText = engine.getPageText(pageIndex)
            val word = pageText.findWordAt(normX, normY)
            if (word == null) {
                _textSelection.value = null
                return@launch
            }
            val rects = pageText.buildSelectionRects(word.startCharIndex, word.endCharIndex)
            val text = pageText.extractTextRange(word.startCharIndex, word.endCharIndex)
            _textSelection.value = TextSelectionState(
                pageIndex = pageIndex,
                startCharIndex = word.startCharIndex,
                endCharIndex = word.endCharIndex,
                rects = rects,
                selectedText = text,
                startHandleRect = rects.firstOrNull(),
                endHandleRect = rects.lastOrNull()
            )
        }
    }

    fun startSelectionHandleDrag(isStartHandle: Boolean) {
        val current = _textSelection.value ?: return
        selectionDragAnchorCharIndex = if (isStartHandle) current.endCharIndex else current.startCharIndex
    }

    fun endSelectionHandleDrag() {
        selectionDragAnchorCharIndex = null
        val current = _textSelection.value ?: return
        val lo = minOf(current.startCharIndex, current.endCharIndex)
        val hi = maxOf(current.startCharIndex, current.endCharIndex)
        if (lo != current.startCharIndex || hi != current.endCharIndex) {
            _textSelection.value = current.copy(
                startCharIndex = lo,
                endCharIndex = hi,
                startHandleRect = current.rects.firstOrNull(),
                endHandleRect = current.rects.lastOrNull()
            )
        }
    }

    fun updateSelectionHandle(isStartHandle: Boolean, normX: Float, normY: Float) {
        val current = _textSelection.value ?: return
        val fixedAnchor = selectionDragAnchorCharIndex
            ?: if (isStartHandle) current.endCharIndex else current.startCharIndex
        selectionDragJob?.cancel()
        selectionDragJob = viewModelScope.launch {
            val engine = textEngine ?: return@launch
            val pageText = engine.getPageText(current.pageIndex)
            val targetIdx = pageText.findNearestCharIndex(normX, normY) ?: return@launch
            val newStart = if (isStartHandle) targetIdx else fixedAnchor
            val newEnd = if (isStartHandle) fixedAnchor else targetIdx
            val lo = minOf(newStart, newEnd)
            val hi = maxOf(newStart, newEnd)
            val rects = pageText.buildSelectionRects(lo, hi)
            val text = pageText.extractTextRange(lo, hi)
            if (rects.isNotEmpty()) {
                val startRect = if (newStart <= newEnd) rects.firstOrNull() else rects.lastOrNull()
                val endRect = if (newStart <= newEnd) rects.lastOrNull() else rects.firstOrNull()
                _textSelection.value = TextSelectionState(
                    pageIndex = current.pageIndex,
                    startCharIndex = newStart,
                    endCharIndex = newEnd,
                    rects = rects,
                    selectedText = text,
                    startHandleRect = startRect,
                    endHandleRect = endRect
                )
            }
        }
    }

    fun clearTextSelection() {
        selectionDragAnchorCharIndex = null
        selectionDragJob?.cancel()
        _textSelection.value = null
    }

    fun commitTextMarkup(
        type: AnnotationType,
        colorArgb: Long,
        noteText: String? = null,
        noteImages: List<String> = emptyList()
    ) {
        val sel = _textSelection.value ?: return
        if (sel.rects.isEmpty()) return
        val cleanImages = noteImages.filter { it.isNotBlank() }
        val ann = PdfAnnotation(
            id = UUID.randomUUID().toString(),
            documentId = docId,
            userId = userId,
            pageIndex = sel.pageIndex,
            type = type,
            colorArgb = colorArgb,
            strokeWidthNorm = 0.0035f,
            opacity = if (type == AnnotationType.TEXT_HIGHLIGHT) 0.42f else 0.95f,
            payload = AnnotationPayload(rects = sel.rects, images = cleanImages),
            textContent = noteText?.takeIf { it.isNotBlank() },
            anchorText = sel.selectedText.take(4000),
            updatedByDeviceId = syncCoordinator.currentDeviceId
        )
        _textSelection.value = null
        pushNewAnnotation(ann)
    }

    suspend fun encodeStickyNoteImage(uri: Uri): Result<String> =
        pdfManager.encodeStickyNoteImage(uri)

    suspend fun loadStickyImageBitmap(entry: String, maxDimPx: Int? = null): Bitmap? = withContext(Dispatchers.IO) {
        val localBmp = pdfManager.decodeStickyNoteImage(entry, maxDimPx)
        if (localBmp != null) return@withContext localBmp
        if (entry.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) &&
            syncCoordinator.ensureStickyImageLocal(entry).isSuccess
        ) {
            return@withContext pdfManager.decodeStickyNoteImage(entry, maxDimPx)
        }
        null
    }

    // --- Drawing, Shapes, Notes, Select/Move/Resize, Erase, Undo/Redo ---

    fun addFreehandStroke(
        pageIndex: Int,
        points: List<NormPoint>,
        isHighlighter: Boolean
    ) {
        if (points.size < 2) return
        val simplified = simplifyPoints(points)
        val ann = PdfAnnotation(
            id = UUID.randomUUID().toString(),
            documentId = docId,
            userId = userId,
            pageIndex = pageIndex,
            type = if (isHighlighter) AnnotationType.FREEHAND_HIGHLIGHT else AnnotationType.FREEHAND_PEN,
            colorArgb = if (isHighlighter) _highlighterColorArgb.value else _penColorArgb.value,
            strokeWidthNorm = if (isHighlighter) _highlighterWidthNorm.value else _penWidthNorm.value,
            opacity = if (isHighlighter) _highlighterOpacity.value else 1.0f,
            payload = AnnotationPayload(points = simplified),
            updatedByDeviceId = syncCoordinator.currentDeviceId
        )
        pushNewAnnotation(ann)
    }

    fun addShape(
        pageIndex: Int,
        shapeType: AnnotationType,
        start: NormPoint,
        end: NormPoint
    ) {
        val payload = when (shapeType) {
            AnnotationType.SHAPE_LINE, AnnotationType.SHAPE_ARROW ->
                AnnotationPayload(start = start, end = end)
            else -> AnnotationPayload(
                bounds = NormRect(
                    left = minOf(start.x, end.x),
                    top = minOf(start.y, end.y),
                    right = maxOf(start.x, end.x),
                    bottom = maxOf(start.y, end.y)
                )
            )
        }
        val ann = PdfAnnotation(
            id = UUID.randomUUID().toString(),
            documentId = docId,
            userId = userId,
            pageIndex = pageIndex,
            type = shapeType,
            colorArgb = _penColorArgb.value,
            strokeWidthNorm = _penWidthNorm.value,
            opacity = 1.0f,
            payload = payload,
            updatedByDeviceId = syncCoordinator.currentDeviceId
        )
        pushNewAnnotation(ann)
    }

    fun addNoteAnnotation(
        pageIndex: Int,
        isStickyPin: Boolean,
        normX: Float,
        normY: Float,
        text: String,
        colorArgb: Long = if (isStickyPin) _highlighterColorArgb.value else _penColorArgb.value,
        images: List<String> = emptyList(),
        fontSizeNorm: Float? = null
    ) {
        val cleanImages = if (isStickyPin) images.filter { it.isNotBlank() } else emptyList()
        if (text.isBlank() && cleanImages.isEmpty()) return
        val dim = getPageDimension(pageIndex)
        val pageAspect = dim.heightPt.toFloat() / dim.widthPt.coerceAtLeast(1).toFloat()
        val resolvedFontSize = if (isStickyPin) null else (fontSizeNorm ?: _textNoteSizeNorm.value).coerceIn(0.014f, 0.16f)
        val w: Float
        val h: Float
        if (isStickyPin) {
            w = 0.076f
            h = (w / pageAspect.coerceAtLeast(0.4f)).coerceIn(0.03f, 0.22f)
        } else {
            val fs = resolvedFontSize ?: 0.032f
            val lines = text.trim().split('\n')
            val maxChars = lines.maxOfOrNull { it.length } ?: 8
            w = (maxChars * fs * 0.62f + 0.06f).coerceIn(0.18f, 0.72f)
            val usableW = (w - 0.04f).coerceAtLeast(0.08f)
            val estLines = lines.sumOf { line ->
                ((line.length * fs * 0.60f) / usableW).toInt() + 1
            }.coerceAtLeast(1)
            h = ((estLines * fs * 1.42f + 0.03f) / pageAspect.coerceAtLeast(0.4f)).coerceIn(0.05f, 0.55f)
        }
        val left = (normX - w / 2f).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val top = (normY - h / 2f).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        val ann = PdfAnnotation(
            id = UUID.randomUUID().toString(),
            documentId = docId,
            userId = userId,
            pageIndex = pageIndex,
            type = if (isStickyPin) AnnotationType.STICKY_NOTE else AnnotationType.TEXT_NOTE,
            colorArgb = colorArgb,
            strokeWidthNorm = 0.003f,
            opacity = 1.0f,
            payload = AnnotationPayload(
                bounds = NormRect(left, top, (left + w).coerceAtMost(1f), (top + h).coerceAtMost(1f)),
                images = cleanImages,
                fontSizeNorm = resolvedFontSize
            ),
            textContent = text.trim(),
            updatedByDeviceId = syncCoordinator.currentDeviceId
        )
        pushNewAnnotation(ann)
    }

    fun eraseAt(pageIndex: Int, normX: Float, normY: Float) {
        val radius = _eraserRadiusNorm.value
        val candidates = uiState.value.annotations.filter {
            it.pageIndex == pageIndex && !it.deleted && !pendingErasedIds.contains(it.id)
        }
        val hit = candidates.firstOrNull { ann -> annotationHitTest(ann, normX, normY, radius) }
        if (hit != null) {
            pendingErasedIds.add(hit.id)
            deleteAnnotationWithUndo(hit)
        }
    }

    fun selectAnnotationFromReader(ann: PdfAnnotation) {
        val isTextMarkup = ann.type == AnnotationType.TEXT_HIGHLIGHT ||
            ann.type == AnnotationType.TEXT_UNDERLINE ||
            ann.type == AnnotationType.TEXT_STRIKETHROUGH
        _selectedAnnotationId.value = ann.id
        if (isTextMarkup) {
            // Keep READ_PAN active so tapping/deleting highlights never locks scrolling
            autoReturnToReadPanOnClear = false
        } else {
            autoReturnToReadPanOnClear = (_activeTool.value == AnnotationTool.READ_PAN)
            _activeTool.value = AnnotationTool.SELECT_MOVE
        }
    }

    fun selectAnnotationAt(pageIndex: Int, normX: Float, normY: Float): PdfAnnotation? {
        val candidates = uiState.value.annotations.filter { it.pageIndex == pageIndex && !it.deleted }
        val hit = candidates.lastOrNull { ann -> annotationHitTest(ann, normX, normY, 0.025f) }
        if (hit != null) {
            _selectedAnnotationId.value = hit.id
        } else {
            clearSelectedAnnotation()
        }
        return hit
    }

    fun clearSelectedAnnotation() {
        _selectedAnnotationId.value = null
        if (autoReturnToReadPanOnClear) {
            autoReturnToReadPanOnClear = false
            _activeTool.value = AnnotationTool.READ_PAN
        }
    }

    fun moveAnnotation(before: PdfAnnotation, dx: Float, dy: Float) {
        val moved = before.copy(payload = before.payload.translated(dx, dy))
        updateAnnotationWithUndo(before, moved)
    }

    fun resizeAnnotation(before: PdfAnnotation, newBounds: NormRect) {
        val resizedPayload = if (before.type == AnnotationType.TEXT_NOTE) {
            val oldBox = before.payload.boundingBox()
            val rot = _rotationDegrees.value
            val oldVisualH = if (rot % 180 == 0) oldBox.height else oldBox.width
            val newVisualH = if (rot % 180 == 0) newBounds.height else newBounds.width
            val hRatio = newVisualH / oldVisualH.coerceAtLeast(0.01f)
            val baseFs = before.payload.fontSizeNorm ?: 0.032f
            val nextFs = (baseFs * hRatio).coerceIn(0.014f, 0.16f)
            before.payload.resized(newBounds).copy(fontSizeNorm = nextFs)
        } else {
            before.payload.resized(newBounds)
        }
        val resized = before.copy(payload = resizedPayload)
        updateAnnotationWithUndo(before, resized)
    }

    fun stepAnnotationSize(before: PdfAnnotation, increase: Boolean) {
        val factor = if (increase) 1.20f else 0.833f
        val oldBox = before.payload.boundingBox()
        when (before.type) {
            AnnotationType.TEXT_NOTE -> {
                val baseFs = before.payload.fontSizeNorm ?: 0.032f
                val nextFs = (baseFs * factor).coerceIn(0.014f, 0.16f)
                val actualRatio = nextFs / baseFs.coerceAtLeast(0.001f)
                val nextW = (oldBox.width * actualRatio).coerceIn(0.08f, (1f - oldBox.left).coerceAtLeast(0.08f))
                val nextH = (oldBox.height * actualRatio).coerceIn(0.03f, (1f - oldBox.top).coerceAtLeast(0.03f))
                val newBounds = NormRect(
                    left = oldBox.left,
                    top = oldBox.top,
                    right = (oldBox.left + nextW).coerceAtMost(1f),
                    bottom = (oldBox.top + nextH).coerceAtMost(1f)
                )
                val updated = before.copy(payload = before.payload.resized(newBounds).copy(fontSizeNorm = nextFs))
                updateAnnotationWithUndo(before, updated)
            }
            AnnotationType.STICKY_NOTE -> {
                val nextW = (oldBox.width * factor).coerceIn(0.04f, 0.36f)
                val nextH = (oldBox.height * factor).coerceIn(0.03f, 0.36f)
                val newBounds = NormRect(
                    left = oldBox.left,
                    top = oldBox.top,
                    right = (oldBox.left + nextW).coerceAtMost(1f),
                    bottom = (oldBox.top + nextH).coerceAtMost(1f)
                )
                val updated = before.copy(payload = before.payload.resized(newBounds))
                updateAnnotationWithUndo(before, updated)
            }
            else -> Unit
        }
    }

    fun updateAnnotationStyleOrText(
        before: PdfAnnotation,
        colorArgb: Long = before.colorArgb,
        textContent: String? = before.textContent,
        images: List<String>? = null,
        fontSizeNorm: Float? = null
    ) {
        var nextPayload = if (images != null) {
            before.payload.copy(images = images.filter { it.isNotBlank() })
        } else {
            before.payload
        }
        if (before.type == AnnotationType.TEXT_NOTE && fontSizeNorm != null) {
            val clampedFs = fontSizeNorm.coerceIn(0.014f, 0.16f)
            val prevFs = before.payload.fontSizeNorm ?: 0.032f
            val ratio = clampedFs / prevFs.coerceAtLeast(0.001f)
            val oldBox = nextPayload.boundingBox()
            val newW = (oldBox.width * ratio).coerceIn(0.12f, (1f - oldBox.left).coerceAtLeast(0.12f))
            val newH = (oldBox.height * ratio).coerceIn(0.04f, (1f - oldBox.top).coerceAtLeast(0.04f))
            val scaledBounds = NormRect(
                left = oldBox.left,
                top = oldBox.top,
                right = (oldBox.left + newW).coerceAtMost(1f),
                bottom = (oldBox.top + newH).coerceAtMost(1f)
            )
            nextPayload = nextPayload.resized(scaledBounds).copy(fontSizeNorm = clampedFs)
        }
        val updated = before.copy(
            colorArgb = colorArgb,
            textContent = textContent,
            payload = nextPayload
        )
        updateAnnotationWithUndo(before, updated)
    }

    fun deleteSelectedAnnotation() {
        val id = _selectedAnnotationId.value ?: return
        val ann = uiState.value.annotations.firstOrNull { it.id == id }
        clearSelectedAnnotation()
        if (ann != null) {
            deleteAnnotationWithUndo(ann)
        }
    }

    fun deleteAnnotationDirect(ann: PdfAnnotation) {
        if (_selectedAnnotationId.value == ann.id) {
            clearSelectedAnnotation()
        }
        deleteAnnotationWithUndo(ann)
    }

    private fun pushNewAnnotation(ann: PdfAnnotation) {
        undoStack.addLast(ReaderCommand.Created(ann))
        redoStack.clear()
        refreshUndoFlags()
        viewModelScope.launch {
            syncCoordinator.saveAnnotation(ann)
            if (ann.payload.images.any { !it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) } &&
                !syncCoordinator.syncStatus.value.driveAuthorized
            ) {
                _events.emit("Sticky note saved locally. Connect Google Drive to sync its images across devices.")
            }
        }
    }

    private fun updateAnnotationWithUndo(before: PdfAnnotation, after: PdfAnnotation) {
        undoStack.addLast(ReaderCommand.Modified(before, after))
        redoStack.clear()
        refreshUndoFlags()
        viewModelScope.launch {
            syncCoordinator.saveAnnotation(after)
            if (after.payload.images.any { !it.startsWith(PdfDocumentManager.DRIVE_IMAGE_REF_PREFIX) } &&
                after.payload.images != before.payload.images &&
                !syncCoordinator.syncStatus.value.driveAuthorized
            ) {
                _events.emit("Sticky note saved locally. Connect Google Drive to sync its images across devices.")
            }
        }
    }

    private fun deleteAnnotationWithUndo(ann: PdfAnnotation) {
        undoStack.addLast(ReaderCommand.Deleted(ann))
        redoStack.clear()
        refreshUndoFlags()
        viewModelScope.launch {
            syncCoordinator.deleteAnnotation(ann)
        }
    }

    fun undo() {
        val cmd = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(cmd)
        refreshUndoFlags()
        viewModelScope.launch {
            when (cmd) {
                is ReaderCommand.Created -> {
                    pendingErasedIds.add(cmd.annotation.id)
                    syncCoordinator.deleteAnnotation(cmd.annotation)
                }
                is ReaderCommand.Modified -> syncCoordinator.saveAnnotation(cmd.before)
                is ReaderCommand.Deleted -> {
                    pendingErasedIds.remove(cmd.snapshot.id)
                    syncCoordinator.saveAnnotation(cmd.snapshot)
                }
            }
        }
    }

    fun redo() {
        val cmd = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(cmd)
        refreshUndoFlags()
        viewModelScope.launch {
            when (cmd) {
                is ReaderCommand.Created -> {
                    pendingErasedIds.remove(cmd.annotation.id)
                    syncCoordinator.saveAnnotation(cmd.annotation)
                }
                is ReaderCommand.Modified -> syncCoordinator.saveAnnotation(cmd.after)
                is ReaderCommand.Deleted -> {
                    pendingErasedIds.add(cmd.snapshot.id)
                    syncCoordinator.deleteAnnotation(cmd.snapshot)
                }
            }
        }
    }

    private fun refreshUndoFlags() {
        _undoRedoFlags.value = undoStack.isNotEmpty() to redoStack.isNotEmpty()
    }

    // --- Bookmarks & Search ---

    fun toggleBookmarkForCurrentPage(labelInput: String? = null) {
        val page = _currentPage.value
        val existing = uiState.value.bookmarks.firstOrNull { it.pageIndex == page }
        viewModelScope.launch {
            if (existing != null && labelInput == null) {
                syncCoordinator.deleteBookmark(existing)
                _events.emit("Removed bookmark on page ${page + 1}")
            } else {
                val bm = existing?.copy(label = labelInput?.trim().orEmpty().ifBlank { existing.label })
                    ?: Bookmark(
                        id = UUID.randomUUID().toString(),
                        documentId = docId,
                        userId = userId,
                        pageIndex = page,
                        label = labelInput?.trim().orEmpty().ifBlank { "Page ${page + 1}" },
                        updatedByDeviceId = syncCoordinator.currentDeviceId
                    )
                syncCoordinator.saveBookmark(bm)
                _events.emit("Bookmarked page ${page + 1}")
            }
        }
    }

    fun addOrEditBookmark(pageIndex: Int, label: String) {
        viewModelScope.launch {
            val existing = uiState.value.bookmarks.firstOrNull { it.pageIndex == pageIndex }
            val bm = existing?.copy(label = label.trim().ifBlank { "Page ${pageIndex + 1}" })
                ?: Bookmark(
                    id = UUID.randomUUID().toString(),
                    documentId = docId,
                    userId = userId,
                    pageIndex = pageIndex,
                    label = label.trim().ifBlank { "Page ${pageIndex + 1}" },
                    updatedByDeviceId = syncCoordinator.currentDeviceId
                )
            syncCoordinator.saveBookmark(bm)
        }
    }

    fun deleteBookmark(bm: Bookmark) {
        viewModelScope.launch {
            syncCoordinator.deleteBookmark(bm)
        }
    }

    fun searchText(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _isSearching.value = false
            _searchResults.value = emptyList()
            _activeSearchIndex.value = 0
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            val results = textEngine?.searchDocument(query).orEmpty()
            _searchResults.value = results
            _activeSearchIndex.value = 0
            _isSearching.value = false
            results.firstOrNull()?.let { jumpToPage(it.pageIndex) }
        }
    }

    fun stepSearchMatch(delta: Int) {
        val res = _searchResults.value
        if (res.isEmpty()) return
        val next = (_activeSearchIndex.value + delta + res.size) % res.size
        _activeSearchIndex.value = next
        jumpToPage(res[next].pageIndex)
    }

    fun syncNow() {
        viewModelScope.launch {
            syncCoordinator.syncNow(userId).onFailure { err ->
                _events.emit(err.localizedMessage ?: "Sync failed")
            }
        }
    }

    fun toggleSyncPaused() {
        val docTitle = uiState.value.document?.title ?: "PDF"
        viewModelScope.launch {
            syncCoordinator.toggleDocumentSyncPaused(docId).fold(
                onSuccess = { paused ->
                    _events.emit(
                        if (paused) "Paused syncing for \"$docTitle\""
                        else "Resumed syncing for \"$docTitle\""
                    )
                },
                onFailure = { err ->
                    _events.emit(err.localizedMessage ?: "Failed to update sync status")
                }
            )
        }
    }

    fun uploadToDrive() {
        viewModelScope.launch {
            _events.emit("Uploading PDF to Google Drive…")
            syncCoordinator.uploadDocumentToDrive(docId).fold(
                onSuccess = { _events.emit("Uploaded PDF to Google Drive") },
                onFailure = { err -> _events.emit(err.localizedMessage ?: "Failed to upload PDF to Google Drive") }
            )
        }
    }

    fun exportAnnotatedPdf(onComplete: (Result<File>) -> Unit) {
        val file = localPdfFile ?: uiState.value.document?.localFilePath?.let { File(it) }?.takeIf { it.exists() }
        if (file == null || !file.exists()) {
            onComplete(Result.failure(IllegalStateException("Local PDF file is not available yet.")))
            return
        }
        val title = uiState.value.document?.title ?: "ScholarInk"
        val byPage = uiState.value.annotations.filter { !it.deleted }.groupBy { it.pageIndex }
        viewModelScope.launch {
            val res = pdfManager.exportFlattenedPdf(file, title, byPage)
            onComplete(res)
        }
    }

    private fun annotationHitTest(ann: PdfAnnotation, nx: Float, ny: Float, tolerance: Float): Boolean {
        if (ann.payload.rects.any { it.contains(nx, ny, padding = tolerance) }) return true
        val bounds = ann.payload.boundingBox()
        if (ann.payload.points.isNotEmpty()) {
            return ann.payload.points.any { pt ->
                val dx = pt.x - nx
                val dy = pt.y - ny
                (dx * dx + dy * dy) <= tolerance * tolerance
            }
        }
        val s = ann.payload.start
        val e = ann.payload.end
        if (s != null && e != null) {
            return distancePointToSegment(nx, ny, s.x, s.y, e.x, e.y) <= tolerance
        }
        return bounds.contains(nx, ny, padding = tolerance)
    }

    private fun distancePointToSegment(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6f) return kotlin.math.hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = x1 + t * dx
        val projY = y1 + t * dy
        return kotlin.math.hypot(px - projX, py - projY)
    }

    private fun simplifyPoints(points: List<NormPoint>): List<NormPoint> {
        if (points.size <= 3) return points
        val out = mutableListOf(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = out.last()
            val cur = points[i]
            val dist = kotlin.math.hypot(cur.x - prev.x, cur.y - prev.y)
            if (dist >= 0.0022f) {
                out.add(cur)
            }
        }
        out.add(points.last())
        return out
    }

    override fun onCleared() {
        super.onCleared()
        syncCoordinator.releaseOpenDocument(docId)
        renderSession?.close()
        renderSession = null
    }
}
