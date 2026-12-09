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
}

class DriveAuthRequiredException(message: String) : IOException(message)

class GoogleDriveAppFolderProvider(
    private val accessTokenProvider: suspend () -> String?,
    private val onAuthInvalidated: () -> Unit = {}
) : CloudFileStorageProvider {

    override val providerName: String = "Google Drive App Folder"

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private const val ABOUT_URL = "https://www.googleapis.com/drive/v3/about"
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
            var bearer = requireBearer()
            val safeHash = contentHash.replace("'", "")
            val rawQuery = "appProperties has { key='scholarink_hash' and value='$safeHash' } and 'appDataFolder' in parents and trashed = false"
            val encodedQ = URLEncoder.encode(rawQuery, "UTF-8")
            val url = "$FILES_URL?q=$encodedQ&spaces=appDataFolder&fields=files(id,name,size)"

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
                        throwMappedHttpError(response.code, bodyStr, "search")
                    } else {
                        val files = if (bodyStr.isNullOrBlank()) null else JSONObject(bodyStr).optJSONArray("files")
                        if (files != null && files.length() > 0) {
                            return@withContext Result.success(files.getJSONObject(0).getString("id"))
                        }
                        return@withContext Result.success(null)
                    }
                }
            }
            Result.success(null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun findPdfByName(remoteName: String): Result<String?> = withContext(Dispatchers.IO) {
        try {
            var bearer = requireBearer()
            val safeName = remoteName.replace("\\", "\\\\").replace("'", "\\'")
            val rawQuery = "name = '$safeName' and 'appDataFolder' in parents and trashed = false"
            val encodedQ = URLEncoder.encode(rawQuery, "UTF-8")
            val url = "$FILES_URL?q=$encodedQ&spaces=appDataFolder&fields=files(id,name,size)"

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
                        throwMappedHttpError(response.code, bodyStr, "name search")
                    } else {
                        val files = if (bodyStr.isNullOrBlank()) null else JSONObject(bodyStr).optJSONArray("files")
                        if (files != null && files.length() > 0) {
                            return@withContext Result.success(files.getJSONObject(0).getString("id"))
                        }
                        return@withContext Result.success(null)
                    }
                }
            }
            Result.success(null)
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

            // Deduplicate in Drive appDataFolder by contentHash before uploading new bytes
            var targetId = existingRemoteFileId ?: findPdfByHash(contentHash).getOrNull()

            fun buildUploadRequest(authHeader: String, patchFileId: String?): Request {
                val multipartBody = buildMultipartUploadBody(
                    localFile = localFile,
                    remoteName = remoteName,
                    contentHash = contentHash,
                    isPatch = patchFileId != null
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
                client.newCall(buildUploadRequest(bearer, targetId)).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.code == 401 && !retriedAuth) {
                        retriedAuth = true
                        bearer = refreshBearerAfter401()
                    } else if (response.code == 404 && targetId != null) {
                        // Remote Drive file was removed; fall back cleanly to creating a new file
                        targetId = null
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

    override suspend fun downloadPdf(remoteFileId: String, destinationFile: File): Result<Unit> = withContext(Dispatchers.IO) {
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
                            throw IOException("Downloaded PDF was empty")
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
        isPatch: Boolean
    ): MultipartBody {
        val metadataJson = JSONObject().apply {
            put("name", remoteName)
            put("appProperties", JSONObject().apply {
                put("scholarink_hash", contentHash)
            })
            if (!isPatch) {
                put("parents", JSONArray().put("appDataFolder"))
            }
        }
        val metadataBody = metadataJson.toString().toRequestBody("application/json; charset=UTF-8".toMediaType())
        val pdfBody = localFile.asRequestBody("application/pdf".toMediaTypeOrNull())
        return MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataBody)
            .addPart(pdfBody)
            .build()
    }
}
