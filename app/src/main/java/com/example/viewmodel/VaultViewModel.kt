package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AuditLog
import com.example.data.DevicePlatform
import com.example.data.FileCategory
import com.example.data.LinkedDevice
import com.example.data.SecurityConfig
import com.example.data.UiState
import com.example.data.VaultFile
import com.example.data.VaultRepository
import com.example.drive.DriveStorageQuota
import com.example.drive.GoogleDriveService
import com.example.security.TwoStepCrypto
import com.example.util.FileBridgeUtils
import com.example.util.PreparedUpload
import com.example.util.StagedLocalFile
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VaultNavTab {
    VAULT,
    DEVICES,
    SECURITY
}

sealed interface SensitiveAction {
    data class OpenFile(val file: VaultFile) : SensitiveAction
    data class SaveFile(val file: VaultFile) : SensitiveAction
    data class ShareFile(val file: VaultFile) : SensitiveAction
}

class VaultViewModel(
    private val repository: VaultRepository,
    val currentUserId: String,
    val currentDeviceId: String,
    val currentDeviceName: String
) : ViewModel() {

    val securityConfigState: StateFlow<UiState<SecurityConfig?>> =
        repository.observeSecurityConfig(currentUserId)
            .map<SecurityConfig?, UiState<SecurityConfig?>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing security config", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load security configuration"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val filesState: StateFlow<UiState<List<VaultFile>>> =
        repository.observeFiles(currentUserId)
            .map<List<VaultFile>, UiState<List<VaultFile>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing vault files", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load vault files"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val devicesState: StateFlow<UiState<List<LinkedDevice>>> =
        repository.observeDevices(currentUserId)
            .map<List<LinkedDevice>, UiState<List<LinkedDevice>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing linked devices", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load linked devices"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val auditLogsState: StateFlow<UiState<List<AuditLog>>> =
        repository.observeAuditLogs(currentUserId)
            .map<List<AuditLog>, UiState<List<AuditLog>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing audit logs", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load audit log"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    private val _sessionVerified = MutableStateFlow(false)
    val sessionVerified: StateFlow<Boolean> = _sessionVerified.asStateFlow()

    private val _selectedTab = MutableStateFlow(VaultNavTab.VAULT)
    val selectedTab: StateFlow<VaultNavTab> = _selectedTab.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFolder = MutableStateFlow("All")
    val selectedFolder: StateFlow<String> = _selectedFolder.asStateFlow()

    private val _selectedSourceFilter = MutableStateFlow("ALL")
    val selectedSourceFilter: StateFlow<String> = _selectedSourceFilter.asStateFlow()

    private val _lockoutSecondsRemaining = MutableStateFlow(0)
    val lockoutSecondsRemaining: StateFlow<Int> = _lockoutSecondsRemaining.asStateFlow()

    private val _verificationError = MutableStateFlow<String?>(null)
    val verificationError: StateFlow<String?> = _verificationError.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _pendingSensitiveAction = MutableStateFlow<SensitiveAction?>(null)
    val pendingSensitiveAction: StateFlow<SensitiveAction?> = _pendingSensitiveAction.asStateFlow()

    private val _approvedSensitiveAction = MutableStateFlow<SensitiveAction?>(null)
    val approvedSensitiveAction: StateFlow<SensitiveAction?> = _approvedSensitiveAction.asStateFlow()

    private val _driveAccessToken = MutableStateFlow<String?>(null)
    val driveAccessToken: StateFlow<String?> = _driveAccessToken.asStateFlow()

    private val _driveQuota = MutableStateFlow<DriveStorageQuota?>(null)
    val driveQuota: StateFlow<DriveStorageQuota?> = _driveQuota.asStateFlow()

    private val _driveConnected = MutableStateFlow(false)
    val driveConnected: StateFlow<Boolean> = _driveConnected.asStateFlow()

    private val _driveBusy = MutableStateFlow(false)
    val driveBusy: StateFlow<Boolean> = _driveBusy.asStateFlow()

    private val _batchUploadProgress = MutableStateFlow<String?>(null)
    val batchUploadProgress: StateFlow<String?> = _batchUploadProgress.asStateFlow()

    init {
        registerPhoneDevice()
    }

    private fun registerPhoneDevice() {
        viewModelScope.launch {
            repository.registerOrHeartbeatPhone(
                userId = currentUserId,
                deviceId = currentDeviceId,
                deviceName = currentDeviceName
            )
            repository.logAuditEvent(
                userId = currentUserId,
                eventType = "SIGN_IN",
                summary = "Authenticated Google session opened on $currentDeviceName",
                deviceName = currentDeviceName,
                severity = "INFO"
            )
        }
    }

    fun selectTab(tab: VaultNavTab) {
        _selectedTab.value = tab
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFolder(folder: String) {
        _selectedFolder.value = folder
    }

    fun selectSourceFilter(source: String) {
        _selectedSourceFilter.value = source
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun showMessage(message: String) {
        _statusBanner.value = message
    }

    fun onDriveAuthorized(accessToken: String, announce: Boolean = true) {
        _driveAccessToken.value = accessToken
        _driveConnected.value = true
        refreshDriveQuota(accessToken)
        if (announce) {
            _statusBanner.value = "Google Drive connected! Files now save privately in your SyncVault folder (15 GB free)."
            viewModelScope.launch {
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "SECURITY_UPDATE",
                    summary = "Connected personal Google Drive storage (SyncVault folder)",
                    deviceName = currentDeviceName,
                    severity = "SUCCESS"
                )
            }
        }
    }

    fun onDriveDisconnected() {
        _driveAccessToken.value = null
        _driveConnected.value = false
        _driveQuota.value = null
    }

    fun refreshDriveQuota(tokenOverride: String? = null) {
        val token = tokenOverride ?: _driveAccessToken.value ?: return
        viewModelScope.launch {
            GoogleDriveService.getStorageQuota(token)
                .onSuccess { quota -> _driveQuota.value = quota }
                .onFailure { err ->
                    Log.w(TAG, "Unable to fetch Google Drive quota: ${err.message}")
                    if (err.message?.contains("expired", ignoreCase = true) == true) {
                        _driveConnected.value = false
                        _driveAccessToken.value = null
                    }
                }
        }
    }

    suspend fun downloadDriveFileBytes(file: VaultFile, tokenOverride: String? = null): Result<ByteArray> {
        val token = tokenOverride ?: _driveAccessToken.value
            ?: return Result.failure(
                IllegalStateException("Connect Google Drive first to open this Drive-stored file.")
            )
        val fileId = file.driveFileId
            ?: return Result.failure(IllegalStateException("Missing Google Drive file reference."))
        _driveBusy.value = true
        return try {
            GoogleDriveService.downloadFile(token, fileId)
        } finally {
            _driveBusy.value = false
        }
    }

    fun lockVaultNow() {
        _sessionVerified.value = false
        _verificationError.value = null
    }

    fun onAppReturnedFromBackground() {
        val config = (securityConfigState.value as? UiState.Success)?.data ?: return
        if (config.requireEveryOpen) {
            _sessionVerified.value = false
            _verificationError.value = null
        }
    }

    fun setupTwoStepVerification(
        pin: String,
        enableTotp: Boolean,
        totpSecret: String?,
        requireEveryOpen: Boolean,
        requireOnSensitiveFile: Boolean
    ) {
        if (pin.length != 6 || !pin.all { it.isDigit() }) {
            _verificationError.value = "Enter a 6-digit numeric Security PIN."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _verificationError.value = null
            val (salt, hash) = withContext(Dispatchers.Default) {
                val s = TwoStepCrypto.generateSaltHex()
                val h = TwoStepCrypto.hashPin(pin, s)
                s to h
            }
            val result = repository.createSecurityConfig(
                userId = currentUserId,
                pinHash = hash,
                pinSalt = salt,
                totpEnabled = enableTotp,
                totpSecret = if (enableTotp) totpSecret else null,
                requireEveryOpen = requireEveryOpen,
                requireOnSensitiveFile = requireOnSensitiveFile
            )
            _isBusy.value = false
            result.onSuccess {
                _sessionVerified.value = true
                _statusBanner.value = "Two-Step Verification enabled! Your vault is now protected."
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "SECURITY_UPDATE",
                    summary = "Two-Step Verification configured (PIN${if (enableTotp) " + Authenticator" else ""})",
                    deviceName = currentDeviceName,
                    severity = "SUCCESS"
                )
            }.onFailure { err ->
                _verificationError.value = err.localizedMessage ?: "Failed to save security configuration."
            }
        }
    }

    fun verifySessionPin(pin: String, config: SecurityConfig) {
        if (_lockoutSecondsRemaining.value > 0) {
            _verificationError.value = "Too many wrong attempts. Wait ${_lockoutSecondsRemaining.value}s."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _verificationError.value = null
            val valid = withContext(Dispatchers.Default) {
                TwoStepCrypto.verifyPin(pin, config.pinSalt, config.pinHash)
            }
            _isBusy.value = false
            handleVerificationResult(valid, "PIN", config)
        }
    }

    fun verifySessionTotp(code: String, config: SecurityConfig) {
        if (_lockoutSecondsRemaining.value > 0) {
            _verificationError.value = "Too many wrong attempts. Wait ${_lockoutSecondsRemaining.value}s."
            return
        }
        val secret = config.totpSecret
        if (!config.totpEnabled || secret.isNullOrBlank()) {
            _verificationError.value = "Authenticator TOTP is not enabled."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _verificationError.value = null
            val valid = withContext(Dispatchers.Default) {
                TwoStepCrypto.verifyTotpCode(secret, code)
            }
            _isBusy.value = false
            handleVerificationResult(valid, "Authenticator Code", config)
        }
    }

    private suspend fun handleVerificationResult(
        valid: Boolean,
        methodLabel: String,
        config: SecurityConfig
    ) {
        if (valid) {
            _sessionVerified.value = true
            _verificationError.value = null
            if (config.failedAttempts > 0) {
                repository.updateSecurityPolicy(
                    userId = currentUserId,
                    failedAttempts = 0L
                )
            }
            repository.logAuditEvent(
                userId = currentUserId,
                eventType = "VERIFY_SUCCESS",
                summary = "2-Step Verification passed via $methodLabel",
                deviceName = currentDeviceName,
                severity = "SUCCESS"
            )
        } else {
            val nextFailures = (config.failedAttempts + 1L).coerceAtMost(100L)
            repository.updateSecurityPolicy(
                userId = currentUserId,
                failedAttempts = nextFailures
            )
            repository.logAuditEvent(
                userId = currentUserId,
                eventType = "VERIFY_FAILED",
                summary = "Failed 2-Step Verification ($methodLabel) attempt #$nextFailures",
                deviceName = currentDeviceName,
                severity = "WARNING"
            )
            if (nextFailures % 5L == 0L) {
                _verificationError.value = "5 failed attempts. Vault locked for 30 seconds."
                startLockoutCountdown(30)
            } else {
                val remaining = 5 - (nextFailures % 5L).toInt()
                _verificationError.value = "Incorrect $methodLabel. $remaining attempts left before cooldown."
            }
        }
    }

    private fun startLockoutCountdown(seconds: Int) {
        viewModelScope.launch {
            for (remaining in seconds downTo 0) {
                _lockoutSecondsRemaining.value = remaining
                if (remaining > 0) delay(1000L)
            }
            _verificationError.value = null
        }
    }

    fun requestSensitiveFileAction(action: SensitiveAction) {
        val config = (securityConfigState.value as? UiState.Success)?.data
        val targetFile = when (action) {
            is SensitiveAction.OpenFile -> action.file
            is SensitiveAction.SaveFile -> action.file
            is SensitiveAction.ShareFile -> action.file
        }
        if (targetFile.sensitive && config != null && config.requireOnSensitiveFile) {
            _verificationError.value = null
            _pendingSensitiveAction.value = action
        } else {
            _approvedSensitiveAction.value = action
            logFileAccess(targetFile)
        }
    }

    fun verifySensitiveFileChallenge(codeOrPin: String, useTotp: Boolean) {
        val config = (securityConfigState.value as? UiState.Success)?.data ?: return
        val action = _pendingSensitiveAction.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _verificationError.value = null
            val valid = withContext(Dispatchers.Default) {
                if (useTotp && !config.totpSecret.isNullOrBlank()) {
                    TwoStepCrypto.verifyTotpCode(config.totpSecret, codeOrPin)
                } else {
                    TwoStepCrypto.verifyPin(codeOrPin, config.pinSalt, config.pinHash)
                }
            }
            _isBusy.value = false
            if (valid) {
                _pendingSensitiveAction.value = null
                _approvedSensitiveAction.value = action
                val targetFile = when (action) {
                    is SensitiveAction.OpenFile -> action.file
                    is SensitiveAction.SaveFile -> action.file
                    is SensitiveAction.ShareFile -> action.file
                }
                logFileAccess(targetFile, verifiedSensitive = true)
            } else {
                _verificationError.value = "Invalid verification code. Access denied."
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "VERIFY_FAILED",
                    summary = "Failed sensitive file access verification",
                    deviceName = currentDeviceName,
                    severity = "WARNING"
                )
            }
        }
    }

    fun dismissSensitiveChallenge() {
        _pendingSensitiveAction.value = null
        _verificationError.value = null
    }

    fun consumeApprovedSensitiveAction() {
        _approvedSensitiveAction.value = null
    }

    private fun logFileAccess(file: VaultFile, verifiedSensitive: Boolean = false) {
        viewModelScope.launch {
            val tag = if (verifiedSensitive) " (2SV Verified)" else ""
            repository.logAuditEvent(
                userId = currentUserId,
                eventType = "FILE_ACCESS",
                summary = "Accessed '${file.name}'$tag",
                deviceName = currentDeviceName,
                severity = "INFO"
            )
        }
    }

    fun uploadPreparedFile(
        upload: PreparedUpload,
        folder: String,
        sensitive: Boolean,
        pinned: Boolean
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                if (upload.targetGoogleDrive && upload.rawBytes != null) {
                    val token = _driveAccessToken.value
                    if (token.isNullOrBlank()) {
                        _statusBanner.value = "Connect Google Drive first to upload this file."
                        return@launch
                    }
                    _driveBusy.value = true
                    val driveUpload = GoogleDriveService.uploadFile(
                        accessToken = token,
                        fileName = upload.name,
                        mimeType = upload.mimeType,
                        bytes = upload.rawBytes,
                        subfolderName = folder
                    )
                    _driveBusy.value = false
                    val driveResult = driveUpload.getOrElse { err ->
                        _statusBanner.value = err.localizedMessage ?: "Google Drive upload failed."
                        return@launch
                    }
                    val metaResult = repository.uploadVaultFile(
                        userId = currentUserId,
                        name = upload.name,
                        folder = folder,
                        category = upload.category,
                        mimeType = upload.mimeType,
                        sizeBytes = driveResult.sizeBytes,
                        contentBase64 = null,
                        noteText = null,
                        sourceDeviceId = currentDeviceId,
                        sourceDeviceName = currentDeviceName,
                        sourcePlatform = "PHONE",
                        pinned = pinned,
                        sensitive = sensitive,
                        storageProvider = "GOOGLE_DRIVE",
                        driveFileId = driveResult.fileId,
                        driveWebViewLink = driveResult.webViewLink
                    )
                    metaResult.onSuccess {
                        _statusBanner.value = "Saved '${upload.name}' to your Google Drive (SyncVault/$folder)."
                        refreshDriveQuota(token)
                        repository.logAuditEvent(
                            userId = currentUserId,
                            eventType = "FILE_UPLOAD",
                            summary = "Uploaded '${upload.name}' to Google Drive ($folder)",
                            deviceName = currentDeviceName,
                            severity = "SUCCESS"
                        )
                    }.onFailure { err ->
                        _statusBanner.value = err.localizedMessage ?: "Uploaded to Drive but failed to index in vault."
                    }
                    return@launch
                }

                val result = repository.uploadVaultFile(
                    userId = currentUserId,
                    name = upload.name,
                    folder = folder,
                    category = upload.category,
                    mimeType = upload.mimeType,
                    sizeBytes = upload.sizeBytes,
                    contentBase64 = upload.contentBase64,
                    noteText = upload.noteText,
                    sourceDeviceId = currentDeviceId,
                    sourceDeviceName = currentDeviceName,
                    sourcePlatform = "PHONE",
                    pinned = pinned,
                    sensitive = sensitive,
                    storageProvider = "FIRESTORE"
                )
                result.onSuccess {
                    _statusBanner.value = "Synced '${upload.name}' to your Cloud Vault."
                    repository.logAuditEvent(
                        userId = currentUserId,
                        eventType = "FILE_UPLOAD",
                        summary = "Uploaded '${upload.name}' to $folder",
                        deviceName = currentDeviceName,
                        severity = "SUCCESS"
                    )
                }.onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Upload failed."
                }
            } finally {
                _driveBusy.value = false
                _isBusy.value = false
            }
        }
    }

    /**
     * Reads and saves ONLY the files explicitly ticked by the user in SelectiveSaveSheet.
     * Unchecked files are never read or uploaded.
     */
    fun uploadSelectedBatch(
        context: Context,
        selectedFiles: List<StagedLocalFile>,
        totalLoadedCount: Int,
        folder: String,
        sensitive: Boolean,
        pinned: Boolean
    ) {
        if (selectedFiles.isEmpty()) {
            _statusBanner.value = "Tick at least 1 file to save."
            return
        }
        val appContext = context.applicationContext
        val untickedCount = (totalLoadedCount - selectedFiles.size).coerceAtLeast(0)

        viewModelScope.launch {
            _isBusy.value = true
            var savedCount = 0
            var skippedCount = 0
            val useDrive = _driveConnected.value
            val token = _driveAccessToken.value

            try {
                selectedFiles.forEachIndexed { idx, staged ->
                    _batchUploadProgress.value = "Saving ${idx + 1} of ${selectedFiles.size}: ${staged.name}"
                    val prepared = FileBridgeUtils.readPickedUri(
                        context = appContext,
                        uri = staged.uri,
                        useGoogleDrive = useDrive && !token.isNullOrBlank()
                    ).getOrElse {
                        skippedCount++
                        return@forEachIndexed
                    }

                    if (prepared.targetGoogleDrive && prepared.rawBytes != null && !token.isNullOrBlank()) {
                        _driveBusy.value = true
                        val driveResult = GoogleDriveService.uploadFile(
                            accessToken = token,
                            fileName = prepared.name,
                            mimeType = prepared.mimeType,
                            bytes = prepared.rawBytes,
                            subfolderName = folder
                        ).getOrElse {
                            _driveBusy.value = false
                            skippedCount++
                            return@forEachIndexed
                        }
                        _driveBusy.value = false

                        val indexed = repository.uploadVaultFile(
                            userId = currentUserId,
                            name = prepared.name,
                            folder = folder,
                            category = prepared.category,
                            mimeType = prepared.mimeType,
                            sizeBytes = driveResult.sizeBytes,
                            contentBase64 = null,
                            noteText = null,
                            sourceDeviceId = currentDeviceId,
                            sourceDeviceName = currentDeviceName,
                            sourcePlatform = "PHONE",
                            pinned = pinned,
                            sensitive = sensitive,
                            storageProvider = "GOOGLE_DRIVE",
                            driveFileId = driveResult.fileId,
                            driveWebViewLink = driveResult.webViewLink
                        )
                        if (indexed.isSuccess) savedCount++ else skippedCount++
                    } else {
                        val stored = repository.uploadVaultFile(
                            userId = currentUserId,
                            name = prepared.name,
                            folder = folder,
                            category = prepared.category,
                            mimeType = prepared.mimeType,
                            sizeBytes = prepared.sizeBytes,
                            contentBase64 = prepared.contentBase64,
                            noteText = prepared.noteText,
                            sourceDeviceId = currentDeviceId,
                            sourceDeviceName = currentDeviceName,
                            sourcePlatform = "PHONE",
                            pinned = pinned,
                            sensitive = sensitive,
                            storageProvider = "FIRESTORE"
                        )
                        if (stored.isSuccess) savedCount++ else skippedCount++
                    }
                }

                if (savedCount > 0) {
                    if (useDrive && !token.isNullOrBlank()) {
                        refreshDriveQuota(token)
                    }
                    repository.logAuditEvent(
                        userId = currentUserId,
                        eventType = "FILE_UPLOAD",
                        summary = "Saved $savedCount selected file(s) to $folder",
                        deviceName = currentDeviceName,
                        severity = "SUCCESS"
                    )
                }

                _statusBanner.value = buildString {
                    append("Saved ONLY $savedCount selected file(s) to $folder!")
                    if (untickedCount > 0) append(" ($untickedCount unticked not saved.)")
                    if (skippedCount > 0) append(" $skippedCount skipped (size/read error).")
                }
            } finally {
                _batchUploadProgress.value = null
                _driveBusy.value = false
                _isBusy.value = false
            }
        }
    }

    fun createQuickNote(
        title: String,
        content: String,
        folder: String,
        sensitive: Boolean
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            _statusBanner.value = "Enter a title for your secure note."
            return
        }
        val finalName = if (cleanTitle.endsWith(".txt", true)) cleanTitle else "$cleanTitle.txt"
        val bytes = content.toByteArray(Charsets.UTF_8)
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.uploadVaultFile(
                userId = currentUserId,
                name = finalName,
                folder = folder,
                category = FileCategory.NOTE,
                mimeType = "text/plain",
                sizeBytes = bytes.size.toLong(),
                contentBase64 = null,
                noteText = content,
                sourceDeviceId = currentDeviceId,
                sourceDeviceName = currentDeviceName,
                sourcePlatform = "PHONE",
                pinned = false,
                sensitive = sensitive
            )
            _isBusy.value = false
            result.onSuccess {
                _statusBanner.value = "Saved note '$finalName' to Cloud Vault."
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "FILE_UPLOAD",
                    summary = "Created note '$finalName' in $folder",
                    deviceName = currentDeviceName,
                    severity = "SUCCESS"
                )
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to save note."
            }
        }
    }

    fun toggleFilePinned(file: VaultFile) {
        viewModelScope.launch {
            repository.updateFileMetadata(
                userId = currentUserId,
                fileId = file.id,
                pinned = !file.pinned
            ).onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Unable to update pin state."
            }
        }
    }

    fun toggleFileSensitive(file: VaultFile) {
        viewModelScope.launch {
            val nextSensitive = !file.sensitive
            repository.updateFileMetadata(
                userId = currentUserId,
                fileId = file.id,
                sensitive = nextSensitive
            ).onSuccess {
                _statusBanner.value = if (nextSensitive) {
                    "2-Step Lock enabled on '${file.name}'."
                } else {
                    "2-Step Lock removed from '${file.name}'."
                }
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Unable to update lock state."
            }
        }
    }

    fun updateNoteContent(file: VaultFile, newName: String, newFolder: String, newContent: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val bytes = newContent.toByteArray(Charsets.UTF_8)
            val result = repository.updateFileMetadata(
                userId = currentUserId,
                fileId = file.id,
                name = newName,
                folder = newFolder,
                noteText = newContent,
                sizeBytes = bytes.size.toLong()
            )
            _isBusy.value = false
            result.onSuccess {
                _statusBanner.value = "Updated '$newName'."
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to update note."
            }
        }
    }

    fun deleteFile(file: VaultFile) {
        viewModelScope.launch {
            if (file.storedInGoogleDrive()) {
                val token = _driveAccessToken.value
                val driveId = file.driveFileId
                if (!token.isNullOrBlank() && !driveId.isNullOrBlank()) {
                    GoogleDriveService.deleteFile(token, driveId)
                        .onFailure { err ->
                            Log.w(TAG, "Drive delete warning for $driveId: ${err.message}")
                        }
                }
            }
            repository.deleteVaultFile(currentUserId, file.id)
                .onSuccess {
                    _statusBanner.value = if (file.storedInGoogleDrive()) {
                        "Deleted '${file.name}' from SyncVault & Google Drive."
                    } else {
                        "Deleted '${file.name}' from Cloud Vault."
                    }
                    refreshDriveQuota()
                    repository.logAuditEvent(
                        userId = currentUserId,
                        eventType = "FILE_DELETE",
                        summary = "Deleted '${file.name}'",
                        deviceName = currentDeviceName,
                        severity = "WARNING"
                    )
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Failed to delete file."
                }
        }
    }

    fun createPcPairing(pcName: String, platform: DevicePlatform) {
        viewModelScope.launch {
            _isBusy.value = true
            val code = TwoStepCrypto.generatePairingCode()
            val result = repository.createPcPairing(
                userId = currentUserId,
                pcName = pcName,
                platform = platform,
                pairingCode = code
            )
            _isBusy.value = false
            result.onSuccess {
                _statusBanner.value = "PC '$pcName' paired with code $code. Copy or share the Chrome link to connect!"
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "DEVICE_LINKED",
                    summary = "Created pairing for '$pcName' (${platform.label})",
                    deviceName = currentDeviceName,
                    severity = "SUCCESS"
                )
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Could not create PC pairing."
            }
        }
    }

    fun approveDevice(device: LinkedDevice) {
        viewModelScope.launch {
            repository.approveDevice(currentUserId, device.id)
                .onSuccess {
                    _statusBanner.value = "Approved '${device.name}' as a trusted device."
                    repository.logAuditEvent(
                        userId = currentUserId,
                        eventType = "DEVICE_LINKED",
                        summary = "Approved trusted device '${device.name}'",
                        deviceName = currentDeviceName,
                        severity = "SUCCESS"
                    )
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Failed to approve device."
                }
        }
    }

    fun revokeDevice(device: LinkedDevice) {
        viewModelScope.launch {
            repository.revokeDevice(currentUserId, device.id)
                .onSuccess {
                    _statusBanner.value = "Revoked access for '${device.name}'."
                    repository.logAuditEvent(
                        userId = currentUserId,
                        eventType = "DEVICE_REVOKED",
                        summary = "Revoked device '${device.name}'",
                        deviceName = currentDeviceName,
                        severity = "WARNING"
                    )
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Failed to revoke device."
                }
        }
    }

    fun deleteDeviceRecord(device: LinkedDevice) {
        viewModelScope.launch {
            repository.deleteDevice(currentUserId, device.id)
                .onSuccess {
                    _statusBanner.value = "Removed '${device.name}' from device list."
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Failed to remove device."
                }
        }
    }

    fun updateSecurityToggles(requireEveryOpen: Boolean, requireOnSensitiveFile: Boolean) {
        viewModelScope.launch {
            repository.updateSecurityPolicy(
                userId = currentUserId,
                requireEveryOpen = requireEveryOpen,
                requireOnSensitiveFile = requireOnSensitiveFile
            ).onSuccess {
                _statusBanner.value = "Updated Two-Step Verification policy."
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "SECURITY_UPDATE",
                    summary = "Updated 2SV policy (Every Open: $requireEveryOpen, Sensitive Files: $requireOnSensitiveFile)",
                    deviceName = currentDeviceName,
                    severity = "INFO"
                )
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to update security policy."
            }
        }
    }

    fun updateTotpSetting(enable: Boolean, newSecret: String? = null) {
        viewModelScope.launch {
            val secret = if (enable) newSecret ?: TwoStepCrypto.generateTotpSecret() else null
            repository.updateSecurityPolicy(
                userId = currentUserId,
                totpEnabled = enable,
                totpSecret = secret
            ).onSuccess {
                _statusBanner.value = if (enable) "Authenticator TOTP enabled." else "Authenticator TOTP disabled."
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "SECURITY_UPDATE",
                    summary = if (enable) "Enabled TOTP Authenticator 2SV" else "Disabled TOTP Authenticator 2SV",
                    deviceName = currentDeviceName,
                    severity = "INFO"
                )
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to update Authenticator setting."
            }
        }
    }

    fun changeSecurityPin(currentPin: String, newPin: String, config: SecurityConfig) {
        if (newPin.length != 6 || !newPin.all { it.isDigit() }) {
            _statusBanner.value = "New PIN must be 6 digits."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val verified = withContext(Dispatchers.Default) {
                TwoStepCrypto.verifyPin(currentPin, config.pinSalt, config.pinHash)
            }
            if (!verified) {
                _isBusy.value = false
                _statusBanner.value = "Current PIN is incorrect."
                return@launch
            }
            val (salt, hash) = withContext(Dispatchers.Default) {
                val s = TwoStepCrypto.generateSaltHex()
                s to TwoStepCrypto.hashPin(newPin, s)
            }
            val result = repository.updateSecurityPolicy(
                userId = currentUserId,
                pinHash = hash,
                pinSalt = salt,
                failedAttempts = 0L
            )
            _isBusy.value = false
            result.onSuccess {
                _statusBanner.value = "6-Digit Security PIN changed successfully."
                repository.logAuditEvent(
                    userId = currentUserId,
                    eventType = "SECURITY_UPDATE",
                    summary = "Changed 6-digit Security PIN",
                    deviceName = currentDeviceName,
                    severity = "SUCCESS"
                )
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to update PIN."
            }
        }
    }

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    companion object {
        private const val TAG = "VaultViewModel"
        private const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
