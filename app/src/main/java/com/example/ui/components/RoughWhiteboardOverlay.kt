package com.example.ui.components

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class WhiteboardBgPreset(
    val bgColor: Color,
    val dotColor: Color,
    val borderColor: Color,
    val chromeColor: Color,
    val chromeContentColor: Color,
    val isDark: Boolean,
    val contentDescription: String
) {
    DAY(
        bgColor = Color(0xFFFFFFFF),
        dotColor = Color(0xFFCBD5E1),
        borderColor = Color(0xFF94A3B8),
        chromeColor = Color(0xFFF1F5F9),
        chromeContentColor = Color(0xFF1E293B),
        isDark = false,
        contentDescription = "Day whiteboard background"
    ),
    WARM(
        bgColor = Color(0xFFFBF2D8),
        dotColor = Color(0xFFD6C296),
        borderColor = Color(0xFFBFA673),
        chromeColor = Color(0xFFF2E4BE),
        chromeContentColor = Color(0xFF3E3118),
        isDark = false,
        contentDescription = "Warm whiteboard background"
    ),
    SAGE(
        bgColor = Color(0xFFEEF4EC),
        dotColor = Color(0xFFB9CEB4),
        borderColor = Color(0xFF8EAA87),
        chromeColor = Color(0xFFDFEBDC),
        chromeContentColor = Color(0xFF1E3320),
        isDark = false,
        contentDescription = "Sage whiteboard background"
    ),
    NIGHT(
        bgColor = Color(0xFF1E1F22),
        dotColor = Color(0xFF393D45),
        borderColor = Color(0xFF525763),
        chromeColor = Color(0xFF2A2C32),
        chromeContentColor = Color(0xFFE5E7EB),
        isDark = true,
        contentDescription = "Night whiteboard background"
    ),
    NIGHT_CONTRAST(
        bgColor = Color(0xFF000000),
        dotColor = Color(0xFF2C2F36),
        borderColor = Color(0xFF4B505C),
        chromeColor = Color(0xFF141518),
        chromeContentColor = Color(0xFFF9FAFB),
        isDark = true,
        contentDescription = "High contrast night whiteboard background"
    )
}

private enum class WhiteboardTool { PEN, ERASER, PAN }

private enum class ResizeCorner { TOP_START, TOP_END, BOTTOM_START, BOTTOM_END }

data class WhiteboardStroke(
    val id: String = UUID.randomUUID().toString(),
    val colorArgb: Long,
    val widthWorld: Float,
    val points: List<Pair<Float, Float>>
)

data class WhiteboardSnapshot(
    val bgPreset: WhiteboardBgPreset = WhiteboardBgPreset.DAY,
    val isLocked: Boolean = false,
    val hasCustomFrame: Boolean = false,
    val xDp: Float = 0f,
    val yDp: Float = 0f,
    val widthDp: Float = 260f,
    val heightDp: Float = 270f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val zoom: Float = 1f,
    val penColorArgb: Long = INK_CHARCOAL,
    val penWidthWorld: Float = 3.5f,
    val strokes: List<WhiteboardStroke> = emptyList()
)

private const val INK_CHARCOAL = 0xFF1F2937L
private const val INK_WHITE = 0xFFF8FAFCL

private val WhiteboardPenSwatches = listOf(
    INK_CHARCOAL to "Charcoal ink",
    INK_WHITE to "White ink",
    0xFF2563EBL to "Blue ink",
    0xFFDC2626L to "Red ink",
    0xFF16A34AL to "Green ink",
    0xFFD97706L to "Amber ink",
    0xFF7C3AEDL to "Violet ink"
)

private val WhiteboardStrokeWidths = listOf(
    2.2f to "Fine pen",
    4.0f to "Medium pen",
    7.2f to "Bold pen"
)

/**
 * Local-only per-PDF whiteboard store (strictly on-device; never synced to Firestore or Drive).
 */
object LocalWhiteboardStore {
    private fun fileFor(context: Context, docId: String): File {
        val dir = File(context.filesDir, "whiteboards").apply { mkdirs() }
        val safeName = docId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
        return File(dir, "$safeName.json")
    }

    fun load(context: Context, docId: String): WhiteboardSnapshot {
        val file = fileFor(context, docId)
        if (!file.exists() || file.length() <= 0L) return WhiteboardSnapshot()
        return runCatching {
            val root = JSONObject(file.readText())
            val preset = WhiteboardBgPreset.entries.firstOrNull {
                it.name == root.optString("bg")
            } ?: WhiteboardBgPreset.DAY
            val strokesArr = root.optJSONArray("strokes") ?: JSONArray()
            val strokes = ArrayList<WhiteboardStroke>(strokesArr.length())
            for (i in 0 until strokesArr.length()) {
                val obj = strokesArr.optJSONObject(i) ?: continue
                val ptsArr = obj.optJSONArray("pts") ?: continue
                val pts = ArrayList<Pair<Float, Float>>(ptsArr.length() / 2)
                var j = 0
                while (j + 1 < ptsArr.length()) {
                    pts.add(ptsArr.optDouble(j, 0.0).toFloat() to ptsArr.optDouble(j + 1, 0.0).toFloat())
                    j += 2
                }
                if (pts.isNotEmpty()) {
                    strokes.add(
                        WhiteboardStroke(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            colorArgb = obj.optLong("c", INK_CHARCOAL),
                            widthWorld = obj.optDouble("w", 3.5).toFloat().coerceIn(0.8f, 24f),
                            points = pts
                        )
                    )
                }
            }
            WhiteboardSnapshot(
                bgPreset = preset,
                isLocked = root.optBoolean("locked", false),
                hasCustomFrame = root.optBoolean("hasFrame", false),
                xDp = root.optDouble("xDp", 0.0).toFloat(),
                yDp = root.optDouble("yDp", 0.0).toFloat(),
                widthDp = root.optDouble("wDp", 260.0).toFloat().coerceAtLeast(184f),
                heightDp = root.optDouble("hDp", 270.0).toFloat().coerceAtLeast(172f),
                panX = root.optDouble("panX", 0.0).toFloat(),
                panY = root.optDouble("panY", 0.0).toFloat(),
                zoom = root.optDouble("zoom", 1.0).toFloat().coerceIn(0.25f, 5.0f),
                penColorArgb = root.optLong("penColor", if (preset.isDark) INK_WHITE else INK_CHARCOAL),
                penWidthWorld = root.optDouble("penWidth", 3.5).toFloat().coerceIn(1.5f, 12f),
                strokes = strokes
            )
        }.getOrDefault(WhiteboardSnapshot())
    }

    fun save(context: Context, docId: String, snapshot: WhiteboardSnapshot) {
        runCatching {
            val root = JSONObject().apply {
                put("bg", snapshot.bgPreset.name)
                put("locked", snapshot.isLocked)
                put("hasFrame", snapshot.hasCustomFrame)
                put("xDp", snapshot.xDp.toDouble())
                put("yDp", snapshot.yDp.toDouble())
                put("wDp", snapshot.widthDp.toDouble())
                put("hDp", snapshot.heightDp.toDouble())
                put("panX", snapshot.panX.toDouble())
                put("panY", snapshot.panY.toDouble())
                put("zoom", snapshot.zoom.toDouble())
                put("penColor", snapshot.penColorArgb)
                put("penWidth", snapshot.penWidthWorld.toDouble())
                val arr = JSONArray()
                for (s in snapshot.strokes) {
                    val ptsArr = JSONArray()
                    for ((px, py) in s.points) {
                        ptsArr.put((px * 10f).roundToInt() / 10.0)
                        ptsArr.put((py * 10f).roundToInt() / 10.0)
                    }
                    arr.put(
                        JSONObject().apply {
                            put("id", s.id)
                            put("c", s.colorArgb)
                            put("w", s.widthWorld.toDouble())
                            put("pts", ptsArr)
                        }
                    )
                }
                put("strokes", arr)
            }
            val target = fileFor(context, docId)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}

internal fun clampWhiteboardPositionPx(
    rawX: Float,
    rawY: Float,
    boardW: Float,
    boardH: Float,
    containerW: Float,
    containerH: Float,
    minVisibleX: Float,
    minVisibleY: Float
): Offset {
    val visX = minVisibleX.coerceAtMost(boardW)
    val visY = minVisibleY.coerceAtMost(boardH)
    val clampedX = rawX.coerceIn(-boardW + visX, (containerW - visX).coerceAtLeast(-boardW + visX))
    // Keep the top header bar reachable so the board can always be dragged back onto screen
    val clampedY = rawY.coerceIn(0f, (containerH - visY).coerceAtLeast(0f))
    return Offset(clampedX, clampedY)
}

/**
 * Floating, resizable, draggable, lockable, infinite-canvas rough whiteboard scoped locally to one PDF.
 * Touches outside the floating frame pass directly through to the underlying PDF reader.
 * Place beneath the reader's AnnotationDock and page number bar so PDF controls always stay accessible.
 */
@Composable
fun RoughWhiteboardOverlay(
    docId: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    var loaded by remember(docId) { mutableStateOf(false) }
    var bgPreset by remember(docId) { mutableStateOf(WhiteboardBgPreset.DAY) }
    var isLocked by remember(docId) { mutableStateOf(false) }
    var hasCustomFrame by remember(docId) { mutableStateOf(false) }
    var boardXPx by remember(docId) { mutableFloatStateOf(0f) }
    var boardYPx by remember(docId) { mutableFloatStateOf(0f) }
    var boardWPx by remember(docId) { mutableFloatStateOf(with(density) { 248.dp.toPx() }) }
    var boardHPx by remember(docId) { mutableFloatStateOf(with(density) { 276.dp.toPx() }) }

    var panX by remember(docId) { mutableFloatStateOf(0f) }
    var panY by remember(docId) { mutableFloatStateOf(0f) }
    var zoom by remember(docId) { mutableFloatStateOf(1f) }

    var tool by remember(docId) { mutableStateOf(WhiteboardTool.PAN) }
    var penColorArgb by remember(docId) { mutableLongStateOf(INK_CHARCOAL) }
    var penWidthWorld by remember(docId) { mutableFloatStateOf(3.5f) }
    var showBgPalette by remember(docId) { mutableStateOf(false) }
    var showPenPalette by remember(docId) { mutableStateOf(false) }

    var strokes by remember(docId) { mutableStateOf<List<WhiteboardStroke>>(emptyList()) }
    val undoStack = remember(docId) { mutableStateListOf<List<WhiteboardStroke>>() }
    val redoStack = remember(docId) { mutableStateListOf<List<WhiteboardStroke>>() }
    val livePoints = remember(docId) { mutableStateListOf<Pair<Float, Float>>() }
    var saveTrigger by remember(docId) { mutableLongStateOf(0L) }

    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    LaunchedEffect(docId) {
        val snap = withContext(Dispatchers.IO) { LocalWhiteboardStore.load(context, docId) }
        bgPreset = snap.bgPreset
        isLocked = snap.isLocked
        hasCustomFrame = snap.hasCustomFrame
        if (snap.hasCustomFrame) {
            with(density) {
                boardXPx = snap.xDp.dp.toPx()
                boardYPx = snap.yDp.dp.toPx()
                boardWPx = snap.widthDp.dp.toPx()
                boardHPx = snap.heightDp.dp.toPx()
            }
        }
        panX = snap.panX
        panY = snap.panY
        zoom = snap.zoom
        penColorArgb = snap.penColorArgb
        penWidthWorld = snap.penWidthWorld
        strokes = snap.strokes
        undoStack.clear()
        redoStack.clear()
        loaded = true
    }

    LaunchedEffect(docId, saveTrigger) {
        if (!loaded || saveTrigger == 0L) return@LaunchedEffect
        delay(280L)
        val snap = with(density) {
            WhiteboardSnapshot(
                bgPreset = bgPreset,
                isLocked = isLocked,
                hasCustomFrame = hasCustomFrame,
                xDp = boardXPx.toDp().value,
                yDp = boardYPx.toDp().value,
                widthDp = boardWPx.toDp().value,
                heightDp = boardHPx.toDp().value,
                panX = panX,
                panY = panY,
                zoom = zoom,
                penColorArgb = penColorArgb,
                penWidthWorld = penWidthWorld,
                strokes = strokes
            )
        }
        withContext(Dispatchers.IO) {
            LocalWhiteboardStore.save(context, docId, snap)
        }
    }

    fun markDirty() {
        saveTrigger += 1L
    }

    fun pushUndoState(previous: List<WhiteboardStroke>) {
        if (undoStack.size >= 60) undoStack.removeAt(0)
        undoStack.add(previous)
        redoStack.clear()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoords = it }
    ) {
        val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val minW = with(density) { 196.dp.toPx() }.coerceAtMost(containerW * 0.9f)
        val minH = with(density) { 180.dp.toPx() }.coerceAtMost(containerH * 0.85f)
        val maxW = (containerW * 0.96f).coerceAtLeast(minW)
        val maxH = (containerH * 0.86f).coerceAtLeast(minH)
        val minVisibleX = with(density) { 64.dp.toPx() }
        val minVisibleY = with(density) { 48.dp.toPx() }
        val defaultMarginRight = with(density) { 12.dp.toPx() }

        LaunchedEffect(loaded, containerW, containerH) {
            if (!loaded) return@LaunchedEffect
            if (!hasCustomFrame) {
                val initW = (containerW * 0.50f).coerceIn(
                    with(density) { 210.dp.toPx() }.coerceAtMost(maxW),
                    with(density) { 320.dp.toPx() }.coerceAtMost(maxW)
                )
                val initH = (containerH * 0.38f).coerceIn(
                    with(density) { 220.dp.toPx() }.coerceAtMost(maxH),
                    with(density) { 340.dp.toPx() }.coerceAtMost(maxH)
                )
                boardWPx = initW
                boardHPx = initH
                boardXPx = (containerW - initW - defaultMarginRight).coerceAtLeast(0f)
                boardYPx = ((containerH - initH) * 0.48f).coerceAtLeast(0f)
                hasCustomFrame = true
                markDirty()
            } else {
                boardWPx = boardWPx.coerceIn(minW, maxW)
                boardHPx = boardHPx.coerceIn(minH, maxH)
                val clamped = clampWhiteboardPositionPx(
                    boardXPx, boardYPx, boardWPx, boardHPx, containerW, containerH, minVisibleX, minVisibleY
                )
                boardXPx = clamped.x
                boardYPx = clamped.y
            }
        }

        if (!loaded) return@BoxWithConstraints

        val currentTool by rememberUpdatedState(tool)
        val currentPenColor by rememberUpdatedState(penColorArgb)
        val currentPenWidth by rememberUpdatedState(penWidthWorld)
        val currentStrokes by rememberUpdatedState(strokes)
        val currentLocked by rememberUpdatedState(isLocked)

        val shape = RoundedCornerShape(14.dp)
        val widthDp = with(density) { boardWPx.toDp() }
        val heightDp = with(density) { boardHPx.toDp() }
        val headerHeightDp = 30.dp

        Box(
            modifier = Modifier
                .offset { IntOffset(boardXPx.roundToInt(), boardYPx.roundToInt()) }
                .width(widthDp)
                .height(heightDp)
                .shadow(elevation = 10.dp, shape = shape)
                .clip(shape)
                .background(bgPreset.bgColor)
                .border(
                    width = if (isLocked) 1.5.dp else 2.dp,
                    color = if (isLocked) bgPreset.borderColor else MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                    shape = shape
                )
                .testTag("rough_whiteboard_panel")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Compact top strip: background palette dots (left), lock toggle (middle top), zoom reset (right)
                var headerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(headerHeightDp)
                        .background(bgPreset.chromeColor)
                        .onGloballyPositioned { headerCoords = it }
                        .pointerInput(docId, containerW, containerH) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = true)
                                if (currentLocked) return@awaitEachGesture
                                val rc = rootCoords ?: return@awaitEachGesture
                                val hc = headerCoords ?: return@awaitEachGesture
                                val startRoot = rc.localPositionOf(hc, down.position)
                                val startBoardX = boardXPx
                                val startBoardY = boardYPx
                                down.consume()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if (currentLocked || ev.changes.count { it.pressed } > 1) break
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        ch.consume()
                                        break
                                    }
                                    val curHc = headerCoords ?: hc
                                    val curRoot = rc.localPositionOf(curHc, ch.position)
                                    val clamped = clampWhiteboardPositionPx(
                                        rawX = startBoardX + (curRoot.x - startRoot.x),
                                        rawY = startBoardY + (curRoot.y - startRoot.y),
                                        boardW = boardWPx,
                                        boardH = boardHPx,
                                        containerW = containerW,
                                        containerH = containerH,
                                        minVisibleX = minVisibleX,
                                        minVisibleY = minVisibleY
                                    )
                                    boardXPx = clamped.x
                                    boardYPx = clamped.y
                                    ch.consume()
                                }
                                hasCustomFrame = true
                                markDirty()
                            }
                        }
                        .padding(horizontal = 6.dp)
                ) {
                    // Single top-left "BG" swatch button that toggles the background palette pop-out
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .clip(RoundedCornerShape(8.dp))
                            .background(bgPreset.bgColor)
                            .border(
                                width = if (showBgPalette) 1.75.dp else 1.dp,
                                color = if (showBgPalette) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    bgPreset.chromeContentColor.copy(alpha = 0.45f)
                                },
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable { showBgPalette = !showBgPalette }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("whiteboard_bg_toggle")
                    ) {
                        Text(
                            text = "BG",
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = bgPreset.chromeContentColor
                        )
                    }

                    // Small lock toggle centered at the very top
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isLocked) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                else Color.Transparent
                            )
                            .clickable {
                                isLocked = !isLocked
                                markDirty()
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("whiteboard_lock_button")
                    ) {
                        Icon(
                            imageVector = if (isLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                            contentDescription = if (isLocked) "Unlock whiteboard frame" else "Lock whiteboard frame",
                            tint = if (isLocked) MaterialTheme.colorScheme.primary else bgPreset.chromeContentColor,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    // Subtle zoom readout pill (tap resets zoom/origin)
                    Text(
                        text = "${(zoom * 100f).roundToInt()}%",
                        fontSize = 10.sp,
                        color = bgPreset.chromeContentColor.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                                markDirty()
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("whiteboard_zoom_reset")
                    )
                }

                // Infinite, zoomable drawing area
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                    val baseGridPx = with(density) { 26.dp.toPx() }
                    val eraserRadiusScreenPx = with(density) { 18.dp.toPx() }

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(docId) {
                                awaitEachGesture {
                                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                                    firstDown.consume()
                                    showPenPalette = false

                                    var multiTouchActive = false
                                    var prevCentroid = firstDown.position
                                    var prevSpan = 0f
                                    var activeStrokeStarted = false
                                    var eraseBeforeSnapshot: List<WhiteboardStroke>? = null
                                    var erasedAny = false
                                    var prevSinglePos = firstDown.position

                                    if (currentTool == WhiteboardTool.PEN) {
                                        livePoints.clear()
                                        livePoints.add(
                                            ((firstDown.position.x - panX) / zoom) to
                                                ((firstDown.position.y - panY) / zoom)
                                        )
                                        activeStrokeStarted = true
                                    } else if (currentTool == WhiteboardTool.ERASER) {
                                        eraseBeforeSnapshot = currentStrokes
                                        val wx = (firstDown.position.x - panX) / zoom
                                        val wy = (firstDown.position.y - panY) / zoom
                                        val hitWorld = eraserRadiusScreenPx / zoom
                                        val filtered = eraseStrokesNear(currentStrokes, wx, wy, hitWorld)
                                        if (filtered.size != currentStrokes.size) {
                                            strokes = filtered
                                            erasedAny = true
                                        }
                                    }

                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val pressed = ev.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) {
                                            ev.changes.forEach { it.consume() }
                                            break
                                        }

                                        if (pressed.size >= 2) {
                                            val p0 = pressed[0].position
                                            val p1 = pressed[1].position
                                            val centroid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
                                            val span = hypot(p1.x - p0.x, p1.y - p0.y).coerceAtLeast(1f)
                                            if (!multiTouchActive) {
                                                multiTouchActive = true
                                                if (activeStrokeStarted) {
                                                    livePoints.clear()
                                                    activeStrokeStarted = false
                                                }
                                                prevCentroid = centroid
                                                prevSpan = span
                                            } else {
                                                val scaleFactor = (span / prevSpan.coerceAtLeast(1f)).coerceIn(0.6f, 1.6f)
                                                val oldZoom = zoom
                                                val newZoom = (oldZoom * scaleFactor).coerceIn(0.25f, 5.0f)
                                                val ratio = newZoom / oldZoom
                                                // Zoom around pinch centroid while simultaneously panning
                                                panX = centroid.x - (prevCentroid.x - panX) * ratio
                                                panY = centroid.y - (prevCentroid.y - panY) * ratio
                                                zoom = newZoom
                                                prevCentroid = centroid
                                                prevSpan = span
                                            }
                                            ev.changes.forEach { it.consume() }
                                            continue
                                        }

                                        if (multiTouchActive) {
                                            // Avoid accidental drawing right after lifting one finger from pinch zoom
                                            ev.changes.forEach { it.consume() }
                                            continue
                                        }

                                        val ch = pressed.first()
                                        when (currentTool) {
                                            WhiteboardTool.PEN -> {
                                                val wx = (ch.position.x - panX) / zoom
                                                val wy = (ch.position.y - panY) / zoom
                                                val last = livePoints.lastOrNull()
                                                if (last == null || hypot(wx - last.first, wy - last.second) >= 1.0f / zoom) {
                                                    livePoints.add(wx to wy)
                                                }
                                            }
                                            WhiteboardTool.ERASER -> {
                                                val wx = (ch.position.x - panX) / zoom
                                                val wy = (ch.position.y - panY) / zoom
                                                val hitWorld = eraserRadiusScreenPx / zoom
                                                val filtered = eraseStrokesNear(currentStrokes, wx, wy, hitWorld)
                                                if (filtered.size != currentStrokes.size) {
                                                    strokes = filtered
                                                    erasedAny = true
                                                }
                                            }
                                            WhiteboardTool.PAN -> {
                                                panX += ch.position.x - prevSinglePos.x
                                                panY += ch.position.y - prevSinglePos.y
                                                prevSinglePos = ch.position
                                            }
                                        }
                                        ch.consume()
                                    }

                                    if (activeStrokeStarted && livePoints.isNotEmpty()) {
                                        val pts = if (livePoints.size == 1) {
                                            val p = livePoints.first()
                                            listOf(p, (p.first + 0.4f) to (p.second + 0.4f))
                                        } else {
                                            livePoints.toList()
                                        }
                                        pushUndoState(currentStrokes)
                                        strokes = currentStrokes + WhiteboardStroke(
                                            colorArgb = currentPenColor,
                                            widthWorld = currentPenWidth,
                                            points = pts
                                        )
                                        livePoints.clear()
                                        markDirty()
                                    } else if (erasedAny && eraseBeforeSnapshot != null) {
                                        pushUndoState(eraseBeforeSnapshot)
                                        markDirty()
                                    } else if (multiTouchActive || currentTool == WhiteboardTool.PAN) {
                                        markDirty()
                                    }
                                }
                            }
                            .testTag("whiteboard_canvas")
                    ) {
                        // Adaptive infinite dot grid
                        var worldStep = baseGridPx
                        while (worldStep * zoom < 16f) worldStep *= 2f
                        while (worldStep * zoom > 56f) worldStep /= 2f
                        val startWorldX = floor((-panX / zoom) / worldStep) * worldStep
                        val endWorldX = (size.width - panX) / zoom
                        val startWorldY = floor((-panY / zoom) / worldStep) * worldStep
                        val endWorldY = (size.height - panY) / zoom
                        val dotRadius = (1.35f * zoom.coerceIn(0.6f, 1.5f))
                        var gx = startWorldX
                        while (gx <= endWorldX) {
                            val sx = gx * zoom + panX
                            var gy = startWorldY
                            while (gy <= endWorldY) {
                                val sy = gy * zoom + panY
                                drawCircle(
                                    color = bgPreset.dotColor,
                                    radius = dotRadius,
                                    center = Offset(sx, sy)
                                )
                                gy += worldStep
                            }
                            gx += worldStep
                        }

                        // Committed strokes
                        for (stroke in strokes) {
                            drawWhiteboardStroke(
                                points = stroke.points,
                                color = Color(stroke.colorArgb),
                                widthPx = (stroke.widthWorld * zoom).coerceIn(1f, 36f),
                                panX = panX,
                                panY = panY,
                                zoom = zoom
                            )
                        }

                        // Active in-progress stroke
                        if (livePoints.isNotEmpty()) {
                            drawWhiteboardStroke(
                                points = livePoints,
                                color = Color(penColorArgb),
                                widthPx = (penWidthWorld * zoom).coerceIn(1f, 36f),
                                panX = panX,
                                panY = panY,
                                zoom = zoom
                            )
                        }
                    }

                    // Pop-out background color palette dots anchored beneath the top-left "BG" button
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showBgPalette,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 6.dp, top = 6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = bgPreset.chromeColor.copy(alpha = 0.96f),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .border(1.dp, bgPreset.borderColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .testTag("whiteboard_bg_palette")
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 7.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                WhiteboardBgPreset.entries.forEach { preset ->
                                    val selected = bgPreset == preset
                                    Box(
                                        modifier = Modifier
                                            .size(if (selected) 18.dp else 16.dp)
                                            .clip(CircleShape)
                                            .background(preset.bgColor)
                                            .border(
                                                width = if (selected) 2.dp else 1.dp,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    bgPreset.chromeContentColor.copy(alpha = 0.45f)
                                                },
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                val wasDark = bgPreset.isDark
                                                bgPreset = preset
                                                if (!wasDark && preset.isDark && penColorArgb == INK_CHARCOAL) {
                                                    penColorArgb = INK_WHITE
                                                } else if (wasDark && !preset.isDark && penColorArgb == INK_WHITE) {
                                                    penColorArgb = INK_CHARCOAL
                                                }
                                                markDirty()
                                            }
                                            .testTag("whiteboard_bg_${preset.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }

                    // Lower whiteboard toolbar (pen + color swatches, eraser, pan, undo, redo)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    ) {
                        AnimatedVisibility(
                            visible = showPenPalette && tool == WhiteboardTool.PEN,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = bgPreset.chromeColor.copy(alpha = 0.96f),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .border(1.dp, bgPreset.borderColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                    .testTag("whiteboard_pen_palette")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    WhiteboardPenSwatches.forEach { (argb, _) ->
                                        val sel = penColorArgb == argb
                                        Box(
                                            modifier = Modifier
                                                .size(if (sel) 20.dp else 17.dp)
                                                .clip(CircleShape)
                                                .background(Color(argb))
                                                .border(
                                                    width = if (sel) 2.dp else 1.dp,
                                                    color = if (sel) MaterialTheme.colorScheme.primary else bgPreset.chromeContentColor.copy(alpha = 0.35f),
                                                    shape = CircleShape
                                                )
                                                .clickable {
                                                    penColorArgb = argb
                                                    showPenPalette = false
                                                    markDirty()
                                                }
                                        )
                                    }
                                    VerticalDivider(
                                        modifier = Modifier
                                            .padding(horizontal = 2.dp)
                                            .height(14.dp),
                                        color = bgPreset.borderColor.copy(alpha = 0.6f)
                                    )
                                    WhiteboardStrokeWidths.forEach { (w, _) ->
                                        val sel = kotlin.math.abs(penWidthWorld - w) < 0.5f
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                                    else Color.Transparent
                                                )
                                                .clickable {
                                                    penWidthWorld = w
                                                    showPenPalette = false
                                                    markDirty()
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size((w + 3f).dp.coerceIn(4.dp, 11.dp))
                                                    .clip(CircleShape)
                                                    .background(Color(penColorArgb))
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = bgPreset.chromeColor.copy(alpha = 0.94f),
                            shadowElevation = 3.dp,
                            modifier = Modifier
                                .border(1.dp, bgPreset.borderColor.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                                .testTag("whiteboard_toolbar")
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (tool == WhiteboardTool.PEN) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                            else Color.Transparent
                                        )
                                        .clickable {
                                            if (tool == WhiteboardTool.PEN) {
                                                showPenPalette = !showPenPalette
                                            } else {
                                                tool = WhiteboardTool.PEN
                                                showPenPalette = true
                                            }
                                        }
                                        .testTag("whiteboard_tool_pen")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Draw,
                                        contentDescription = "Whiteboard pen",
                                        tint = if (tool == WhiteboardTool.PEN) MaterialTheme.colorScheme.primary else bgPreset.chromeContentColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(3.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(Color(penColorArgb))
                                            .border(0.7.dp, Color.White, CircleShape)
                                    )
                                }

                                WhiteboardMiniButton(
                                    selected = tool == WhiteboardTool.ERASER,
                                    tint = bgPreset.chromeContentColor,
                                    tag = "whiteboard_tool_eraser",
                                    onClick = {
                                        tool = WhiteboardTool.ERASER
                                        showPenPalette = false
                                    }
                                ) { color ->
                                    Icon(
                                        imageVector = Icons.Filled.AutoFixNormal,
                                        contentDescription = "Whiteboard eraser",
                                        tint = color,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                WhiteboardMiniButton(
                                    selected = tool == WhiteboardTool.PAN,
                                    tint = bgPreset.chromeContentColor,
                                    tag = "whiteboard_tool_pan",
                                    onClick = {
                                        tool = WhiteboardTool.PAN
                                        showPenPalette = false
                                    }
                                ) { color ->
                                    Icon(
                                        imageVector = Icons.Filled.PanTool,
                                        contentDescription = "Pan whiteboard",
                                        tint = color,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }

                                VerticalDivider(
                                    modifier = Modifier
                                        .padding(horizontal = 2.dp)
                                        .height(16.dp),
                                    color = bgPreset.borderColor.copy(alpha = 0.7f)
                                )

                                WhiteboardMiniButton(
                                    selected = false,
                                    enabled = undoStack.isNotEmpty(),
                                    tint = bgPreset.chromeContentColor,
                                    tag = "whiteboard_undo_button",
                                    onClick = {
                                        if (undoStack.isNotEmpty()) {
                                            redoStack.add(strokes)
                                            strokes = undoStack.removeAt(undoStack.lastIndex)
                                            markDirty()
                                        }
                                    }
                                ) { color ->
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Undo,
                                        contentDescription = "Undo whiteboard stroke",
                                        tint = color,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                WhiteboardMiniButton(
                                    selected = false,
                                    enabled = redoStack.isNotEmpty(),
                                    tint = bgPreset.chromeContentColor,
                                    tag = "whiteboard_redo_button",
                                    onClick = {
                                        if (redoStack.isNotEmpty()) {
                                            undoStack.add(strokes)
                                            strokes = redoStack.removeAt(redoStack.lastIndex)
                                            markDirty()
                                        }
                                    }
                                ) { color ->
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Redo,
                                        contentDescription = "Redo whiteboard stroke",
                                        tint = color,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Box-style corner resize handles (visible & active only when unlocked)
            if (!isLocked) {
                val handleConfigs = listOf(
                    ResizeCorner.TOP_START to Alignment.TopStart,
                    ResizeCorner.TOP_END to Alignment.TopEnd,
                    ResizeCorner.BOTTOM_START to Alignment.BottomStart,
                    ResizeCorner.BOTTOM_END to Alignment.BottomEnd
                )
                handleConfigs.forEach { (corner, alignment) ->
                    var handleCoords by remember(corner) { mutableStateOf<LayoutCoordinates?>(null) }
                    Box(
                        contentAlignment = alignment,
                        modifier = Modifier
                            .align(alignment)
                            .size(22.dp)
                            .onGloballyPositioned { handleCoords = it }
                            .pointerInput(corner, docId, containerW, containerH) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (currentLocked) return@awaitEachGesture
                                    val rc = rootCoords ?: return@awaitEachGesture
                                    val hc = handleCoords ?: return@awaitEachGesture
                                    val startRoot = rc.localPositionOf(hc, down.position)
                                    val startX = boardXPx
                                    val startY = boardYPx
                                    val startW = boardWPx
                                    val startH = boardHPx
                                    down.consume()

                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        if (currentLocked || ev.changes.count { it.pressed } > 1) break
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) {
                                            ch.consume()
                                            break
                                        }
                                        val curRoot = rc.localPositionOf(handleCoords ?: hc, ch.position)
                                        val dx = curRoot.x - startRoot.x
                                        val dy = curRoot.y - startRoot.y

                                        var newX = startX
                                        var newY = startY
                                        var newW = startW
                                        var newH = startH

                                        when (corner) {
                                            ResizeCorner.TOP_START -> {
                                                newW = (startW - dx).coerceIn(minW, maxW)
                                                newH = (startH - dy).coerceIn(minH, maxH)
                                                newX = startX + (startW - newW)
                                                newY = startY + (startH - newH)
                                            }
                                            ResizeCorner.TOP_END -> {
                                                newW = (startW + dx).coerceIn(minW, maxW)
                                                newH = (startH - dy).coerceIn(minH, maxH)
                                                newY = startY + (startH - newH)
                                            }
                                            ResizeCorner.BOTTOM_START -> {
                                                newW = (startW - dx).coerceIn(minW, maxW)
                                                newH = (startH + dy).coerceIn(minH, maxH)
                                                newX = startX + (startW - newW)
                                            }
                                            ResizeCorner.BOTTOM_END -> {
                                                newW = (startW + dx).coerceIn(minW, maxW)
                                                newH = (startH + dy).coerceIn(minH, maxH)
                                            }
                                        }
                                        val clamped = clampWhiteboardPositionPx(
                                            newX, newY, newW, newH, containerW, containerH, minVisibleX, minVisibleY
                                        )
                                        boardWPx = newW
                                        boardHPx = newH
                                        boardXPx = clamped.x
                                        boardYPx = clamped.y
                                        ch.consume()
                                    }
                                    hasCustomFrame = true
                                    markDirty()
                                }
                            }
                            .testTag("whiteboard_resize_${corner.name.lowercase()}")
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(2.dp)
                                .size(8.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .border(1.dp, Color.White, RoundedCornerShape(2.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhiteboardMiniButton(
    selected: Boolean,
    tint: Color,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val iconColor = when {
        !enabled -> tint.copy(alpha = 0.32f)
        selected -> MaterialTheme.colorScheme.primary
        else -> tint
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                else Color.Transparent
            )
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
    ) {
        icon(iconColor)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWhiteboardStroke(
    points: List<Pair<Float, Float>>,
    color: Color,
    widthPx: Float,
    panX: Float,
    panY: Float,
    zoom: Float
) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        val (wx, wy) = points[0]
        drawCircle(color = color, radius = widthPx / 2f, center = Offset(wx * zoom + panX, wy * zoom + panY))
        return
    }
    val path = Path()
    val firstX = points[0].first * zoom + panX
    val firstY = points[0].second * zoom + panY
    path.moveTo(firstX, firstY)
    for (i in 1 until points.size) {
        val px = points[i - 1].first * zoom + panX
        val py = points[i - 1].second * zoom + panY
        val cx = points[i].first * zoom + panX
        val cy = points[i].second * zoom + panY
        path.quadraticTo(px, py, (px + cx) / 2f, (py + cy) / 2f)
    }
    val last = points.last()
    path.lineTo(last.first * zoom + panX, last.second * zoom + panY)
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private fun eraseStrokesNear(
    strokes: List<WhiteboardStroke>,
    wx: Float,
    wy: Float,
    radiusWorld: Float
): List<WhiteboardStroke> {
    val rSq = radiusWorld * radiusWorld
    return strokes.filterNot { stroke ->
        val pts = stroke.points
        if (pts.isEmpty()) {
            true
        } else if (pts.size == 1) {
            val dx = wx - pts[0].first
            val dy = wy - pts[0].second
            dx * dx + dy * dy <= rSq
        } else {
            var hit = false
            for (i in 1 until pts.size) {
                if (pointToSegmentDistSq(wx, wy, pts[i - 1].first, pts[i - 1].second, pts[i].first, pts[i].second) <= rSq) {
                    hit = true
                    break
                }
            }
            hit
        }
    }
}

private fun pointToSegmentDistSq(
    px: Float,
    py: Float,
    ax: Float,
    ay: Float,
    bx: Float,
    by: Float
): Float {
    val abx = bx - ax
    val aby = by - ay
    val lenSq = abx * abx + aby * aby
    if (lenSq <= 0.0001f) {
        val dx = px - ax
        val dy = py - ay
        return dx * dx + dy * dy
    }
    val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
    val projX = ax + t * abx
    val projY = ay + t * aby
    val dx = px - projX
    val dy = py - projY
    return dx * dx + dy * dy
}
