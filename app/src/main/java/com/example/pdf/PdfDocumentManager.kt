package com.example.pdf

import android.content.ContentUris
import android.content.Context
import android.content.Intent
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
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.util.LruCache
import com.example.model.AnnotationType
import com.example.model.NormPoint
import com.example.model.PdfAnnotation
import com.example.model.ReaderColorMode
import com.example.model.ScrollMode
import com.example.ui.theme.ScholarAppTheme
import com.example.ui.theme.ThemeAppearanceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class SourceDeleteResult {
    DELETED,
    NO_SOURCE_URI,
    PERMISSION_DENIED
}

data class ImportedPdfMetadata(
    val title: String,
    val contentHash: String,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val localFile: File,
    val thumbnailPath: String?,
    val thumbnailBase64: String? = null,
    val sourceUri: String? = null,
    val sourceLocation: String? = null
)

data class DeviceLocalPdf(
    val uriString: String,
    val title: String,
    val fileSizeBytes: Long,
    val thumbnailPath: String?,
    val modifiedMs: Long,
    val sourceLabel: String,
    val fromLinkedFolder: Boolean = false
)

data class PdfPageDimension(
    val widthPt: Int,
    val heightPt: Int
)

open class PdfDocumentManager(private val appContext: Context) {

    val pdfDir: File by lazy { File(appContext.filesDir, "pdfs").apply { mkdirs() } }
    val thumbDir: File by lazy { File(appContext.filesDir, "thumbs").apply { mkdirs() } }
    val exportDir: File by lazy { File(appContext.cacheDir, "exports").apply { mkdirs() } }
    private val readerPrefs by lazy {
        appContext.applicationContext.getSharedPreferences("scholarink_reader_local", Context.MODE_PRIVATE)
    }

    private val _appTheme by lazy {
        MutableStateFlow(ScholarAppTheme.fromRaw(readerPrefs.getString("app_theme", null)))
    }
    val appTheme: StateFlow<ScholarAppTheme> by lazy { _appTheme.asStateFlow() }

    private val _themeAppearance by lazy {
        MutableStateFlow(ThemeAppearanceMode.fromRaw(readerPrefs.getString("theme_appearance", null)))
    }
    val themeAppearance: StateFlow<ThemeAppearanceMode> by lazy { _themeAppearance.asStateFlow() }

    fun setAppTheme(theme: ScholarAppTheme) {
        readerPrefs.edit().putString("app_theme", theme.name).apply()
        _appTheme.value = theme
    }

    fun setThemeAppearance(mode: ThemeAppearanceMode) {
        readerPrefs.edit().putString("theme_appearance", mode.name).apply()
        _themeAppearance.value = mode
    }

    fun getReaderColorMode(docId: String): ReaderColorMode =
        ReaderColorMode.fromRaw(readerPrefs.getString("color_mode_$docId", null))

    fun setReaderColorMode(docId: String, mode: ReaderColorMode) {
        readerPrefs.edit().putString("color_mode_$docId", mode.name).apply()
    }

    fun isPageBarEnabled(docId: String): Boolean =
        readerPrefs.getBoolean("page_bar_enabled_$docId", true)

    fun setPageBarEnabled(docId: String, enabled: Boolean) {
        readerPrefs.edit().putBoolean("page_bar_enabled_$docId", enabled).apply()
    }

    fun isToolsBarEnabled(docId: String): Boolean =
        readerPrefs.getBoolean("tools_bar_enabled_$docId", true)

    fun setToolsBarEnabled(docId: String, enabled: Boolean) {
        readerPrefs.edit().putBoolean("tools_bar_enabled_$docId", enabled).apply()
    }

    fun isMoveLocked(docId: String): Boolean =
        readerPrefs.getBoolean("move_locked_$docId", false)

    fun setMoveLocked(docId: String, locked: Boolean) {
        readerPrefs.edit().putBoolean("move_locked_$docId", locked).apply()
    }

    fun getFitPresetName(docId: String): String? =
        readerPrefs.getString("fit_preset_$docId", null)

    fun setFitPresetName(docId: String, name: String) {
        readerPrefs.edit().putString("fit_preset_$docId", name).apply()
    }

    fun getLocalScrollMode(docId: String): ScrollMode? =
        readerPrefs.getString("scroll_mode_$docId", null)?.let { ScrollMode.fromRaw(it) }

    fun setLocalScrollMode(docId: String, mode: ScrollMode) {
        readerPrefs.edit().putString("scroll_mode_$docId", mode.name).apply()
    }

    fun getLocalZoomScale(docId: String): Float? =
        if (readerPrefs.contains("zoom_scale_$docId")) {
            readerPrefs.getFloat("zoom_scale_$docId", 1.0f).coerceIn(1.0f, 5.0f)
        } else null

    fun setLocalZoomScale(docId: String, scale: Float) {
        readerPrefs.edit().putFloat("zoom_scale_$docId", scale.coerceIn(1.0f, 5.0f)).apply()
    }

    fun getLocalRotationDegrees(docId: String): Int? =
        if (readerPrefs.contains("rotation_$docId")) {
            readerPrefs.getInt("rotation_$docId", 0)
        } else null

    fun setLocalRotationDegrees(docId: String, degrees: Int) {
        readerPrefs.edit().putInt("rotation_$docId", ((degrees % 360) + 360) % 360).apply()
    }

    fun getLinkedLocalFolders(): List<Pair<String, String>> {
        val raw = readerPrefs.getStringSet("linked_local_tree_uris", emptySet()).orEmpty()
        return raw.map { uriStr ->
            val label = runCatching {
                val parsed = Uri.parse(uriStr)
                val docId = DocumentsContract.getTreeDocumentId(parsed)
                docId.substringAfter(':', docId).substringAfterLast('/').ifBlank { "Folder" }
            }.getOrElse { "Folder" }
            uriStr to label
        }.sortedBy { it.second.lowercase() }
    }

    fun addLinkedLocalFolder(treeUri: Uri) {
        takePersistableUriPermissionBestEffort(treeUri)
        val current = readerPrefs.getStringSet("linked_local_tree_uris", emptySet()).orEmpty().toMutableSet()
        current.add(treeUri.toString())
        readerPrefs.edit().putStringSet("linked_local_tree_uris", current).apply()
    }

    private fun takePersistableUriPermissionBestEffort(uri: Uri) {
        if (uri.scheme != "content") return
        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val tookBoth = runCatching {
            appContext.contentResolver.takePersistableUriPermission(uri, readWrite)
        }.isSuccess
        if (!tookBoth) {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
    }

    fun resolveHumanReadableLocation(uri: Uri, displayName: String? = null): String {
        if (uri.scheme == "file") {
            return uri.path ?: uri.toString()
        }
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(appContext, uri)) {
                DocumentsContract.getDocumentId(uri)
            } else {
                null
            }
        }.getOrNull()
        if (!docId.isNullOrBlank()) {
            when {
                docId.startsWith("primary:", ignoreCase = true) -> {
                    val rel = docId.substringAfter(':').trimStart('/')
                    return if (rel.isBlank()) "Internal Storage" else "Internal Storage/$rel"
                }
                docId.contains(':') && !docId.startsWith("raw:", ignoreCase = true) -> {
                    val volume = docId.substringBefore(':')
                    val rel = docId.substringAfter(':').trimStart('/')
                    if (rel.isNotBlank() && volume.isNotBlank() && volume != "msf" && volume != "document") {
                        return "$volume/$rel"
                    }
                }
                docId.startsWith("raw:", ignoreCase = true) -> {
                    val rawPath = docId.removePrefix("raw:")
                    if (rawPath.isNotBlank()) return rawPath
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = runCatching {
                appContext.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val rel = cursor.getString(0)?.trim().orEmpty()
                        val name = cursor.getString(1)?.trim().orEmpty()
                        if (rel.isNotBlank()) {
                            "Internal Storage/${rel.trimEnd('/')}/${name.ifBlank { displayName.orEmpty() }}".trimEnd('/')
                        } else null
                    } else null
                }
            }.getOrNull()
            if (!relPath.isNullOrBlank()) return relPath
        }
        val authority = uri.authority?.takeIf { it.isNotBlank() }
        val tail = Uri.decode(uri.lastPathSegment ?: displayName ?: "")
        return when {
            tail.startsWith("/") -> tail
            authority != null && tail.isNotBlank() -> "$authority / $tail"
            tail.isNotBlank() -> tail
            else -> uri.toString()
        }
    }

    fun deleteSourceDocument(sourceUri: String?): SourceDeleteResult {
        if (sourceUri.isNullOrBlank()) return SourceDeleteResult.NO_SOURCE_URI
        val uri = runCatching { Uri.parse(sourceUri) }.getOrNull() ?: return SourceDeleteResult.NO_SOURCE_URI
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: return SourceDeleteResult.NO_SOURCE_URI
            if (!file.exists()) return SourceDeleteResult.DELETED
            return if (runCatching { file.delete() }.getOrDefault(false)) {
                SourceDeleteResult.DELETED
            } else {
                SourceDeleteResult.PERMISSION_DENIED
            }
        }
        val deletedViaDocs = runCatching {
            DocumentsContract.deleteDocument(appContext.contentResolver, uri)
        }.getOrDefault(false)
        if (deletedViaDocs) return SourceDeleteResult.DELETED

        val deletedViaResolver = runCatching {
            appContext.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
        if (deletedViaResolver) return SourceDeleteResult.DELETED

        val alreadyGone = try {
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.close()
            false
        } catch (_: FileNotFoundException) {
            true
        } catch (_: Throwable) {
            false
        }
        return if (alreadyGone) SourceDeleteResult.DELETED else SourceDeleteResult.PERMISSION_DENIED
    }

    suspend fun encodeStickyNoteImage(
        uri: Uri,
        maxFileBytes: Long = 20L * 1024L * 1024L
    ): Result<String> =
        withContext(Dispatchers.IO) {
            var tmpFile: File? = null
            try {
                val resolver = appContext.contentResolver
                val inputStream = runCatching { resolver.openInputStream(uri) }.getOrNull()
                    ?: runCatching { resolver.openAssetFileDescriptor(uri, "r")?.createInputStream() }.getOrNull()
                    ?: return@withContext Result.failure(IOException("Unable to open selected image."))

                val temp = File.createTempFile("sticky_img_", ".tmp", appContext.cacheDir)
                tmpFile = temp
                var totalRead = 0L
                inputStream.use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            totalRead += read
                            if (totalRead > maxFileBytes) {
                                return@withContext Result.failure(
                                    IOException("Image exceeds the 20 MB limit for sticky notes.")
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                if (totalRead <= 0L) {
                    return@withContext Result.failure(IOException("Selected image file is empty."))
                }

                // Validate header bounds without downscaling or re-compressing the original bytes
                val bounds = android.graphics.BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                android.graphics.BitmapFactory.decodeFile(temp.absolutePath, bounds)
                val mime = resolver.getType(uri).orEmpty()
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    if (!mime.startsWith("image/", ignoreCase = true)) {
                        return@withContext Result.failure(IOException("Selected file is not a valid image."))
                    }
                }

                val ref = persistStickyImageFile(appContext, temp)
                Result.success(ref)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(if (t is Exception) t else IOException("Could not process selected image.", t))
            } finally {
                tmpFile?.let { runCatching { it.delete() } }
            }
        }

    fun decodeStickyNoteImage(entry: String, maxDimPx: Int? = null): Bitmap? =
        decodeStickyImageBitmap(appContext, entry, maxDimPx)

    private fun decodeFileScaledForNote(file: File, maxInitialDim: Int): Bitmap? {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val viaImageDecoder = runCatching {
                val source = android.graphics.ImageDecoder.createSource(file)
                android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val longest = maxOf(w, h)
                    if (longest > maxInitialDim) {
                        val scale = maxInitialDim.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
            if (viaImageDecoder != null) return viaImageDecoder
        }

        val bounds = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > maxInitialDim * 2 ||
            (bounds.outHeight / sampleSize) > maxInitialDim * 2
        ) {
            sampleSize *= 2
        }
        val decodeOpts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return android.graphics.BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }

    fun removeLinkedLocalFolder(treeUriString: String) {
        val current = readerPrefs.getStringSet("linked_local_tree_uris", emptySet()).orEmpty().toMutableSet()
        current.remove(treeUriString)
        readerPrefs.edit().putStringSet("linked_local_tree_uris", current).apply()
        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUriString),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private val localThumbSemaphore = Semaphore(2)
    private val pdfExtRegex = Regex("\\.pdf$", RegexOption.IGNORE_CASE)

    open suspend fun scanDeviceLocalPdfs(maxResults: Int = Int.MAX_VALUE): List<DeviceLocalPdf> = withContext(Dispatchers.IO) {
        val found = mutableListOf<DeviceLocalPdf>()
        val seenUris = mutableSetOf<String>()
        val seenSafDocKeys = mutableSetOf<String>()
        val seenMediaFallbackKeys = mutableSetOf<Pair<String, Long>>()

        fun addCandidate(
            uri: Uri,
            rawName: String?,
            sizeBytes: Long,
            modifiedMs: Long,
            sourceLabel: String,
            safDocKey: String? = null,
            fromLinkedFolder: Boolean = false
        ) {
            if (found.size >= maxResults) return
            val uriStr = uri.toString()
            if (uriStr in seenUris) return
            if (safDocKey != null && safDocKey in seenSafDocKeys) return

            val safeSize = sizeBytes.coerceAtLeast(0L)
            val fallbackName = safDocKey?.substringAfter('|')?.substringAfterLast('/') ?: uri.lastPathSegment
            val cleanTitle = (rawName?.takeIf { it.isNotBlank() } ?: fallbackName ?: "Document")
                .trim()
                .replace(pdfExtRegex, "")
                .trim()
                .ifBlank { "Document" }

            val sizeKey = cleanTitle.lowercase() to safeSize
            if (safDocKey == null && safeSize > 0L && sizeKey in seenMediaFallbackKeys) return

            seenUris.add(uriStr)
            if (safDocKey != null) seenSafDocKeys.add(safDocKey)
            if (safeSize > 0L) seenMediaFallbackKeys.add(sizeKey)

            found.add(
                DeviceLocalPdf(
                    uriString = uriStr,
                    title = cleanTitle,
                    fileSizeBytes = safeSize,
                    thumbnailPath = cachedThumbnailPathForUri(uri),
                    modifiedMs = modifiedMs,
                    sourceLabel = sourceLabel,
                    fromLinkedFolder = fromLinkedFolder
                )
            )
        }

        // 1. Scan user-linked SAF folders (zero storage permissions needed)
        val maxDepth = 16
        for ((treeUriStr, folderLabel) in getLinkedLocalFolders()) {
            if (found.size >= maxResults) break
            val treeUri = runCatching { Uri.parse(treeUriStr) }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: continue
            val authority = treeUri.authority.orEmpty()
            val visitedDirs = mutableSetOf(rootDocId)
            val queue = ArrayDeque<Pair<String, Int>>()
            queue.add(rootDocId to 0)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            while (queue.isNotEmpty() && found.size < maxResults) {
                val (parentDocId, depth) = queue.removeFirst()
                val childrenUri = runCatching {
                    DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                }.getOrNull() ?: continue

                // Isolate query errors per subfolder so one restricted directory never aborts the rest of the scan
                runCatching {
                    appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        while (cursor.moveToNext() && found.size < maxResults) {
                            runCatching {
                                val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                                if (docId.isNullOrBlank()) return@runCatching
                                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                                val mime = if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) cursor.getString(mimeIdx) else null
                                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                                val isPdf = mime.equals("application/pdf", ignoreCase = true) ||
                                    mime.equals("application/x-pdf", ignoreCase = true) ||
                                    name?.trim()?.endsWith(".pdf", ignoreCase = true) == true ||
                                    docId.trim().endsWith(".pdf", ignoreCase = true)
                                if (isDir) {
                                    if (depth < maxDepth && visitedDirs.add(docId)) {
                                        queue.add(docId to (depth + 1))
                                    }
                                } else if (isPdf) {
                                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                                    val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                                    addCandidate(
                                        uri = docUri,
                                        rawName = name,
                                        sizeBytes = size,
                                        modifiedMs = mod,
                                        sourceLabel = folderLabel,
                                        safDocKey = "$authority|$docId",
                                        fromLinkedFolder = true
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Query scoped MediaStore PDFs accessible without storage permissions
        val mediaCollections = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            }
            add(MediaStore.Files.getContentUri("external"))
        }
        val mediaProjection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        for (collection in mediaCollections) {
            if (found.size >= maxResults) break
            runCatching {
                appContext.contentResolver.query(
                    collection,
                    mediaProjection,
                    "${MediaStore.MediaColumns.MIME_TYPE} IN (?, ?) OR LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ?",
                    arrayOf("application/pdf", "application/x-pdf", "%.pdf"),
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    while (cursor.moveToNext() && found.size < maxResults) {
                        if (idIdx < 0) continue
                        val id = cursor.getLong(idIdx)
                        val contentUri = ContentUris.withAppendedId(collection, id)
                        val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) * 1000L else 0L
                        addCandidate(contentUri, name, size, mod, "Device")
                    }
                }
            }
        }

        found.sortedByDescending { it.modifiedMs }
    }

    private fun thumbnailFileForUri(uri: Uri): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(uri.toString().toByteArray())
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return File(thumbDir, "ext_$digest.jpg")
    }

    private fun cachedThumbnailPathForUri(uri: Uri): String? {
        val outFile = thumbnailFileForUri(uri)
        return if (outFile.exists() && outFile.length() > 0L) outFile.absolutePath else null
    }

    suspend fun getOrGenerateLocalThumbnail(uriString: String): String? = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@withContext null
        cachedThumbnailPathForUri(uri)?.let { return@withContext it }
        localThumbSemaphore.withPermit {
            generateThumbnailFromUri(uri)
        }
    }

    private fun generateThumbnailFromUri(uri: Uri): String? {
        return try {
            val outFile = thumbnailFileForUri(uri)
            if (outFile.exists() && outFile.length() > 0L) {
                return outFile.absolutePath
            }
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val targetW = 320
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetH = (targetW * aspect).toInt().coerceIn(120, 560)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            FileOutputStream(outFile).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                            }
                        } finally {
                            bmp.recycle()
                        }
                        outFile.absolutePath
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    open suspend fun importFromUri(uri: Uri): Result<ImportedPdfMetadata> = withContext(Dispatchers.IO) {
        val tempFile = File(pdfDir, "import_${UUID.randomUUID()}.tmp")
        try {
            takePersistableUriPermissionBestEffort(uri)
            val resolver = appContext.contentResolver
            val displayName = resolveDisplayName(uri) ?: "Document.pdf"
            val cleanTitle = displayName.removeSuffix(".pdf").removeSuffix(".PDF").ifBlank { "Document" }
            val sourceLocation = resolveHumanReadableLocation(uri, displayName)

            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            val inputStream = resolver.openInputStream(uri)
                ?: throw IOException("Unable to open selected PDF.")

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                    runCatching { output.fd.sync() }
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
            val thumbBase64 = encodeThumbnailBase64(thumbPath)

            Result.success(
                ImportedPdfMetadata(
                    title = cleanTitle,
                    contentHash = sha256,
                    fileSizeBytes = totalBytes,
                    pageCount = pageCount,
                    localFile = finalFile,
                    thumbnailPath = thumbPath,
                    thumbnailBase64 = thumbBase64,
                    sourceUri = uri.toString(),
                    sourceLocation = sourceLocation
                )
            )
        } catch (ce: CancellationException) {
            tempFile.delete()
            throw ce
        } catch (t: Throwable) {
            tempFile.delete()
            val err = if (t is Exception) t else IOException("Unable to import this large PDF (${t.javaClass.simpleName}).", t)
            Result.failure(err)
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
                        try {
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            FileOutputStream(outFile).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                            }
                        } finally {
                            bmp.recycle()
                        }
                        outFile.absolutePath
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        const val STICKY_IMAGE_REF_PREFIX = "imgfile:"
        const val DRIVE_IMAGE_REF_PREFIX = "driveimg:"

        data class DriveImageRef(
            val driveFileId: String,
            val localFileName: String
        )

        private fun sanitizeImageFileName(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isBlank() || trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..")) {
                return null
            }
            return trimmed
        }

        fun formatDriveImageRef(driveFileId: String, localFileName: String): String =
            "$DRIVE_IMAGE_REF_PREFIX$driveFileId:$localFileName"

        fun parseDriveImageRef(entry: String): DriveImageRef? {
            if (!entry.startsWith(DRIVE_IMAGE_REF_PREFIX)) return null
            val rest = entry.removePrefix(DRIVE_IMAGE_REF_PREFIX).trim()
            if (rest.isBlank()) return null
            val colonIdx = rest.indexOf(':')
            return if (colonIdx > 0) {
                val driveId = sanitizeImageFileName(rest.substring(0, colonIdx)) ?: return null
                val fileName = sanitizeImageFileName(rest.substring(colonIdx + 1)) ?: "drv_$driveId.img"
                DriveImageRef(driveId, fileName)
            } else {
                val driveId = sanitizeImageFileName(rest) ?: return null
                DriveImageRef(driveId, "drv_$driveId.img")
            }
        }

        fun stickyImagesDir(context: Context): File =
            File(context.filesDir, "sticky_note_images").apply { mkdirs() }

        fun localStickyImageFile(context: Context, entry: String): File? {
            return when {
                entry.startsWith(STICKY_IMAGE_REF_PREFIX) -> {
                    val name = sanitizeImageFileName(entry.removePrefix(STICKY_IMAGE_REF_PREFIX)) ?: return null
                    File(stickyImagesDir(context), name)
                }
                entry.startsWith(DRIVE_IMAGE_REF_PREFIX) -> {
                    val parsed = parseDriveImageRef(entry) ?: return null
                    File(stickyImagesDir(context), parsed.localFileName)
                }
                else -> null
            }
        }

        fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun ensureLocalStickyImageFile(context: Context, entry: String): Pair<File, String>? {
            if (entry.isBlank()) return null
            if (entry.startsWith(DRIVE_IMAGE_REF_PREFIX)) {
                val file = localStickyImageFile(context, entry) ?: return null
                if (!file.exists() || file.length() <= 0L) return null
                val hexFromName = file.name.removeSuffix(".img")
                    .takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
                    ?: runCatching { computeSha256Hex(file) }.getOrNull() ?: return null
                return file to hexFromName
            }
            val normalizedRef = if (entry.startsWith(STICKY_IMAGE_REF_PREFIX)) entry else persistStickyImageToFile(context, entry)
            val file = localStickyImageFile(context, normalizedRef) ?: return null
            if (!file.exists() || file.length() <= 0L) return null
            val hexFromName = file.name.removeSuffix(".img")
                .takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
                ?: runCatching { computeSha256Hex(file) }.getOrNull() ?: return null
            return file to hexFromName
        }

        fun persistStickyImageFile(context: Context, sourceFile: File): String {
            val hex = computeSha256Hex(sourceFile)
            val outFile = File(stickyImagesDir(context), "$hex.img")
            if (!outFile.exists() || outFile.length() != sourceFile.length()) {
                sourceFile.copyTo(outFile, overwrite = true)
            }
            return "$STICKY_IMAGE_REF_PREFIX$hex.img"
        }

        fun persistStickyImageToFile(context: Context, entry: String): String {
            if (entry.startsWith(STICKY_IMAGE_REF_PREFIX) || entry.startsWith(DRIVE_IMAGE_REF_PREFIX)) return entry
            val bytes = runCatching { Base64.decode(entry, Base64.DEFAULT) }.getOrNull() ?: return entry
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val outFile = File(stickyImagesDir(context), "$digest.img")
            if (!outFile.exists() || outFile.length() != bytes.size.toLong()) {
                runCatching { outFile.writeBytes(bytes) }.onFailure { return entry }
            }
            return "$STICKY_IMAGE_REF_PREFIX$digest.img"
        }

        fun readStickyImageBase64(context: Context, entry: String): String? {
            if (entry.isBlank()) return null
            if (entry.startsWith(STICKY_IMAGE_REF_PREFIX) || entry.startsWith(DRIVE_IMAGE_REF_PREFIX)) {
                val file = localStickyImageFile(context, entry) ?: return null
                if (!file.exists()) return null
                return runCatching { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }.getOrNull()
            }
            return entry
        }

        fun decodeStickyImageBitmap(context: Context, entry: String, maxDimPx: Int? = null): Bitmap? {
            if (entry.isBlank()) return null
            if (entry.startsWith(STICKY_IMAGE_REF_PREFIX) || entry.startsWith(DRIVE_IMAGE_REF_PREFIX)) {
                val file = localStickyImageFile(context, entry) ?: return null
                if (!file.exists()) return null
                return runCatching {
                    val opts = android.graphics.BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    if (maxDimPx != null && maxDimPx > 0) {
                        opts.inJustDecodeBounds = true
                        android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                        val longest = maxOf(opts.outWidth, opts.outHeight)
                        var sample = 1
                        while (longest / (sample * 2) >= maxDimPx) {
                            sample *= 2
                        }
                        opts.inJustDecodeBounds = false
                        opts.inSampleSize = sample
                    }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                }.getOrNull()
            }

            val bytes = runCatching { Base64.decode(entry, Base64.DEFAULT) }.getOrNull() ?: return null
            return runCatching {
                val opts = android.graphics.BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                if (maxDimPx != null && maxDimPx > 0) {
                    opts.inJustDecodeBounds = true
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val longest = maxOf(opts.outWidth, opts.outHeight)
                    var sample = 1
                    while (longest / (sample * 2) >= maxDimPx) {
                        sample *= 2
                    }
                    opts.inJustDecodeBounds = false
                    opts.inSampleSize = sample
                }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }.getOrNull()
        }

        fun encodeThumbnailBase64(thumbnailPath: String?, maxChars: Int = 36_000): String? {
            if (thumbnailPath.isNullOrBlank()) return null
            val file = File(thumbnailPath)
            if (!file.exists() || file.length() <= 0L) return null
            return try {
                val decoded = android.graphics.BitmapFactory.decodeFile(thumbnailPath) ?: return null
                val targetW = 160
                val scaled = if (decoded.width > targetW) {
                    val aspect = decoded.height.toFloat() / decoded.width.coerceAtLeast(1).toFloat()
                    val targetH = (targetW * aspect).toInt().coerceIn(80, 320)
                    Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
                try {
                    val baos = java.io.ByteArrayOutputStream()
                    for (quality in intArrayOf(70, 55, 40)) {
                        baos.reset()
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                        if (b64.length <= maxChars) return b64
                    }
                    null
                } finally {
                    scaled.recycle()
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    suspend fun exportFlattenedPdf(
        sourcePdf: File,
        title: String,
        annotationsByPage: Map<Int, List<PdfAnnotation>>
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!sourcePdf.exists() || sourcePdf.length() <= 0L) {
            return@withContext Result.failure(IOException("Source PDF file could not be found."))
        }
        val pdfDoc = PdfDocument()
        try {
            exportDir.mkdirs()
            val safeName = title.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim().ifBlank { "ScholarInk_Export" }
            val outFile = File(exportDir, "${safeName}_annotated.pdf")

            ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) {
                        throw IOException("PDF contains no readable pages.")
                    }
                    for (index in 0 until renderer.pageCount) {
                        renderer.openPage(index).use { page ->
                            val pageW = page.width.coerceAtLeast(1)
                            val pageH = page.height.coerceAtLeast(1)
                            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                            val outPage = pdfDoc.startPage(pageInfo)

                            val targetScale = minOf(
                                1.6f,
                                1600f / pageW.toFloat(),
                                2200f / pageH.toFloat()
                            ).coerceAtLeast(0.5f)
                            val bmpW = (pageW * targetScale).toInt().coerceAtLeast(1)
                            val bmpH = (pageH * targetScale).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val canvas = outPage.canvas
                                canvas.drawBitmap(bmp, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()), null)
                            } finally {
                                bmp.recycle()
                            }

                            val anns = annotationsByPage[index].orEmpty().filter { !it.deleted }
                            drawAnnotationsOnAndroidCanvas(outPage.canvas, pageW.toFloat(), pageH.toFloat(), anns)
                            pdfDoc.finishPage(outPage)
                        }
                    }
                }
            }

            FileOutputStream(outFile).use { fos ->
                pdfDoc.writeTo(fos)
                fos.fd.sync()
            }
            Result.success(outFile)
        } catch (t: Throwable) {
            Result.failure(if (t is Exception) t else IOException(t.message ?: "Export failed", t))
        } finally {
            try {
                pdfDoc.close()
            } catch (_: Throwable) {
            }
        }
    }

    internal fun drawAnnotationsOnAndroidCanvas(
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
                    val rx = b.left * width
                    val ry = b.top * height
                    if (ann.type == AnnotationType.STICKY_NOTE) {
                        val side = maxOf(b.width * width, b.height * height).coerceIn(10f, minOf(width, height) * 0.25f)
                        val radius = (side / 2f).coerceAtLeast(6f)
                        val cx = rx + radius
                        val cy = ry + radius
                        paint.style = Paint.Style.FILL
                        canvas.drawCircle(cx, cy, radius, paint)
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = (radius * 0.14f).coerceAtLeast(1.1f)
                        paint.color = Color.argb(180, 31, 27, 22)
                        canvas.drawCircle(cx, cy, radius, paint)
                    } else if (text.isNotBlank()) {
                        paint.style = Paint.Style.FILL
                        paint.color = Color.rgb(31, 27, 22)
                        val refDim = minOf(width, height).coerceAtLeast(120f)
                        val fontNorm = ann.payload.fontSizeNorm ?: 0.032f
                        paint.textSize = (fontNorm * refDim * 0.88f).coerceIn(7f, 96f)
                        val boxW = (b.width * width).coerceAtLeast(28f)
                        val pad = (paint.textSize * 0.35f).coerceIn(4f, 12f)
                        val maxTextW = (boxW - pad * 2f).coerceAtLeast(14f)
                        val wrappedLines = mutableListOf<String>()
                        for (paragraph in text.split('\n')) {
                            if (paragraph.isEmpty()) {
                                wrappedLines += ""
                                continue
                            }
                            var start = 0
                            while (start < paragraph.length) {
                                val count = paint.breakText(paragraph, start, paragraph.length, true, maxTextW, null).coerceAtLeast(1)
                                wrappedLines += paragraph.substring(start, start + count)
                                start += count
                            }
                        }
                        val lineHeight = paint.textSize * 1.24f
                        val boxH = maxOf((b.height * height).coerceAtLeast(16f), wrappedLines.size * lineHeight + pad * 2f)
                        paint.style = Paint.Style.FILL
                        paint.color = Color.argb(46, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                        canvas.drawRoundRect(RectF(rx, ry, rx + boxW, ry + boxH), 6f, 6f, paint)
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = 1.1f
                        paint.color = Color.argb(175, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                        canvas.drawRoundRect(RectF(rx, ry, rx + boxW, ry + boxH), 6f, 6f, paint)
                        paint.style = Paint.Style.FILL
                        paint.color = Color.rgb(31, 27, 22)
                        wrappedLines.forEachIndexed { lineIdx, line ->
                            canvas.drawText(line, rx + pad, ry + pad + paint.textSize + lineIdx * lineHeight, paint)
                        }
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
    private val pageDimensions = ConcurrentHashMap<Int, PdfPageDimension>()
    private val _dimensionVersion = MutableStateFlow(0)
    val dimensionVersion: StateFlow<Int> = _dimensionVersion.asStateFlow()

    private val defaultDimension: PdfPageDimension = if (pageCount > 0) {
        runCatching {
            renderer.openPage(0).use { page ->
                PdfPageDimension(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1)).also {
                    pageDimensions[0] = it
                }
            }
        }.getOrElse { PdfPageDimension(612, 792) }
    } else {
        PdfPageDimension(612, 792)
    }

    private val maxCacheBytes = (Runtime.getRuntime().maxMemory() / 8L).toInt().coerceIn(12 * 1024 * 1024, 64 * 1024 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun getPageDimension(pageIndex: Int, rotationDegrees: Int): PdfPageDimension {
        val base = pageDimensions[pageIndex] ?: defaultDimension
        return if (rotationDegrees % 180 == 0) base else PdfPageDimension(base.heightPt, base.widthPt)
    }

    fun hasCachedDimension(pageIndex: Int): Boolean = pageDimensions.containsKey(pageIndex)

    suspend fun preloadAllPageDimensions() = withContext(Dispatchers.IO) {
        if (closed || pageCount <= 1) return@withContext
        var changedCount = 0
        for (i in 1 until pageCount) {
            if (closed) break
            if (pageDimensions.containsKey(i)) continue
            val dim = synchronized(rendererLock) {
                if (closed) return@withContext
                pageDimensions[i] ?: runCatching {
                    renderer.openPage(i).use { page ->
                        PdfPageDimension(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
                    }
                }.getOrNull()?.also { pageDimensions[i] = it }
            }
            if (dim != null && dim != defaultDimension) {
                changedCount++
                if (changedCount % 4 == 1) {
                    _dimensionVersion.value++
                }
            }
            if (i % 10 == 0) yield()
        }
        if (changedCount > 0) {
            _dimensionVersion.value++
        }
    }

    private fun renderLocked(pageIndex: Int, widthPx: Int, rot: Int): Bitmap {
        return renderer.openPage(pageIndex).use { page ->
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val discovered = PdfPageDimension(pw, ph)
            if (pageDimensions.putIfAbsent(pageIndex, discovered) == null && discovered != defaultDimension) {
                _dimensionVersion.value++
            }

            val rotatedBaseW = if (rot % 180 == 0) pw else ph
            val rotatedBaseH = if (rot % 180 == 0) ph else pw
            val rawScale = widthPx.toFloat() / rotatedBaseW.toFloat()
            val outH = (rotatedBaseH * rawScale).toInt().coerceIn(120, 3200)
            val scale = minOf(rawScale, outH.toFloat() / rotatedBaseH.toFloat())
            val outW = (rotatedBaseW * scale).toInt().coerceIn(120, 2200)

            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)

                val matrix = Matrix()
                if (rot != 0) {
                    matrix.postRotate(rot.toFloat())
                    when (rot) {
                        90 -> matrix.postTranslate(ph.toFloat(), 0f)
                        180 -> matrix.postTranslate(pw.toFloat(), ph.toFloat())
                        270 -> matrix.postTranslate(0f, pw.toFloat())
                    }
                }
                matrix.postScale(scale, scale)

                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            } catch (t: Throwable) {
                bitmap.recycle()
                throw t
            }
        }
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        rotationDegrees: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (closed || pageIndex !in 0 until pageCount) return@withContext null
        val rot = ((rotationDegrees % 360) + 360) % 360
        val quantizedWidth = targetWidthPx.coerceIn(180, 2200)
        val cacheKey = "${pageIndex}_${quantizedWidth}_${rot}"
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        synchronized(rendererLock) {
            if (closed) return@withContext null
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withContext cached
            }

            try {
                val bitmap = renderLocked(pageIndex, quantizedWidth, rot)
                bitmapCache.put(cacheKey, bitmap)
                bitmap
            } catch (_: OutOfMemoryError) {
                bitmapCache.evictAll()
                val fallbackWidth = (quantizedWidth / 2).coerceAtLeast(180)
                val fallbackKey = "${pageIndex}_${fallbackWidth}_${rot}"
                try {
                    val bitmap = renderLocked(pageIndex, fallbackWidth, rot)
                    bitmapCache.put(fallbackKey, bitmap)
                    bitmap
                } catch (_: Throwable) {
                    null
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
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
