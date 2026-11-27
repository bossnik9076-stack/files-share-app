package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class FileCategory(val label: String) {
    PDF("PDF"),
    IMAGE("Photo"),
    DOCUMENT("Doc"),
    NOTE("Note"),
    OTHER("File");

    companion object {
        fun fromRaw(raw: String?): FileCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
    }
}

enum class DevicePlatform(val label: String) {
    PHONE("Phone"),
    WINDOWS("Windows PC"),
    MAC("MacBook"),
    LINUX("Linux PC"),
    WEB("Web Browser");

    companion object {
        fun fromRaw(raw: String?): DevicePlatform =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: WEB
    }
}

enum class DeviceStatus(val label: String) {
    ACTIVE("Connected"),
    PENDING_PAIR("Awaiting PC"),
    AWAITING_APPROVAL("Approve on Phone"),
    REVOKED("Revoked");

    companion object {
        fun fromRaw(raw: String?): DeviceStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING_PAIR
    }
}

@Keep
@IgnoreExtraProperties
data class SecurityConfig(
    @DocumentId val id: String = "",
    val userId: String = "",
    val pinHash: String = "",
    val pinSalt: String = "",
    val totpEnabled: Boolean = false,
    val totpSecret: String? = null,
    val requireEveryOpen: Boolean = true,
    val requireOnSensitiveFile: Boolean = true,
    val failedAttempts: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class VaultFile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val folder: String = "Personal",
    val category: String = FileCategory.OTHER.name,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val storageProvider: String = "FIRESTORE",
    val driveFileId: String? = null,
    val driveWebViewLink: String? = null,
    val contentBase64: String? = null,
    val noteText: String? = null,
    val sourceDeviceId: String = "",
    val sourceDeviceName: String = "",
    val sourcePlatform: String = "PHONE",
    val pinned: Boolean = false,
    val sensitive: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedCategory(): FileCategory = FileCategory.fromRaw(category)
    fun storedInGoogleDrive(): Boolean =
        storageProvider == "GOOGLE_DRIVE" && !driveFileId.isNullOrBlank()
}

@Keep
@IgnoreExtraProperties
data class LinkedDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val platform: String = DevicePlatform.WINDOWS.name,
    val status: String = DeviceStatus.PENDING_PAIR.name,
    val pairingCode: String? = null,
    val trusted: Boolean = false,
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedPlatform(): DevicePlatform = DevicePlatform.fromRaw(platform)
    fun parsedStatus(): DeviceStatus = DeviceStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class AuditLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val eventType: String = "SIGN_IN",
    val summary: String = "",
    val deviceName: String = "",
    val severity: String = "INFO",
    @ServerTimestamp val createdAt: Timestamp? = null
)

object VaultFolders {
    val defaultFolders = listOf(
        "All",
        "SSC GD Docs",
        "ID Cards",
        "PC Sync",
        "Personal",
        "Notes"
    )
    val uploadFolders = listOf(
        "SSC GD Docs",
        "ID Cards",
        "PC Sync",
        "Personal",
        "Notes"
    )
}
