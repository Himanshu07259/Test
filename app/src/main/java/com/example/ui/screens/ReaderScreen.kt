package com.example.ui.screens

import android.app.Activity
import android.app.ActivityManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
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
import com.example.model.ReaderColorMode
import com.example.model.ScrollMode
import com.example.ui.components.AnnotationDock
import com.example.ui.components.PdfPageSurface
import com.example.ui.components.RoughWhiteboardOverlay
import com.example.ui.components.SelectedAnnotationActionBar
import com.example.ui.components.StudyInspectorSheet
import com.example.ui.components.SyncStatusPill
import com.example.ui.components.TextSelectionContextualBar
import com.example.ui.theme.DefaultAnnotationSwatches
import com.example.viewmodel.FitPreset
import com.example.viewmodel.ReaderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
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
    val dimensionVersion by viewModel.pageDimensionVersion.collectAsStateWithLifecycle()
    val stickyImageVersion by viewModel.stickyImageVersion.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showInspectorSheet by remember { mutableStateOf(false) }
    var inspectorInitialTab by remember { mutableIntStateOf(0) }
    var showChromeBars by remember { mutableStateOf(true) }
    var isWhiteboardOpen by remember(state.document?.id) { mutableStateOf(false) }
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

    var liveZoomScale by remember { mutableFloatStateOf(state.zoomScale) }
    var isPinching by remember { mutableStateOf(false) }
    var zoomAnimJob by remember { mutableStateOf<Job?>(null) }
    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var panOffsetY by remember { mutableFloatStateOf(0f) }
    var gestureBoxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var lastPanDragEndMs by remember { mutableStateOf(0L) }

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

    LaunchedEffect(state.zoomScale, isPinching) {
        if (!isPinching && zoomAnimJob?.isActive != true && abs(liveZoomScale - state.zoomScale) > 0.005f) {
            liveZoomScale = state.zoomScale
        }
        if (!isPinching && zoomAnimJob?.isActive != true && state.zoomScale <= 1.01f) {
            panOffsetX = 0f
            panOffsetY = 0f
        }
    }

    LaunchedEffect(state.scrollMode) {
        panOffsetY = 0f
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

                    val readerBackdropColor = when (state.colorMode) {
                        ReaderColorMode.DAY -> MaterialTheme.colorScheme.surface
                        ReaderColorMode.NIGHT -> Color(0xFF171A1F)
                        ReaderColorMode.NIGHT_CONTRAST -> Color.Black
                        ReaderColorMode.WARM -> Color(0xFFF3E5C8)
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(readerBackdropColor)
                    ) {
                        val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(100f)
                        val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(100f)
                        val touchSlop = LocalViewConfiguration.current.touchSlop

                        LaunchedEffect(state.zoomScale, viewportW, viewportH) {
                            if (!isPinching && zoomAnimJob?.isActive != true) {
                                val maxPanX = (viewportW * (state.zoomScale - 1f).coerceAtLeast(0f)) / 2f
                                val maxPanY = (viewportH * (state.zoomScale - 1f).coerceAtLeast(0f)) / 2f
                                panOffsetX = if (state.zoomScale <= 1.01f) 0f else panOffsetX.coerceIn(-maxPanX, maxPanX)
                                panOffsetY = if (state.zoomScale <= 1.01f) 0f else panOffsetY.coerceIn(-maxPanY, maxPanY)
                            }
                        }

                        val currentIsMoveLocked by rememberUpdatedState(state.isMoveLocked)
                        val currentActiveTool by rememberUpdatedState(state.activeTool)
                        val currentScrollMode by rememberUpdatedState(state.scrollMode)
                        val currentPageIndex by rememberUpdatedState(state.currentPage)
                        val totalPageCount by rememberUpdatedState(state.pageCount)

                        // Smooth focal-point pinch-to-zoom, free diagonal panning & optional Moving Lock gesture layer
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .onGloballyPositioned { gestureBoxCoords = it }
                                .pointerInput(viewportW, viewportH, touchSlop) {
                                    awaitEachGesture {
                                        var accumDx = 0f
                                        var accumDy = 0f
                                        var pastSlop = false
                                        var appliedInitialAccumDx = false
                                        var lockedPagerAxis = 0
                                        var lockedPagerDragX = 0f
                                        var sawMultiTouch = false
                                        var maxPressedCount = 0

                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount > maxPressedCount) maxPressedCount = pressedCount

                                            if (pressedCount >= 2) {
                                                if (!sawMultiTouch) {
                                                    sawMultiTouch = true
                                                    zoomAnimJob?.cancel()
                                                    zoomAnimJob = null
                                                    isPinching = true
                                                }
                                                lockedPagerAxis = 0
                                                lockedPagerDragX = 0f

                                                val zoomChange = event.calculateZoom()
                                                val centroidNew = event.calculateCentroid(useCurrent = true)
                                                val centroidOld = event.calculateCentroid(useCurrent = false)
                                                val oldZoom = liveZoomScale
                                                val newZoom = (oldZoom * zoomChange).coerceIn(1.0f, 5.0f)
                                                liveZoomScale = newZoom

                                                val maxPanX = (viewportW * (newZoom - 1f).coerceAtLeast(0f)) / 2f
                                                val maxPanY = (viewportH * (newZoom - 1f).coerceAtLeast(0f)) / 2f

                                                if (centroidNew.isSpecified && centroidOld.isSpecified && oldZoom > 0f) {
                                                    val ratio = newZoom / oldZoom
                                                    val centerX = viewportW / 2f
                                                    val centerY = viewportH / 2f
                                                    if (!currentIsMoveLocked && newZoom > 1.01f) {
                                                        val nextX = (centroidNew.x - centerX) -
                                                            ((centroidOld.x - centerX) - panOffsetX) * ratio
                                                        panOffsetX = nextX.coerceIn(-maxPanX, maxPanX)
                                                    } else {
                                                        panOffsetX = panOffsetX.coerceIn(-maxPanX, maxPanX)
                                                    }
                                                    if (newZoom > 1.01f) {
                                                        val nextY = (centroidNew.y - centerY) -
                                                            ((centroidOld.y - centerY) - panOffsetY) * ratio
                                                        panOffsetY = nextY.coerceIn(-maxPanY, maxPanY)
                                                    } else {
                                                        panOffsetY = 0f
                                                    }
                                                } else {
                                                    panOffsetX = panOffsetX.coerceIn(-maxPanX, maxPanX)
                                                    panOffsetY = panOffsetY.coerceIn(-maxPanY, maxPanY)
                                                }
                                                event.changes.forEach { it.consume() }
                                            } else if (pressedCount == 1 &&
                                                !sawMultiTouch &&
                                                currentActiveTool == AnnotationTool.READ_PAN &&
                                                zoomAnimJob?.isActive != true
                                            ) {
                                                val panChange = event.calculatePan()
                                                accumDx += panChange.x
                                                accumDy += panChange.y
                                                if (!pastSlop && hypot(accumDx, accumDy) > touchSlop) {
                                                    pastSlop = true
                                                }

                                                if (pastSlop) {
                                                    if (currentIsMoveLocked) {
                                                        if (lockedPagerAxis == 0) {
                                                            lockedPagerAxis = if (abs(accumDx) > abs(accumDy) * 1.15f) 1 else 2
                                                        }
                                                        if (lockedPagerAxis == 1) {
                                                            if (currentScrollMode == ScrollMode.HORIZONTAL_PAGER) {
                                                                val deltaX = if (!appliedInitialAccumDx) {
                                                                    appliedInitialAccumDx = true
                                                                    accumDx
                                                                } else {
                                                                    panChange.x
                                                                }
                                                                lockedPagerDragX += deltaX
                                                                if (abs(lockedPagerDragX) > touchSlop) {
                                                                    event.changes.forEach { it.consume() }
                                                                }
                                                            } else if (liveZoomScale > 1.02f) {
                                                                event.changes.forEach { it.consume() }
                                                            }
                                                        } else if (liveZoomScale > 1.02f) {
                                                            val maxPanY = (viewportH * (liveZoomScale - 1f)) / 2f
                                                            if (currentScrollMode == ScrollMode.HORIZONTAL_PAGER) {
                                                                val atEdge = (panOffsetY <= -maxPanY + 2f && panChange.y < 0f) ||
                                                                    (panOffsetY >= maxPanY - 2f && panChange.y > 0f)
                                                                if (!atEdge) {
                                                                    panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                                                    event.changes.forEach { it.consume() }
                                                                }
                                                            } else {
                                                                val dy = panChange.y
                                                                val handleTopSlack = !lazyListState.canScrollBackward &&
                                                                    ((dy > 0f && panOffsetY < maxPanY - 0.5f) ||
                                                                        (dy < 0f && panOffsetY > 0.5f))
                                                                val handleBottomSlack = !lazyListState.canScrollForward &&
                                                                    ((dy < 0f && panOffsetY > -maxPanY + 0.5f) ||
                                                                        (dy > 0f && panOffsetY < -0.5f))
                                                                if (handleTopSlack) {
                                                                    panOffsetY = (panOffsetY + dy).coerceIn(
                                                                        if (dy < 0f) 0f else -maxPanY,
                                                                        maxPanY
                                                                    )
                                                                    event.changes.forEach { it.consume() }
                                                                } else if (handleBottomSlack) {
                                                                    panOffsetY = (panOffsetY + dy).coerceIn(
                                                                        -maxPanY,
                                                                        if (dy > 0f) 0f else maxPanY
                                                                    )
                                                                    event.changes.forEach { it.consume() }
                                                                }
                                                            }
                                                        }
                                                    } else if (liveZoomScale > 1.02f) {
                                                        // Unrestricted diagonal & free movement in normal mode
                                                        val maxPanX = (viewportW * (liveZoomScale - 1f)) / 2f
                                                        val maxPanY = (viewportH * (liveZoomScale - 1f)) / 2f
                                                        val deltaX = if (!appliedInitialAccumDx) {
                                                            appliedInitialAccumDx = true
                                                            accumDx
                                                        } else {
                                                            panChange.x
                                                        }

                                                        if (currentScrollMode == ScrollMode.HORIZONTAL_PAGER) {
                                                            panOffsetX = (panOffsetX + deltaX).coerceIn(-maxPanX, maxPanX)
                                                            panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                                            event.changes.forEach { it.consume() }
                                                        } else {
                                                            panOffsetX = (panOffsetX + deltaX).coerceIn(-maxPanX, maxPanX)
                                                            val dy = panChange.y
                                                            val handleTopSlack = !lazyListState.canScrollBackward &&
                                                                ((dy > 0f && panOffsetY < maxPanY - 0.5f) ||
                                                                    (dy < 0f && panOffsetY > 0.5f))
                                                            val handleBottomSlack = !lazyListState.canScrollForward &&
                                                                ((dy < 0f && panOffsetY > -maxPanY + 0.5f) ||
                                                                    (dy > 0f && panOffsetY < -0.5f))
                                                            if (handleTopSlack) {
                                                                panOffsetY = (panOffsetY + dy).coerceIn(
                                                                    if (dy < 0f) 0f else -maxPanY,
                                                                    maxPanY
                                                                )
                                                                event.changes.forEach { it.consume() }
                                                            } else if (handleBottomSlack) {
                                                                panOffsetY = (panOffsetY + dy).coerceIn(
                                                                    -maxPanY,
                                                                    if (dy > 0f) 0f else maxPanY
                                                                )
                                                                event.changes.forEach { it.consume() }
                                                            } else if (abs(accumDy) <= touchSlop * 0.5f && abs(panChange.y) < 1.5f) {
                                                                event.changes.forEach { it.consume() }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (pressedCount < 2 && sawMultiTouch && isPinching) {
                                                isPinching = false
                                                viewModel.updateZoomScale(liveZoomScale)
                                            }

                                            if (pressedCount == 0) {
                                                if (pastSlop && maxPressedCount == 1 && liveZoomScale > 1.02f) {
                                                    lastPanDragEndMs = System.currentTimeMillis()
                                                }
                                                if (!sawMultiTouch &&
                                                    currentIsMoveLocked &&
                                                    currentScrollMode == ScrollMode.HORIZONTAL_PAGER &&
                                                    currentActiveTool == AnnotationTool.READ_PAN &&
                                                    lockedPagerAxis == 1
                                                ) {
                                                    val threshold = viewportW * 0.17f
                                                    if (lockedPagerDragX <= -threshold && currentPageIndex < totalPageCount - 1) {
                                                        val target = currentPageIndex + 1
                                                        panOffsetX = 0f
                                                        panOffsetY = 0f
                                                        scope.launch { pagerState.animateScrollToPage(target) }
                                                    } else if (lockedPagerDragX >= threshold && currentPageIndex > 0) {
                                                        val target = currentPageIndex - 1
                                                        panOffsetX = 0f
                                                        panOffsetY = 0f
                                                        scope.launch { pagerState.animateScrollToPage(target) }
                                                    }
                                                }
                                                break
                                            }
                                        }
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = liveZoomScale
                                    scaleY = liveZoomScale
                                    translationX = panOffsetX
                                    translationY = panOffsetY
                                }
                        ) {
                            val pageBuilder: @Composable (Int) -> Unit = { pageIndex ->
                                val dim = remember(pageIndex, state.rotationDegrees, dimensionVersion) {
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
                                    colorMode = state.colorMode,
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
                                        if (System.currentTimeMillis() - lastPanDragEndMs >= 150L) {
                                            when {
                                                state.textSelection != null -> viewModel.clearTextSelection()
                                                state.selectedAnnotationId != null -> viewModel.clearSelectedAnnotation()
                                                else -> showChromeBars = !showChromeBars
                                            }
                                        }
                                    },
                                    onDoubleTapPage = { winOffset ->
                                        val startZoom = liveZoomScale
                                        val startPanX = panOffsetX
                                        val startPanY = panOffsetY
                                        val targetZoom = if (startZoom > 1.15f) 1.0f else 2.2f
                                        val maxPanX = (viewportW * (targetZoom - 1f)) / 2f
                                        val maxPanY = (viewportH * (targetZoom - 1f)) / 2f
                                        val (targetPanX, targetPanY) = if (targetZoom <= 1.01f) {
                                            0f to 0f
                                        } else {
                                            val focal = if (winOffset != Offset.Unspecified && gestureBoxCoords != null) {
                                                gestureBoxCoords!!.windowToLocal(winOffset)
                                            } else {
                                                Offset(viewportW / 2f, viewportH / 2f)
                                            }
                                            val ratio = targetZoom / startZoom.coerceAtLeast(1f)
                                            val cx = viewportW / 2f
                                            val cy = viewportH / 2f
                                            val tx = if (!state.isMoveLocked) {
                                                ((focal.x - cx) - ((focal.x - cx) - startPanX) * ratio)
                                                    .coerceIn(-maxPanX, maxPanX)
                                            } else {
                                                startPanX.coerceIn(-maxPanX, maxPanX)
                                            }
                                            val ty = ((focal.y - cy) - ((focal.y - cy) - startPanY) * ratio)
                                                .coerceIn(-maxPanY, maxPanY)
                                            tx to ty
                                        }
                                        zoomAnimJob?.cancel()
                                        zoomAnimJob = scope.launch {
                                            val anim = Animatable(0f)
                                            anim.animateTo(
                                                targetValue = 1f,
                                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                            ) {
                                                val t = value
                                                liveZoomScale = startZoom + (targetZoom - startZoom) * t
                                                panOffsetX = startPanX + (targetPanX - startPanX) * t
                                                panOffsetY = startPanY + (targetPanY - startPanY) * t
                                            }
                                            liveZoomScale = targetZoom
                                            panOffsetX = targetPanX
                                            panOffsetY = targetPanY
                                            viewModel.updateZoomScale(targetZoom)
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
                                            !ann.textContent.isNullOrBlank() ||
                                            ann.payload.images.isNotEmpty()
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
                                    userScrollEnabled = state.activeTool == AnnotationTool.READ_PAN && !isPinching,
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
                                    userScrollEnabled = state.activeTool == AnnotationTool.READ_PAN &&
                                        state.zoomScale <= 1.05f &&
                                        !isPinching &&
                                        !state.isMoveLocked,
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

            if (isWhiteboardOpen && state.pageCount > 0) {
                val wbDocId = state.document?.id ?: "default"
                RoughWhiteboardOverlay(
                    docId = wbDocId,
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                )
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
                                            if (state.isMoveLocked) append(" 🔒")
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
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    Text(
                                        text = "Reading Color Mode",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilterChip(
                                                selected = state.colorMode == ReaderColorMode.DAY,
                                                onClick = { viewModel.setColorMode(ReaderColorMode.DAY) },
                                                label = { Text("Day", style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.testTag("reading_mode_day")
                                            )
                                            FilterChip(
                                                selected = state.colorMode == ReaderColorMode.NIGHT,
                                                onClick = { viewModel.setColorMode(ReaderColorMode.NIGHT) },
                                                label = { Text("Night", style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.testTag("reading_mode_night")
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilterChip(
                                                selected = state.colorMode == ReaderColorMode.NIGHT_CONTRAST,
                                                onClick = { viewModel.setColorMode(ReaderColorMode.NIGHT_CONTRAST) },
                                                label = { Text("Night Contrast", style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.testTag("reading_mode_night_contrast")
                                            )
                                            FilterChip(
                                                selected = state.colorMode == ReaderColorMode.WARM,
                                                onClick = { viewModel.setColorMode(ReaderColorMode.WARM) },
                                                label = { Text("Warm", style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.testTag("reading_mode_warm")
                                            )
                                        }
                                    }
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    DropdownMenuItem(
                                        text = { Text("Tools Bar") },
                                        trailingIcon = {
                                            Switch(
                                                checked = state.isToolsBarEnabled,
                                                onCheckedChange = null
                                            )
                                        },
                                        onClick = { viewModel.toggleToolsBar() },
                                        modifier = Modifier.testTag("toggle_tools_bar_menu")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Page Number Bar") },
                                        trailingIcon = {
                                            Switch(
                                                checked = state.isPageBarEnabled,
                                                onCheckedChange = null
                                            )
                                        },
                                        onClick = { viewModel.togglePageBar() },
                                        modifier = Modifier.testTag("toggle_page_bar_menu")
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
                        onWebSearch = {
                            val txt = activeSel?.selectedText?.trim().orEmpty()
                            if (txt.isNotBlank()) {
                                val googleAppIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                                    putExtra(SearchManager.QUERY, txt)
                                    setPackage("com.google.android.googlequicksearchbox")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                val genericSearchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                                    putExtra(SearchManager.QUERY, txt)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                val queryUrl = "https://www.google.com/search?q=${Uri.encode(txt)}"
                                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(queryUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                val launched = runCatching { context.startActivity(googleAppIntent); true }.getOrDefault(false) ||
                                    runCatching { context.startActivity(genericSearchIntent); true }.getOrDefault(false) ||
                                    runCatching { context.startActivity(browserIntent); true }.getOrDefault(false)
                                if (!launched) {
                                    scope.launch { snackbarHostState.showSnackbar("No Google or browser app found to search the web") }
                                }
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
                        val isEditableNote = selectedAnn.type == AnnotationType.TEXT_NOTE ||
                            selectedAnn.type == AnnotationType.STICKY_NOTE ||
                            !selectedAnn.textContent.isNullOrBlank() ||
                            selectedAnn.payload.images.isNotEmpty()
                        val isResizableNote = selectedAnn.type == AnnotationType.TEXT_NOTE ||
                            selectedAnn.type == AnnotationType.STICKY_NOTE
                        SelectedAnnotationActionBar(
                            onRecolor = { newColor ->
                                viewModel.updateAnnotationStyleOrText(selectedAnn, colorArgb = newColor)
                            },
                            onDelete = viewModel::deleteSelectedAnnotation,
                            onClose = viewModel::clearSelectedAnnotation,
                            onEdit = if (isEditableNote) {
                                {
                                    editingNoteAnnotation = selectedAnn
                                    viewModel.clearSelectedAnnotation()
                                }
                            } else {
                                null
                            },
                            showSizeControls = isResizableNote,
                            onDecreaseSize = { viewModel.stepAnnotationSize(selectedAnn, increase = false) },
                            onIncreaseSize = { viewModel.stepAnnotationSize(selectedAnn, increase = true) }
                        )
                    }
                }

                if (showChromeBars && state.pageCount > 0) {
                    if (state.isToolsBarEnabled) {
                        AnnotationDock(
                            activeTool = state.activeTool,
                            isMoveLocked = state.isMoveLocked,
                            penColorArgb = state.penColorArgb,
                            penWidthNorm = state.penWidthNorm,
                            highlighterColorArgb = state.highlighterColorArgb,
                            highlighterWidthNorm = state.highlighterWidthNorm,
                            highlighterOpacity = state.highlighterOpacity,
                            eraserRadiusNorm = state.eraserRadiusNorm,
                            textNoteSizeNorm = state.textNoteSizeNorm,
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            onSelectTool = viewModel::setActiveTool,
                            onToggleMoveLock = viewModel::toggleMoveLock,
                            onPenColorChange = viewModel::setPenColor,
                            onPenWidthChange = viewModel::setPenWidth,
                            onHighlighterColorChange = viewModel::setHighlighterColor,
                            onHighlighterWidthChange = viewModel::setHighlighterWidth,
                            onHighlighterOpacityChange = viewModel::setHighlighterOpacity,
                            onEraserRadiusChange = viewModel::setEraserRadius,
                            onTextNoteSizeChange = viewModel::setTextNoteSizeNorm,
                            onUndo = viewModel::undo,
                            onRedo = viewModel::redo,
                            isWhiteboardOpen = isWhiteboardOpen,
                            onToggleWhiteboard = { isWhiteboardOpen = !isWhiteboardOpen }
                        )
                    }

                    if (state.pageCount > 1 &&
                        state.isPageBarEnabled &&
                        state.activeTool == AnnotationTool.READ_PAN
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
                            modifier = Modifier
                                .fillMaxWidth(0.76f)
                                .widthIn(max = 320.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .height(34.dp)
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${state.currentPage + 1}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Slider(
                                    value = state.currentPage.toFloat(),
                                    onValueChange = { viewModel.jumpToPage(it.roundToInt()) },
                                    valueRange = 0f..(state.pageCount - 1).toFloat(),
                                    thumb = {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary)
                                        )
                                    },
                                    track = { sliderState ->
                                        val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start)
                                            .coerceAtLeast(1f)
                                        val fraction = ((sliderState.value - sliderState.valueRange.start) / span)
                                            .coerceIn(0f, 1f)
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(fraction)
                                                    .height(4.dp)
                                                    .background(MaterialTheme.colorScheme.primary)
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("reader_page_slider")
                                )
                                Text(
                                    text = "${state.pageCount}",
                                    style = MaterialTheme.typography.labelSmall,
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
        val isTextNote = !placement.isStickyPin && !placement.fromSelection
        NoteEditorDialog(
            title = if (placement.isStickyPin) "Add Sticky Note" else "Add Text Annotation",
            initialText = "",
            initialColorArgb = if (placement.isStickyPin) state.highlighterColorArgb else state.penColorArgb,
            initialImages = emptyList(),
            allowImages = placement.isStickyPin,
            allowFontSize = isTextNote,
            initialFontSizeNorm = state.textNoteSizeNorm,
            stickyImageVersion = stickyImageVersion,
            onEncodeImage = viewModel::encodeStickyNoteImage,
            onLoadImageBitmap = viewModel::loadStickyImageBitmap,
            onDismiss = { pendingNotePlacement = null },
            onSave = { text, colorArgb, images, fontSizeNorm ->
                if (placement.fromSelection) {
                    viewModel.commitTextMarkup(
                        type = AnnotationType.TEXT_HIGHLIGHT,
                        colorArgb = colorArgb,
                        noteText = text,
                        noteImages = images
                    )
                } else {
                    if (isTextNote && fontSizeNorm != null) {
                        viewModel.setTextNoteSizeNorm(fontSizeNorm)
                    }
                    viewModel.addNoteAnnotation(
                        pageIndex = placement.pageIndex,
                        isStickyPin = placement.isStickyPin,
                        normX = placement.normX,
                        normY = placement.normY,
                        text = text,
                        colorArgb = colorArgb,
                        images = images,
                        fontSizeNorm = if (isTextNote) fontSizeNorm else null
                    )
                }
                pendingNotePlacement = null
            }
        )
    }

    editingNoteAnnotation?.let { noteAnn ->
        val supportsImages = noteAnn.type == AnnotationType.STICKY_NOTE ||
            noteAnn.type.isTextMarkup ||
            noteAnn.payload.images.isNotEmpty()
        val isTextNote = noteAnn.type == AnnotationType.TEXT_NOTE
        val isMoveResizable = noteAnn.type == AnnotationType.TEXT_NOTE || noteAnn.type == AnnotationType.STICKY_NOTE
        NoteEditorDialog(
            title = when (noteAnn.type) {
                AnnotationType.STICKY_NOTE -> "Sticky Note"
                AnnotationType.TEXT_NOTE -> "Edit Text Annotation"
                else -> "Study Note"
            },
            initialText = noteAnn.textContent.orEmpty(),
            initialColorArgb = noteAnn.colorArgb,
            initialImages = noteAnn.payload.images,
            allowImages = supportsImages,
            allowFontSize = isTextNote,
            initialFontSizeNorm = noteAnn.payload.fontSizeNorm ?: state.textNoteSizeNorm,
            showMoveResize = isMoveResizable,
            anchorQuote = noteAnn.anchorText,
            showDelete = true,
            stickyImageVersion = stickyImageVersion,
            onEncodeImage = viewModel::encodeStickyNoteImage,
            onLoadImageBitmap = viewModel::loadStickyImageBitmap,
            onMoveResize = {
                editingNoteAnnotation = null
                viewModel.selectAnnotationFromReader(noteAnn)
            },
            onDelete = {
                viewModel.deleteAnnotationDirect(noteAnn)
                editingNoteAnnotation = null
            },
            onDismiss = { editingNoteAnnotation = null },
            onSave = { text, colorArgb, images, fontSizeNorm ->
                if (isTextNote && fontSizeNorm != null) {
                    viewModel.setTextNoteSizeNorm(fontSizeNorm)
                }
                viewModel.updateAnnotationStyleOrText(
                    before = noteAnn,
                    colorArgb = colorArgb,
                    textContent = text,
                    images = if (supportsImages) images else null,
                    fontSizeNorm = if (isTextNote) fontSizeNorm else null
                )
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
    initialImages: List<String> = emptyList(),
    allowImages: Boolean = false,
    allowFontSize: Boolean = false,
    initialFontSizeNorm: Float = 0.032f,
    showMoveResize: Boolean = false,
    anchorQuote: String? = null,
    showDelete: Boolean = false,
    stickyImageVersion: Int = 0,
    onEncodeImage: suspend (Uri) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    onLoadImageBitmap: (suspend (String, Int?) -> Bitmap?)? = null,
    onMoveResize: () -> Unit = {},
    onDelete: () -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (String, Long, List<String>, Float?) -> Unit
) {
    val context = LocalContext.current
    val dialogScope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initialText) }
    var selectedColor by remember { mutableStateOf(initialColorArgb) }
    var fontSizeNorm by remember { mutableFloatStateOf(initialFontSizeNorm.coerceIn(0.016f, 0.09f)) }
    var images by remember { mutableStateOf(initialImages) }
    var isEncodingImage by remember { mutableStateOf(false) }
    var imageError by remember { mutableStateOf<String?>(null) }
    var previewImageEntry by remember { mutableStateOf<String?>(null) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            dialogScope.launch {
                isEncodingImage = true
                imageError = null
                val added = mutableListOf<String>()
                var failedCount = 0
                var lastErrorMsg: String? = null
                for (uri in uris) {
                    onEncodeImage(uri).fold(
                        onSuccess = { encoded -> added += encoded },
                        onFailure = { err ->
                            failedCount++
                            lastErrorMsg = err.localizedMessage
                        }
                    )
                }
                if (added.isNotEmpty()) {
                    images = images + added
                }
                if (failedCount > 0) {
                    imageError = if (failedCount == 1) {
                        lastErrorMsg ?: "Could not attach image."
                    } else {
                        "Could not attach $failedCount selected images."
                    }
                }
                isEncodingImage = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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
                if (allowImages) {
                    if (images.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            images.forEachIndexed { idx, encoded ->
                                val thumbState by produceState<Pair<Boolean, Bitmap?>>(
                                    initialValue = true to null,
                                    key1 = encoded,
                                    key2 = stickyImageVersion
                                ) {
                                    val loaded = withContext(Dispatchers.IO) {
                                        onLoadImageBitmap?.invoke(encoded, 256)
                                            ?: com.example.pdf.PdfDocumentManager.decodeStickyImageBitmap(
                                                context = context,
                                                entry = encoded,
                                                maxDimPx = 256
                                            )
                                    }
                                    value = false to loaded
                                }
                                val (isLoadingThumb, bmp) = thumbState
                                Box(
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                                        .clickable { previewImageEntry = encoded }
                                        .testTag("sticky_note_image_thumb_$idx")
                                ) {
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "Attached note image ${idx + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else if (isLoadingThumb) {
                                        CircularProgressIndicator(
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .size(22.dp),
                                            strokeWidth = 2.dp
                                        )
                                    }
                                    Surface(
                                        onClick = {
                                            images = images.toMutableList().apply { removeAt(idx) }
                                        },
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.68f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                            .testTag("sticky_note_image_remove_$idx")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Remove image",
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isEncodingImage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sticky_note_add_image_button")
                    ) {
                        if (isEncodingImage) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Attaching image…")
                        } else {
                            Icon(Icons.Filled.AddPhotoAlternate, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (images.isEmpty()) "Add Images"
                                else "Add More Images (${images.size} attached)"
                            )
                        }
                    }
                    if (!imageError.isNullOrBlank()) {
                        Text(
                            text = imageError.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (allowFontSize) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Text Size (${(fontSizeNorm * 500).roundToInt()} pt)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = fontSizeNorm,
                            onValueChange = { fontSizeNorm = it },
                            valueRange = 0.016f..0.09f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("note_editor_font_size_slider")
                        )
                    }
                }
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
                onClick = { onSave(text, selectedColor, images, if (allowFontSize) fontSizeNorm else null) },
                enabled = !isEncodingImage && (text.isNotBlank() || images.isNotEmpty()),
                modifier = Modifier.testTag("note_editor_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (showMoveResize) {
                    TextButton(
                        onClick = onMoveResize,
                        modifier = Modifier.testTag("note_editor_move_resize_button")
                    ) {
                        Text("Resize")
                    }
                }
                if (showDelete) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )

    previewImageEntry?.let { encoded ->
        val fullPreviewState by produceState<Pair<Boolean, Bitmap?>>(
            initialValue = true to null,
            key1 = encoded,
            key2 = stickyImageVersion
        ) {
            val loaded = withContext(Dispatchers.IO) {
                onLoadImageBitmap?.invoke(encoded, 4096)
                    ?: com.example.pdf.PdfDocumentManager.decodeStickyImageBitmap(
                        context = context,
                        entry = encoded,
                        maxDimPx = 4096
                    )
            }
            value = false to loaded
        }
        val (isLoadingFull, fullBmp) = fullPreviewState
        var imgScale by remember(encoded) { mutableFloatStateOf(1f) }
        var imgOffset by remember(encoded) { mutableStateOf(Offset.Zero) }
        var viewportSize by remember(encoded) { mutableStateOf(IntSize.Zero) }

        fun clampImageOffset(raw: Offset, scale: Float, size: IntSize): Offset {
            if (scale <= 1.001f || size.width <= 0 || size.height <= 0) return Offset.Zero
            val maxX = (size.width * (scale - 1f)) * 0.5f
            val maxY = (size.height * (scale - 1f)) * 0.5f
            return Offset(
                x = raw.x.coerceIn(-maxX, maxX),
                y = raw.y.coerceIn(-maxY, maxY)
            )
        }

        Dialog(
            onDismissRequest = { previewImageEntry = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(encoded) {
                        detectTapGestures(
                            onDoubleTap = { tapPos ->
                                if (imgScale > 1.05f) {
                                    imgScale = 1f
                                    imgOffset = Offset.Zero
                                } else {
                                    val targetScale = 2.5f
                                    val center = Offset(viewportSize.width * 0.5f, viewportSize.height * 0.5f)
                                    val focusOffset = (center - tapPos) * (targetScale - 1f)
                                    imgScale = targetScale
                                    imgOffset = clampImageOffset(focusOffset, targetScale, viewportSize)
                                }
                            }
                        )
                    }
                    .pointerInput(encoded) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                val zoomChange = if (pressedCount >= 2) event.calculateZoom() else 1f
                                val panChange = event.calculatePan()

                                if (pressedCount >= 2 || imgScale > 1.001f) {
                                    val oldScale = imgScale
                                    val newScale = (oldScale * zoomChange).coerceIn(1f, 6f)
                                    val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val center = Offset(viewportSize.width * 0.5f, viewportSize.height * 0.5f)
                                    val nextOffset = if (pressedCount >= 2 && centroid.isSpecified) {
                                        val centroidFromCenter = centroid - center
                                        (imgOffset - centroidFromCenter) * ratio + centroidFromCenter + panChange
                                    } else {
                                        imgOffset + panChange
                                    }
                                    imgScale = newScale
                                    imgOffset = clampImageOffset(nextOffset, newScale, viewportSize)
                                    if (pressedCount >= 2 || panChange != Offset.Zero) {
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (fullBmp != null) {
                    Image(
                        bitmap = fullBmp.asImageBitmap(),
                        contentDescription = "Full sticky note image",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp)
                            .graphicsLayer {
                                scaleX = imgScale
                                scaleY = imgScale
                                translationX = imgOffset.x
                                translationY = imgOffset.y
                            }
                            .testTag("sticky_image_preview_zoomable")
                    )
                } else if (isLoadingFull) {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                } else {
                    Text(
                        text = "Image unavailable offline. Connect Google Drive to view.",
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(24.dp)
                    )
                }
                if (imgScale > 1.02f) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Black.copy(alpha = 0.68f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(18.dp)
                            .clickable {
                                imgScale = 1f
                                imgOffset = Offset.Zero
                            }
                            .testTag("sticky_image_preview_zoom_reset")
                    ) {
                        Text(
                            text = "${(imgScale * 100f).roundToInt()}%",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { previewImageEntry = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .testTag("sticky_image_preview_close")
                ) {
                    Icon(Icons.Filled.Close, "Close image preview", tint = Color.White)
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
