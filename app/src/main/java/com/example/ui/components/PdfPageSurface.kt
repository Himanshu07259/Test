package com.example.ui.components

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AnnotationTool
import com.example.model.AnnotationType
import com.example.model.NormPoint
import com.example.model.NormRect
import com.example.model.PdfAnnotation
import com.example.pdf.rotateNormalizedPoint
import com.example.pdf.unrotateNormalizedPoint
import com.example.viewmodel.TextSelectionState
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun PdfPageSurface(
    pageIndex: Int,
    pageWidthPx: Int,
    pageHeightPx: Int,
    renderZoomScale: Float,
    rotationDegrees: Int,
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
    onDoubleTapPage: () -> Unit,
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

    val targetRenderWidthPx = remember(pageWidthPx, renderZoomScale) {
        (pageWidthPx * renderZoomScale.coerceAtMost(2.5f)).roundToInt().coerceIn(240, 2400)
    }

    val pageBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = pageIndex,
        key2 = targetRenderWidthPx,
        key3 = rotationDegrees
    ) {
        value = renderPage(pageIndex, targetRenderWidthPx)
    }

    val liveStrokePoints = remember { mutableStateListOf<NormPoint>() }
    var liveShapeStart by remember { mutableStateOf<NormPoint?>(null) }
    var liveShapeEnd by remember { mutableStateOf<NormPoint?>(null) }

    val currentAnnotations by rememberUpdatedState(annotations)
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

    Box(
        modifier = modifier
            .width(widthDp)
            .height(heightDp)
            .shadow(3.dp, MaterialTheme.shapes.small)
            .background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        if (pageBitmap != null) {
            Image(
                bitmap = pageBitmap!!.asImageBitmap(),
                contentDescription = "PDF page ${pageIndex + 1}",
                contentScale = ContentScale.FillBounds,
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

            // 2. Saved annotations
            for (ann in annotations) {
                if (ann.deleted) continue
                drawSavedAnnotation(
                    ann = ann,
                    rotationDegrees = rotationDegrees,
                    isSelected = ann.id == selectedAnnotationId
                )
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
        annotations.filter {
            !it.deleted && (it.type == AnnotationType.STICKY_NOTE || it.type == AnnotationType.TEXT_NOTE)
        }.forEach { noteAnn ->
            val bounds = rotateRect(noteAnn.payload.boundingBox(), rotationDegrees)
            val xPx = (bounds.left * pageWidthPx).roundToInt()
            val yPx = (bounds.top * pageHeightPx).roundToInt()
            if (noteAnn.type == AnnotationType.STICKY_NOTE) {
                Surface(
                    onClick = { onTapExistingAnnotation(noteAnn) },
                    shape = CircleShape,
                    color = Color(noteAnn.colorArgb),
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .offset { IntOffset(xPx, yPx) }
                        .size(30.dp)
                        .border(1.dp, Color(0xFF1F1B16).copy(alpha = 0.4f), CircleShape)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.StickyNote2,
                            contentDescription = "Sticky note",
                            tint = Color(0xFF1F1B16),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            } else {
                val boxW = with(density) { (bounds.width * pageWidthPx).coerceAtLeast(80f).toDp() }
                Surface(
                    onClick = { onTapExistingAnnotation(noteAnn) },
                    shape = MaterialTheme.shapes.small,
                    color = Color(noteAnn.colorArgb).copy(alpha = 0.18f),
                    modifier = Modifier
                        .offset { IntOffset(xPx, yPx) }
                        .width(boxW)
                        .border(1.dp, Color(noteAnn.colorArgb).copy(alpha = 0.7f), MaterialTheme.shapes.small)
                ) {
                    Text(
                        text = noteAnn.textContent.orEmpty(),
                        color = Color(0xFF1F1B16),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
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
                                onDoubleTap = { currentOnDoubleTapPage() },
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
                                currentOnTapPlaceNote(isSticky, pt.x, pt.y)
                            }
                        }
                )
            }

            AnnotationTool.SELECT_MOVE -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIndex, rotationDegrees) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downUnrot = unrotateNormalizedPoint(
                                    NormPoint(
                                        (down.position.x / size.width).coerceIn(0f, 1f),
                                        (down.position.y / size.height).coerceIn(0f, 1f)
                                    ),
                                    rotationDegrees
                                )
                                val selected = currentOnSelectAnnotationAt(downUnrot.x, downUnrot.y)
                                down.consume()
                                if (selected != null) {
                                    val origBox = selected.payload.boundingBox()
                                    val nearBottomRight = kotlin.math.hypot(
                                        downUnrot.x - origBox.right,
                                        downUnrot.y - origBox.bottom
                                    ) < 0.045f

                                    var prevPt = downUnrot
                                    var totalDx = 0f
                                    var totalDy = 0f
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            ch.consume()
                                            break
                                        }
                                        val curPt = unrotateNormalizedPoint(
                                            NormPoint(
                                                (ch.position.x / size.width).coerceIn(0f, 1f),
                                                (ch.position.y / size.height).coerceIn(0f, 1f)
                                            ),
                                            rotationDegrees
                                        )
                                        totalDx += (curPt.x - prevPt.x)
                                        totalDy += (curPt.y - prevPt.y)
                                        prevPt = curPt
                                        ch.consume()
                                    }
                                    if (kotlin.math.abs(totalDx) > 0.005f || kotlin.math.abs(totalDy) > 0.005f) {
                                        if (nearBottomRight) {
                                            val newR = (origBox.right + totalDx).coerceIn(origBox.left + 0.03f, 1f)
                                            val newB = (origBox.bottom + totalDy).coerceIn(origBox.top + 0.02f, 1f)
                                            currentOnResizeAnnotation(selected, origBox.copy(right = newR, bottom = newB))
                                        } else {
                                            currentOnMoveAnnotation(selected, totalDx, totalDy)
                                        }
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
                xPx = (startXNorm * pageWidthPx).roundToInt(),
                yPx = (startRot.bottom * pageHeightPx).roundToInt(),
                tag = "selection_handle_start",
                onDragStart = { onDragStartSelectionHandle(true) },
                onDragToPagePx = { pageX, pageY ->
                    val curX = (pageX / pageWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val curY = (pageY / pageHeightPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val unrot = unrotateNormalizedPoint(NormPoint(curX, curY), rotationDegrees)
                    onUpdateSelectionHandle(true, unrot.x, unrot.y)
                },
                onDragEnd = onDragEndSelectionHandle
            )
            SelectionHandlePin(
                xPx = (endXNorm * pageWidthPx).roundToInt(),
                yPx = (endRot.bottom * pageHeightPx).roundToInt(),
                tag = "selection_handle_end",
                onDragStart = { onDragStartSelectionHandle(false) },
                onDragToPagePx = { pageX, pageY ->
                    val curX = (pageX / pageWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val curY = (pageY / pageHeightPx.coerceAtLeast(1)).coerceIn(0f, 1f)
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

private fun DrawScope.drawSavedAnnotation(
    ann: PdfAnnotation,
    rotationDegrees: Int,
    isSelected: Boolean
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

    if (isSelected) {
        val box = rotateRect(ann.payload.boundingBox(), rotationDegrees)
        val l = (box.left * size.width - 6f).coerceAtLeast(0f)
        val t = (box.top * size.height - 6f).coerceAtLeast(0f)
        val w = (box.width * size.width + 12f).coerceAtLeast(24f)
        val h = (box.height * size.height + 12f).coerceAtLeast(24f)
        drawRoundRect(
            color = Color(0xFFB45309),
            topLeft = Offset(l, t),
            size = Size(w, h),
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(width = 2.5f)
        )
        drawCircle(
            color = Color(0xFFB45309),
            radius = 8f,
            center = Offset(l + w, t + h)
        )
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
