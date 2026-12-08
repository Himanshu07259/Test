package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import com.example.model.AnnotationType
import com.example.model.NormPoint
import com.example.model.PdfAnnotation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class ImportedPdfMetadata(
    val title: String,
    val contentHash: String,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val localFile: File,
    val thumbnailPath: String?
)

data class PdfPageDimension(
    val widthPt: Int,
    val heightPt: Int
)

class PdfDocumentManager(private val appContext: Context) {

    val pdfDir: File by lazy { File(appContext.filesDir, "pdfs").apply { mkdirs() } }
    val thumbDir: File by lazy { File(appContext.filesDir, "thumbs").apply { mkdirs() } }
    val exportDir: File by lazy { File(appContext.cacheDir, "exports").apply { mkdirs() } }

    suspend fun importFromUri(uri: Uri): Result<ImportedPdfMetadata> = withContext(Dispatchers.IO) {
        val tempFile = File(pdfDir, "import_${UUID.randomUUID()}.tmp")
        try {
            val resolver = appContext.contentResolver
            val displayName = resolveDisplayName(uri) ?: "Document.pdf"
            val cleanTitle = displayName.removeSuffix(".pdf").removeSuffix(".PDF").ifBlank { "Document" }

            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            val inputStream = resolver.openInputStream(uri)
                ?: throw IOException("Unable to open selected PDF.")

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                    output.fd.sync()
                }
            }

            if (totalBytes <= 0L) {
                throw IOException("Selected file is empty.")
            }

            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val pageCount = validateAndCountPages(tempFile)
            val finalId = UUID.randomUUID().toString()
            val finalFile = File(pdfDir, "$finalId.pdf")
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            val thumbPath = generateThumbnail(finalFile, finalId)

            Result.success(
                ImportedPdfMetadata(
                    title = cleanTitle,
                    contentHash = sha256,
                    fileSizeBytes = totalBytes,
                    pageCount = pageCount,
                    localFile = finalFile,
                    thumbnailPath = thumbPath
                )
            )
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    private fun validateAndCountPages(file: File): Int {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) throw IOException("PDF contains no readable pages.")
                return count
            }
        }
    }

    suspend fun generateThumbnail(pdfFile: File, docId: String): String? = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) return@withContext null
        try {
            val outFile = File(thumbDir, "$docId.jpg")
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return@withContext null
                    renderer.openPage(0).use { page ->
                        val targetW = 320
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetH = (targetW * aspect).toInt().coerceIn(120, 560)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        FileOutputStream(outFile).use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                        }
                        bmp.recycle()
                        outFile.absolutePath
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun exportFlattenedPdf(
        sourcePdf: File,
        title: String,
        annotationsByPage: Map<Int, List<PdfAnnotation>>
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val safeName = title.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").ifBlank { "ScholarInk_Export" }
            val outFile = File(exportDir, "${safeName}_annotated.pdf")
            val pdfDoc = PdfDocument()

            ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val renderScale = 2f
                    for (index in 0 until renderer.pageCount) {
                        renderer.openPage(index).use { page ->
                            val pageW = page.width.coerceAtLeast(1)
                            val pageH = page.height.coerceAtLeast(1)
                            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                            val outPage = pdfDoc.startPage(pageInfo)

                            val bmpW = (pageW * renderScale).toInt().coerceAtMost(2400)
                            val bmpH = (pageH * renderScale).toInt().coerceAtMost(3400)
                            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                            val canvas = outPage.canvas
                            canvas.drawBitmap(bmp, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()), null)
                            bmp.recycle()

                            val anns = annotationsByPage[index].orEmpty().filter { !it.deleted }
                            drawAnnotationsOnAndroidCanvas(canvas, pageW.toFloat(), pageH.toFloat(), anns)
                            pdfDoc.finishPage(outPage)
                        }
                    }
                }
            }

            FileOutputStream(outFile).use { fos ->
                pdfDoc.writeTo(fos)
            }
            pdfDoc.close()
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun drawAnnotationsOnAndroidCanvas(
        canvas: Canvas,
        width: Float,
        height: Float,
        annotations: List<PdfAnnotation>
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (ann in annotations) {
            val baseColor = ann.colorArgb.toInt()
            val alphaInt = (ann.opacity.coerceIn(0f, 1f) * 255f).toInt()
            paint.color = Color.argb(alphaInt, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND

            when (ann.type) {
                AnnotationType.TEXT_HIGHLIGHT -> {
                    paint.style = Paint.Style.FILL
                    for (r in ann.payload.rects) {
                        canvas.drawRect(r.left * width, r.top * height, r.right * width, r.bottom * height, paint)
                    }
                }
                AnnotationType.TEXT_UNDERLINE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (2.2f).coerceAtLeast(width * 0.003f)
                    for (r in ann.payload.rects) {
                        val y = r.bottom * height
                        canvas.drawLine(r.left * width, y, r.right * width, y, paint)
                    }
                }
                AnnotationType.TEXT_STRIKETHROUGH -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (2.0f).coerceAtLeast(width * 0.0028f)
                    for (r in ann.payload.rects) {
                        val y = ((r.top + r.bottom) / 2f) * height
                        canvas.drawLine(r.left * width, y, r.right * width, y, paint)
                    }
                }
                AnnotationType.FREEHAND_PEN, AnnotationType.FREEHAND_HIGHLIGHT -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (ann.strokeWidthNorm * width).coerceAtLeast(1.5f)
                    val pts = ann.payload.points
                    if (pts.size >= 2) {
                        val path = Path()
                        path.moveTo(pts.first().x * width, pts.first().y * height)
                        for (i in 1 until pts.size) {
                            path.lineTo(pts[i].x * width, pts[i].y * height)
                        }
                        canvas.drawPath(path, paint)
                    }
                }
                AnnotationType.SHAPE_LINE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (ann.strokeWidthNorm * width).coerceAtLeast(2f)
                    val s = ann.payload.start ?: continue
                    val e = ann.payload.end ?: continue
                    canvas.drawLine(s.x * width, s.y * height, e.x * width, e.y * height, paint)
                }
                AnnotationType.SHAPE_ARROW -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (ann.strokeWidthNorm * width).coerceAtLeast(2f)
                    val s = ann.payload.start ?: continue
                    val e = ann.payload.end ?: continue
                    val sx = s.x * width
                    val sy = s.y * height
                    val ex = e.x * width
                    val ey = e.y * height
                    canvas.drawLine(sx, sy, ex, ey, paint)
                    val angle = kotlin.math.atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                    val headLen = (width * 0.024f).coerceIn(10f, 24f)
                    val a1 = angle - Math.PI / 6
                    val a2 = angle + Math.PI / 6
                    canvas.drawLine(ex, ey, (ex - headLen * kotlin.math.cos(a1)).toFloat(), (ey - headLen * kotlin.math.sin(a1)).toFloat(), paint)
                    canvas.drawLine(ex, ey, (ex - headLen * kotlin.math.cos(a2)).toFloat(), (ey - headLen * kotlin.math.sin(a2)).toFloat(), paint)
                }
                AnnotationType.SHAPE_RECT -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (ann.strokeWidthNorm * width).coerceAtLeast(2f)
                    val b = ann.payload.boundingBox()
                    canvas.drawRect(b.left * width, b.top * height, b.right * width, b.bottom * height, paint)
                }
                AnnotationType.SHAPE_CIRCLE -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = (ann.strokeWidthNorm * width).coerceAtLeast(2f)
                    val b = ann.payload.boundingBox()
                    canvas.drawOval(RectF(b.left * width, b.top * height, b.right * width, b.bottom * height), paint)
                }
                AnnotationType.TEXT_NOTE, AnnotationType.STICKY_NOTE -> {
                    val b = ann.payload.boundingBox()
                    val text = ann.textContent.orEmpty()
                    paint.style = Paint.Style.FILL
                    val rx = b.left * width
                    val ry = b.top * height
                    if (ann.type == AnnotationType.STICKY_NOTE) {
                        canvas.drawCircle(rx, ry, 10f, paint)
                    } else if (text.isNotBlank()) {
                        paint.textSize = (width * 0.022f).coerceIn(10f, 18f)
                        canvas.drawText(text, rx, ry + paint.textSize, paint)
                    }
                }
            }
        }
    }
}

/**
 * Thread-safe PdfRenderer holder with LRU bitmap caching for progressive page rendering
 * across both vertical continuous scrolling and horizontal page-by-page modes.
 */
class PdfRenderSession(pdfFile: File) : AutoCloseable {

    private val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = PdfRenderer(pfd)
    private val rendererLock = Any()

    @Volatile
    private var closed: Boolean = false

    val pageCount: Int = renderer.pageCount
    private val pageDimensions: List<PdfPageDimension> = List(pageCount) { idx ->
        renderer.openPage(idx).use { page ->
            PdfPageDimension(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
        }
    }

    private val maxCacheBytes = (Runtime.getRuntime().maxMemory() / 6L).toInt().coerceIn(24 * 1024 * 1024, 96 * 1024 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun getPageDimension(pageIndex: Int, rotationDegrees: Int): PdfPageDimension {
        val base = pageDimensions.getOrElse(pageIndex) { PdfPageDimension(612, 792) }
        return if (rotationDegrees % 180 == 0) base else PdfPageDimension(base.heightPt, base.widthPt)
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        rotationDegrees: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (closed || pageIndex !in 0 until pageCount) return@withContext null
        val quantizedWidth = targetWidthPx.coerceIn(180, 2600)
        val cacheKey = "${pageIndex}_${quantizedWidth}_${rotationDegrees}"
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        synchronized(rendererLock) {
            if (closed) return@withContext null
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withContext cached
            }

            try {
                renderer.openPage(pageIndex).use { page ->
                    val rot = ((rotationDegrees % 360) + 360) % 360
                    val rotatedBaseW = if (rot % 180 == 0) page.width else page.height
                    val rotatedBaseH = if (rot % 180 == 0) page.height else page.width
                    val scale = quantizedWidth.toFloat() / rotatedBaseW.coerceAtLeast(1).toFloat()
                    val outW = quantizedWidth
                    val outH = (rotatedBaseH * scale).toInt().coerceIn(120, 4096)

                    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)

                    val matrix = Matrix()
                    if (rot != 0) {
                        matrix.postRotate(rot.toFloat())
                        when (rot) {
                            90 -> matrix.postTranslate(page.height.toFloat(), 0f)
                            180 -> matrix.postTranslate(page.width.toFloat(), page.height.toFloat())
                            270 -> matrix.postTranslate(0f, page.width.toFloat())
                        }
                    }
                    matrix.postScale(scale, scale)

                    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmapCache.put(cacheKey, bitmap)
                    bitmap
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    override fun close() {
        closed = true
        synchronized(rendererLock) {
            bitmapCache.evictAll()
            try {
                renderer.close()
            } catch (_: Exception) {
            }
            try {
                pfd.close()
            } catch (_: Exception) {
            }
        }
    }
}

fun rotateNormalizedPoint(pt: NormPoint, rotationDegrees: Int): NormPoint {
    val rot = ((rotationDegrees % 360) + 360) % 360
    return when (rot) {
        90 -> pt.copy(x = 1f - pt.y, y = pt.x)
        180 -> pt.copy(x = 1f - pt.x, y = 1f - pt.y)
        270 -> pt.copy(x = pt.y, y = 1f - pt.x)
        else -> pt
    }
}

fun unrotateNormalizedPoint(pt: NormPoint, rotationDegrees: Int): NormPoint {
    val rot = ((rotationDegrees % 360) + 360) % 360
    return when (rot) {
        90 -> pt.copy(x = pt.y, y = 1f - pt.x)
        180 -> pt.copy(x = 1f - pt.x, y = 1f - pt.y)
        270 -> pt.copy(x = 1f - pt.y, y = pt.x)
        else -> pt
    }
}
