package com.example.ui.screens

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AnnotationTool
import com.example.model.AnnotationType
import com.example.model.PdfAnnotation
import com.example.model.ScrollMode
import com.example.ui.components.AnnotationDock
import com.example.ui.components.PdfPageSurface
import com.example.ui.components.SelectedAnnotationActionBar
import com.example.ui.components.StudyInspectorSheet
import com.example.ui.components.SyncStatusPill
import com.example.ui.components.TextSelectionContextualBar
import com.example.ui.theme.DefaultAnnotationSwatches
import com.example.viewmodel.FitPreset
import com.example.viewmodel.ReaderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private data class PendingNotePlacement(
    val pageIndex: Int,
    val isStickyPin: Boolean,
    val normX: Float,
    val normY: Float,
    val fromSelection: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    isStandaloneWindow: Boolean = false,
    onBack: () -> Unit,
    onOpenSyncCenter: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showInspectorSheet by remember { mutableStateOf(false) }
    var inspectorInitialTab by remember { mutableIntStateOf(0) }
    var showChromeBars by remember { mutableStateOf(true) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var pendingNotePlacement by remember { mutableStateOf<PendingNotePlacement?>(null) }
    var editingNoteAnnotation by remember { mutableStateOf<PdfAnnotation?>(null) }
    var isExportingPdf by remember { mutableStateOf(false) }
    var exportedPdfFile by remember { mutableStateOf<File?>(null) }

    val saveExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val source = exportedPdfFile
        exportedPdfFile = null
        if (destUri != null && source != null && source.exists()) {
            scope.launch {
                val saveRes = withContext(Dispatchers.IO) {
                    runCatching {
                        val outStream = context.contentResolver.openOutputStream(destUri)
                            ?: error("Unable to open destination file.")
                        outStream.use { out ->
                            source.inputStream().use { input ->
                                input.copyTo(out)
                            }
                        }
                    }
                }
                saveRes.fold(
                    onSuccess = { snackbarHostState.showSnackbar("Saved annotated PDF to device") },
                    onFailure = { err ->
                        snackbarHostState.showSnackbar("Save failed: ${err.localizedMessage ?: "Permission denied"}")
                    }
                )
            }
        }
    }

    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var panOffsetY by remember { mutableFloatStateOf(0f) }

    val isCurrentPageBookmarked = remember(state.bookmarks, state.currentPage) {
        state.bookmarks.any { it.pageIndex == state.currentPage && !it.deleted }
    }

    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Hide Android system status & navigation bars in the PDF reader and restore them on exit
    DisposableEffect(view, lifecycleOwner) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        fun enterImmersiveMode() {
            controller?.apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        enterImmersiveMode()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enterImmersiveMode()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller?.apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    var lastInteractionTick by remember { mutableIntStateOf(0) }

    // Set Android Recents window label to document title in multi-window mode
    LaunchedEffect(isStandaloneWindow, state.document?.title) {
        val docTitle = state.document?.title
        if (isStandaloneWindow && !docTitle.isNullOrBlank()) {
            val activity = view.context.findActivity()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity?.setTaskDescription(
                    ActivityManager.TaskDescription.Builder()
                        .setLabel(docTitle)
                        .build()
                )
            } else {
                @Suppress("DEPRECATION")
                activity?.setTaskDescription(ActivityManager.TaskDescription(docTitle))
            }
        }
    }

    LaunchedEffect(state.currentPage) {
        lastInteractionTick++
    }

    // Keep screen awake for 10 minutes longer than system screen timeout after user activity
    LaunchedEffect(state.extendedScreenOn, lastInteractionTick) {
        val window = view.context.findActivity()?.window
        if (state.extendedScreenOn && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            delay(10 * 60 * 1000L)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(view) {
        onDispose {
            view.context.findActivity()?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(state.zoomScale) {
        if (state.zoomScale <= 1.01f) {
            panOffsetX = 0f
            panOffsetY = 0f
        }
    }

    BackHandler {
        when {
            state.textSelection != null -> viewModel.clearTextSelection()
            state.selectedAnnotationId != null -> viewModel.clearSelectedAnnotation()
            state.isFullscreen -> {
                viewModel.toggleFullscreen()
                showChromeBars = true
            }
            else -> onBack()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed && !it.previousPressed }) {
                                lastInteractionTick++
                            }
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                }
        ) {
            when {
                state.isLoadingPdf -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text("Preparing PDF pages…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                !state.loadError.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = state.loadError.orEmpty(),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(onClick = viewModel::retryLoad) {
                                Text("Retry")
                            }
                        }
                    }
                }

                state.pageCount > 0 -> {
                    val annotationsByPage = remember(state.annotations) {
                        state.annotations.filter { !it.deleted }.groupBy { it.pageIndex }
                    }
                    val searchRectsByPage = remember(state.searchResults) {
                        state.searchResults.groupBy({ it.pageIndex }, { it.matchRects })
                            .mapValues { (_, list) -> list.flatten() }
                    }

                    val lazyListState = rememberLazyListState(
                        initialFirstVisibleItemIndex = state.currentPage.coerceIn(0, state.pageCount - 1)
                    )
                    val pagerState = rememberPagerState(
                        initialPage = state.currentPage.coerceIn(0, state.pageCount - 1),
                        pageCount = { state.pageCount }
                    )

                    // Sync programmatic page jumps (search, bookmark, initial restore, scroll-mode switch)
                    LaunchedEffect(state.scrollMode) {
                        val target = state.currentPage.coerceIn(0, state.pageCount - 1)
                        if (state.scrollMode == ScrollMode.VERTICAL_CONTINUOUS) {
                            lazyListState.scrollToItem(target)
                        } else {
                            pagerState.scrollToPage(target)
                        }
                    }

                    LaunchedEffect(Unit) {
                        viewModel.pageNavigationRequest.collect { page ->
                            val target = page.coerceIn(0, state.pageCount - 1)
                            if (state.scrollMode == ScrollMode.VERTICAL_CONTINUOUS) {
                                lazyListState.scrollToItem(target)
                            } else {
                                pagerState.scrollToPage(target)
                            }
                        }
                    }

                    // Report visible page updates back to ViewModel (persists reading progress & syncs)
                    val visibleListPage by remember {
                        derivedStateOf {
                            val layout = lazyListState.layoutInfo
                            if (layout.visibleItemsInfo.isEmpty()) {
                                -1
                            } else {
                                val centerY = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                                layout.visibleItemsInfo.minByOrNull { item ->
                                    kotlin.math.abs((item.offset + item.size / 2) - centerY)
                                }?.index ?: -1
                            }
                        }
                    }

                    LaunchedEffect(visibleListPage, state.scrollMode) {
                        if (state.scrollMode == ScrollMode.VERTICAL_CONTINUOUS && visibleListPage >= 0) {
                            viewModel.onPageChanged(visibleListPage)
                        }
                    }

                    LaunchedEffect(pagerState.currentPage, state.scrollMode) {
                        if (state.scrollMode == ScrollMode.HORIZONTAL_PAGER) {
                            viewModel.onPageChanged(pagerState.currentPage)
                        }
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface)
                    ) {
                        val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(100f)
                        val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(100f)

                        val currentZoomScale by rememberUpdatedState(state.zoomScale)
                        val currentIsZoomLocked by rememberUpdatedState(state.isZoomLocked)
                        val currentActiveTool by rememberUpdatedState(state.activeTool)
                        val currentScrollMode by rememberUpdatedState(state.scrollMode)

                        // Pinch-to-zoom & zoomed pan layer (strictly >= 1.0f fit-to-width minimum)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(viewportW, viewportH) {
                                    awaitEachGesture {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount >= 2) {
                                                val zoomChange = event.calculateZoom()
                                                val panChange = event.calculatePan()
                                                val targetZoom = if (currentIsZoomLocked) {
                                                    currentZoomScale
                                                } else {
                                                    val newZoom = (currentZoomScale * zoomChange).coerceIn(1.0f, 5.0f)
                                                    viewModel.updateZoomScale(newZoom)
                                                    newZoom
                                                }
                                                if (targetZoom > 1.01f) {
                                                    val maxPanX = (viewportW * (targetZoom - 1f)) / 2f
                                                    val maxPanY = (viewportH * (targetZoom - 1f)) / 2f
                                                    panOffsetX = (panOffsetX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                                    panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                                }
                                                event.changes.forEach { it.consume() }
                                            } else if (pressedCount == 1 &&
                                                currentZoomScale > 1.02f &&
                                                currentActiveTool == AnnotationTool.READ_PAN
                                            ) {
                                                val panChange = event.calculatePan()
                                                val maxPanX = (viewportW * (currentZoomScale - 1f)) / 2f
                                                val maxPanY = (viewportH * (currentZoomScale - 1f)) / 2f
                                                val atHorizontalEdge = (panOffsetX <= -maxPanX + 2f && panChange.x < 0f) ||
                                                    (panOffsetX >= maxPanX - 2f && panChange.x > 0f)
                                                val atVerticalEdge = (panOffsetY <= -maxPanY + 2f && panChange.y < 0f) ||
                                                    (panOffsetY >= maxPanY - 2f && panChange.y > 0f)
                                                val canPanX = !atHorizontalEdge && kotlin.math.abs(panChange.x) > 0.5f
                                                val canPanY = currentScrollMode == ScrollMode.HORIZONTAL_PAGER &&
                                                    !atVerticalEdge &&
                                                    kotlin.math.abs(panChange.y) > 0.5f
                                                if (canPanX || (canPanY && kotlin.math.abs(panChange.y) > kotlin.math.abs(panChange.x))) {
                                                    panOffsetX = (panOffsetX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                                    panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                            if (pressedCount == 0) break
                                        }
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = state.zoomScale
                                    scaleY = state.zoomScale
                                    translationX = panOffsetX
                                    translationY = panOffsetY
                                }
                        ) {
                            val pageBuilder: @Composable (Int) -> Unit = { pageIndex ->
                                val dim = remember(pageIndex, state.rotationDegrees) {
                                    viewModel.getPageDimension(pageIndex)
                                }
                                val aspectRatio = dim.heightPt.toFloat() / dim.widthPt.coerceAtLeast(1).toFloat()
                                val pageW = if (state.fitPreset == FitPreset.FIT_WIDTH) {
                                    viewportW.roundToInt()
                                } else {
                                    minOf(viewportW, viewportH / aspectRatio).roundToInt().coerceAtLeast(120)
                                }
                                val pageH = (pageW * aspectRatio).roundToInt().coerceAtLeast(120)

                                PdfPageSurface(
                                    pageIndex = pageIndex,
                                    pageWidthPx = pageW,
                                    pageHeightPx = pageH,
                                    renderZoomScale = state.zoomScale,
                                    rotationDegrees = state.rotationDegrees,
                                    activeTool = state.activeTool,
                                    penColorArgb = state.penColorArgb,
                                    penWidthNorm = state.penWidthNorm,
                                    highlighterColorArgb = state.highlighterColorArgb,
                                    highlighterWidthNorm = state.highlighterWidthNorm,
                                    highlighterOpacity = state.highlighterOpacity,
                                    annotations = annotationsByPage[pageIndex].orEmpty(),
                                    searchHighlightRects = searchRectsByPage[pageIndex].orEmpty(),
                                    textSelection = state.textSelection,
                                    selectedAnnotationId = state.selectedAnnotationId,
                                    renderPage = { idx, targetW -> viewModel.renderPage(idx, targetW) },
                                    onTapPage = {
                                        when {
                                            state.textSelection != null -> viewModel.clearTextSelection()
                                            state.selectedAnnotationId != null -> viewModel.clearSelectedAnnotation()
                                            else -> showChromeBars = !showChromeBars
                                        }
                                    },
                                    onDoubleTapPage = {
                                        if (!state.isZoomLocked) {
                                            val nextZoom = if (state.zoomScale > 1.15f) 1.0f else 2.2f
                                            viewModel.updateZoomScale(nextZoom)
                                            if (nextZoom <= 1.01f) {
                                                panOffsetX = 0f
                                                panOffsetY = 0f
                                            }
                                        }
                                    },
                                    onLongPressText = { nx, ny ->
                                        viewModel.startWordSelection(pageIndex, nx, ny)
                                    },
                                    onDragStartSelectionHandle = { isStart ->
                                        viewModel.startSelectionHandleDrag(isStart)
                                    },
                                    onUpdateSelectionHandle = { isStart, nx, ny ->
                                        viewModel.updateSelectionHandle(isStart, nx, ny)
                                    },
                                    onDragEndSelectionHandle = {
                                        viewModel.endSelectionHandleDrag()
                                    },
                                    onCommitFreehand = { pts, isHigh ->
                                        viewModel.addFreehandStroke(pageIndex, pts, isHigh)
                                    },
                                    onCommitShape = { shapeType, start, end ->
                                        viewModel.addShape(pageIndex, shapeType, start, end)
                                    },
                                    onTapPlaceNote = { isSticky, nx, ny ->
                                        pendingNotePlacement = PendingNotePlacement(
                                            pageIndex = pageIndex,
                                            isStickyPin = isSticky,
                                            normX = nx,
                                            normY = ny
                                        )
                                    },
                                    onTapExistingAnnotation = { ann ->
                                        if (ann.type == AnnotationType.STICKY_NOTE ||
                                            ann.type == AnnotationType.TEXT_NOTE ||
                                            !ann.textContent.isNullOrBlank()
                                        ) {
                                            editingNoteAnnotation = ann
                                        } else {
                                            viewModel.selectAnnotationFromReader(ann)
                                        }
                                    },
                                    onSelectAnnotationAt = { nx, ny ->
                                        viewModel.selectAnnotationAt(pageIndex, nx, ny)
                                    },
                                    onMoveAnnotation = { ann, dx, dy ->
                                        viewModel.moveAnnotation(ann, dx, dy)
                                    },
                                    onResizeAnnotation = { ann, newBounds ->
                                        viewModel.resizeAnnotation(ann, newBounds)
                                    },
                                    onEraseAt = { nx, ny ->
                                        viewModel.eraseAt(pageIndex, nx, ny)
                                    }
                                )
                            }

                            if (state.scrollMode == ScrollMode.VERTICAL_CONTINUOUS) {
                                LazyColumn(
                                    state = lazyListState,
                                    userScrollEnabled = state.activeTool == AnnotationTool.READ_PAN,
                                    contentPadding = PaddingValues(top = 72.dp, bottom = 140.dp),
                                    verticalArrangement = Arrangement.spacedBy(state.pageSpacingDp.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(
                                        count = state.pageCount,
                                        key = { it }
                                    ) { pageIndex ->
                                        pageBuilder(pageIndex)
                                    }
                                }
                            } else {
                                HorizontalPager(
                                    state = pagerState,
                                    userScrollEnabled = state.activeTool == AnnotationTool.READ_PAN && state.zoomScale <= 1.05f,
                                    pageSpacing = state.pageSpacingDp.dp,
                                    modifier = Modifier.fillMaxSize()
                                ) { pageIndex ->
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        pageBuilder(pageIndex)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Non-shifting TopAppBar overlay (fades over PDF without resizing or shifting PDF viewport)
            AnimatedVisibility(
                visible = !state.isFullscreen && showChromeBars,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.96f),
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TopAppBar(
                        windowInsets = WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent
                        ),
                        navigationIcon = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("reader_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to library")
                            }
                        },
                        title = {
                            Column(
                                modifier = Modifier
                                    .clickable(enabled = state.pageCount > 0) { showGoToPageDialog = true }
                            ) {
                                Text(
                                    text = state.document?.title ?: "Loading PDF…",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (state.pageCount > 0) {
                                    Text(
                                        text = buildString {
                                            append("Page ${state.currentPage + 1} of ${state.pageCount} • ${(state.zoomScale * 100).roundToInt()}%")
                                            if (state.isZoomLocked) append(" 🔒")
                                            if (state.document?.syncPaused == true) append(" • Paused")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        actions = {
                            SyncStatusPill(
                                syncStatus = state.syncStatus,
                                onClick = {
                                    viewModel.syncNow()
                                    onOpenSyncCenter()
                                },
                                modifier = Modifier.padding(end = 2.dp)
                            )
                            IconButton(
                                onClick = viewModel::toggleScrollMode,
                                modifier = Modifier.testTag("reader_scroll_mode_button")
                            ) {
                                Icon(
                                    imageVector = if (state.scrollMode == ScrollMode.VERTICAL_CONTINUOUS) {
                                        Icons.Filled.SwapVert
                                    } else {
                                        Icons.Filled.SwapHoriz
                                    },
                                    contentDescription = if (state.scrollMode == ScrollMode.VERTICAL_CONTINUOUS) {
                                        "Switch to horizontal pages"
                                    } else {
                                        "Switch to vertical continuous scroll"
                                    }
                                )
                            }
                            IconButton(
                                onClick = { viewModel.toggleBookmarkForCurrentPage() },
                                modifier = Modifier.testTag("reader_bookmark_button")
                            ) {
                                Icon(
                                    imageVector = if (isCurrentPageBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                    contentDescription = if (isCurrentPageBookmarked) "Remove bookmark" else "Bookmark page",
                                    tint = if (isCurrentPageBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    modifier = Modifier.testTag("reader_menu_button")
                                ) {
                                    Icon(Icons.Filled.MoreVert, "Reader options")
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Search in PDF") },
                                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            inspectorInitialTab = 0
                                            showInspectorSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Study Navigator (Bookmarks & Notes)") },
                                        leadingIcon = { Icon(Icons.Filled.MenuBook, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            inspectorInitialTab = 1
                                            showInspectorSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rotate Pages (${state.rotationDegrees}°)") },
                                        leadingIcon = { Icon(Icons.Filled.RotateRight, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.rotatePages()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (state.fitPreset == FitPreset.FIT_WIDTH) {
                                                    "Fit Whole Page"
                                                } else {
                                                    "Fit to Width (Default)"
                                                }
                                            )
                                        },
                                        leadingIcon = { Icon(Icons.Filled.FitScreen, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            val next = if (state.fitPreset == FitPreset.FIT_WIDTH) {
                                                FitPreset.FIT_PAGE
                                            } else {
                                                FitPreset.FIT_WIDTH
                                            }
                                            viewModel.setFitPreset(next)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Fullscreen Reading") },
                                        leadingIcon = { Icon(Icons.Filled.Fullscreen, null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showChromeBars = true
                                            viewModel.toggleFullscreen()
                                        }
                                    )
                                    val currentDoc = state.document
                                    if (currentDoc != null) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (currentDoc.syncPaused) "Resume Syncing" else "Pause Syncing")
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    if (currentDoc.syncPaused) Icons.Filled.PlayArrow else Icons.Filled.PauseCircleOutline,
                                                    null
                                                )
                                            },
                                            onClick = {
                                                showOverflowMenu = false
                                                viewModel.toggleSyncPaused()
                                            }
                                        )
                                    }
                                    if (currentDoc != null &&
                                        currentDoc.driveFileId.isNullOrBlank() &&
                                        !currentDoc.localFilePath.isNullOrBlank()
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Upload PDF to Google Drive") },
                                            leadingIcon = { Icon(Icons.Filled.CloudUpload, null) },
                                            onClick = {
                                                showOverflowMenu = false
                                                viewModel.uploadToDrive()
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Export Annotated PDF") },
                                        leadingIcon = { Icon(Icons.Filled.PictureAsPdf, null) },
                                        enabled = !isExportingPdf && !state.isLoadingPdf && state.pageCount > 0,
                                        onClick = {
                                            showOverflowMenu = false
                                            isExportingPdf = true
                                            viewModel.exportAnnotatedPdf { result ->
                                                isExportingPdf = false
                                                result.fold(
                                                    onSuccess = { outFile ->
                                                        exportedPdfFile = outFile
                                                    },
                                                    onFailure = { err ->
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(
                                                                "Export failed: ${err.localizedMessage ?: "Unable to export PDF"}"
                                                            )
                                                        }
                                                    }
                                                )
                                            }
                                        },
                                        modifier = Modifier.testTag("export_annotated_pdf_menu")
                                    )
                                }
                            }
                        }
                    )
                }
            }

            // Fullscreen quick-exit pill
            if (state.isFullscreen) {
                Surface(
                    onClick = {
                        viewModel.toggleFullscreen()
                        showChromeBars = true
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                        .padding(12.dp)
                        .size(44.dp)
                        .testTag("reader_fullscreen_exit")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.CloseFullscreen, "Exit fullscreen")
                    }
                }
            }

            // Search step floating banner when search results are active
            if (state.searchResults.isNotEmpty() && !state.isFullscreen) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
                        .padding(top = if (showChromeBars) 72.dp else 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "\"${state.searchQuery}\" (${state.activeSearchIndex + 1}/${state.searchResults.size})",
                            style = MaterialTheme.typography.labelMedium
                        )
                        TextButton(onClick = { viewModel.stepSearchMatch(-1) }) { Text("Prev") }
                        TextButton(onClick = { viewModel.stepSearchMatch(1) }) { Text("Next") }
                        TextButton(onClick = { viewModel.searchText("") }) { Text("Clear") }
                    }
                }
            }

            // Bottom Overlay Stack: Contextual Selection Bar / Selected Annotation Bar / Annotation Dock + Page Scrubber
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val activeSel = state.textSelection
                AnimatedVisibility(
                    visible = activeSel != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    TextSelectionContextualBar(
                        onHighlight = { colorArgb ->
                            viewModel.commitTextMarkup(AnnotationType.TEXT_HIGHLIGHT, colorArgb)
                        },
                        onUnderline = {
                            viewModel.commitTextMarkup(AnnotationType.TEXT_UNDERLINE, state.penColorArgb)
                        },
                        onStrikethrough = {
                            viewModel.commitTextMarkup(AnnotationType.TEXT_STRIKETHROUGH, 0xFFB91C1CL)
                        },
                        onCopy = {
                            val txt = activeSel?.selectedText.orEmpty()
                            if (txt.isNotBlank()) {
                                clipboard.setText(AnnotatedString(txt))
                                scope.launch { snackbarHostState.showSnackbar("Copied to clipboard") }
                            }
                            viewModel.clearTextSelection()
                        },
                        onAddStickyNote = {
                            val firstRect = activeSel?.rects?.firstOrNull()
                            if (activeSel != null && firstRect != null) {
                                pendingNotePlacement = PendingNotePlacement(
                                    pageIndex = activeSel.pageIndex,
                                    isStickyPin = true,
                                    normX = firstRect.left,
                                    normY = firstRect.top,
                                    fromSelection = true
                                )
                            }
                        },
                        onDismiss = viewModel::clearTextSelection
                    )
                }

                val selectedAnn = remember(state.selectedAnnotationId, state.annotations) {
                    state.annotations.firstOrNull { it.id == state.selectedAnnotationId && !it.deleted }
                }
                AnimatedVisibility(
                    visible = selectedAnn != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    if (selectedAnn != null) {
                        SelectedAnnotationActionBar(
                            onRecolor = { newColor ->
                                viewModel.updateAnnotationStyleOrText(selectedAnn, colorArgb = newColor)
                            },
                            onDelete = viewModel::deleteSelectedAnnotation,
                            onClose = viewModel::clearSelectedAnnotation
                        )
                    }
                }

                if (showChromeBars && state.pageCount > 0) {
                    AnnotationDock(
                        activeTool = state.activeTool,
                        isZoomLocked = state.isZoomLocked,
                        penColorArgb = state.penColorArgb,
                        penWidthNorm = state.penWidthNorm,
                        highlighterColorArgb = state.highlighterColorArgb,
                        highlighterWidthNorm = state.highlighterWidthNorm,
                        highlighterOpacity = state.highlighterOpacity,
                        eraserRadiusNorm = state.eraserRadiusNorm,
                        canUndo = state.canUndo,
                        canRedo = state.canRedo,
                        onSelectTool = viewModel::setActiveTool,
                        onToggleZoomLock = viewModel::toggleZoomLock,
                        onPenColorChange = viewModel::setPenColor,
                        onPenWidthChange = viewModel::setPenWidth,
                        onHighlighterColorChange = viewModel::setHighlighterColor,
                        onHighlighterWidthChange = viewModel::setHighlighterWidth,
                        onHighlighterOpacityChange = viewModel::setHighlighterOpacity,
                        onEraserRadiusChange = viewModel::setEraserRadius,
                        onUndo = viewModel::undo,
                        onRedo = viewModel::redo
                    )

                    if (state.pageCount > 1 && state.activeTool == AnnotationTool.READ_PAN) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "${state.currentPage + 1}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Slider(
                                    value = state.currentPage.toFloat(),
                                    onValueChange = { viewModel.jumpToPage(it.roundToInt()) },
                                    valueRange = 0f..(state.pageCount - 1).toFloat(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("reader_page_slider")
                                )
                                Text(
                                    text = "${state.pageCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInspectorSheet) {
        StudyInspectorSheet(
            initialTab = inspectorInitialTab,
            currentPage = state.currentPage,
            bookmarks = state.bookmarks,
            outline = state.outline,
            annotations = state.annotations.filter { !it.deleted },
            searchQuery = state.searchQuery,
            isSearching = state.isSearching,
            searchResults = state.searchResults,
            activeSearchIndex = state.activeSearchIndex,
            onSearchQueryChange = viewModel::searchText,
            onStepSearchMatch = viewModel::stepSearchMatch,
            onJumpToPage = viewModel::jumpToPage,
            onAddBookmark = viewModel::addOrEditBookmark,
            onDeleteBookmark = viewModel::deleteBookmark,
            onDeleteAnnotation = viewModel::deleteAnnotationDirect,
            onDismiss = { showInspectorSheet = false }
        )
    }

    pendingNotePlacement?.let { placement ->
        NoteEditorDialog(
            title = if (placement.isStickyPin) "Add Sticky Note" else "Add Text Annotation",
            initialText = "",
            initialColorArgb = state.highlighterColorArgb,
            onDismiss = { pendingNotePlacement = null },
            onSave = { text, colorArgb ->
                if (placement.fromSelection) {
                    viewModel.commitTextMarkup(AnnotationType.TEXT_HIGHLIGHT, colorArgb, noteText = text)
                } else {
                    viewModel.addNoteAnnotation(
                        pageIndex = placement.pageIndex,
                        isStickyPin = placement.isStickyPin,
                        normX = placement.normX,
                        normY = placement.normY,
                        text = text,
                        colorArgb = colorArgb
                    )
                }
                pendingNotePlacement = null
            }
        )
    }

    editingNoteAnnotation?.let { noteAnn ->
        NoteEditorDialog(
            title = if (noteAnn.type == AnnotationType.STICKY_NOTE) "Sticky Note" else "Study Note",
            initialText = noteAnn.textContent.orEmpty(),
            initialColorArgb = noteAnn.colorArgb,
            anchorQuote = noteAnn.anchorText,
            showDelete = true,
            onDelete = {
                viewModel.deleteAnnotationDirect(noteAnn)
                editingNoteAnnotation = null
            },
            onDismiss = { editingNoteAnnotation = null },
            onSave = { text, colorArgb ->
                viewModel.updateAnnotationStyleOrText(noteAnn, colorArgb = colorArgb, textContent = text)
                editingNoteAnnotation = null
            }
        )
    }

    if (showGoToPageDialog) {
        var pageInput by remember { mutableStateOf("${state.currentPage + 1}") }
        AlertDialog(
            onDismissRequest = { showGoToPageDialog = false },
            title = { Text("Jump to Page") },
            text = {
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Page (1 - ${state.pageCount})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val p = pageInput.toIntOrNull()
                        if (p != null) {
                            viewModel.jumpToPage((p - 1).coerceIn(0, state.pageCount - 1))
                        }
                        showGoToPageDialog = false
                    }
                ) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { showGoToPageDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (isExportingPdf) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Exporting Annotated PDF") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Text("Rendering highlights & pen annotations…")
                }
            },
            confirmButton = {}
        )
    }

    exportedPdfFile?.let { outFile ->
        AlertDialog(
            onDismissRequest = { exportedPdfFile = null },
            title = { Text("Annotated PDF Ready") },
            text = {
                Text("Save \"${outFile.name}\" to your device or open/share it with an external app.")
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            try {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    outFile
                                )
                                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "application/pdf")
                                    clipData = ClipData.newUri(context.contentResolver, outFile.name, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                exportedPdfFile = null
                                context.startActivity(Intent.createChooser(viewIntent, "Open Annotated PDF"))
                            } catch (_: ActivityNotFoundException) {
                                exportedPdfFile = null
                                scope.launch {
                                    snackbarHostState.showSnackbar("No PDF viewer app found. Use Save to Device instead.")
                                }
                            } catch (e: Exception) {
                                exportedPdfFile = null
                                scope.launch {
                                    snackbarHostState.showSnackbar("Open failed: ${e.localizedMessage}")
                                }
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open")
                    }
                    TextButton(
                        onClick = {
                            try {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    outFile
                                )
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/pdf"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, outFile.name)
                                    clipData = ClipData.newUri(context.contentResolver, outFile.name, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                exportedPdfFile = null
                                context.startActivity(Intent.createChooser(share, "Share Annotated PDF"))
                            } catch (e: Exception) {
                                exportedPdfFile = null
                                scope.launch {
                                    snackbarHostState.showSnackbar("Share failed: ${e.localizedMessage}")
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Filled.Share, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Share")
                    }
                    Button(
                        onClick = {
                            saveExportLauncher.launch(outFile.name)
                        },
                        modifier = Modifier.testTag("export_save_device_button")
                    ) {
                        Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { exportedPdfFile = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun NoteEditorDialog(
    title: String,
    initialText: String,
    initialColorArgb: Long,
    anchorQuote: String? = null,
    showDelete: Boolean = false,
    onDelete: () -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (String, Long) -> Unit
) {
    var text by remember { mutableStateOf(initialText) }
    var selectedColor by remember { mutableStateOf(initialColorArgb) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!anchorQuote.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "“$anchorQuote”",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Write your study note…") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DefaultAnnotationSwatches.take(5).forEach { swatch ->
                        val colorLong = swatch.toArgb().toLong() and 0xFFFFFFFFL
                        val isSel = (selectedColor and 0x00FFFFFFL) == (colorLong and 0x00FFFFFFL)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(
                                    width = if (isSel) 2.5.dp else 1.dp,
                                    color = if (isSel) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = colorLong }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(text, selectedColor) },
                enabled = text.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row {
                if (showDelete) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
