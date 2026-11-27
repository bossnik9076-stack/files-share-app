package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import com.example.R
import com.example.data.FileCategory
import com.example.data.VaultFile
import com.google.firebase.Firebase
import com.google.firebase.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

object FileBridgeUtils {
    private const val MAX_RAW_BYTES = 520_000
    private const val MAX_DRIVE_RAW_BYTES = 25 * 1024 * 1024 // 25 MB for Google Drive uploads
    private const val MAX_IMAGE_DIMENSION = 1440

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
     * Generates a real, self-contained PC Companion HTML file using runtime Firebase.app.options
     * (no hardcoded keys in source) so the user can open it on Windows/Mac/Linux, sign in with
     * the exact same Google account, and upload/download files between PC and Phone.
     */
    suspend fun exportPcCompanionHtml(context: Context): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                val options = Firebase.app.options
                val projectId = options.projectId ?: ""
                val apiKey = options.apiKey
                val appId = options.applicationId
                val databaseId = context.getString(R.string.firestore_database_id)
                val html = buildPcCompanionHtml(
                    apiKey = apiKey,
                    projectId = projectId,
                    appId = appId,
                    databaseId = databaseId
                )
                val exportDir = File(context.cacheDir, "vault_exports").apply { mkdirs() }
                val targetFile = File(exportDir, "SyncVault_PC_Portal.html").canonicalFile
                val canonicalBase = exportDir.canonicalFile
                require(targetFile.path.startsWith(canonicalBase.path + File.separator)) {
                    "Invalid companion path."
                }
                targetFile.writeText(html, Charsets.UTF_8)
                Result.success(targetFile)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun buildPcConnectUrl(
        deviceId: String,
        pairingCode: String,
        accountEmail: String
    ): String {
        val encodedEmail = Uri.encode(accountEmail.trim())
        val encodedId = Uri.encode(deviceId.trim())
        val encodedCode = Uri.encode(pairingCode.trim())
        return "http://localhost:8080/SyncVault_PC_Portal.html?deviceId=$encodedId&pair=$encodedCode&email=$encodedEmail"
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

    private fun buildPcCompanionHtml(
        apiKey: String,
        projectId: String,
        appId: String,
        databaseId: String
    ): String {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>SyncVault PC Bridge — Google Drive &amp; Two-Step Verification</title>
  <style>
    body { margin: 0; font-family: system-ui, -apple-system, sans-serif; background: #070D19; color: #F0F6FC; }
    .wrap { max-width: 860px; margin: 0 auto; padding: 28px 20px; }
    .card { background: #0E1729; border: 1px solid #283A57; border-radius: 16px; padding: 20px; margin-bottom: 16px; }
    h1 { margin: 0 0 8px; color: #14E0C8; font-size: 24px; }
    h3 { margin: 0 0 10px; color: #F0F6FC; }
    p { color: #94A8C3; line-height: 1.5; }
    button { background: #14E0C8; color: #002420; border: 0; border-radius: 10px; padding: 11px 16px; font-weight: 700; cursor: pointer; }
    button.sec { background: #162238; color: #F0F6FC; border: 1px solid #283A57; }
    input, select { background: #162238; color: #F0F6FC; border: 1px solid #283A57; border-radius: 10px; padding: 11px; width: 100%; box-sizing: border-box; margin-bottom: 10px; }
    .row { display: flex; gap: 10px; align-items: center; justify-content: space-between; flex-wrap: wrap; }
    .badge { display: inline-block; padding: 4px 10px; border-radius: 999px; font-size: 12px; font-weight: 700; background: #093B3B; color: #14E0C8; }
    .badge.warn { background: #3E2908; color: #F5A623; }
    .badge.err { background: #4B1420; color: #FF6B7A; }
    .file-item { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 12px; background: #162238; border-radius: 12px; margin-top: 8px; }
    .meta { font-size: 13px; color: #94A8C3; }
    .mono { font-family: ui-monospace, SFMono-Regular, monospace; letter-spacing: 1px; }
    .hidden { display: none; }
  </style>
</head>
<body>
  <div class="wrap">
    <div class="card">
      <div class="row">
        <h1>SyncVault PC Bridge</h1>
        <span id="connectionBadge" class="badge warn">STEP 1: SIGN IN</span>
      </div>
      <p id="expectedHint">Sign in with the exact same Google Account used on your Android phone (with Google Drive access enabled), then verify the 6-digit pairing code from SyncVault.</p>
      <div class="row">
        <span id="statusText" class="meta">Not signed in</span>
        <div class="row">
          <button id="signInBtn">Sign in with Google &amp; Drive</button>
          <button id="reconnectDriveBtn" class="sec hidden">Reconnect Google Drive</button>
          <button id="signOutBtn" class="sec hidden">Sign Out</button>
        </div>
      </div>
      <p id="driveStatusText" class="meta"></p>
    </div>

    <div id="verifyPanel" class="card hidden">
      <h3>Step 2: Verify Same Account &amp; Connect to Phone</h3>
      <p class="meta">Enter the 6-digit Pairing Code shown in SyncVault Android app (PC Bridge tab). After verifying, tap "Approve PC" on your phone to unlock files.</p>
      <input id="pairCodeInput" class="mono" type="text" maxlength="6" placeholder="Enter 6-Digit Pairing Code (e.g. 482910)" />
      <button id="verifyPairBtn">Verify Code &amp; Request Phone Approval</button>
      <p id="verifyMsg" class="meta"></p>
    </div>

    <div id="vaultPanel" class="hidden">
      <div class="card">
        <h3>Upload File from PC to Your Google Drive Vault</h3>
        <p class="meta">Files upload directly to your personal Google Drive (SyncVault folder, up to 25 MB/file) and appear instantly on your Android phone.</p>
        <input id="deviceName" type="text" value="My Windows PC" placeholder="PC Name" />
        <select id="folderSelect">
          <option value="SSC GD Docs">SSC GD Docs</option>
          <option value="ID Cards">ID Cards</option>
          <option value="PC Sync">PC Sync</option>
          <option value="Personal">Personal</option>
        </select>
        <input id="fileInput" type="file" />
        <button id="uploadBtn">Upload to Personal Google Drive (Max 25 MB)</button>
        <p id="uploadMsg" class="meta"></p>
      </div>

      <div class="card">
        <h3>Synced Vault Files (Phone &amp; PC)</h3>
        <div id="fileList"></div>
      </div>
    </div>
  </div>

  <script type="module">
    import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.2/firebase-app.js";
    import { getAuth, GoogleAuthProvider, signInWithPopup, signOut, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/11.0.2/firebase-auth.js";
    import { getFirestore, collection, doc, addDoc, getDocs, updateDoc, onSnapshot, serverTimestamp } from "https://www.gstatic.com/firebasejs/11.0.2/firebase-firestore.js";

    const firebaseConfig = {
      apiKey: "$apiKey",
      authDomain: "$projectId.firebaseapp.com",
      projectId: "$projectId",
      appId: "$appId"
    };

    const app = initializeApp(firebaseConfig);
    const auth = getAuth(app);
    const db = getFirestore(app, "$databaseId");

    const params = new URLSearchParams(window.location.search);
    const urlDeviceId = (params.get("deviceId") || "").replace(/[^a-zA-Z0-9_-]/g, "");
    const urlPairCode = (params.get("pair") || "").replace(/[^0-9]/g, "").slice(0, 6);
    const urlExpectedEmail = (params.get("email") || "").trim().toLowerCase();

    const statusText = document.getElementById("statusText");
    const driveStatusText = document.getElementById("driveStatusText");
    const expectedHint = document.getElementById("expectedHint");
    const connectionBadge = document.getElementById("connectionBadge");
    const signInBtn = document.getElementById("signInBtn");
    const reconnectDriveBtn = document.getElementById("reconnectDriveBtn");
    const signOutBtn = document.getElementById("signOutBtn");
    const verifyPanel = document.getElementById("verifyPanel");
    const pairCodeInput = document.getElementById("pairCodeInput");
    const verifyPairBtn = document.getElementById("verifyPairBtn");
    const verifyMsg = document.getElementById("verifyMsg");
    const vaultPanel = document.getElementById("vaultPanel");
    const deviceNameInput = document.getElementById("deviceName");
    const fileList = document.getElementById("fileList");
    const uploadBtn = document.getElementById("uploadBtn");
    const uploadMsg = document.getElementById("uploadMsg");

    if (urlPairCode) pairCodeInput.value = urlPairCode;
    if (urlExpectedEmail) {
      expectedHint.textContent = "Phone Account to Match: " + urlExpectedEmail + ". Sign in with this exact Google Account on your PC to verify and connect.";
    }

    let unsubFiles = null;
    let unsubDevice = null;
    let connectedDeviceId = null;
    let driveAccessToken = null;

    function updateDriveStatusUi() {
      if (!auth.currentUser) {
        driveStatusText.textContent = "";
        reconnectDriveBtn.classList.add("hidden");
        return;
      }
      if (driveAccessToken) {
        driveStatusText.textContent = "Google Drive Connected: Files save privately in your SyncVault folder (up to 25 MB/file).";
        reconnectDriveBtn.classList.add("hidden");
      } else {
        driveStatusText.textContent = "Google Drive token not active in this tab. Click 'Reconnect Google Drive' to upload/download large Drive files.";
        reconnectDriveBtn.classList.remove("hidden");
      }
    }

    async function signInWithDriveScope() {
      const provider = new GoogleAuthProvider();
      provider.addScope("https://www.googleapis.com/auth/drive.file");
      const result = await signInWithPopup(auth, provider);
      const cred = GoogleAuthProvider.credentialFromResult(result);
      driveAccessToken = cred && cred.accessToken ? cred.accessToken : null;
      updateDriveStatusUi();
    }

    async function ensureDriveFolder(folderName, parentId) {
      const safeName = folderName.replace(/\\/g, "\\\\").replace(/'/g, "\\'");
      let q = "name='" + safeName + "' and mimeType='application/vnd.google-apps.folder' and trashed=false";
      if (parentId) q += " and '" + parentId + "' in parents";
      const searchResp = await fetch(
        "https://www.googleapis.com/drive/v3/files?q=" + encodeURIComponent(q) + "&spaces=drive&fields=files(id,name)&pageSize=1",
        { headers: { Authorization: "Bearer " + driveAccessToken } }
      );
      if (!searchResp.ok) throw new Error("Drive folder lookup failed (" + searchResp.status + ")");
      const searchJson = await searchResp.json();
      if (searchJson.files && searchJson.files.length > 0) return searchJson.files[0].id;

      const meta = { name: folderName, mimeType: "application/vnd.google-apps.folder" };
      if (parentId) meta.parents = [parentId];
      const createResp = await fetch("https://www.googleapis.com/drive/v3/files?fields=id", {
        method: "POST",
        headers: {
          Authorization: "Bearer " + driveAccessToken,
          "Content-Type": "application/json; charset=UTF-8"
        },
        body: JSON.stringify(meta)
      });
      if (!createResp.ok) throw new Error("Drive folder creation failed (" + createResp.status + ")");
      const createJson = await createResp.json();
      return createJson.id;
    }

    async function uploadToGoogleDrive(file, subfolder) {
      const rootId = await ensureDriveFolder("SyncVault", null);
      const targetFolderId = await ensureDriveFolder(subfolder || "PC Sync", rootId);
      const metadata = {
        name: file.name.slice(0, 160),
        mimeType: file.type || "application/octet-stream",
        parents: [targetFolderId]
      };
      const form = new FormData();
      form.append("metadata", new Blob([JSON.stringify(metadata)], { type: "application/json" }));
      form.append("file", file);
      const resp = await fetch(
        "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,size,webViewLink",
        {
          method: "POST",
          headers: { Authorization: "Bearer " + driveAccessToken },
          body: form
        }
      );
      if (!resp.ok) throw new Error("Google Drive upload failed (" + resp.status + "). Try clicking 'Reconnect Google Drive'.");
      return await resp.json();
    }

    function stopListeners() {
      if (unsubFiles) { unsubFiles(); unsubFiles = null; }
      if (unsubDevice) { unsubDevice(); unsubDevice = null; }
    }

    function watchApprovedDevice(uid, deviceId) {
      if (unsubDevice) { unsubDevice(); unsubDevice = null; }
      const devRef = doc(db, "users", uid, "devices", deviceId);
      unsubDevice = onSnapshot(devRef, (snap) => {
        if (!snap.exists()) {
          vaultPanel.classList.add("hidden");
          verifyPanel.classList.remove("hidden");
          connectionBadge.className = "badge err";
          connectionBadge.textContent = "DEVICE REMOVED";
          return;
        }
        const d = snap.data();
        if (d.name) deviceNameInput.value = d.name;
        if (d.status === "ACTIVE" && d.trusted === true) {
          connectedDeviceId = deviceId;
          connectionBadge.className = "badge";
          connectionBadge.textContent = "CONNECTED & VERIFIED";
          verifyPanel.classList.add("hidden");
          vaultPanel.classList.remove("hidden");
          startFilesListener(uid);
        } else if (d.status === "AWAITING_APPROVAL") {
          connectionBadge.className = "badge warn";
          connectionBadge.textContent = "APPROVE ON PHONE";
          verifyMsg.textContent = "Google Account matched! Open SyncVault on your phone and tap 'Approve PC' to finish connecting.";
          vaultPanel.classList.add("hidden");
        } else if (d.status === "REVOKED") {
          connectionBadge.className = "badge err";
          connectionBadge.textContent = "ACCESS REVOKED";
          verifyMsg.textContent = "This PC was revoked from your phone. Create a new pairing code on your phone to reconnect.";
          vaultPanel.classList.add("hidden");
          verifyPanel.classList.remove("hidden");
        }
      });
    }

    function startFilesListener(uid) {
      if (unsubFiles) return;
      const colRef = collection(db, "users", uid, "files");
      unsubFiles = onSnapshot(colRef, (snap) => {
        fileList.replaceChildren();
        if (snap.empty) {
          const emptyP = document.createElement("p");
          emptyP.className = "meta";
          emptyP.textContent = "No files synced yet.";
          fileList.appendChild(emptyP);
          return;
        }
        snap.forEach((docSnap) => {
          const data = docSnap.data();
          const row = document.createElement("div");
          row.className = "file-item";

          const left = document.createElement("div");
          const title = document.createElement("div");
          title.textContent = data.name || "Untitled";
          const meta = document.createElement("div");
          meta.className = "meta";
          const storageLabel = data.storageProvider === "GOOGLE_DRIVE" ? "Google Drive" : "Cloud Vault";
          meta.textContent = (data.folder || "Personal") + " • " + (data.sourceDeviceName || "Device") + " • " + storageLabel;
          left.appendChild(title);
          left.appendChild(meta);

          const dlBtn = document.createElement("button");
          dlBtn.className = "sec";
          dlBtn.textContent = "Download";
          dlBtn.onclick = async () => {
            if (data.storageProvider === "GOOGLE_DRIVE" && data.driveFileId) {
              if (!driveAccessToken) {
                uploadMsg.textContent = "Click 'Reconnect Google Drive' at the top to download Drive files.";
                return;
              }
              dlBtn.textContent = "Downloading…";
              try {
                const resp = await fetch(
                  "https://www.googleapis.com/drive/v3/files/" + encodeURIComponent(data.driveFileId) + "?alt=media",
                  { headers: { Authorization: "Bearer " + driveAccessToken } }
                );
                if (!resp.ok) throw new Error("Drive download failed (" + resp.status + ")");
                const blob = await resp.blob();
                const link = document.createElement("a");
                link.href = URL.createObjectURL(blob);
                link.download = data.name || "vault_file";
                link.click();
              } catch (err) {
                uploadMsg.textContent = err.message;
              } finally {
                dlBtn.textContent = "Download";
              }
              return;
            }
            const link = document.createElement("a");
            if (data.contentBase64) {
              link.href = "data:" + (data.mimeType || "application/octet-stream") + ";base64," + data.contentBase64;
            } else {
              const blob = new Blob([data.noteText || ""], { type: "text/plain" });
              link.href = URL.createObjectURL(blob);
            }
            link.download = data.name || "vault_file";
            link.click();
          };

          row.appendChild(left);
          row.appendChild(dlBtn);
          fileList.appendChild(row);
        });
      });
    }

    signInBtn.onclick = async () => {
      try {
        await signInWithDriveScope();
      } catch (e) {
        statusText.textContent = "Open via localhost (run: python -m http.server 8080 in the folder with this file): " + e.message;
      }
    };

    reconnectDriveBtn.onclick = async () => {
      try {
        await signInWithDriveScope();
      } catch (e) {
        driveStatusText.textContent = "Drive authorization failed: " + e.message;
      }
    };

    signOutBtn.onclick = async () => {
      stopListeners();
      connectedDeviceId = null;
      driveAccessToken = null;
      await signOut(auth);
    };

    verifyPairBtn.onclick = async () => {
      const user = auth.currentUser;
      const enteredCode = (pairCodeInput.value || "").replace(/[^0-9]/g, "").slice(0, 6);
      if (!user) return;
      if (enteredCode.length !== 6) {
        verifyMsg.textContent = "Enter the 6-digit Pairing Code shown on your phone.";
        return;
      }
      verifyMsg.textContent = "Verifying pairing code with your phone…";
      try {
        const snap = await getDocs(collection(db, "users", user.uid, "devices"));
        let matchedDoc = null;
        snap.forEach((d) => {
          const data = d.data();
          if (data.status !== "REVOKED" && data.pairingCode === enteredCode) {
            if (!urlDeviceId || d.id === urlDeviceId) {
              matchedDoc = d;
            }
          }
        });
        if (!matchedDoc) {
          verifyMsg.textContent = "Code not found or revoked. Check the 6-digit code in SyncVault -> PC Bridge on your phone.";
          return;
        }
        const devData = matchedDoc.data();
        if (devData.status === "PENDING_PAIR") {
          await updateDoc(doc(db, "users", user.uid, "devices", matchedDoc.id), {
            status: "AWAITING_APPROVAL",
            lastSeenAt: serverTimestamp(),
            updatedAt: serverTimestamp()
          });
        }
        watchApprovedDevice(user.uid, matchedDoc.id);
      } catch (err) {
        verifyMsg.textContent = "Verification error: " + err.message;
      }
    };

    onAuthStateChanged(auth, async (user) => {
      stopListeners();
      connectedDeviceId = null;
      if (!user) {
        driveAccessToken = null;
        statusText.textContent = "Not signed in";
        connectionBadge.className = "badge warn";
        connectionBadge.textContent = "STEP 1: SIGN IN";
        signInBtn.classList.remove("hidden");
        signOutBtn.classList.add("hidden");
        verifyPanel.classList.add("hidden");
        vaultPanel.classList.add("hidden");
        updateDriveStatusUi();
        return;
      }
      const signedEmail = (user.email || "").toLowerCase();
      if (urlExpectedEmail && signedEmail && signedEmail !== urlExpectedEmail) {
        statusText.textContent = "Account mismatch! Signed in as " + signedEmail + " but phone uses " + urlExpectedEmail + ". Sign out and choose the same Google Account.";
        connectionBadge.className = "badge err";
        connectionBadge.textContent = "ACCOUNT MISMATCH";
        signInBtn.classList.add("hidden");
        signOutBtn.classList.remove("hidden");
        verifyPanel.classList.add("hidden");
        vaultPanel.classList.add("hidden");
        updateDriveStatusUi();
        return;
      }

      statusText.textContent = "Account verified: " + (user.email || user.uid);
      signInBtn.classList.add("hidden");
      signOutBtn.classList.remove("hidden");
      verifyPanel.classList.remove("hidden");
      connectionBadge.className = "badge warn";
      connectionBadge.textContent = "STEP 2: VERIFY CODE";
      updateDriveStatusUi();

      if (urlDeviceId) {
        watchApprovedDevice(user.uid, urlDeviceId);
      }
    });

    uploadBtn.onclick = async () => {
      const user = auth.currentUser;
      const input = document.getElementById("fileInput");
      if (!user || !connectedDeviceId || !input.files || !input.files[0]) {
        uploadMsg.textContent = "Choose a file first.";
        return;
      }
      const file = input.files[0];
      const folder = document.getElementById("folderSelect").value;
      const mime = file.type || "application/octet-stream";
      const cat = mime.includes("pdf") ? "PDF" : mime.startsWith("image/") ? "IMAGE" : "DOCUMENT";

      if (driveAccessToken) {
        if (file.size > 26214400) {
          uploadMsg.textContent = "File exceeds 25 MB PC Bridge upload limit.";
          return;
        }
        uploadMsg.textContent = "Uploading '" + file.name + "' to your Google Drive SyncVault folder…";
        try {
          const uploaded = await uploadToGoogleDrive(file, folder);
          const payload = {
            userId: user.uid,
            name: file.name.slice(0, 160),
            folder: folder,
            category: cat,
            mimeType: mime.slice(0, 120),
            sizeBytes: file.size,
            storageProvider: "GOOGLE_DRIVE",
            driveFileId: uploaded.id,
            sourceDeviceId: connectedDeviceId,
            sourceDeviceName: (deviceNameInput.value || "My PC").slice(0, 80),
            sourcePlatform: "PC",
            pinned: false,
            sensitive: true,
            createdAt: serverTimestamp(),
            updatedAt: serverTimestamp()
          };
          if (uploaded.webViewLink && uploaded.webViewLink.startsWith("https://")) {
            payload.driveWebViewLink = uploaded.webViewLink;
          }
          await addDoc(collection(db, "users", user.uid, "files"), payload);
          uploadMsg.textContent = "Uploaded '" + file.name + "' to your Google Drive! Access it anytime on your phone.";
          input.value = "";
        } catch (err) {
          uploadMsg.textContent = "Drive upload failed: " + err.message;
        }
        return;
      }

      if (file.size > 520000) {
        uploadMsg.textContent = "Click 'Reconnect Google Drive' at the top to upload files larger than 520 KB (up to 25 MB).";
        return;
      }
      const reader = new FileReader();
      reader.onload = async () => {
        const resultStr = String(reader.result || "");
        const base64 = resultStr.includes(",") ? resultStr.split(",")[1] : "";
        try {
          await addDoc(collection(db, "users", user.uid, "files"), {
            userId: user.uid,
            name: file.name.slice(0, 160),
            folder: folder,
            category: cat,
            mimeType: mime.slice(0, 120),
            sizeBytes: file.size,
            storageProvider: "FIRESTORE",
            contentBase64: base64,
            sourceDeviceId: connectedDeviceId,
            sourceDeviceName: (deviceNameInput.value || "My PC").slice(0, 80),
            sourcePlatform: "PC",
            pinned: false,
            sensitive: true,
            createdAt: serverTimestamp(),
            updatedAt: serverTimestamp()
          });
          uploadMsg.textContent = "Uploaded " + file.name + " to SyncVault! Open it anytime on your phone.";
          input.value = "";
        } catch (err) {
          uploadMsg.textContent = "Upload failed: " + err.message;
        }
      };
      reader.readAsDataURL(file);
    };
  </script>
</body>
</html>
        """.trimIndent()
    }
}
