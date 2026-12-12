package com.example.ui.components

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.withTimeoutOrNull
import com.example.model.AnnotationPayload
import com.example.model.AnnotationTool
import com.example.model.AnnotationType
import com.example.model.NormPoint
import com.example.model.NormRect
import com.example.model.PdfAnnotation
import com.example.model.ReaderColorMode
import com.example.pdf.rotateNormalizedPoint
import com.example.pdf.unrotateNormalizedPoint
import com.example.viewmodel.TextSelectionState
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val STICKY_NOTE_HOLD_TO_MOVE_MS = 1500L

@Composable
fun PdfPageSurface(
    pageIndex: Int,
    pageWidthPx: Int,
    pageHeightPx: Int,
    renderZoomScale: Float,
    rotationDegrees: Int,
    colorMode: ReaderColorMode = ReaderColorMode.DAY,
    activeTool: AnnotationTool,
    penColorArgb: Long,
    penWidthNorm: Float,
    highlighterColorArgb: Long,
    highlighterWidthNorm: Float,
    highlighterOpacity: Float,
    annotations: List<PdfAnnotation>,
    searchHighlightRects: List<NormRect>,
    textSelection: TextSelectionState?,
    selectedAnnotationId: String?,
    renderPage: suspend (Int, Int) -> Bitmap?,
    onTapPage: () -> Unit,
    onDoubleTapPage: (Offset) -> Unit,
    onLongPressText: (Float, Float) -> Unit,
    onDragStartSelectionHandle: (Boolean) -> Unit = {},
    onUpdateSelectionHandle: (Boolean, Float, Float) -> Unit,
    onDragEndSelectionHandle: () -> Unit = {},
    onCommitFreehand: (List<NormPoint>, Boolean) -> Unit,
    onCommitShape: (AnnotationType, NormPoint, NormPoint) -> Unit,
    onTapPlaceNote: (Boolean, Float, Float) -> Unit,
    onTapExistingAnnotation: (PdfAnnotation) -> Unit,
    onSelectAnnotationAt: (Float, Float) -> PdfAnnotation?,
    onMoveAnnotation: (PdfAnnotation, Float, Float) -> Unit,
    onResizeAnnotation: (PdfAnnotation, NormRect) -> Unit,
    onEraseAt: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val widthDp = with(density) { pageWidthPx.toDp() }
    val heightDp = with(density) { pageHeightPx.toDp() }

    val quantizedZoom = remember(renderZoomScale) {
        when {
            renderZoomScale <= 1.15f -> 1.0f
            renderZoomScale <= 1.85f -> 1.6f
            renderZoomScale <= 2.8f -> 2.4f
            else -> 3.0f
        }
    }
    val targetRenderWidthPx = remember(pageWidthPx, quantizedZoom) {
        (pageWidthPx * quantizedZoom).roundToInt().coerceIn(240, 2600)
    }

    val pageBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = pageIndex,
        key2 = targetRenderWidthPx,
        key3 = rotationDegrees
    ) {
        if (value != null) {
            kotlinx.coroutines.delay(100)
        }
        value = renderPage(pageIndex, targetRenderWidthPx)
    }
    val effectiveWidthPx = pageWidthPx.coerceAtLeast(1)
    val effectiveHeightPx = remember(pageWidthPx, pageHeightPx, pageBitmap) {
        val bmp = pageBitmap
        if (bmp != null && bmp.width > 0 && bmp.height > 0 && pageWidthPx > 0) {
            val bmpAspect = bmp.height.toFloat() / bmp.width.toFloat()
            val propAspect = pageHeightPx.toFloat() / pageWidthPx.coerceAtLeast(1).toFloat()
            if (kotlin.math.abs(bmpAspect - propAspect) > 0.02f) {
                (pageWidthPx * bmpAspect).roundToInt().coerceAtLeast(120)
            } else {
                pageHeightPx.coerceAtLeast(1)
            }
        } else {
            pageHeightPx.coerceAtLeast(1)
        }
    }
    val effectiveWidthDp = with(density) { effectiveWidthPx.toDp() }
    val effectiveHeightDp = with(density) { effectiveHeightPx.toDp() }
    var boxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val liveStrokePoints = remember { mutableStateListOf<NormPoint>() }
    var liveShapeStart by remember { mutableStateOf<NormPoint?>(null) }
    var liveShapeEnd by remember { mutableStateOf<NormPoint?>(null) }
    var draggingAnnId by remember(pageIndex) { mutableStateOf<String?>(null) }
    var draggingPayload by remember(pageIndex) { mutableStateOf<AnnotationPayload?>(null) }
    var draggingBaseVersion by remember(pageIndex) { mutableStateOf<Long?>(null) }
    var draggingTrailNorm by remember(pageIndex) { mutableStateOf<List<NormPoint>>(emptyList()) }
    var holdingStickyNoteId by remember(pageIndex) { mutableStateOf<String?>(null) }
    var holdingStickyProgress by remember(pageIndex) { mutableStateOf(0f) }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(annotations, draggingAnnId, draggingBaseVersion) {
        val id = draggingAnnId ?: return@LaunchedEffect
        val match = annotations.firstOrNull { it.id == id && !it.deleted }
        if (match == null || (draggingBaseVersion != null && match.version != draggingBaseVersion)) {
            draggingAnnId = null
            draggingPayload = null
            draggingBaseVersion = null
            draggingTrailNorm = emptyList()
        }
    }

    val currentAnnotations by rememberUpdatedState(annotations)
    val currentSelectedAnnotationId by rememberUpdatedState(selectedAnnotationId)
    val currentOnTapPage by rememberUpdatedState(onTapPage)
    val currentOnDoubleTapPage by rememberUpdatedState(onDoubleTapPage)
    val currentOnLongPressText by rememberUpdatedState(onLongPressText)
    val currentOnCommitFreehand by rememberUpdatedState(onCommitFreehand)
    val currentOnCommitShape by rememberUpdatedState(onCommitShape)
    val currentOnTapPlaceNote by rememberUpdatedState(onTapPlaceNote)
    val currentOnTapExistingAnnotation by rememberUpdatedState(onTapExistingAnnotation)
    val currentOnSelectAnnotationAt by rememberUpdatedState(onSelectAnnotationAt)
    val currentOnMoveAnnotation by rememberUpdatedState(onMoveAnnotation)
    val currentOnResizeAnnotation by rememberUpdatedState(onResizeAnnotation)
    val currentOnEraseAt by rememberUpdatedState(onEraseAt)

    val pageBackgroundColor = when (colorMode) {
        ReaderColorMode.DAY -> Color.White
        ReaderColorMode.NIGHT -> Color(0xFF1E1F22)
        ReaderColorMode.NIGHT_CONTRAST -> Color.Black
        ReaderColorMode.WARM -> Color(0xFFFBF2D8)
    }
    val pdfColorFilter = remember(colorMode) {
        when (colorMode) {
            ReaderColorMode.DAY -> null
            ReaderColorMode.NIGHT -> ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -0.725f, 0f, 0f, 0f, 215f,
                        0f, -0.710f, 0f, 0f, 212f,
                        0f, 0f, -0.671f, 0f, 205f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
            ReaderColorMode.NIGHT_CONTRAST -> ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -1.35f, 0f, 0f, 0f, 300f,
                        0f, -1.35f, 0f, 0f, 300f,
                        0f, 0f, -1.35f, 0f, 300f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
            ReaderColorMode.WARM -> ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        1.0f, 0f, 0f, 0f, 0f,
                        0f, 0.94f, 0f, 0f, 0f,
                        0f, 0f, 0.78f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }

    Box(
        modifier = modifier
            .width(effectiveWidthDp)
            .height(effectiveHeightDp)
            .onGloballyPositioned { boxCoords = it }
            .shadow(3.dp, MaterialTheme.shapes.small)
            .background(pageBackgroundColor)
            .border(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        if (pageBitmap != null) {
            Image(
                bitmap = pageBitmap!!.asImageBitmap(),
                contentDescription = "PDF page ${pageIndex + 1}",
                contentScale = ContentScale.FillBounds,
                colorFilter = pdfColorFilter,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }

        // Vector annotation + highlight + search + selection rendering layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            // 1. Search match highlights
            for (r in searchHighlightRects) {
                val rr = rotateRect(r, rotationDegrees)
                drawRect(
                    color = Color(0xFFFFA000).copy(alpha = 0.35f),
                    topLeft = Offset(rr.left * size.width, rr.top * size.height),
                    size = Size(rr.width * size.width, rr.height * size.height)
                )
            }

            // 2. Saved annotations (with smooth live drag/resize preview)
            val activeDragId = draggingAnnId
            val activeDragPayload = draggingPayload
            for (ann in annotations) {
                if (ann.deleted) continue
                if (ann.id == activeDragId && activeDragPayload != null) {
                    if (draggingTrailNorm.size >= 2) {
                        val trailPath = Path()
                        val firstPt = rotateNormalizedPoint(draggingTrailNorm.first(), rotationDegrees)
                        trailPath.moveTo(firstPt.x * size.width, firstPt.y * size.height)
                        for (i in 1 until draggingTrailNorm.size) {
                            val pt = rotateNormalizedPoint(draggingTrailNorm[i], rotationDegrees)
                            trailPath.lineTo(pt.x * size.width, pt.y * size.height)
                        }
                        drawPath(
                            path = trailPath,
                            color = Color(0xFFB45309).copy(alpha = 0.45f),
                            style = Stroke(
                                width = 2.5f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                            )
                        )
                    }
                    drawSavedAnnotation(
                        ann = ann.copy(payload = activeDragPayload),
                        rotationDegrees = rotationDegrees
                    )
                } else {
                    drawSavedAnnotation(
                        ann = ann,
                        rotationDegrees = rotationDegrees
                    )
                }
            }

            // 3. Active Edge-style text selection
            if (textSelection != null && textSelection.pageIndex == pageIndex) {
                val selColor = Color(0xFF2563EB).copy(alpha = 0.28f)
                for (r in textSelection.rects) {
                    val rr = rotateRect(r, rotationDegrees)
                    drawRect(
                        color = selColor,
                        topLeft = Offset(rr.left * size.width, rr.top * size.height),
                        size = Size(rr.width * size.width, rr.height * size.height)
                    )
                }
            }

            // 4. Live freehand stroke preview
            if (liveStrokePoints.size >= 2) {
                val isHigh = activeTool == AnnotationTool.FREEHAND_HIGHLIGHT
                val col = Color(if (isHigh) highlighterColorArgb else penColorArgb)
                    .copy(alpha = if (isHigh) highlighterOpacity else 1f)
                val wNorm = if (isHigh) highlighterWidthNorm else penWidthNorm
                drawStrokePoints(
                    points = liveStrokePoints.map { rotateNormalizedPoint(it, rotationDegrees) },
                    color = col,
                    widthPx = (wNorm * size.width).coerceAtLeast(2f),
                    usePressure = !isHigh
                )
            }

            // 5. Live shape preview
            val sStart = liveShapeStart
            val sEnd = liveShapeEnd
            if (sStart != null && sEnd != null) {
                val rs = rotateNormalizedPoint(sStart, rotationDegrees)
                val re = rotateNormalizedPoint(sEnd, rotationDegrees)
                val shapeColor = Color(penColorArgb)
                val strokeW = (penWidthNorm * size.width).coerceAtLeast(2.5f)
                when (activeTool) {
                    AnnotationTool.SHAPE_LINE -> drawLine(
                        color = shapeColor,
                        start = Offset(rs.x * size.width, rs.y * size.height),
                        end = Offset(re.x * size.width, re.y * size.height),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round
                    )
                    AnnotationTool.SHAPE_ARROW -> drawArrow(
                        color = shapeColor,
                        start = Offset(rs.x * size.width, rs.y * size.height),
                        end = Offset(re.x * size.width, re.y * size.height),
                        strokeWidth = strokeW
                    )
                    AnnotationTool.SHAPE_RECT -> {
                        val l = minOf(rs.x, re.x) * size.width
                        val t = minOf(rs.y, re.y) * size.height
                        val w = kotlin.math.abs(re.x - rs.x) * size.width
                        val h = kotlin.math.abs(re.y - rs.y) * size.height
                        drawRect(shapeColor, Offset(l, t), Size(w, h), style = Stroke(width = strokeW))
                    }
                    AnnotationTool.SHAPE_CIRCLE -> {
                        val l = minOf(rs.x, re.x) * size.width
                        val t = minOf(rs.y, re.y) * size.height
                        val w = kotlin.math.abs(re.x - rs.x) * size.width
                        val h = kotlin.math.abs(re.y - rs.y) * size.height
                        drawOval(shapeColor, Offset(l, t), Size(w, h), style = Stroke(width = strokeW))
                    }
                    else -> {}
                }
            }
        }

        // Inline Text Notes & Sticky Note Pins (interactive overlays)
        val stickyMinPx = with(density) { 18.dp.toPx() }
        val stickyMaxPx = with(density) { 140.dp.toPx() }
        annotations.filter {
            !it.deleted && (it.type == AnnotationType.STICKY_NOTE || it.type == AnnotationType.TEXT_NOTE)
        }.forEach { noteAnn ->
            val livePayload = if (noteAnn.id == draggingAnnId && draggingPayload != null) {
                draggingPayload!!
            } else {
                noteAnn.payload
            }
            val bounds = rotateRect(livePayload.boundingBox(), rotationDegrees)
            val xPx = (bounds.left * effectiveWidthPx).roundToInt()
            val yPx = (bounds.top * effectiveHeightPx).roundToInt()
            if (noteAnn.type == AnnotationType.STICKY_NOTE) {
                val isDraggingThis = noteAnn.id == draggingAnnId
                val isHoldingThis = noteAnn.id == holdingStickyNoteId && holdingStickyProgress > 0.06f
                val ringColor = MaterialTheme.colorScheme.primary
                val pinSizePx = stickyVisualSizePx(bounds, effectiveWidthPx, effectiveHeightPx, stickyMinPx, stickyMaxPx)
                val pinSizeDp = with(density) { pinSizePx.toDp() }
                val ringSizeDp = pinSizeDp + 12.dp
                val containerSizeDp = pinSizeDp + 16.dp
                val iconSizeDp = (pinSizeDp * 0.54f).coerceAtLeast(10.dp)
                val dotSizeDp = (pinSizeDp * 0.30f).coerceIn(7.dp, 16.dp)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset {
                            val padPx = with(density) { 8.dp.roundToPx() }
                            IntOffset(xPx - padPx, yPx - padPx)
                        }
                        .size(containerSizeDp)
                ) {
                    if (isHoldingThis) {
                        Canvas(modifier = Modifier.size(ringSizeDp)) {
                            val strokeW = 3.dp.toPx()
                            drawArc(
                                color = ringColor.copy(alpha = 0.25f),
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = Stroke(width = strokeW)
                            )
                            drawArc(
                                color = ringColor,
                                startAngle = -90f,
                                sweepAngle = 360f * holdingStickyProgress,
                                useCenter = false,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(pinSizeDp)
                            .graphicsLayer {
                                val s = if (isDraggingThis) 1.18f else if (isHoldingThis) 1.06f else 1f
                                scaleX = s
                                scaleY = s
                            }
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(noteAnn.colorArgb),
                            shadowElevation = if (isDraggingThis) 8.dp else 3.dp,
                            modifier = Modifier
                                .fillMaxSize()
                                .border(
                                    width = if (isDraggingThis) 2.dp else 1.dp,
                                    color = if (isDraggingThis) ringColor else Color(0xFF1F1B16).copy(alpha = 0.4f),
                                    shape = CircleShape
                                )
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.StickyNote2,
                                    contentDescription = if (noteAnn.payload.images.isNotEmpty()) {
                                        "Sticky note with attached images"
                                    } else {
                                        "Sticky note"
                                    },
                                    tint = Color(0xFF1F1B16),
                                    modifier = Modifier.size(iconSizeDp)
                                )
                            }
                        }
                        if (noteAnn.payload.images.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(dotSizeDp)
                                    .background(ringColor, CircleShape)
                                    .border(1.dp, Color.White, CircleShape)
                            )
                        }
                    }
                }
            } else {
                val isDarkPage = colorMode == ReaderColorMode.NIGHT || colorMode == ReaderColorMode.NIGHT_CONTRAST
                val isSelectedOrDragging = noteAnn.id == selectedAnnotationId || noteAnn.id == draggingAnnId
                val boxW = with(density) { (bounds.width * effectiveWidthPx).coerceAtLeast(36f).toDp() }
                val boxH = with(density) { (bounds.height * effectiveHeightPx).coerceAtLeast(22f).toDp() }
                val fontNorm = livePayload.fontSizeNorm ?: 0.032f
                val refPx = minOf(effectiveWidthPx, effectiveHeightPx).coerceAtLeast(120)
                val fontSp = with(density) { (fontNorm * refPx).coerceIn(10f, 220f).toSp() }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(noteAnn.colorArgb).copy(alpha = if (isDarkPage) 0.24f else 0.14f),
                    modifier = Modifier
                        .offset { IntOffset(xPx, yPx) }
                        .width(boxW)
                        .heightIn(min = boxH)
                        .border(
                            width = if (isSelectedOrDragging) 1.4.dp else 0.75.dp,
                            color = Color(noteAnn.colorArgb).copy(alpha = if (isSelectedOrDragging) 0.92f else 0.55f),
                            shape = RoundedCornerShape(6.dp)
                        )
                ) {
                    Text(
                        text = noteAnn.textContent.orEmpty(),
                        color = if (isDarkPage) Color(0xFFF3F4F6) else Color(0xFF1F1B16),
                        fontSize = fontSp,
                        lineHeight = fontSp * 1.24f,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Top selection outline + resize handle layer (always visible above text/sticky notes)
        val selectedOrDraggedAnn = remember(annotations, selectedAnnotationId, draggingAnnId, draggingPayload) {
            val targetId = draggingAnnId ?: selectedAnnotationId
            val base = targetId?.let { id -> annotations.firstOrNull { it.id == id && !it.deleted } }
            if (base != null && base.id == draggingAnnId && draggingPayload != null) {
                base.copy(payload = draggingPayload!!)
            } else {
                base
            }
        }
        if (selectedOrDraggedAnn != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val (l, t, w, h) = selectionBoxPx(
                    ann = selectedOrDraggedAnn,
                    canvasW = size.width,
                    canvasH = size.height,
                    rotationDegrees = rotationDegrees,
                    stickyMinPx = stickyMinPx,
                    stickyMaxPx = stickyMaxPx
                )
                drawRoundRect(
                    color = Color(0xFFB45309),
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = 2.5f)
                )
                if (isResizableAnnotation(selectedOrDraggedAnn.type)) {
                    drawCircle(
                        color = Color.White,
                        radius = 11f,
                        center = Offset(l + w, t + h)
                    )
                    drawCircle(
                        color = Color(0xFFB45309),
                        radius = 8f,
                        center = Offset(l + w, t + h)
                    )
                }
            }
        }

        // Gesture / Stylus / Selection Handling Layer
        when (activeTool) {
            AnnotationTool.READ_PAN -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, rotationDegrees) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val sx = (offset.x / size.width).coerceIn(0f, 1f)
                                    val sy = (offset.y / size.height).coerceIn(0f, 1f)
                                    val unrot = unrotateNormalizedPoint(NormPoint(sx, sy), rotationDegrees)
                                    val hitAnn = currentAnnotations.lastOrNull { ann ->
                                        !ann.deleted && (
                                            ann.payload.rects.any { it.contains(unrot.x, unrot.y, 0.015f) } ||
                                                ann.payload.boundingBox().contains(unrot.x, unrot.y, 0.015f)
                                            )
                                    }
                                    if (hitAnn != null) {
                                        currentOnTapExistingAnnotation(hitAnn)
                                    } else {
                                        currentOnTapPage()
                                    }
                                },
                                onDoubleTap = { offset ->
                                    val windowPos = boxCoords?.localToWindow(offset) ?: Offset.Unspecified
                                    currentOnDoubleTapPage(windowPos)
                                },
                                onLongPress = { offset ->
                                    val sx = (offset.x / size.width).coerceIn(0f, 1f)
                                    val sy = (offset.y / size.height).coerceIn(0f, 1f)
                                    val unrot = unrotateNormalizedPoint(NormPoint(sx, sy), rotationDegrees)
                                    currentOnLongPressText(unrot.x, unrot.y)
                                }
                            )
                        }
                )
            }

            AnnotationTool.FREEHAND_PEN, AnnotationTool.FREEHAND_HIGHLIGHT -> {
                val isHigh = activeTool == AnnotationTool.FREEHAND_HIGHLIGHT
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, activeTool, rotationDegrees) {
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                val isStylus = firstDown.type == PointerType.Stylus
                                var activeId = firstDown.id
                                liveStrokePoints.clear()
                                val startNorm = unrotateNormalizedPoint(
                                    NormPoint(
                                        (firstDown.position.x / size.width).coerceIn(0f, 1f),
                                        (firstDown.position.y / size.height).coerceIn(0f, 1f),
                                        firstDown.pressure.coerceIn(0.15f, 1f)
                                    ),
                                    rotationDegrees
                                )
                                liveStrokePoints.add(startNorm)
                                firstDown.consume()

                                while (true) {
                                    val event = awaitPointerEvent()
                                    // Palm rejection: when stylus is active, ignore finger/palm touch pointers
                                    val stylusChange = event.changes.firstOrNull { it.type == PointerType.Stylus }
                                    val targetChange = if (isStylus) {
                                        stylusChange ?: event.changes.firstOrNull { it.id == activeId }
                                    } else {
                                        // Yield to multi-touch pinch zoom if 2+ fingers touch down
                                        if (event.changes.count { it.pressed } > 1) {
                                            liveStrokePoints.clear()
                                            break
                                        }
                                        event.changes.firstOrNull { it.id == activeId }
                                    }
                                    if (targetChange == null) break
                                    activeId = targetChange.id

                                    if (!targetChange.pressed) {
                                        targetChange.consume()
                                        break
                                    }
                                    val pt = unrotateNormalizedPoint(
                                        NormPoint(
                                            (targetChange.position.x / size.width).coerceIn(0f, 1f),
                                            (targetChange.position.y / size.height).coerceIn(0f, 1f),
                                            targetChange.pressure.coerceIn(0.15f, 1f)
                                        ),
                                        rotationDegrees
                                    )
                                    liveStrokePoints.add(pt)
                                    targetChange.consume()
                                }

                                if (liveStrokePoints.size >= 2) {
                                    currentOnCommitFreehand(liveStrokePoints.toList(), isHigh)
                                }
                                liveStrokePoints.clear()
                            }
                        }
                )
            }

            AnnotationTool.SHAPE_LINE, AnnotationTool.SHAPE_ARROW, AnnotationTool.SHAPE_RECT, AnnotationTool.SHAPE_CIRCLE -> {
                val shapeType = when (activeTool) {
                    AnnotationTool.SHAPE_LINE -> AnnotationType.SHAPE_LINE
                    AnnotationTool.SHAPE_ARROW -> AnnotationType.SHAPE_ARROW
                    AnnotationTool.SHAPE_RECT -> AnnotationType.SHAPE_RECT
                    else -> AnnotationType.SHAPE_CIRCLE
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, activeTool, rotationDegrees) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val startPt = unrotateNormalizedPoint(
                                    NormPoint(
                                        (down.position.x / size.width).coerceIn(0f, 1f),
                                        (down.position.y / size.height).coerceIn(0f, 1f)
                                    ),
                                    rotationDegrees
                                )
                                liveShapeStart = startPt
                                liveShapeEnd = startPt
                                down.consume()

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        ch.consume()
                                        break
                                    }
                                    liveShapeEnd = unrotateNormalizedPoint(
                                        NormPoint(
                                            (ch.position.x / size.width).coerceIn(0f, 1f),
                                            (ch.position.y / size.height).coerceIn(0f, 1f)
                                        ),
                                        rotationDegrees
                                    )
                                    ch.consume()
                                }

                                val s = liveShapeStart
                                val e = liveShapeEnd
                                if (s != null && e != null && kotlin.math.hypot(e.x - s.x, e.y - s.y) > 0.015f) {
                                    currentOnCommitShape(shapeType, s, e)
                                }
                                liveShapeStart = null
                                liveShapeEnd = null
                            }
                        }
                )
            }

            AnnotationTool.ERASER -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, rotationDegrees) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val pt = unrotateNormalizedPoint(
                                    NormPoint(
                                        (down.position.x / size.width).coerceIn(0f, 1f),
                                        (down.position.y / size.height).coerceIn(0f, 1f)
                                    ),
                                    rotationDegrees
                                )
                                currentOnEraseAt(pt.x, pt.y)
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        ch.consume()
                                        break
                                    }
                                    val movePt = unrotateNormalizedPoint(
                                        NormPoint(
                                            (ch.position.x / size.width).coerceIn(0f, 1f),
                                            (ch.position.y / size.height).coerceIn(0f, 1f)
                                        ),
                                        rotationDegrees
                                    )
                                    currentOnEraseAt(movePt.x, movePt.y)
                                    ch.consume()
                                }
                            }
                        }
                )
            }

            AnnotationTool.TEXT_NOTE, AnnotationTool.STICKY_NOTE -> {
                val isSticky = activeTool == AnnotationTool.STICKY_NOTE
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, activeTool, rotationDegrees) {
                            detectTapGestures { offset ->
                                val pt = unrotateNormalizedPoint(
                                    NormPoint(
                                        (offset.x / size.width).coerceIn(0f, 1f),
                                        (offset.y / size.height).coerceIn(0f, 1f)
                                    ),
                                    rotationDegrees
                                )
                                if (!isSticky) {
                                    val hitExisting = currentAnnotations.lastOrNull { ann ->
                                        !ann.deleted && ann.type == AnnotationType.TEXT_NOTE &&
                                            ann.payload.boundingBox().contains(pt.x, pt.y, 0.015f)
                                    }
                                    if (hitExisting != null) {
                                        currentOnTapExistingAnnotation(hitExisting)
                                        return@detectTapGestures
                                    }
                                }
                                currentOnTapPlaceNote(isSticky, pt.x, pt.y)
                            }
                        }
                )
            }

            AnnotationTool.SELECT_MOVE -> {
                val handleHitRadiusPx = with(density) { 26.dp.toPx() }
                val smallHandleDirectHitPx = with(density) { 15.dp.toPx() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, rotationDegrees) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val safeW = size.width.coerceAtLeast(1).toFloat()
                                val safeH = size.height.coerceAtLeast(1).toFloat()
                                val downUnrot = unrotateNormalizedPoint(
                                    NormPoint(
                                        (down.position.x / safeW).coerceIn(0f, 1f),
                                        (down.position.y / safeH).coerceIn(0f, 1f)
                                    ),
                                    rotationDegrees
                                )

                                // Trigger resize if grabbing the visible corner handle of an ALREADY-selected resizable annotation
                                val alreadySelected = currentSelectedAnnotationId?.let { selId ->
                                    currentAnnotations.firstOrNull { it.id == selId && !it.deleted }
                                }
                                var isResizing = false
                                val target = if (alreadySelected != null && isResizableAnnotation(alreadySelected.type)) {
                                    val (l, t, w, h) = selectionBoxPx(
                                        ann = alreadySelected,
                                        canvasW = safeW,
                                        canvasH = safeH,
                                        rotationDegrees = rotationDegrees,
                                        stickyMinPx = stickyMinPx,
                                        stickyMaxPx = stickyMaxPx
                                    )
                                    val distToHandle = kotlin.math.hypot(down.position.x - (l + w), down.position.y - (t + h))
                                    val distToCenter = kotlin.math.hypot(down.position.x - (l + w / 2f), down.position.y - (t + h / 2f))
                                    if (distToHandle <= handleHitRadiusPx &&
                                        (distToHandle <= smallHandleDirectHitPx || distToHandle < distToCenter * 0.92f)
                                    ) {
                                        isResizing = true
                                        alreadySelected
                                    } else {
                                        currentOnSelectAnnotationAt(downUnrot.x, downUnrot.y)
                                    }
                                } else {
                                    currentOnSelectAnnotationAt(downUnrot.x, downUnrot.y)
                                }

                                down.consume()
                                if (target != null) {
                                    val origPayload = target.payload
                                    val origBox = origPayload.boundingBox()
                                    val origRotBox = rotateRect(origBox, rotationDegrees)
                                    val trail = mutableListOf(NormPoint(origBox.centerX, origBox.centerY))

                                    draggingAnnId = target.id
                                    draggingBaseVersion = target.version
                                    draggingPayload = origPayload
                                    draggingTrailNorm = emptyList()

                                    var totalDxUnrot = 0f
                                    var totalDyUnrot = 0f
                                    var finalResizeBounds: NormRect? = null
                                    var cancelled = false
                                    var hasMoved = false

                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        if (ev.changes.count { it.pressed } > 1) {
                                            cancelled = true
                                            break
                                        }
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            ch.consume()
                                            break
                                        }
                                        val curUnrot = unrotateNormalizedPoint(
                                            NormPoint(
                                                (ch.position.x / safeW).coerceIn(0f, 1f),
                                                (ch.position.y / safeH).coerceIn(0f, 1f)
                                            ),
                                            rotationDegrees
                                        )
                                        if (isResizing) {
                                            val dxPx = ch.position.x - down.position.x
                                            val dyPx = ch.position.y - down.position.y
                                            val dxRot = dxPx / safeW
                                            val dyRot = dyPx / safeH
                                            if (kotlin.math.hypot(dxRot, dyRot) > 0.003f) {
                                                hasMoved = true
                                                val newRotBox = if (target.type == AnnotationType.STICKY_NOTE) {
                                                    val origSidePx = maxOf(origRotBox.width * safeW, origRotBox.height * safeH)
                                                    val maxSidePx = minOf(
                                                        stickyMaxPx,
                                                        (1f - origRotBox.left) * safeW,
                                                        (1f - origRotBox.top) * safeH
                                                    ).coerceAtLeast(stickyMinPx)
                                                    val deltaPx = if (kotlin.math.abs(dxPx) >= kotlin.math.abs(dyPx)) dxPx else dyPx
                                                    val targetSidePx = (origSidePx + deltaPx).coerceIn(stickyMinPx, maxSidePx)
                                                    origRotBox.copy(
                                                        right = (origRotBox.left + targetSidePx / safeW).coerceIn(origRotBox.left + 0.02f, 1f),
                                                        bottom = (origRotBox.top + targetSidePx / safeH).coerceIn(origRotBox.top + 0.02f, 1f)
                                                    )
                                                } else {
                                                    origRotBox.copy(
                                                        right = (origRotBox.right + dxRot).coerceIn(origRotBox.left + 0.03f, 1f),
                                                        bottom = (origRotBox.bottom + dyRot).coerceIn(origRotBox.top + 0.025f, 1f)
                                                    )
                                                }
                                                val unrotBounds = unrotateRect(newRotBox, rotationDegrees)
                                                finalResizeBounds = unrotBounds
                                                draggingPayload = if (target.type == AnnotationType.TEXT_NOTE) {
                                                    val baseFs = origPayload.fontSizeNorm ?: 0.032f
                                                    val hRatio = newRotBox.height / origRotBox.height.coerceAtLeast(0.01f)
                                                    val nextFs = (baseFs * hRatio).coerceIn(0.014f, 0.16f)
                                                    origPayload.resized(unrotBounds).copy(fontSizeNorm = nextFs)
                                                } else {
                                                    origPayload.resized(unrotBounds)
                                                }
                                            }
                                        } else {
                                            totalDxUnrot = curUnrot.x - downUnrot.x
                                            totalDyUnrot = curUnrot.y - downUnrot.y
                                            if (kotlin.math.hypot(totalDxUnrot, totalDyUnrot) > 0.002f) {
                                                hasMoved = true
                                                val movedPayload = origPayload.translated(totalDxUnrot, totalDyUnrot)
                                                draggingPayload = movedPayload
                                                val movedBox = movedPayload.boundingBox()
                                                val center = NormPoint(movedBox.centerX, movedBox.centerY)
                                                val prev = trail.last()
                                                if (kotlin.math.hypot(center.x - prev.x, center.y - prev.y) >= 0.006f) {
                                                    if (trail.size >= 80) trail.removeAt(1)
                                                    trail.add(center)
                                                    draggingTrailNorm = trail.toList()
                                                }
                                            }
                                        }
                                        ch.consume()
                                    }

                                    draggingTrailNorm = emptyList()
                                    if (!cancelled && hasMoved) {
                                        if (isResizing && finalResizeBounds != null) {
                                            currentOnResizeAnnotation(target, finalResizeBounds!!)
                                        } else {
                                            currentOnMoveAnnotation(target, totalDxUnrot, totalDyUnrot)
                                        }
                                    } else {
                                        draggingAnnId = null
                                        draggingPayload = null
                                        draggingBaseVersion = null
                                    }
                                }
                            }
                        }
                )
            }
        }

        // Sticky note tap-to-open & 1.5-second hold-to-move touch sensors (disabled in SELECT_MOVE so selection & resize work directly)
        if (activeTool == AnnotationTool.READ_PAN ||
            activeTool == AnnotationTool.STICKY_NOTE
        ) {
            val sensorPadPx = with(density) { 8.dp.roundToPx() }
            annotations.filter { !it.deleted && it.type == AnnotationType.STICKY_NOTE }.forEach { noteAnn ->
                val origBounds = rotateRect(noteAnn.payload.boundingBox(), rotationDegrees)
                val pinSizePx = stickyVisualSizePx(origBounds, effectiveWidthPx, effectiveHeightPx, stickyMinPx, stickyMaxPx)
                val pinSizeDp = with(density) { pinSizePx.toDp() }
                val sensorSizeDp = maxOf(46.dp, pinSizeDp + 16.dp)
                val sensorLeftPx = (origBounds.left * effectiveWidthPx).roundToInt() - sensorPadPx
                val sensorTopPx = (origBounds.top * effectiveHeightPx).roundToInt() - sensorPadPx
                Box(
                    modifier = Modifier
                        .offset { IntOffset(sensorLeftPx, sensorTopPx) }
                        .size(sensorSizeDp)
                        .testTag("sticky_note_pin_${noteAnn.id}")
                        .pointerInput(noteAnn.id, noteAnn.version, effectiveWidthPx, effectiveHeightPx, rotationDegrees) {
                            val holdSlopPx = (viewConfiguration.touchSlop * 1.6f).coerceAtLeast(24f)
                            val safeW = effectiveWidthPx.coerceAtLeast(1).toFloat()
                            val safeH = effectiveHeightPx.coerceAtLeast(1).toFloat()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val currentNote = currentAnnotations.firstOrNull {
                                    it.id == noteAnn.id && !it.deleted
                                } ?: return@awaitEachGesture
                                down.consume()

                                val downTimeMs = SystemClock.uptimeMillis()
                                var moveUnlocked = false
                                var cancelled = false
                                var liftedBeforeUnlock = false
                                holdingStickyNoteId = currentNote.id
                                holdingStickyProgress = 0f

                                try {
                                    while (true) {
                                        val elapsed = SystemClock.uptimeMillis() - downTimeMs
                                        val remaining = STICKY_NOTE_HOLD_TO_MOVE_MS - elapsed
                                        if (remaining <= 0L) {
                                            moveUnlocked = true
                                            break
                                        }
                                        holdingStickyProgress =
                                            (elapsed.toFloat() / STICKY_NOTE_HOLD_TO_MOVE_MS.toFloat()).coerceIn(0f, 1f)
                                        val ev = withTimeoutOrNull(remaining.coerceAtMost(40L)) {
                                            awaitPointerEvent()
                                        }
                                        if (ev != null) {
                                            if (ev.changes.count { it.pressed } > 1) {
                                                cancelled = true
                                                break
                                            }
                                            val ch = ev.changes.firstOrNull { it.id == down.id }
                                            if (ch == null || !ch.pressed) {
                                                ch?.consume()
                                                liftedBeforeUnlock = true
                                                break
                                            }
                                            val dist = kotlin.math.hypot(
                                                ch.position.x - down.position.x,
                                                ch.position.y - down.position.y
                                            )
                                            if (dist > holdSlopPx) {
                                                cancelled = true
                                                break
                                            }
                                            ch.consume()
                                        }
                                    }
                                } finally {
                                    if (holdingStickyNoteId == currentNote.id) {
                                        holdingStickyNoteId = null
                                        holdingStickyProgress = 0f
                                    }
                                }

                                if (liftedBeforeUnlock && !cancelled) {
                                    currentOnTapExistingAnnotation(currentNote)
                                    return@awaitEachGesture
                                }

                                if (moveUnlocked && !cancelled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val origPayload = currentNote.payload
                                    val origUnrotBox = origPayload.boundingBox()
                                    val startPageUnrot = unrotateNormalizedPoint(
                                        NormPoint(
                                            ((sensorLeftPx + down.position.x) / safeW).coerceIn(0f, 1f),
                                            ((sensorTopPx + down.position.y) / safeH).coerceIn(0f, 1f)
                                        ),
                                        rotationDegrees
                                    )
                                    val trail = mutableListOf(NormPoint(origUnrotBox.centerX, origUnrotBox.centerY))
                                    draggingAnnId = currentNote.id
                                    draggingBaseVersion = currentNote.version
                                    draggingPayload = origPayload
                                    draggingTrailNorm = emptyList()

                                    var totalDxUnrot = 0f
                                    var totalDyUnrot = 0f
                                    var hasMoved = false

                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        if (ev.changes.count { it.pressed } > 1) {
                                            cancelled = true
                                            break
                                        }
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            ch.consume()
                                            break
                                        }
                                        val curPageUnrot = unrotateNormalizedPoint(
                                            NormPoint(
                                                ((sensorLeftPx + ch.position.x) / safeW).coerceIn(0f, 1f),
                                                ((sensorTopPx + ch.position.y) / safeH).coerceIn(0f, 1f)
                                            ),
                                            rotationDegrees
                                        )
                                        totalDxUnrot = curPageUnrot.x - startPageUnrot.x
                                        totalDyUnrot = curPageUnrot.y - startPageUnrot.y
                                        if (kotlin.math.hypot(totalDxUnrot, totalDyUnrot) > 0.002f) {
                                            hasMoved = true
                                            val movedPayload = origPayload.translated(totalDxUnrot, totalDyUnrot)
                                            draggingPayload = movedPayload
                                            val movedBox = movedPayload.boundingBox()
                                            val center = NormPoint(movedBox.centerX, movedBox.centerY)
                                            val prev = trail.last()
                                            if (kotlin.math.hypot(center.x - prev.x, center.y - prev.y) >= 0.006f) {
                                                if (trail.size >= 80) trail.removeAt(1)
                                                trail.add(center)
                                                draggingTrailNorm = trail.toList()
                                            }
                                        }
                                        ch.consume()
                                    }

                                    draggingTrailNorm = emptyList()
                                    if (!cancelled && hasMoved) {
                                        currentOnMoveAnnotation(currentNote, totalDxUnrot, totalDyUnrot)
                                    } else {
                                        draggingAnnId = null
                                        draggingPayload = null
                                        draggingBaseVersion = null
                                    }
                                }
                            }
                        }
                )
            }
        }

        // Draggable Teardrop Handles for Microsoft Edge-style text selection
        if (textSelection != null && textSelection.pageIndex == pageIndex && textSelection.rects.isNotEmpty()) {
            val rawStartRect = textSelection.startHandleRect ?: textSelection.rects.first()
            val rawEndRect = textSelection.endHandleRect ?: textSelection.rects.last()
            val startRot = rotateRect(rawStartRect, rotationDegrees)
            val endRot = rotateRect(rawEndRect, rotationDegrees)
            val reversed = textSelection.startCharIndex > textSelection.endCharIndex
            val startXNorm = if (reversed) startRot.right else startRot.left
            val endXNorm = if (reversed) endRot.left else endRot.right

            SelectionHandlePin(
                xPx = (startXNorm * effectiveWidthPx).roundToInt(),
                yPx = (startRot.bottom * effectiveHeightPx).roundToInt(),
                tag = "selection_handle_start",
                onDragStart = { onDragStartSelectionHandle(true) },
                onDragToPagePx = { pageX, pageY ->
                    val curX = (pageX / effectiveWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val curY = (pageY / effectiveHeightPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val unrot = unrotateNormalizedPoint(NormPoint(curX, curY), rotationDegrees)
                    onUpdateSelectionHandle(true, unrot.x, unrot.y)
                },
                onDragEnd = onDragEndSelectionHandle
            )
            SelectionHandlePin(
                xPx = (endXNorm * effectiveWidthPx).roundToInt(),
                yPx = (endRot.bottom * effectiveHeightPx).roundToInt(),
                tag = "selection_handle_end",
                onDragStart = { onDragStartSelectionHandle(false) },
                onDragToPagePx = { pageX, pageY ->
                    val curX = (pageX / effectiveWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val curY = (pageY / effectiveHeightPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val unrot = unrotateNormalizedPoint(NormPoint(curX, curY), rotationDegrees)
                    onUpdateSelectionHandle(false, unrot.x, unrot.y)
                },
                onDragEnd = onDragEndSelectionHandle
            )
        }
    }
}

@Composable
private fun SelectionHandlePin(
    xPx: Int,
    yPx: Int,
    tag: String,
    onDragStart: () -> Unit,
    onDragToPagePx: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val density = LocalDensity.current
    val touchSizeDp = 48.dp
    val touchSizePx = with(density) { touchSizeDp.toPx() }
    val dotSizeDp = 18.dp
    val dotHalfPx = with(density) { (dotSizeDp / 2).toPx() }

    val offsetXPx = (xPx - touchSizePx / 2f).roundToInt()
    val offsetYPx = (yPx - 4f).roundToInt()

    val currentOffsetX by rememberUpdatedState(offsetXPx.toFloat())
    val currentOffsetY by rememberUpdatedState(offsetYPx.toFloat())
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragToPagePx by rememberUpdatedState(onDragToPagePx)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)

    Box(
        modifier = Modifier
            .offset { IntOffset(offsetXPx, offsetYPx) }
            .size(touchSizeDp)
            .testTag(tag)
            .pointerInput(tag) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    down.consume()
                    currentOnDragStart()
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                ch.consume()
                                break
                            }
                            val pageX = currentOffsetX + ch.position.x
                            val pageY = (currentOffsetY + ch.position.y - dotHalfPx).coerceAtLeast(0f)
                            currentOnDragToPagePx(pageX, pageY)
                            ch.consume()
                        }
                    } finally {
                        currentOnDragEnd()
                    }
                }
            },
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .size(dotSizeDp)
                .background(Color(0xFF2563EB), CircleShape)
                .border(2.dp, Color.White, CircleShape)
        )
    }
}

private fun isResizableAnnotation(type: AnnotationType): Boolean =
    !type.isTextMarkup

private fun stickyVisualSizePx(
    rotatedBounds: NormRect,
    canvasW: Number,
    canvasH: Number,
    minPx: Float,
    maxPx: Float
): Float = maxOf(
    rotatedBounds.width * canvasW.toFloat(),
    rotatedBounds.height * canvasH.toFloat()
).coerceIn(minPx, maxPx)

private data class SelectionBoxCoords(val l: Float, val t: Float, val w: Float, val h: Float)

private fun selectionBoxPx(
    ann: PdfAnnotation,
    canvasW: Float,
    canvasH: Float,
    rotationDegrees: Int,
    stickyMinPx: Float,
    stickyMaxPx: Float
): SelectionBoxCoords {
    val box = rotateRect(ann.payload.boundingBox(), rotationDegrees)
    val l = (box.left * canvasW - 6f).coerceAtLeast(0f)
    val t = (box.top * canvasH - 6f).coerceAtLeast(0f)
    val rawW: Float
    val rawH: Float
    if (ann.type == AnnotationType.STICKY_NOTE) {
        val side = stickyVisualSizePx(box, canvasW, canvasH, stickyMinPx, stickyMaxPx)
        rawW = side + 12f
        rawH = side + 12f
    } else {
        rawW = (box.width * canvasW + 12f).coerceAtLeast(24f)
        rawH = (box.height * canvasH + 12f).coerceAtLeast(24f)
    }
    return SelectionBoxCoords(l, t, rawW, rawH)
}

private fun rotateRect(rect: NormRect, rotationDegrees: Int): NormRect {
    val p1 = rotateNormalizedPoint(NormPoint(rect.left, rect.top), rotationDegrees)
    val p2 = rotateNormalizedPoint(NormPoint(rect.right, rect.bottom), rotationDegrees)
    return NormRect(
        left = minOf(p1.x, p2.x),
        top = minOf(p1.y, p2.y),
        right = maxOf(p1.x, p2.x),
        bottom = maxOf(p1.y, p2.y)
    )
}

private fun unrotateRect(rect: NormRect, rotationDegrees: Int): NormRect {
    val p1 = unrotateNormalizedPoint(NormPoint(rect.left, rect.top), rotationDegrees)
    val p2 = unrotateNormalizedPoint(NormPoint(rect.right, rect.bottom), rotationDegrees)
    return NormRect(
        left = minOf(p1.x, p2.x),
        top = minOf(p1.y, p2.y),
        right = maxOf(p1.x, p2.x),
        bottom = maxOf(p1.y, p2.y)
    )
}

private fun DrawScope.drawSavedAnnotation(
    ann: PdfAnnotation,
    rotationDegrees: Int
) {
    val baseColor = Color(ann.colorArgb).copy(alpha = ann.opacity.coerceIn(0.05f, 1f))
    val strokeW = (ann.strokeWidthNorm * size.width).coerceAtLeast(2f)

    when (ann.type) {
        AnnotationType.TEXT_HIGHLIGHT -> {
            for (r in ann.payload.rects) {
                val rr = rotateRect(r, rotationDegrees)
                drawRect(
                    color = baseColor,
                    topLeft = Offset(rr.left * size.width, rr.top * size.height),
                    size = Size(rr.width * size.width, rr.height * size.height)
                )
            }
        }
        AnnotationType.TEXT_UNDERLINE -> {
            val lineW = (size.width * 0.0032f).coerceAtLeast(2.2f)
            for (r in ann.payload.rects) {
                val rr = rotateRect(r, rotationDegrees)
                val y = rr.bottom * size.height
                drawLine(
                    color = baseColor,
                    start = Offset(rr.left * size.width, y),
                    end = Offset(rr.right * size.width, y),
                    strokeWidth = lineW
                )
            }
        }
        AnnotationType.TEXT_STRIKETHROUGH -> {
            val lineW = (size.width * 0.003f).coerceAtLeast(2f)
            for (r in ann.payload.rects) {
                val rr = rotateRect(r, rotationDegrees)
                val y = ((rr.top + rr.bottom) / 2f) * size.height
                drawLine(
                    color = baseColor,
                    start = Offset(rr.left * size.width, y),
                    end = Offset(rr.right * size.width, y),
                    strokeWidth = lineW
                )
            }
        }
        AnnotationType.FREEHAND_PEN, AnnotationType.FREEHAND_HIGHLIGHT -> {
            drawStrokePoints(
                points = ann.payload.points.map { rotateNormalizedPoint(it, rotationDegrees) },
                color = baseColor,
                widthPx = strokeW,
                usePressure = ann.type == AnnotationType.FREEHAND_PEN
            )
        }
        AnnotationType.SHAPE_LINE -> {
            val s = ann.payload.start?.let { rotateNormalizedPoint(it, rotationDegrees) } ?: return
            val e = ann.payload.end?.let { rotateNormalizedPoint(it, rotationDegrees) } ?: return
            drawLine(
                color = baseColor,
                start = Offset(s.x * size.width, s.y * size.height),
                end = Offset(e.x * size.width, e.y * size.height),
                strokeWidth = strokeW,
                cap = StrokeCap.Round
            )
        }
        AnnotationType.SHAPE_ARROW -> {
            val s = ann.payload.start?.let { rotateNormalizedPoint(it, rotationDegrees) } ?: return
            val e = ann.payload.end?.let { rotateNormalizedPoint(it, rotationDegrees) } ?: return
            drawArrow(
                color = baseColor,
                start = Offset(s.x * size.width, s.y * size.height),
                end = Offset(e.x * size.width, e.y * size.height),
                strokeWidth = strokeW
            )
        }
        AnnotationType.SHAPE_RECT -> {
            val b = rotateRect(ann.payload.boundingBox(), rotationDegrees)
            drawRect(
                color = baseColor,
                topLeft = Offset(b.left * size.width, b.top * size.height),
                size = Size(b.width * size.width, b.height * size.height),
                style = Stroke(width = strokeW)
            )
        }
        AnnotationType.SHAPE_CIRCLE -> {
            val b = rotateRect(ann.payload.boundingBox(), rotationDegrees)
            drawOval(
                color = baseColor,
                topLeft = Offset(b.left * size.width, b.top * size.height),
                size = Size(b.width * size.width, b.height * size.height),
                style = Stroke(width = strokeW)
            )
        }
        AnnotationType.TEXT_NOTE, AnnotationType.STICKY_NOTE -> Unit
    }
}

private fun DrawScope.drawStrokePoints(
    points: List<NormPoint>,
    color: Color,
    widthPx: Float,
    usePressure: Boolean
) {
    if (points.size < 2) return
    if (!usePressure) {
        val path = Path()
        path.moveTo(points.first().x * size.width, points.first().y * size.height)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val cur = points[i]
            val midX = ((prev.x + cur.x) / 2f) * size.width
            val midY = ((prev.y + cur.y) / 2f) * size.height
            path.quadraticTo(prev.x * size.width, prev.y * size.height, midX, midY)
        }
        path.lineTo(points.last().x * size.width, points.last().y * size.height)
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    } else {
        for (i in 1 until points.size) {
            val p0 = points[i - 1]
            val p1 = points[i]
            val pressureScale = 0.55f + 0.9f * ((p0.pressure + p1.pressure) / 2f)
            drawLine(
                color = color,
                start = Offset(p0.x * size.width, p0.y * size.height),
                end = Offset(p1.x * size.width, p1.y * size.height),
                strokeWidth = (widthPx * pressureScale).coerceAtLeast(1.5f),
                cap = StrokeCap.Round
            )
        }
    }
}

private fun DrawScope.drawArrow(
    color: Color,
    start: Offset,
    end: Offset,
    strokeWidth: Float
) {
    drawLine(color = color, start = start, end = end, strokeWidth = strokeWidth, cap = StrokeCap.Round)
    val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())
    val headLen = (strokeWidth * 4.5f).coerceIn(14f, 34f)
    val a1 = angle - Math.PI / 6
    val a2 = angle + Math.PI / 6
    drawLine(
        color = color,
        start = end,
        end = Offset((end.x - headLen * cos(a1)).toFloat(), (end.y - headLen * sin(a1)).toFloat()),
        strokeWidth = strokeWidth,
        cap = StrokeCap.Round
    )
    drawLine(
        color = color,
        start = end,
        end = Offset((end.x - headLen * cos(a2)).toFloat(), (end.y - headLen * sin(a2)).toFloat()),
        strokeWidth = strokeWidth,
        cap = StrokeCap.Round
    )
}
