package com.example.data.remote

import com.example.model.DriveStorageQuota
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

interface CloudFileStorageProvider {
    val providerName: String
    suspend fun isAuthorized(): Boolean
    suspend fun uploadPdf(localFile: File, remoteName: String, contentHash: String, existingRemoteFileId: String?): Result<String>
    suspend fun downloadPdf(remoteFileId: String, destinationFile: File): Result<Unit>
    suspend fun findPdfByHash(contentHash: String): Result<String?>
    suspend fun findPdfByName(remoteName: String): Result<String?> = Result.success(null)
    suspend fun deletePdf(remoteFileId: String): Result<Unit>
    suspend fun getStorageQuota(): Result<DriveStorageQuota> = Result.failure(UnsupportedOperationException("Storage quota unavailable"))
    suspend fun uploadStickyImage(
        localFile: File,
        remoteName: String,
        contentHash: String,
        existingRemoteFileId: String? = null
    ): Result<String> = Result.failure(UnsupportedOperationException("Sticky image Drive upload not supported"))
    suspend fun downloadStickyImage(remoteFileId: String, destinationFile: File): Result<Unit> =
        downloadPdf(remoteFileId, destinationFile)
}

class DriveAuthRequiredException(message: String) : IOException(message)

class GoogleDriveAppFolderProvider(
    private val accessTokenProvider: suspend () -> String?,
    private val onAuthInvalidated: () -> Unit = {}
) : CloudFileStorageProvider {

    override val providerName: String = "Google Drive (ScholarInk)"

    @Volatile
    private var cachedFolderId: String? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private const val ABOUT_URL = "https://www.googleapis.com/drive/v3/about"
        const val VISIBLE_FOLDER_NAME = "ScholarInk"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }

    private fun ensureVisibleFolderId(initialBearer: String): Pair<String, String> {
        cachedFolderId?.let { return it to initialBearer }
        var bearer = initialBearer
        val query = "name = '$VISIBLE_FOLDER_NAME' and mimeType = '$FOLDER_MIME' and 'root' in parents and trashed = false"
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val searchUrl = "$FILES_URL?q=$encodedQ&spaces=drive&fields=files(id,name)&pageSize=1"

        val searchReq = Request.Builder()
            .url(searchUrl)
            .addHeader("Authorization", bearer)
            .get()
            .build()
        client.newCall(searchReq).execute().use { response ->
            val bodyStr = response.body?.string()
            if (!response.isSuccessful) {
                throwMappedHttpError(response.code, bodyStr, "folder lookup")
            }
            val files = if (bodyStr.isNullOrBlank()) null else JSONObject(bodyStr).optJSONArray("files")
            if (files != null && files.length() > 0) {
                val id = files.getJSONObject(0).getString("id")
                cachedFolderId = id
                return id to bearer
            }
        }

        val createJson = JSONObject().apply {
            put("name", VISIBLE_FOLDER_NAME)
            put("mimeType", FOLDER_MIME)
        }
        val createReq = Request.Builder()
            .url("$FILES_URL?fields=id")
            .addHeader("Authorization", bearer)
            .post(createJson.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        client.newCall(createReq).execute().use { response ->
            val bodyStr = response.body?.string()
            if (!response.isSuccessful) {
                throwMappedHttpError(response.code, bodyStr, "folder create")
            }
            val id = JSONObject(bodyStr.orEmpty()).getString("id")
            cachedFolderId = id
            return id to bearer
        }
    }

    private suspend fun querySingleFileId(rawQuery: String, space: String, contextLabel: String): String? {
        var bearer = requireBearer()
        val encodedQ = URLEncoder.encode(rawQuery, "UTF-8")
        val url = "$FILES_URL?q=$encodedQ&spaces=$space&fields=files(id,name,size)&pageSize=1"

        fun buildReq(authHeader: String) = Request.Builder()
            .url(url)
            .addHeader("Authorization", authHeader)
            .get()
            .build()

        var retriedAuth = false
        while (true) {
            client.newCall(buildReq(bearer)).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401 && !retriedAuth) {
                    retriedAuth = true
                    cachedFolderId = null
                    bearer = refreshBearerAfter401()
                } else if (!response.isSuccessful) {
                    throwMappedHttpError(response.code, bodyStr, contextLabel)
                } else {
                    val files = if (bodyStr.isNullOrBlank()) null else JSONObject(bodyStr).optJSONArray("files")
                    if (files != null && files.length() > 0) {
                        return files.getJSONObject(0).getString("id")
                    }
                    return null
                }
            }
        }
    }

    override suspend fun isAuthorized(): Boolean = !accessTokenProvider().isNullOrBlank()

    private suspend fun requireBearer(): String {
        val token = accessTokenProvider()
        if (token.isNullOrBlank()) {
            throw DriveAuthRequiredException("Google Drive App Folder access is not authorized yet.")
        }
        return "Bearer $token"
    }

    private suspend fun refreshBearerAfter401(): String {
        onAuthInvalidated()
        val refreshed = accessTokenProvider()
        if (refreshed.isNullOrBlank()) {
            throw DriveAuthRequiredException("Google Drive authorization expired. Please reconnect Google Drive.")
        }
        return "Bearer $refreshed"
    }

    private fun throwMappedHttpError(code: Int, body: String?, contextLabel: String): Nothing {
        if (code == 401) {
            onAuthInvalidated()
            throw DriveAuthRequiredException("Google Drive authorization expired (401). Reconnect Google Drive.")
        }
        if (code == 403) {
            val parsed = parseDriveErrorReason(body)
            val reason = parsed.first
            val message = parsed.second
            if (reason == "accessNotConfigured" || reason == "serviceDisabled") {
                throw IOException("Google Drive API is not enabled in Google Cloud Console for this project (403): $message")
            }
            if (reason == "insufficientPermissions" || reason == "authError" || reason == "forbidden") {
                onAuthInvalidated()
                throw DriveAuthRequiredException("Google Drive permission required (403): $message")
            }
            throw IOException("Google Drive rejected request (403 $reason): $message")
        }
        throw IOException("Drive $contextLabel failed ($code): ${body.orEmpty().take(300)}")
    }

    private fun parseDriveErrorReason(body: String?): Pair<String, String> {
        if (body.isNullOrBlank()) return "" to "Access denied"
        return try {
            val errObj = JSONObject(body).optJSONObject("error") ?: return "" to body.take(240)
            val message = errObj.optString("message", body.take(240))
            val reason = errObj.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
            reason to message
        } catch (_: Exception) {
            "" to body.take(240)
        }
    }

    override suspend fun findPdfByHash(contentHash: String): Result<String?> = withContext(Dispatchers.IO) {
        try {
            val safeHash = contentHash.replace("'", "")
            val visibleQuery = "appProperties has { key='scholarink_hash' and value='$safeHash' } and trashed = false"
            val inDrive = runCatching { querySingleFileId(visibleQuery, "drive", "search") }.getOrNull()
            if (!inDrive.isNullOrBlank()) return@withContext Result.success(inDrive)

            val legacyQuery = "appProperties has { key='scholarink_hash' and value='$safeHash' } and 'appDataFolder' in parents and trashed = false"
            Result.success(querySingleFileId(legacyQuery, "appDataFolder", "search"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun findPdfByName(remoteName: String): Result<String?> = withContext(Dispatchers.IO) {
        try {
            val safeName = remoteName.replace("\\", "\\\\").replace("'", "\\'")
            val visibleQuery = "name = '$safeName' and trashed = false"
            val inDrive = runCatching { querySingleFileId(visibleQuery, "drive", "name search") }.getOrNull()
            if (!inDrive.isNullOrBlank()) return@withContext Result.success(inDrive)

            val legacyQuery = "name = '$safeName' and 'appDataFolder' in parents and trashed = false"
            Result.success(querySingleFileId(legacyQuery, "appDataFolder", "name search"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getStorageQuota(): Result<DriveStorageQuota> = withContext(Dispatchers.IO) {
        try {
            var bearer = requireBearer()
            val url = "$ABOUT_URL?fields=storageQuota(limit,usage,usageInDrive,usageInDriveTrash)"

            fun buildReq(authHeader: String) = Request.Builder()
                .url(url)
                .addHeader("Authorization", authHeader)
                .get()
                .build()

            var retriedAuth = false
            while (true) {
                client.newCall(buildReq(bearer)).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.code == 401 && !retriedAuth) {
                        retriedAuth = true
                        bearer = refreshBearerAfter401()
                    } else if (!response.isSuccessful) {
                        throwMappedHttpError(response.code, bodyStr, "storage quota")
                    } else {
                        val root = if (bodyStr.isNullOrBlank()) JSONObject() else JSONObject(bodyStr)
                        val quota = root.optJSONObject("storageQuota")
                            ?: throw IOException("Google Drive did not return storage quota.")
                        val usage = quota.optString("usage", "0").toLongOrNull() ?: 0L
                        val limit = quota.optString("limit", "").toLongOrNull()?.takeIf { it > 0L }
                        val inDrive = quota.optString("usageInDrive", "").toLongOrNull() ?: usage
                        return@withContext Result.success(
                            DriveStorageQuota(
                                usedBytes = usage.coerceAtLeast(0L),
                                limitBytes = limit,
                                usedInDriveBytes = inDrive.coerceAtLeast(0L)
                            )
                        )
                    }
                }
            }
            throw IOException("Storage quota fetch failed unexpectedly")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun uploadPdf(
        localFile: File,
        remoteName: String,
        contentHash: String,
        existingRemoteFileId: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!localFile.exists() || localFile.length() <= 0L) {
                return@withContext Result.failure(IOException("Local PDF file missing: ${localFile.absolutePath}"))
            }
            var bearer = requireBearer()

            // Deduplicate in visible Drive folder (or legacy appDataFolder) before uploading new bytes
            var targetId = existingRemoteFileId ?: findPdfByHash(contentHash).getOrNull()
            var parentFolderId: String? = if (targetId == null) ensureVisibleFolderId(bearer).first else null

            fun buildUploadRequest(authHeader: String, patchFileId: String?, parentId: String?): Request {
                val multipartBody = buildMultipartUploadBody(
                    localFile = localFile,
                    remoteName = remoteName,
                    contentHash = contentHash,
                    isPatch = patchFileId != null,
                    parentFolderId = parentId ?: "appDataFolder"
                )

                return if (patchFileId != null) {
                    Request.Builder()
                        .url("$UPLOAD_URL/$patchFileId?uploadType=multipart&fields=id")
                        .addHeader("Authorization", authHeader)
                        .patch(multipartBody)
                        .build()
                } else {
                    Request.Builder()
                        .url("$UPLOAD_URL?uploadType=multipart&fields=id")
                        .addHeader("Authorization", authHeader)
                        .post(multipartBody)
                        .build()
                }
            }

            var retriedAuth = false
            while (true) {
                client.newCall(buildUploadRequest(bearer, targetId, parentFolderId)).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.code == 401 && !retriedAuth) {
                        retriedAuth = true
                        cachedFolderId = null
                        bearer = refreshBearerAfter401()
                        if (targetId == null) {
                            parentFolderId = ensureVisibleFolderId(bearer).first
                        }
                    } else if (response.code == 404 && (targetId != null || parentFolderId != null)) {
                        // Remote Drive file or cached folder was removed; recreate cleanly in My Drive/ScholarInk
                        if (targetId != null) {
                            targetId = null
                        } else {
                            cachedFolderId = null
                        }
                        parentFolderId = ensureVisibleFolderId(bearer).first
                    } else if (!response.isSuccessful) {
                        throwMappedHttpError(response.code, bodyStr, "upload")
                    } else {
                        if (bodyStr.isNullOrBlank()) throw IOException("Empty Drive upload response")
                        val id = JSONObject(bodyStr).getString("id")
                        return@withContext Result.success(id)
                    }
                }
            }
            throw IOException("Drive upload failed unexpectedly")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun findStickyImageByHash(contentHash: String): Result<String?> = withContext(Dispatchers.IO) {
        try {
            val safeHash = contentHash.replace("'", "")
            val query = "appProperties has { key='scholarink_img_hash' and value='$safeHash' } and 'appDataFolder' in parents and trashed = false"
            Result.success(querySingleFileId(query, "appDataFolder", "sticky image search"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun uploadStickyImage(
        localFile: File,
        remoteName: String,
        contentHash: String,
        existingRemoteFileId: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!localFile.exists() || localFile.length() <= 0L) {
                return@withContext Result.failure(IOException("Local sticky note image missing: ${localFile.absolutePath}"))
            }
            var bearer = requireBearer()

            // Content-addressed by SHA-256 in Drive appDataFolder so identical images are never duplicated
            var targetId = existingRemoteFileId
            if (targetId == null) {
                val matchedId = findStickyImageByHash(contentHash).getOrNull()
                if (!matchedId.isNullOrBlank()) {
                    return@withContext Result.success(matchedId)
                }
            }

            fun buildImageUploadRequest(authHeader: String, patchFileId: String?): Request {
                val multipartBody = buildMultipartUploadBody(
                    localFile = localFile,
                    remoteName = remoteName,
                    contentHash = contentHash,
                    isPatch = patchFileId != null,
                    parentFolderId = "appDataFolder",
                    mediaType = "application/octet-stream",
                    hashPropertyKey = "scholarink_img_hash"
                )
                return if (patchFileId != null) {
                    Request.Builder()
                        .url("$UPLOAD_URL/$patchFileId?uploadType=multipart&fields=id")
                        .addHeader("Authorization", authHeader)
                        .patch(multipartBody)
                        .build()
                } else {
                    Request.Builder()
                        .url("$UPLOAD_URL?uploadType=multipart&fields=id")
                        .addHeader("Authorization", authHeader)
                        .post(multipartBody)
                        .build()
                }
            }

            var retriedAuth = false
            while (true) {
                client.newCall(buildImageUploadRequest(bearer, targetId)).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.code == 401 && !retriedAuth) {
                        retriedAuth = true
                        bearer = refreshBearerAfter401()
                    } else if (response.code == 404 && targetId != null) {
                        targetId = null
                    } else if (!response.isSuccessful) {
                        throwMappedHttpError(response.code, bodyStr, "sticky image upload")
                    } else {
                        if (bodyStr.isNullOrBlank()) throw IOException("Empty Drive sticky image upload response")
                        val id = JSONObject(bodyStr).getString("id")
                        return@withContext Result.success(id)
                    }
                }
            }
            throw IOException("Drive sticky image upload failed unexpectedly")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun downloadPdf(remoteFileId: String, destinationFile: File): Result<Unit> =
        downloadFromDrive(remoteFileId, destinationFile, "Downloaded PDF was empty")

    override suspend fun downloadStickyImage(remoteFileId: String, destinationFile: File): Result<Unit> =
        downloadFromDrive(remoteFileId, destinationFile, "Downloaded sticky note image was empty")

    private suspend fun downloadFromDrive(
        remoteFileId: String,
        destinationFile: File,
        emptyErrorMessage: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.download.tmp")
        try {
            var bearer = requireBearer()
            var retriedAuth = false
            while (true) {
                val request = Request.Builder()
                    .url("$FILES_URL/$remoteFileId?alt=media")
                    .addHeader("Authorization", bearer)
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.code == 401 && !retriedAuth) {
                        retriedAuth = true
                        bearer = refreshBearerAfter401()
                    } else if (!response.isSuccessful) {
                        throwMappedHttpError(response.code, response.body?.string(), "download")
                    } else {
                        val stream = response.body?.byteStream() ?: throw IOException("Empty download stream")
                        destinationFile.parentFile?.mkdirs()
                        stream.use { input ->
                            FileOutputStream(tempFile).use { output ->
                                input.copyTo(output)
                                output.fd.sync()
                            }
                        }
                        if (tempFile.length() <= 0L) {
                            throw IOException(emptyErrorMessage)
                        }
                        if (destinationFile.exists()) destinationFile.delete()
                        if (!tempFile.renameTo(destinationFile)) {
                            tempFile.copyTo(destinationFile, overwrite = true)
                            tempFile.delete()
                        }
                        return@withContext Result.success(Unit)
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    override suspend fun deletePdf(remoteFileId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            var bearer = requireBearer()
            var retriedAuth = false
            while (true) {
                val request = Request.Builder()
                    .url("$FILES_URL/$remoteFileId")
                    .addHeader("Authorization", bearer)
                    .delete()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.code == 404) return@withContext Result.success(Unit)
                    if (response.code == 401 && !retriedAuth) {
                        retriedAuth = true
                        bearer = refreshBearerAfter401()
                    } else if (!response.isSuccessful) {
                        throwMappedHttpError(response.code, response.body?.string(), "delete")
                    } else {
                        return@withContext Result.success(Unit)
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun buildMultipartUploadBody(
        localFile: File,
        remoteName: String,
        contentHash: String,
        isPatch: Boolean,
        parentFolderId: String = "appDataFolder",
        mediaType: String = "application/pdf",
        hashPropertyKey: String = "scholarink_hash"
    ): MultipartBody {
        val metadataJson = JSONObject().apply {
            put("name", remoteName)
            put("appProperties", JSONObject().apply {
                put(hashPropertyKey, contentHash)
            })
            if (!isPatch) {
                put("parents", JSONArray().put(parentFolderId))
            }
        }
        val metadataBody = metadataJson.toString().toRequestBody("application/json; charset=UTF-8".toMediaType())
        val fileBody = localFile.asRequestBody(mediaType.toMediaTypeOrNull())
        return MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataBody)
            .addPart(fileBody)
            .build()
    }
}
