package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class VaultRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing SyncVault.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in account changed; refusing cross-user operation." }
        }
        return uid
    }

    private fun securityConfigRef(uid: String) =
        db.collection("users").document(uid).collection("security").document("config")

    private fun filesCollection(uid: String) =
        db.collection("users").document(uid).collection("files")

    private fun devicesCollection(uid: String) =
        db.collection("users").document(uid).collection("devices")

    private fun auditLogsCollection(uid: String) =
        db.collection("users").document(uid).collection("auditLogs")

    fun observeSecurityConfig(userId: String): Flow<SecurityConfig?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/security/config"
        emitAll(
            securityConfigRef(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            SecurityConfig::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeFiles(userId: String): Flow<List<VaultFile>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/files"
        emitAll(
            filesCollection(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        VaultFile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<VaultFile> { it.pinned }
                            .thenByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeDevices(userId: String): Flow<List<LinkedDevice>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/devices"
        emitAll(
            devicesCollection(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        LinkedDevice::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.lastSeenAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeAuditLogs(userId: String): Flow<List<AuditLog>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/auditLogs"
        emitAll(
            auditLogsCollection(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AuditLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                        .take(50)
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    suspend fun createSecurityConfig(
        userId: String,
        pinHash: String,
        pinSalt: String,
        totpEnabled: Boolean,
        totpSecret: String?,
        requireEveryOpen: Boolean,
        requireOnSensitiveFile: Boolean
    ): Result<Unit> {
        val path = "users/$userId/security/config"
        return try {
            val uid = requireUserId(userId)
            require(pinHash.length == 64) { "Invalid PIN hash length" }
            require(pinSalt.length == 32) { "Invalid PIN salt length" }
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "pinHash" to pinHash,
                "pinSalt" to pinSalt,
                "totpEnabled" to totpEnabled,
                "totpSecret" to totpSecret?.take(64),
                "requireEveryOpen" to requireEveryOpen,
                "requireOnSensitiveFile" to requireOnSensitiveFile,
                "failedAttempts" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            securityConfigRef(uid).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSecurityPolicy(
        userId: String,
        pinHash: String? = null,
        pinSalt: String? = null,
        totpEnabled: Boolean? = null,
        totpSecret: String? = null,
        requireEveryOpen: Boolean? = null,
        requireOnSensitiveFile: Boolean? = null,
        failedAttempts: Long? = null
    ): Result<Unit> {
        val path = "users/$userId/security/config"
        return try {
            val uid = requireUserId(userId)
            val updates = mutableMapOf<String, Any?>(
                "pinHash" to pinHash,
                "pinSalt" to pinSalt,
                "totpEnabled" to totpEnabled,
                "totpSecret" to totpSecret?.take(64),
                "requireEveryOpen" to requireEveryOpen,
                "requireOnSensitiveFile" to requireOnSensitiveFile,
                "failedAttempts" to failedAttempts?.coerceIn(0L, 100L),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            securityConfigRef(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun uploadVaultFile(
        userId: String,
        name: String,
        folder: String,
        category: FileCategory,
        mimeType: String,
        sizeBytes: Long,
        contentBase64: String?,
        noteText: String?,
        sourceDeviceId: String,
        sourceDeviceName: String,
        sourcePlatform: String,
        pinned: Boolean,
        sensitive: Boolean,
        storageProvider: String = "FIRESTORE",
        driveFileId: String? = null,
        driveWebViewLink: String? = null
    ): Result<String> {
        var docPath = "users/$userId/files"
        return try {
            val uid = requireUserId(userId)
            val cleanName = name.trim().take(160)
            require(cleanName.isNotEmpty()) { "File name cannot be empty." }
            val resolvedProvider = if (storageProvider == "GOOGLE_DRIVE") "GOOGLE_DRIVE" else "FIRESTORE"
            if (resolvedProvider == "GOOGLE_DRIVE") {
                require(sizeBytes in 0L..104_857_600L) {
                    "File exceeds the 100 MB Google Drive vault limit."
                }
                require(!driveFileId.isNullOrBlank()) {
                    "Google Drive file ID is required for Drive-backed files."
                }
            } else {
                require(sizeBytes in 0L..550_000L) {
                    "File exceeds the 540 KB instant cloud vault limit. Connect Google Drive for up to 25 MB per file."
                }
            }
            if (contentBase64 != null) {
                require(contentBase64.length <= 750_000) {
                    "Encoded payload exceeds vault document limit."
                }
            }
            if (noteText != null) {
                require(noteText.length <= 100_000) {
                    "Note text exceeds maximum length."
                }
            }
            val safeDriveLink = driveWebViewLink?.trim()
                ?.takeIf { it.startsWith("https://") && it.length <= 500 }
            val docRef = filesCollection(uid).document()
            docPath = docRef.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "name" to cleanName,
                "folder" to folder.trim().ifEmpty { "Personal" }.take(60),
                "category" to category.name,
                "mimeType" to mimeType.trim().ifEmpty { "application/octet-stream" }.take(120),
                "sizeBytes" to sizeBytes,
                "storageProvider" to resolvedProvider,
                "driveFileId" to driveFileId?.trim()?.take(128)?.takeIf { it.isNotEmpty() },
                "driveWebViewLink" to safeDriveLink,
                "contentBase64" to contentBase64,
                "noteText" to noteText,
                "sourceDeviceId" to sourceDeviceId.trim().ifEmpty { "android_device" }.take(128),
                "sourceDeviceName" to sourceDeviceName.trim().ifEmpty { "Android Phone" }.take(80),
                "sourcePlatform" to if (sourcePlatform in listOf("PHONE", "PC", "WEB")) sourcePlatform else "PHONE",
                "pinned" to pinned,
                "sensitive" to sensitive,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateFileMetadata(
        userId: String,
        fileId: String,
        name: String? = null,
        folder: String? = null,
        pinned: Boolean? = null,
        sensitive: Boolean? = null,
        noteText: String? = null,
        sizeBytes: Long? = null
    ): Result<Unit> {
        val docPath = "users/$userId/files/$fileId"
        return try {
            val uid = requireUserId(userId)
            require(fileId.isNotBlank()) { "File ID cannot be blank" }
            val updates = mapOf<String, Any?>(
                "name" to name?.trim()?.take(160)?.takeIf { it.isNotEmpty() },
                "folder" to folder?.trim()?.take(60)?.takeIf { it.isNotEmpty() },
                "pinned" to pinned,
                "sensitive" to sensitive,
                "noteText" to noteText?.take(100_000),
                "sizeBytes" to sizeBytes?.coerceIn(0L, 550_000L),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            filesCollection(uid).document(fileId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteVaultFile(userId: String, fileId: String): Result<Unit> {
        val docPath = "users/$userId/files/$fileId"
        return try {
            val uid = requireUserId(userId)
            require(fileId.isNotBlank()) { "File ID cannot be blank" }
            filesCollection(uid).document(fileId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun registerOrHeartbeatPhone(
        userId: String,
        deviceId: String,
        deviceName: String
    ): Result<Unit> {
        val sanitizedId = deviceId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
        val docPath = "users/$userId/devices/$sanitizedId"
        return try {
            val uid = requireUserId(userId)
            val docRef = devicesCollection(uid).document(sanitizedId)
            val existing = docRef.get().await()
            if (existing.exists()) {
                val status = existing.getString("status") ?: DeviceStatus.ACTIVE.name
                if (status != DeviceStatus.REVOKED.name) {
                    docRef.update(
                        mapOf(
                            "name" to deviceName.trim().ifEmpty { "Android Phone" }.take(80),
                            "status" to DeviceStatus.ACTIVE.name,
                            "trusted" to true,
                            "lastSeenAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "name" to deviceName.trim().ifEmpty { "Android Phone" }.take(80),
                        "platform" to DevicePlatform.PHONE.name,
                        "status" to DeviceStatus.ACTIVE.name,
                        "trusted" to true,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createPcPairing(
        userId: String,
        pcName: String,
        platform: DevicePlatform,
        pairingCode: String
    ): Result<String> {
        var docPath = "users/$userId/devices"
        return try {
            val uid = requireUserId(userId)
            val cleanName = pcName.trim().take(80)
            require(cleanName.isNotEmpty()) { "Enter a name for your PC or laptop." }
            val docRef = devicesCollection(uid).document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "name" to cleanName,
                    "platform" to platform.name,
                    "status" to DeviceStatus.PENDING_PAIR.name,
                    "pairingCode" to pairingCode.take(12),
                    "trusted" to false,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun approveDevice(userId: String, deviceId: String): Result<Unit> {
        val docPath = "users/$userId/devices/$deviceId"
        return try {
            val uid = requireUserId(userId)
            devicesCollection(uid).document(deviceId).update(
                mapOf(
                    "status" to DeviceStatus.ACTIVE.name,
                    "trusted" to true,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun revokeDevice(userId: String, deviceId: String): Result<Unit> {
        val docPath = "users/$userId/devices/$deviceId"
        return try {
            val uid = requireUserId(userId)
            devicesCollection(uid).document(deviceId).update(
                mapOf(
                    "status" to DeviceStatus.REVOKED.name,
                    "trusted" to false,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteDevice(userId: String, deviceId: String): Result<Unit> {
        val docPath = "users/$userId/devices/$deviceId"
        return try {
            val uid = requireUserId(userId)
            devicesCollection(uid).document(deviceId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun logAuditEvent(
        userId: String,
        eventType: String,
        summary: String,
        deviceName: String,
        severity: String
    ): Result<Unit> {
        var docPath = "users/$userId/auditLogs"
        return try {
            val uid = requireUserId(userId)
            val docRef = auditLogsCollection(uid).document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "eventType" to eventType,
                    "summary" to summary.trim().take(200),
                    "deviceName" to deviceName.trim().ifEmpty { "Android Phone" }.take(80),
                    "severity" to severity,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    private fun logStreamErrorIfActive(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }
}
