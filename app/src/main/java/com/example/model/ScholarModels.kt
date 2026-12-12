package com.example.model

import org.json.JSONArray
import org.json.JSONObject

enum class ScrollMode {
    VERTICAL_CONTINUOUS,
    HORIZONTAL_PAGER;

    companion object {
        fun fromRaw(raw: String?): ScrollMode =
            entries.firstOrNull { it.name == raw } ?: VERTICAL_CONTINUOUS
    }
}

enum class ReaderColorMode(val label: String) {
    DAY("Day"),
    NIGHT("Night"),
    NIGHT_CONTRAST("Night Contrast"),
    WARM("Warm");

    companion object {
        fun fromRaw(raw: String?): ReaderColorMode =
            entries.firstOrNull { it.name == raw } ?: DAY
    }
}

enum class DownloadState {
    LOCAL_ONLY,
    UPLOADED,
    CLOUD_ONLY,
    DOWNLOADING,
    UPLOADING,
    SYNC_ERROR;

    companion object {
        fun fromRaw(raw: String?): DownloadState =
            entries.firstOrNull { it.name == raw } ?: LOCAL_ONLY
    }
}

enum class AnnotationType {
    TEXT_HIGHLIGHT,
    TEXT_UNDERLINE,
    TEXT_STRIKETHROUGH,
    FREEHAND_PEN,
    FREEHAND_HIGHLIGHT,
    SHAPE_LINE,
    SHAPE_ARROW,
    SHAPE_RECT,
    SHAPE_CIRCLE,
    TEXT_NOTE,
    STICKY_NOTE;

    val isTextMarkup: Boolean
        get() = this == TEXT_HIGHLIGHT || this == TEXT_UNDERLINE || this == TEXT_STRIKETHROUGH

    val isFreehand: Boolean
        get() = this == FREEHAND_PEN || this == FREEHAND_HIGHLIGHT

    val isShape: Boolean
        get() = this == SHAPE_LINE || this == SHAPE_ARROW || this == SHAPE_RECT || this == SHAPE_CIRCLE

    companion object {
        fun fromRaw(raw: String?): AnnotationType =
            entries.firstOrNull { it.name == raw } ?: FREEHAND_PEN
    }
}

enum class AnnotationTool {
    READ_PAN,
    FREEHAND_PEN,
    FREEHAND_HIGHLIGHT,
    ERASER,
    SHAPE_LINE,
    SHAPE_ARROW,
    SHAPE_RECT,
    SHAPE_CIRCLE,
    TEXT_NOTE,
    STICKY_NOTE,
    SELECT_MOVE
}

enum class SyncPhase {
    SYNCED,
    SYNCING,
    OFFLINE,
    SYNC_FAILED
}

data class DriveStorageQuota(
    val usedBytes: Long,
    val limitBytes: Long?,
    val usedInDriveBytes: Long = usedBytes
)

data class SyncStatusUi(
    val phase: SyncPhase = SyncPhase.SYNCED,
    val pendingCount: Int = 0,
    val lastSyncMs: Long = 0L,
    val lastError: String? = null,
    val driveAuthorized: Boolean = false,
    val isOnline: Boolean = true,
    val driveStorageQuota: DriveStorageQuota? = null,
    val isPaused: Boolean = false,
    val isLocalOnly: Boolean = false,
    val statusLabelOverride: String? = null
)

data class NormPoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f
)

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(px: Float, py: Float, padding: Float = 0.015f): Boolean =
        px in (left - padding)..(right + padding) && py in (top - padding)..(bottom + padding)

    fun shifted(dx: Float, dy: Float): NormRect {
        val w = width
        val h = height
        val newLeft = (left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val newTop = (top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return NormRect(newLeft, newTop, (newLeft + w).coerceAtMost(1f), (newTop + h).coerceAtMost(1f))
    }
}

data class AnnotationPayload(
    val points: List<NormPoint> = emptyList(),
    val rects: List<NormRect> = emptyList(),
    val start: NormPoint? = null,
    val end: NormPoint? = null,
    val bounds: NormRect? = null,
    val images: List<String> = emptyList(),
    val fontSizeNorm: Float? = null
) {
    fun boundingBox(): NormRect {
        bounds?.let { return it }
        if (rects.isNotEmpty()) {
            return NormRect(
                left = rects.minOf { it.left },
                top = rects.minOf { it.top },
                right = rects.maxOf { it.right },
                bottom = rects.maxOf { it.bottom }
            )
        }
        if (start != null && end != null) {
            return NormRect(
                left = minOf(start.x, end.x),
                top = minOf(start.y, end.y),
                right = maxOf(start.x, end.x),
                bottom = maxOf(start.y, end.y)
            )
        }
        if (points.isNotEmpty()) {
            return NormRect(
                left = points.minOf { it.x },
                top = points.minOf { it.y },
                right = points.maxOf { it.x },
                bottom = points.maxOf { it.y }
            )
        }
        return NormRect(0f, 0f, 0f, 0f)
    }

    fun translated(dx: Float, dy: Float): AnnotationPayload {
        val box = boundingBox()
        val minDx = -box.left
        val maxDx = 1f - box.right
        val minDy = -box.top
        val maxDy = 1f - box.bottom
        val clampedDx = if (minDx <= maxDx) dx.coerceIn(minDx, maxDx) else 0f
        val clampedDy = if (minDy <= maxDy) dy.coerceIn(minDy, maxDy) else 0f
        return copy(
            points = points.map {
                it.copy(
                    x = (it.x + clampedDx).coerceIn(0f, 1f),
                    y = (it.y + clampedDy).coerceIn(0f, 1f)
                )
            },
            rects = rects.map {
                NormRect(
                    left = (it.left + clampedDx).coerceIn(0f, 1f),
                    top = (it.top + clampedDy).coerceIn(0f, 1f),
                    right = (it.right + clampedDx).coerceIn(0f, 1f),
                    bottom = (it.bottom + clampedDy).coerceIn(0f, 1f)
                )
            },
            start = start?.let {
                it.copy(x = (it.x + clampedDx).coerceIn(0f, 1f), y = (it.y + clampedDy).coerceIn(0f, 1f))
            },
            end = end?.let {
                it.copy(x = (it.x + clampedDx).coerceIn(0f, 1f), y = (it.y + clampedDy).coerceIn(0f, 1f))
            },
            bounds = bounds?.let {
                NormRect(
                    left = (it.left + clampedDx).coerceIn(0f, 1f),
                    top = (it.top + clampedDy).coerceIn(0f, 1f),
                    right = (it.right + clampedDx).coerceIn(0f, 1f),
                    bottom = (it.bottom + clampedDy).coerceIn(0f, 1f)
                )
            }
        )
    }

    fun resized(newBounds: NormRect): AnnotationPayload {
        val old = boundingBox()
        val oldW = old.width.coerceAtLeast(0.001f)
        val oldH = old.height.coerceAtLeast(0.001f)
        val newW = newBounds.width.coerceAtLeast(0.01f)
        val newH = newBounds.height.coerceAtLeast(0.01f)

        fun mapPoint(p: NormPoint): NormPoint {
            val rx = (p.x - old.left) / oldW
            val ry = (p.y - old.top) / oldH
            return p.copy(
                x = (newBounds.left + rx * newW).coerceIn(0f, 1f),
                y = (newBounds.top + ry * newH).coerceIn(0f, 1f)
            )
        }

        fun mapRect(r: NormRect): NormRect {
            val l = newBounds.left + ((r.left - old.left) / oldW) * newW
            val t = newBounds.top + ((r.top - old.top) / oldH) * newH
            val ri = newBounds.left + ((r.right - old.left) / oldW) * newW
            val b = newBounds.top + ((r.bottom - old.top) / oldH) * newH
            return NormRect(l.coerceIn(0f, 1f), t.coerceIn(0f, 1f), ri.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
        }

        return copy(
            points = points.map(::mapPoint),
            rects = rects.map(::mapRect),
            start = start?.let(::mapPoint),
            end = end?.let(::mapPoint),
            bounds = bounds?.let { newBounds }
        )
    }
}

object AnnotationPayloadCodec {
    fun encode(payload: AnnotationPayload): String {
        val obj = JSONObject()
        if (payload.points.isNotEmpty()) {
            val arr = JSONArray()
            for (pt in payload.points) {
                arr.put(JSONArray().apply {
                    put(pt.x.toDouble())
                    put(pt.y.toDouble())
                    put(pt.pressure.toDouble())
                })
            }
            obj.put("p", arr)
        }
        if (payload.rects.isNotEmpty()) {
            val arr = JSONArray()
            for (r in payload.rects) {
                arr.put(JSONArray().apply {
                    put(r.left.toDouble())
                    put(r.top.toDouble())
                    put(r.right.toDouble())
                    put(r.bottom.toDouble())
                })
            }
            obj.put("r", arr)
        }
        payload.start?.let { s ->
            obj.put("s", JSONArray().apply { put(s.x.toDouble()); put(s.y.toDouble()) })
        }
        payload.end?.let { e ->
            obj.put("e", JSONArray().apply { put(e.x.toDouble()); put(e.y.toDouble()) })
        }
        payload.bounds?.let { b ->
            obj.put("b", JSONArray().apply {
                put(b.left.toDouble())
                put(b.top.toDouble())
                put(b.right.toDouble())
                put(b.bottom.toDouble())
            })
        }
        if (payload.images.isNotEmpty()) {
            val arr = JSONArray()
            for (encoded in payload.images) {
                if (encoded.isNotBlank()) arr.put(encoded)
            }
            if (arr.length() > 0) obj.put("img", arr)
        }
        payload.fontSizeNorm?.let { fs ->
            obj.put("fs", fs.toDouble())
        }
        return obj.toString()
    }

    fun decode(json: String): AnnotationPayload {
        if (json.isBlank()) return AnnotationPayload()
        return try {
            val obj = JSONObject(json)
            val points = mutableListOf<NormPoint>()
            obj.optJSONArray("p")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONArray(i) ?: continue
                    points.add(
                        NormPoint(
                            x = item.optDouble(0, 0.0).toFloat(),
                            y = item.optDouble(1, 0.0).toFloat(),
                            pressure = item.optDouble(2, 0.5).toFloat()
                        )
                    )
                }
            }
            val rects = mutableListOf<NormRect>()
            obj.optJSONArray("r")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONArray(i) ?: continue
                    rects.add(
                        NormRect(
                            left = item.optDouble(0, 0.0).toFloat(),
                            top = item.optDouble(1, 0.0).toFloat(),
                            right = item.optDouble(2, 0.0).toFloat(),
                            bottom = item.optDouble(3, 0.0).toFloat()
                        )
                    )
                }
            }
            val start = obj.optJSONArray("s")?.let {
                NormPoint(it.optDouble(0, 0.0).toFloat(), it.optDouble(1, 0.0).toFloat())
            }
            val end = obj.optJSONArray("e")?.let {
                NormPoint(it.optDouble(0, 0.0).toFloat(), it.optDouble(1, 0.0).toFloat())
            }
            val bounds = obj.optJSONArray("b")?.let {
                NormRect(
                    it.optDouble(0, 0.0).toFloat(),
                    it.optDouble(1, 0.0).toFloat(),
                    it.optDouble(2, 0.0).toFloat(),
                    it.optDouble(3, 0.0).toFloat()
                )
            }
            val images = mutableListOf<String>()
            obj.optJSONArray("img")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "")
                    if (value.isNotBlank()) images.add(value)
                }
            }
            val fontSizeNorm = if (obj.has("fs")) {
                obj.optDouble("fs", 0.0).toFloat().takeIf { it > 0f }
            } else {
                null
            }
            AnnotationPayload(points, rects, start, end, bounds, images, fontSizeNorm)
        } catch (_: Exception) {
            AnnotationPayload()
        }
    }
}

data class Folder(
    val id: String,
    val userId: String,
    val parentFolderId: String? = null,
    val name: String,
    val version: Long = 1L,
    val updatedAtClientMs: Long = System.currentTimeMillis(),
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false
)

data class PdfDoc(
    val id: String,
    val userId: String,
    val folderId: String? = null,
    val title: String,
    val contentHash: String,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val driveFileId: String? = null,
    val localFilePath: String? = null,
    val thumbnailPath: String? = null,
    val thumbnailBase64: String? = null,
    val downloadState: DownloadState = DownloadState.LOCAL_ONLY,
    val lastReadPage: Int = 0,
    val lastZoomScale: Float = 1.0f,
    val scrollMode: ScrollMode = ScrollMode.VERTICAL_CONTINUOUS,
    val rotationDegrees: Int = 0,
    val version: Long = 1L,
    val updatedAtClientMs: Long = System.currentTimeMillis(),
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false,
    val syncPaused: Boolean = false,
    val favorite: Boolean = false,
    val hasOpened: Boolean = true,
    val sourceUri: String? = null,
    val sourceLocation: String? = null
)

data class PdfAnnotation(
    val id: String,
    val documentId: String,
    val userId: String,
    val pageIndex: Int,
    val type: AnnotationType,
    val colorArgb: Long,
    val strokeWidthNorm: Float,
    val opacity: Float,
    val payload: AnnotationPayload,
    val textContent: String? = null,
    val anchorText: String? = null,
    val version: Long = 1L,
    val updatedAtClientMs: Long = System.currentTimeMillis(),
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false
)

data class Bookmark(
    val id: String,
    val documentId: String,
    val userId: String,
    val pageIndex: Int,
    val label: String,
    val version: Long = 1L,
    val updatedAtClientMs: Long = System.currentTimeMillis(),
    val updatedByDeviceId: String = "",
    val deleted: Boolean = false
)

data class ReadingPreferences(
    val userId: String,
    val defaultScrollMode: ScrollMode = ScrollMode.VERTICAL_CONTINUOUS,
    val pageSpacingDp: Int = 12,
    val wifiOnlySync: Boolean = false,
    val autoDownloadCloudPdfs: Boolean = false,
    val darkStudyTheme: Boolean = false,
    val openMultipleWindows: Boolean = false,
    val extendedScreenOn: Boolean = false,
    val customPaletteJson: String? = null,
    val version: Long = 1L,
    val updatedAtClientMs: Long = System.currentTimeMillis(),
    val updatedByDeviceId: String = ""
)

data class ConnectedDevice(
    val id: String,
    val userId: String,
    val deviceName: String,
    val platform: String = "Android",
    val lastSyncMs: Long = System.currentTimeMillis()
)

data class PdfSearchResult(
    val pageIndex: Int,
    val snippet: String,
    val matchRects: List<NormRect>
)

data class PdfOutlineItem(
    val title: String,
    val pageIndex: Int,
    val depth: Int
)
