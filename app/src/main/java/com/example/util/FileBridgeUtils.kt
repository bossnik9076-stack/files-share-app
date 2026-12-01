package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.R
import com.example.data.FileCategory
import com.example.data.VaultFile
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PreparedUpload(
    val name: String,
    val mimeType: String,
    val category: FileCategory,
    val sizeBytes: Long,
    val contentBase64: String?,
    val noteText: String?,
    val rawBytes: ByteArray? = null,
    val targetGoogleDrive: Boolean = false
)

data class StagedLocalFile(
    val id: String,
    val uri: Uri,
    val name: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: FileCategory
)

object FileBridgeUtils {
    const val MAX_RAW_BYTES = 520_000
    const val MAX_DRIVE_RAW_BYTES = 25 * 1024 * 1024 // 25 MB for Google Drive uploads
    private const val MAX_IMAGE_DIMENSION = 1440
    private const val PORTAL_PREFS_NAME = "syncvault_pc_portal_prefs"
    private const val KEY_PORTAL_BASE_URL = "portal_base_url"

    /**
     * Scans metadata (name, size, MIME type) for multiple picked URIs locally WITHOUT
     * reading bytes or uploading anything, so the user can review and tick ONLY what to save.
     */
    suspend fun inspectPickedUris(
        context: Context,
        uris: List<Uri>
    ): List<StagedLocalFile> = withContext(Dispatchers.IO) {
        val result = mutableListOf<StagedLocalFile>()
        uris.forEachIndexed { idx, uri ->
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            val (displayName, sizeBytes) = queryNameAndSize(context, uri)
            val safeName = (displayName ?: "file_${idx + 1}").take(160)
            result.add(
                StagedLocalFile(
                    id = "picked_${idx}_${uri.toString().hashCode()}",
                    uri = uri,
                    name = safeName,
                    relativePath = safeName,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes.coerceAtLeast(0L),
                    category = detectCategory(mimeType, safeName)
                )
            )
        }
        result
    }

    /**
     * Scans a zero-permission SAF folder (OpenDocumentTree) locally for file metadata ONLY
     * (up to 2 levels deep, max 250 files) so the user sees the folder contents and ticks
     * ONLY the exact files they want saved & synced.
     */
    suspend fun scanDocumentTree(
        context: Context,
        treeUri: Uri,
        maxFiles: Int = 250
    ): List<StagedLocalFile> = withContext(Dispatchers.IO) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext emptyList()
        val found = mutableListOf<StagedLocalFile>()

        fun scanLevel(parentDocId: String, prefix: String, depth: Int) {
            if (found.size >= maxFiles || depth > 2) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    while (cursor.moveToNext() && found.size < maxFiles) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null).orEmpty()
                        if (name.isBlank() || name.startsWith(".")) continue
                        val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)
                            ?: "application/octet-stream"
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val nextPrefix = if (prefix.isBlank()) name else "$prefix/$name"
                            scanLevel(docId, nextPrefix, depth + 1)
                        } else {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            val relPath = if (prefix.isBlank()) name else "$prefix/$name"
                            found.add(
                                StagedLocalFile(
                                    id = "tree_${found.size}_${docId.hashCode()}",
                                    uri = docUri,
                                    name = name.take(160),
                                    relativePath = relPath,
                                    mimeType = mime,
                                    sizeBytes = size.coerceAtLeast(0L),
                                    category = detectCategory(mime, name)
                                )
                            )
                        }
                    }
                }
            }
        }

        scanLevel(rootDocId, "", 0)
        found.sortedBy { it.name.lowercase(Locale.US) }
    }

    private fun queryNameAndSize(context: Context, uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return (name ?: uri.lastPathSegment?.substringAfterLast('/')) to size
    }

    suspend fun readPickedUri(
        context: Context,
        uri: Uri,
        useGoogleDrive: Boolean = false
    ): Result<PreparedUpload> =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val mimeType = resolver.getType(uri) ?: "application/octet-stream"
                var fileName = queryDisplayName(context, uri) ?: "document_${System.currentTimeMillis()}"
                val rawBytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalStateException("Could not open selected file."))

                val category = detectCategory(mimeType, fileName)

                // Plain text files <= 90 KB stay editable inline in Firestore Notes
                if (mimeType.startsWith("text/") && rawBytes.size <= 90_000) {
                    val text = rawBytes.toString(Charsets.UTF_8)
                    return@withContext Result.success(
                        PreparedUpload(
                            name = fileName.take(160),
                            mimeType = mimeType,
                            category = FileCategory.NOTE,
                            sizeBytes = rawBytes.size.toLong(),
                            contentBase64 = null,
                            noteText = text,
                            rawBytes = null,
                            targetGoogleDrive = false
                        )
                    )
                }

                // When Google Drive is connected, preserve full original quality up to 25 MB!
                if (useGoogleDrive) {
                    if (rawBytes.size > MAX_DRIVE_RAW_BYTES) {
                        return@withContext Result.failure(
                            IllegalArgumentException(
                                "File is ${formatSize(rawBytes.size.toLong())}. Mobile Google Drive upload supports up to 25 MB per file."
                            )
                        )
                    }
                    return@withContext Result.success(
                        PreparedUpload(
                            name = fileName.take(160),
                            mimeType = mimeType,
                            category = category,
                            sizeBytes = rawBytes.size.toLong(),
                            contentBase64 = null,
                            noteText = null,
                            rawBytes = rawBytes,
                            targetGoogleDrive = true
                        )
                    )
                }

                // Fallback: Instant Cloud Vault (without Google Drive connected)
                val finalBytes = if (category == FileCategory.IMAGE && rawBytes.size > 380_000) {
                    compressImageBytes(rawBytes) ?: rawBytes
                } else {
                    rawBytes
                }

                if (category == FileCategory.IMAGE && finalBytes !== rawBytes && !fileName.endsWith(".jpg", true)) {
                    fileName = fileName.substringBeforeLast('.') + ".jpg"
                }

                if (finalBytes.size > MAX_RAW_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException(
                            "File is ${formatSize(finalBytes.size.toLong())}. Connect Google Drive (15 GB Free) in SyncVault to upload files up to 25 MB!"
                        )
                    )
                }

                val encoded = Base64.encodeToString(finalBytes, Base64.NO_WRAP)
                Result.success(
                    PreparedUpload(
                        name = fileName.take(160),
                        mimeType = if (finalBytes !== rawBytes) "image/jpeg" else mimeType,
                        category = category,
                        sizeBytes = finalBytes.size.toLong(),
                        contentBase64 = encoded,
                        noteText = null,
                        rawBytes = null,
                        targetGoogleDrive = false
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun decodeFileBytes(file: VaultFile): ByteArray? {
        if (!file.contentBase64.isNullOrBlank()) {
            return try {
                Base64.decode(file.contentBase64, Base64.DEFAULT)
            } catch (_: Exception) {
                null
            }
        }
        if (file.noteText != null) {
            return file.noteText.toByteArray(Charsets.UTF_8)
        }
        return null
    }

    fun decodePreviewBitmap(file: VaultFile): Bitmap? {
        if (file.parsedCategory() != FileCategory.IMAGE) return null
        val bytes = decodeFileBytes(file) ?: return null
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun exportToCacheFile(context: Context, file: VaultFile): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = decodeFileBytes(file)
                    ?: return@withContext Result.failure(IllegalStateException("File payload is empty."))
                exportBytesToCacheFile(context, file.name, bytes)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun exportBytesToCacheFile(context: Context, fileName: String, bytes: ByteArray): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                val exportDir = File(context.cacheDir, "vault_exports").apply { mkdirs() }
                val safeName = sanitizeFilename(fileName)
                val targetFile = File(exportDir, safeName).canonicalFile
                val canonicalBase = exportDir.canonicalFile
                require(targetFile.path.startsWith(canonicalBase.path + File.separator)) {
                    "Invalid export path."
                }
                targetFile.writeBytes(bytes)
                Result.success(targetFile)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun writeVaultFileToUri(context: Context, file: VaultFile, destinationUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = decodeFileBytes(file)
                    ?: return@withContext Result.failure(IllegalStateException("File has no downloadable bytes."))
                writeBytesToUri(context, bytes, destinationUri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun writeBytesToUri(context: Context, bytes: ByteArray, destinationUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: return@withContext Result.failure(IllegalStateException("Unable to open destination file."))
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun createOpenIntent(context: Context, exportedFile: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportedFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun createShareIntent(context: Context, exportedFile: File, mimeType: String, title: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportedFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, "Share $title")
    }

    /**
     * Normalizes a user-supplied or build-injected HTTPS portal base URL so it always
     * ends cleanly with '/' and strips any query/fragment.
     */
    fun normalizePortalBaseUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("https://", ignoreCase = true)) {
            "https://" + trimmed.substring(8)
        } else if (trimmed.contains("://")) {
            return null // Reject non-HTTPS schemes (http, javascript, file, etc.)
        } else {
            "https://$trimmed"
        }
        val clean = withScheme.substringBefore('#').substringBefore('?').trimEnd('/')
        val parsed = runCatching { Uri.parse(clean) }.getOrNull() ?: return null
        val host = parsed.host?.trim().orEmpty()
        if (host.isEmpty() || !host.contains('.')) return null
        return "$clean/"
    }

    fun getPcPortalBaseUrl(context: Context): String {
        val saved = context.getSharedPreferences(PORTAL_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PORTAL_BASE_URL, null)
            ?.let { normalizePortalBaseUrl(it) }
        if (!saved.isNullOrBlank()) return saved
        return normalizePortalBaseUrl(BuildConfig.PC_PORTAL_BASE_URL).orEmpty()
    }

    fun savePcPortalBaseUrl(context: Context, rawUrl: String): Result<String> {
        val prefs = context.getSharedPreferences(PORTAL_PREFS_NAME, Context.MODE_PRIVATE)
        if (rawUrl.isBlank()) {
            prefs.edit().remove(KEY_PORTAL_BASE_URL).apply()
            return Result.success(normalizePortalBaseUrl(BuildConfig.PC_PORTAL_BASE_URL).orEmpty())
        }
        val normalized = normalizePortalBaseUrl(rawUrl)
            ?: return Result.failure(
                IllegalArgumentException("Enter a valid HTTPS URL (e.g. https://username.github.io/files-share-app/)")
            )
        prefs.edit().putString(KEY_PORTAL_BASE_URL, normalized).apply()
        return Result.success(normalized)
    }

    /**
     * Builds a direct HTTPS Chrome login link pointing to the hosted PC Bridge web portal.
     * Pairing parameters and runtime Firebase routing config live in the URL fragment (#...)
     * so they stay client-side in Chrome and are never sent to any web server.
     */
    fun buildPcConnectUrl(
        context: Context,
        deviceId: String,
        pairingCode: String,
        accountEmail: String,
        overrideBaseUrl: String? = null
    ): String? {
        val baseUrl = (overrideBaseUrl?.let { normalizePortalBaseUrl(it) }
            ?: getPcPortalBaseUrl(context))
            .takeIf { it.startsWith("https://") }
            ?: return null

        val firebaseReady = runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
        if (!firebaseReady) return null

        val options = runCatching { Firebase.app.options }.getOrNull() ?: return null
        val apiKey = options.apiKey.trim()
        val projectId = options.projectId?.trim().orEmpty()
        val appId = options.applicationId.trim()
        val databaseId = runCatching { context.getString(R.string.firestore_database_id).trim() }.getOrDefault("")
        if (apiKey.isEmpty() || projectId.isEmpty() || appId.isEmpty() || databaseId.isEmpty()) {
            return null
        }

        val cfgJson = JSONObject().apply {
            put("apiKey", apiKey)
            put("projectId", projectId)
            put("appId", appId)
            put("databaseId", databaseId)
        }.toString()
        val cfgEncoded = Base64.encodeToString(
            cfgJson.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

        val encodedEmail = Uri.encode(accountEmail.trim())
        val encodedId = Uri.encode(deviceId.trim())
        val encodedCode = Uri.encode(pairingCode.trim())
        return "${baseUrl}#deviceId=$encodedId&pair=$encodedCode&email=$encodedEmail&cfg=$cfgEncoded"
    }

    fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatTimestamp(date: Date?): String {
        if (date == null) return "Just now"
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        return fmt.format(date)
    }

    private fun detectCategory(mimeType: String, fileName: String): FileCategory {
        val lowerName = fileName.lowercase(Locale.US)
        return when {
            mimeType == "application/pdf" || lowerName.endsWith(".pdf") -> FileCategory.PDF
            mimeType.startsWith("image/") ||
                lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
                lowerName.endsWith(".png") || lowerName.endsWith(".webp") -> FileCategory.IMAGE
            mimeType.startsWith("text/") || lowerName.endsWith(".txt") || lowerName.endsWith(".md") -> FileCategory.NOTE
            lowerName.endsWith(".doc") || lowerName.endsWith(".docx") ||
                lowerName.endsWith(".xls") || lowerName.endsWith(".xlsx") ||
                lowerName.endsWith(".ppt") || lowerName.endsWith(".pptx") -> FileCategory.DOCUMENT
            else -> FileCategory.OTHER
        }
    }

    private fun compressImageBytes(rawBytes: ByteArray): ByteArray? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
        var sampleSize = 1
        while (opts.outWidth / sampleSize > MAX_IMAGE_DIMENSION || opts.outHeight / sampleSize > MAX_IMAGE_DIMENSION) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
        return try {
            var quality = 85
            var result: ByteArray
            do {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                result = out.toByteArray()
                quality -= 12
            } while (result.size > 380_000 && quality >= 35)
            result
        } finally {
            bitmap.recycle()
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeFilename(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim()
        return cleaned.ifEmpty { "vault_file_${System.currentTimeMillis()}" }.take(120)
    }
}
