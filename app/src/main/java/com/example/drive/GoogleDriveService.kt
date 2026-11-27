package com.example.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class DriveStorageQuota(
    val usageBytes: Long,
    val limitBytes: Long,
    val usageInDriveBytes: Long
)

data class DriveUploadResult(
    val fileId: String,
    val webViewLink: String?,
    val sizeBytes: Long
)

/**
 * Direct Google Drive REST API v3 client using the user's own OAuth 2.0 access token
 * scoped strictly to https://www.googleapis.com/auth/drive.file (least privilege).
 * All files are organized inside a private "SyncVault" folder in the user's personal Google Drive.
 */
object GoogleDriveService {
    const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val ROOT_FOLDER_NAME = "SyncVault"
    const val MAX_DRIVE_UPLOAD_BYTES = 25L * 1024L * 1024L // 25 MB per file

    private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
    private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
    private val VALID_DRIVE_ID = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getStorageQuota(accessToken: String): Result<DriveStorageQuota> =
        withContext(Dispatchers.IO) {
            try {
                require(accessToken.isNotBlank()) { "Google Drive is not authorized." }
                val request = Request.Builder()
                    .url("$DRIVE_API_BASE/about?fields=storageQuota")
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException(parseDriveError(response.code, bodyStr))
                        )
                    }
                    val root = JSONObject(bodyStr)
                    val quota = root.optJSONObject("storageQuota") ?: JSONObject()
                    val usage = quota.optString("usage", "0").toLongOrNull() ?: 0L
                    val limit = quota.optString("limit", "16106127360").toLongOrNull() ?: 16_106_127_360L
                    val inDrive = quota.optString("usageInDrive", usage.toString()).toLongOrNull() ?: usage
                    Result.success(
                        DriveStorageQuota(
                            usageBytes = usage.coerceAtLeast(0L),
                            limitBytes = limit.coerceAtLeast(1L),
                            usageInDriveBytes = inDrive.coerceAtLeast(0L)
                        )
                    )
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun uploadFile(
        accessToken: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subfolderName: String
    ): Result<DriveUploadResult> = withContext(Dispatchers.IO) {
        try {
            require(accessToken.isNotBlank()) { "Connect Google Drive first." }
            require(bytes.size.toLong() <= MAX_DRIVE_UPLOAD_BYTES) {
                "File exceeds 25 MB mobile upload limit."
            }

            val rootFolderId = ensureFolder(accessToken, ROOT_FOLDER_NAME, parentId = null).getOrThrow()
            val cleanSubfolder = subfolderName.trim().ifEmpty { "Personal" }.take(60)
            val targetFolderId = ensureFolder(accessToken, cleanSubfolder, parentId = rootFolderId).getOrThrow()

            val safeMime = mimeType.trim().ifEmpty { "application/octet-stream" }
            val safeName = fileName.trim().ifEmpty { "syncvault_file" }.take(160)
            val boundary = "syncvault_${UUID.randomUUID().toString().replace("-", "")}"

            val metadataJson = JSONObject().apply {
                put("name", safeName)
                put("mimeType", safeMime)
                put("parents", JSONArray().put(targetFolderId))
            }.toString()

            val body = object : RequestBody() {
                override fun contentType() = "multipart/related; boundary=$boundary".toMediaType()
                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("--$boundary\r\n")
                    sink.writeUtf8("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                    sink.writeUtf8(metadataJson)
                    sink.writeUtf8("\r\n--$boundary\r\n")
                    sink.writeUtf8("Content-Type: $safeMime\r\n\r\n")
                    sink.write(bytes)
                    sink.writeUtf8("\r\n--$boundary--\r\n")
                }
            }

            val request = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=id,name,size,webViewLink")
                .header("Authorization", "Bearer $accessToken")
                .post(body)
                .build()

            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(parseDriveError(response.code, bodyStr))
                    )
                }
                val json = JSONObject(bodyStr)
                val fileId = json.optString("id", "").trim()
                if (!VALID_DRIVE_ID.matches(fileId)) {
                    return@withContext Result.failure(IllegalStateException("Google Drive returned an invalid file ID."))
                }
                val webLink = json.optString("webViewLink", "").takeIf { it.startsWith("https://") }
                val reportedSize = json.optString("size", "").toLongOrNull() ?: bytes.size.toLong()
                Result.success(
                    DriveUploadResult(
                        fileId = fileId,
                        webViewLink = webLink,
                        sizeBytes = reportedSize
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadFile(accessToken: String, driveFileId: String): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            try {
                require(accessToken.isNotBlank()) { "Connect Google Drive to download this file." }
                require(VALID_DRIVE_ID.matches(driveFileId)) { "Invalid Google Drive file ID." }
                val request = Request.Builder()
                    .url("$DRIVE_API_BASE/files/$driveFileId?alt=media")
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val errBody = response.body?.string().orEmpty()
                        return@withContext Result.failure(
                            IllegalStateException(parseDriveError(response.code, errBody))
                        )
                    }
                    val bytes = response.body?.bytes()
                        ?: return@withContext Result.failure(IllegalStateException("Empty Google Drive response."))
                    Result.success(bytes)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteFile(accessToken: String, driveFileId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                if (accessToken.isBlank() || !VALID_DRIVE_ID.matches(driveFileId)) {
                    return@withContext Result.success(Unit)
                }
                val request = Request.Builder()
                    .url("$DRIVE_API_BASE/files/$driveFileId")
                    .header("Authorization", "Bearer $accessToken")
                    .delete()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful || response.code == 404) {
                        Result.success(Unit)
                    } else {
                        val errBody = response.body?.string().orEmpty()
                        Result.failure(IllegalStateException(parseDriveError(response.code, errBody)))
                    }
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun ensureFolder(
        accessToken: String,
        folderName: String,
        parentId: String?
    ): Result<String> {
        val escapedName = folderName.replace("\\", "\\\\").replace("'", "\\'")
        val queryParts = mutableListOf(
            "name='$escapedName'",
            "mimeType='application/vnd.google-apps.folder'",
            "trashed=false"
        )
        if (!parentId.isNullOrBlank()) {
            queryParts += "'$parentId' in parents"
        }
        val encodedQuery = URLEncoder.encode(queryParts.joinToString(" and "), "UTF-8")
        val searchReq = Request.Builder()
            .url("$DRIVE_API_BASE/files?q=$encodedQuery&spaces=drive&fields=files(id,name)&pageSize=1")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(searchReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(IllegalStateException(parseDriveError(resp.code, bodyStr)))
            }
            val files = JSONObject(bodyStr).optJSONArray("files")
            if (files != null && files.length() > 0) {
                val existingId = files.getJSONObject(0).optString("id", "").trim()
                if (VALID_DRIVE_ID.matches(existingId)) {
                    return Result.success(existingId)
                }
            }
        }

        val createPayload = JSONObject().apply {
            put("name", folderName)
            put("mimeType", "application/vnd.google-apps.folder")
            if (!parentId.isNullOrBlank()) {
                put("parents", JSONArray().put(parentId))
            }
        }.toString()

        val createReq = Request.Builder()
            .url("$DRIVE_API_BASE/files?fields=id")
            .header("Authorization", "Bearer $accessToken")
            .post(createPayload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()

        client.newCall(createReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(IllegalStateException(parseDriveError(resp.code, bodyStr)))
            }
            val newId = JSONObject(bodyStr).optString("id", "").trim()
            if (!VALID_DRIVE_ID.matches(newId)) {
                return Result.failure(IllegalStateException("Failed to create SyncVault folder in Google Drive."))
            }
            return Result.success(newId)
        }
    }

    private fun parseDriveError(code: Int, body: String): String {
        if (code == 401) {
            return "Google Drive session expired. Tap 'Connect Google Drive' to refresh access."
        }
        val apiMessage = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return if (apiMessage.isNotBlank()) {
            "Google Drive error ($code): $apiMessage"
        } else {
            "Google Drive request failed (HTTP $code)."
        }
    }
}
