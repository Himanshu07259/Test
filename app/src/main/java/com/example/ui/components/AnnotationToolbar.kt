package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AnnotationTool
import com.example.model.AnnotationType
import com.example.ui.theme.DefaultAnnotationSwatches

@Composable
fun AnnotationDock(
    activeTool: AnnotationTool,
    isMoveLocked: Boolean,
    isWhiteboardOpen: Boolean = false,
    penColorArgb: Long,
    penWidthNorm: Float,
    highlighterColorArgb: Long,
    highlighterWidthNorm: Float,
    highlighterOpacity: Float,
    eraserRadiusNorm: Float,
    textNoteSizeNorm: Float = 0.032f,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectTool: (AnnotationTool) -> Unit,
    onToggleMoveLock: () -> Unit,
    onToggleWhiteboard: () -> Unit = {},
    onPenColorChange: (Long) -> Unit,
    onPenWidthChange: (Float) -> Unit,
    onHighlighterColorChange: (Long) -> Unit,
    onHighlighterWidthChange: (Float) -> Unit,
    onHighlighterOpacityChange: (Float) -> Unit,
    onEraserRadiusChange: (Float) -> Unit,
    onTextNoteSizeChange: (Float) -> Unit = {},
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showToolOptions by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AnimatedVisibility(
            visible = showToolOptions && (
                activeTool == AnnotationTool.FREEHAND_PEN ||
                    activeTool == AnnotationTool.FREEHAND_HIGHLIGHT ||
                    activeTool == AnnotationTool.ERASER ||
                    activeTool == AnnotationTool.SHAPE_LINE ||
                    activeTool == AnnotationTool.SHAPE_ARROW ||
                    activeTool == AnnotationTool.SHAPE_RECT ||
                    activeTool == AnnotationTool.SHAPE_CIRCLE ||
                    activeTool == AnnotationTool.TEXT_NOTE
                )
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                    .padding(horizontal = 4.dp)
                    .testTag("tool_options_panel")
            ) {
                Column(
                    modifier = Modifier
                        .width(290.dp)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (activeTool == AnnotationTool.ERASER) {
                        Text("Eraser Radius", style = MaterialTheme.typography.labelLarge)
                        Slider(
                            value = eraserRadiusNorm,
                            onValueChange = onEraserRadiusChange,
                            valueRange = 0.01f..0.07f
                        )
                    } else if (activeTool == AnnotationTool.TEXT_NOTE) {
                        val selectedColor = penColorArgb
                        val approxPt = kotlin.math.round(textNoteSizeNorm * 400f).toInt()
                        Text("Text Colour & Size (${approxPt}pt)", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DefaultAnnotationSwatches.forEach { swatch ->
                                val colorLong = swatch.toArgb().toLong() and 0xFFFFFFFFL
                                val isSel = (selectedColor and 0x00FFFFFFL) == (colorLong and 0x00FFFFFFL)
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(
                                            width = if (isSel) 2.5.dp else 1.dp,
                                            color = if (isSel) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                                            shape = CircleShape
                                        )
                                        .clickable { onPenColorChange(colorLong) }
                                )
                            }
                        }
                        Slider(
                            value = textNoteSizeNorm,
                            onValueChange = onTextNoteSizeChange,
                            valueRange = 0.016f..0.09f
                        )
                    } else {
                        val isHigh = activeTool == AnnotationTool.FREEHAND_HIGHLIGHT
                        val isShape = activeTool == AnnotationTool.SHAPE_LINE ||
                            activeTool == AnnotationTool.SHAPE_ARROW ||
                            activeTool == AnnotationTool.SHAPE_RECT ||
                            activeTool == AnnotationTool.SHAPE_CIRCLE
                        val selectedColor = if (isHigh) highlighterColorArgb else penColorArgb
                        Text(
                            text = when {
                                isHigh -> "Highlighter Colour & Opacity"
                                isShape -> "Shape Colour & Thickness"
                                else -> "Ink Colour & Thickness"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DefaultAnnotationSwatches.forEach { swatch ->
                                val colorLong = swatch.toArgb().toLong() and 0xFFFFFFFFL
                                val isSel = (selectedColor and 0x00FFFFFFL) == (colorLong and 0x00FFFFFFL)
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(
                                            width = if (isSel) 2.5.dp else 1.dp,
                                            color = if (isSel) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            if (isHigh) onHighlighterColorChange(colorLong)
                                            else onPenColorChange(colorLong)
                                        }
                                )
                            }
                        }
                        if (isHigh) {
                            Slider(
                                value = highlighterWidthNorm,
                                onValueChange = onHighlighterWidthChange,
                                valueRange = 0.01f..0.05f
                            )
                            Slider(
                                value = highlighterOpacity,
                                onValueChange = onHighlighterOpacityChange,
                                valueRange = 0.2f..0.8f
                            )
                        } else {
                            Slider(
                                value = penWidthNorm,
                                onValueChange = onPenWidthChange,
                                valueRange = 0.0018f..0.018f
                            )
                        }
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shadowElevation = 6.dp,
            modifier = Modifier
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(28.dp))
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                ToolButton(
                    icon = Icons.Filled.PanTool,
                    label = "Read",
                    selected = activeTool == AnnotationTool.READ_PAN,
                    tag = "tool_read",
                    onClick = {
                        showToolOptions = false
                        onSelectTool(AnnotationTool.READ_PAN)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.Draw,
                    label = "Pen",
                    selected = activeTool == AnnotationTool.FREEHAND_PEN,
                    tag = "tool_pen",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.FREEHAND_PEN) !showToolOptions else true
                        onSelectTool(AnnotationTool.FREEHAND_PEN)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.BorderColor,
                    label = "Marker",
                    selected = activeTool == AnnotationTool.FREEHAND_HIGHLIGHT,
                    tag = "tool_highlighter",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.FREEHAND_HIGHLIGHT) !showToolOptions else true
                        onSelectTool(AnnotationTool.FREEHAND_HIGHLIGHT)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.AutoFixNormal,
                    label = "Eraser",
                    selected = activeTool == AnnotationTool.ERASER,
                    tag = "tool_eraser",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.ERASER) !showToolOptions else true
                        onSelectTool(AnnotationTool.ERASER)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.HorizontalRule,
                    label = "Line",
                    selected = activeTool == AnnotationTool.SHAPE_LINE,
                    tag = "tool_line",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.SHAPE_LINE) !showToolOptions else true
                        onSelectTool(AnnotationTool.SHAPE_LINE)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.ArrowOutward,
                    label = "Arrow",
                    selected = activeTool == AnnotationTool.SHAPE_ARROW,
                    tag = "tool_arrow",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.SHAPE_ARROW) !showToolOptions else true
                        onSelectTool(AnnotationTool.SHAPE_ARROW)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.CropSquare,
                    label = "Box",
                    selected = activeTool == AnnotationTool.SHAPE_RECT,
                    tag = "tool_rect",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.SHAPE_RECT) !showToolOptions else true
                        onSelectTool(AnnotationTool.SHAPE_RECT)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.Circle,
                    label = "Circle",
                    selected = activeTool == AnnotationTool.SHAPE_CIRCLE,
                    tag = "tool_circle",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.SHAPE_CIRCLE) !showToolOptions else true
                        onSelectTool(AnnotationTool.SHAPE_CIRCLE)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.StickyNote2,
                    label = "Sticky",
                    selected = activeTool == AnnotationTool.STICKY_NOTE,
                    tag = "tool_sticky",
                    onClick = {
                        showToolOptions = false
                        onSelectTool(AnnotationTool.STICKY_NOTE)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.TextFields,
                    label = "Text",
                    selected = activeTool == AnnotationTool.TEXT_NOTE,
                    tag = "tool_text_note",
                    onClick = {
                        showToolOptions = if (activeTool == AnnotationTool.TEXT_NOTE) !showToolOptions else false
                        onSelectTool(AnnotationTool.TEXT_NOTE)
                    }
                )
                ToolButton(
                    icon = Icons.Filled.PictureInPictureAlt,
                    label = "Board",
                    selected = isWhiteboardOpen,
                    tag = "tool_whiteboard",
                    onClick = onToggleWhiteboard
                )
                ToolButton(
                    icon = Icons.Filled.OpenWith,
                    label = "Move",
                    selected = activeTool == AnnotationTool.SELECT_MOVE,
                    tag = "tool_select",
                    onClick = { onSelectTool(AnnotationTool.SELECT_MOVE) }
                )

                VerticalDivider(modifier = Modifier.padding(horizontal = 4.dp).size(width = 1.dp, height = 24.dp))

                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.testTag("undo_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Undo")
                }
                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.testTag("redo_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Redo, "Redo")
                }

                VerticalDivider(modifier = Modifier.padding(horizontal = 4.dp).size(width = 1.dp, height = 24.dp))

                ToolButton(
                    icon = if (isMoveLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                    label = if (isMoveLocked) "Unlock Move" else "Lock Move",
                    selected = isMoveLocked,
                    tag = "tool_move_lock",
                    onClick = onToggleMoveLock
                )
            }
        }
    }
}

@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .size(44.dp)
            .testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun TextSelectionContextualBar(
    onHighlight: (Long) -> Unit,
    onUnderline: () -> Unit,
    onStrikethrough: () -> Unit,
    onCopy: () -> Unit,
    onWebSearch: () -> Unit,
    onAddStickyNote: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 8.dp,
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
            .testTag("text_selection_toolbar")
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val quickColors = listOf(0xFFFDE047L, 0xFFFB7185L, 0xFF4ADE80L, 0xFF38BDF8L)
            quickColors.forEach { argb ->
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { onHighlight(argb) }
                )
            }
            IconButton(onClick = onUnderline, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.FormatUnderlined, "Underline text")
            }
            IconButton(onClick = onStrikethrough, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.FormatStrikethrough, "Strikethrough text")
            }
            IconButton(onClick = onCopy, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.ContentCopy, "Copy selected text")
            }
            IconButton(
                onClick = onWebSearch,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("selection_web_search_button")
            ) {
                Icon(Icons.Filled.Search, "Search on Google")
            }
            IconButton(onClick = onAddStickyNote, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.StickyNote2, "Add note to selection")
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Close, "Clear selection")
            }
        }
    }
}

@Composable
fun SelectedAnnotationActionBar(
    onRecolor: (Long) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    onEdit: (() -> Unit)? = null,
    showSizeControls: Boolean = false,
    onDecreaseSize: (() -> Unit)? = null,
    onIncreaseSize: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 8.dp,
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(0xFFFDE047L, 0xFFFB7185L, 0xFF4ADE80L, 0xFF38BDF8L, 0xFF1E293BL).forEach { argb ->
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { onRecolor(argb) }
                )
            }
            if (showSizeControls && onDecreaseSize != null && onIncreaseSize != null) {
                VerticalDivider(modifier = Modifier.padding(horizontal = 2.dp).size(width = 1.dp, height = 22.dp))
                IconButton(
                    onClick = onDecreaseSize,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("selected_ann_decrease_size")
                ) {
                    Icon(Icons.Filled.TextDecrease, "Decrease size")
                }
                IconButton(
                    onClick = onIncreaseSize,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("selected_ann_increase_size")
                ) {
                    Icon(Icons.Filled.TextIncrease, "Increase size")
                }
            }
            if (onEdit != null) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("selected_ann_edit")
                ) {
                    Icon(Icons.Filled.Edit, "Edit note")
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.DeleteOutline, "Delete annotation", tint = MaterialTheme.colorScheme.error)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Close, "Deselect")
            }
        }
    }
}
