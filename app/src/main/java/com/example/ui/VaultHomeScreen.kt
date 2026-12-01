package com.example.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.DeviceStatus
import com.example.data.SecurityConfig
import com.example.data.UiState
import com.example.data.VaultFile
import com.example.drive.DriveAuthManager
import com.example.drive.DriveAuthOutcome
import com.example.util.FileBridgeUtils
import com.example.util.PreparedUpload
import com.example.util.StagedLocalFile
import com.example.viewmodel.SensitiveAction
import com.example.viewmodel.VaultNavTab
import com.example.viewmodel.VaultViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultHomeScreen(
    viewModel: VaultViewModel,
    userEmail: String,
    userDisplayName: String,
    securityConfig: SecurityConfig?,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val filesState by viewModel.filesState.collectAsStateWithLifecycle()
    val devicesState by viewModel.devicesState.collectAsStateWithLifecycle()
    val auditLogsState by viewModel.auditLogsState.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedFolder by viewModel.selectedFolder.collectAsStateWithLifecycle()
    val selectedSourceFilter by viewModel.selectedSourceFilter.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val pendingSensitiveAction by viewModel.pendingSensitiveAction.collectAsStateWithLifecycle()
    val approvedSensitiveAction by viewModel.approvedSensitiveAction.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val driveBusy by viewModel.driveBusy.collectAsStateWithLifecycle()
    val driveConnected by viewModel.driveConnected.collectAsStateWithLifecycle()
    val driveQuota by viewModel.driveQuota.collectAsStateWithLifecycle()
    val batchUploadProgress by viewModel.batchUploadProgress.collectAsStateWithLifecycle()
    val verificationError by viewModel.verificationError.collectAsStateWithLifecycle()

    var showFabMenu by remember { mutableStateOf(false) }
    var pendingUpload by remember { mutableStateOf<PreparedUpload?>(null) }
    var stagedBatchTitle by remember { mutableStateOf("Select Files to Save") }
    var stagedBatchFiles by remember { mutableStateOf<List<StagedLocalFile>>(emptyList()) }
    var stagedDefaultChecked by remember { mutableStateOf(false) }
    var isScanningFolder by remember { mutableStateOf(false) }
    var showCreateNoteDialog by remember { mutableStateOf(false) }
    var filePendingSave by remember { mutableStateOf<VaultFile?>(null) }

    val totalUsedBytes = remember(filesState) {
        (filesState as? UiState.Success)?.data?.sumOf { it.sizeBytes } ?: 0L
    }
    val pendingApprovalCount = remember(devicesState) {
        (devicesState as? UiState.Success)?.data?.count { it.parsedStatus() == DeviceStatus.AWAITING_APPROVAL } ?: 0
    }

    // Google Drive OAuth consent launcher (least-privilege drive.file scope)
    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        if (activityResult.resultCode == Activity.RESULT_OK) {
            DriveAuthManager.parseConsentResult(context, activityResult.data)
                .onSuccess { token -> viewModel.onDriveAuthorized(token, announce = true) }
                .onFailure { err ->
                    viewModel.showMessage(err.localizedMessage ?: "Google Drive authorization was not completed.")
                }
        } else {
            viewModel.showMessage("Google Drive connection cancelled.")
        }
    }

    val connectGoogleDrive: () -> Unit = {
        scope.launch {
            when (val outcome = DriveAuthManager.requestDriveAuthorization(context)) {
                is DriveAuthOutcome.Authorized -> {
                    viewModel.onDriveAuthorized(outcome.accessToken, announce = true)
                }
                is DriveAuthOutcome.NeedsConsent -> {
                    try {
                        val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                        driveConsentLauncher.launch(req)
                    } catch (e: Exception) {
                        viewModel.showMessage(e.localizedMessage ?: "Unable to open Google Drive permission screen.")
                    }
                }
                is DriveAuthOutcome.Error -> {
                    viewModel.showMessage(outcome.message)
                }
            }
        }
    }

    // Silently restore Google Drive token if user previously granted drive.file permission
    LaunchedEffect(Unit) {
        val outcome = DriveAuthManager.requestDriveAuthorization(context)
        if (outcome is DriveAuthOutcome.Authorized) {
            viewModel.onDriveAuthorized(outcome.accessToken, announce = false)
        }
    }

    // Return to Vault tab on system back press from secondary tabs
    BackHandler(enabled = selectedTab != VaultNavTab.VAULT) {
        viewModel.selectTab(VaultNavTab.VAULT)
    }

    // Zero-permission SAF Folder Browser: loads folder list locally with ALL files UNCHECKED
    val openFolderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                isScanningFolder = true
                val scanned = FileBridgeUtils.scanDocumentTree(context, treeUri)
                isScanningFolder = false
                if (scanned.isEmpty()) {
                    viewModel.showMessage("No files found in the selected folder.")
                } else {
                    stagedBatchTitle = "Folder Files (${scanned.size}) — Tick What to Save"
                    stagedDefaultChecked = false
                    stagedBatchFiles = scanned
                }
            }
        }
    }

    // Zero-permission SAF multi-document picker
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                if (uris.size == 1) {
                    FileBridgeUtils.readPickedUri(context, uris.first(), useGoogleDrive = driveConnected)
                        .onSuccess { prepared -> pendingUpload = prepared }
                        .onFailure { err -> viewModel.showMessage(err.localizedMessage ?: "Unable to read file.") }
                } else {
                    val inspected = FileBridgeUtils.inspectPickedUris(context, uris)
                    if (inspected.isNotEmpty()) {
                        stagedBatchTitle = "Confirm Selected Files (${inspected.size})"
                        stagedDefaultChecked = true
                        stagedBatchFiles = inspected
                    }
                }
            }
        }
    }

    // Zero-permission Android Multi-Photo Picker
    val pickPhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                if (uris.size == 1) {
                    FileBridgeUtils.readPickedUri(context, uris.first(), useGoogleDrive = driveConnected)
                        .onSuccess { prepared -> pendingUpload = prepared }
                        .onFailure { err -> viewModel.showMessage(err.localizedMessage ?: "Unable to read photo.") }
                } else {
                    val inspected = FileBridgeUtils.inspectPickedUris(context, uris)
                    if (inspected.isNotEmpty()) {
                        stagedBatchTitle = "Confirm Selected Photos (${inspected.size})"
                        stagedDefaultChecked = true
                        stagedBatchFiles = inspected
                    }
                }
            }
        }
    }

    // Zero-permission SAF Save-To-Phone launcher
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fileToSave = filePendingSave
        filePendingSave = null
        if (uri != null && fileToSave != null) {
            scope.launch {
                val writeResult = if (fileToSave.storedInGoogleDrive()) {
                    viewModel.downloadDriveFileBytes(fileToSave).fold(
                        onSuccess = { bytes -> FileBridgeUtils.writeBytesToUri(context, bytes, uri) },
                        onFailure = { err -> Result.failure(err) }
                    )
                } else {
                    FileBridgeUtils.writeVaultFileToUri(context, fileToSave, uri)
                }
                writeResult
                    .onSuccess { viewModel.showMessage("Saved '${fileToSave.name}' to your device.") }
                    .onFailure { err -> viewModel.showMessage(err.localizedMessage ?: "Failed to save file.") }
            }
        }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    // Execute approved file Open/Save/Share action after optional 2SV challenge passes
    LaunchedEffect(approvedSensitiveAction) {
        val action = approvedSensitiveAction ?: return@LaunchedEffect
        viewModel.consumeApprovedSensitiveAction()

        suspend fun resolveToCacheFile(file: VaultFile) = if (file.storedInGoogleDrive()) {
            viewModel.downloadDriveFileBytes(file).fold(
                onSuccess = { bytes -> FileBridgeUtils.exportBytesToCacheFile(context, file.name, bytes) },
                onFailure = { err -> Result.failure(err) }
            )
        } else {
            FileBridgeUtils.exportToCacheFile(context, file)
        }

        when (action) {
            is SensitiveAction.OpenFile -> {
                if (action.file.storedInGoogleDrive() && !driveConnected) {
                    viewModel.showMessage("Connect Google Drive to open this Drive-stored file.")
                    connectGoogleDrive()
                    return@LaunchedEffect
                }
                resolveToCacheFile(action.file)
                    .onSuccess { exported ->
                        try {
                            val intent = FileBridgeUtils.createOpenIntent(context, exported, action.file.mimeType)
                            context.startActivity(intent)
                        } catch (_: ActivityNotFoundException) {
                            val fallbackShare = FileBridgeUtils.createShareIntent(
                                context,
                                exported,
                                action.file.mimeType,
                                action.file.name
                            )
                            context.startActivity(fallbackShare)
                        }
                    }
                    .onFailure { err ->
                        viewModel.showMessage(err.localizedMessage ?: "Could not open file.")
                    }
            }

            is SensitiveAction.ShareFile -> {
                if (action.file.storedInGoogleDrive() && !driveConnected) {
                    viewModel.showMessage("Connect Google Drive to share this Drive-stored file.")
                    connectGoogleDrive()
                    return@LaunchedEffect
                }
                resolveToCacheFile(action.file)
                    .onSuccess { exported ->
                        val intent = FileBridgeUtils.createShareIntent(
                            context,
                            exported,
                            action.file.mimeType,
                            action.file.name
                        )
                        context.startActivity(intent)
                    }
                    .onFailure { err ->
                        viewModel.showMessage(err.localizedMessage ?: "Could not share file.")
                    }
            }

            is SensitiveAction.SaveFile -> {
                if (action.file.storedInGoogleDrive() && !driveConnected) {
                    viewModel.showMessage("Connect Google Drive to save this Drive-stored file.")
                    connectGoogleDrive()
                    return@LaunchedEffect
                }
                filePendingSave = action.file
                createDocumentLauncher.launch(action.file.name)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        val navItems = listOf(
            Triple(VaultNavTab.VAULT, stringResource(R.string.nav_vault), Icons.Filled.FolderShared to Icons.Outlined.FolderShared),
            Triple(VaultNavTab.DEVICES, stringResource(R.string.nav_devices), Icons.Filled.Devices to Icons.Outlined.Devices),
            Triple(VaultNavTab.SECURITY, stringResource(R.string.nav_security), Icons.Filled.Security to Icons.Outlined.Security)
        )

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = when (selectedTab) {
                                    VaultNavTab.VAULT -> stringResource(R.string.app_name)
                                    VaultNavTab.DEVICES -> "PC & Phone Bridge"
                                    VaultNavTab.SECURITY -> "Security & 2SV"
                                },
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.lockVaultNow() },
                            modifier = Modifier.testTag("top_lock_vault_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.cd_lock_vault),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        navItems.forEach { (tab, label, icons) ->
                            val selected = selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (selectedTab == VaultNavTab.VAULT) {
                    Box {
                        ExtendedFloatingActionButton(
                            onClick = { showFabMenu = true },
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = stringResource(R.string.cd_upload_fab)
                                )
                            },
                            text = { Text("Add to Vault") },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.testTag("vault_add_fab")
                        )
                        DropdownMenu(
                            expanded = showFabMenu,
                            onDismissRequest = { showFabMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Load Folder (Tick & Save)") },
                                leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null) },
                                onClick = {
                                    showFabMenu = false
                                    openFolderTreeLauncher.launch(null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.upload_file)) },
                                leadingIcon = { Icon(Icons.Filled.UploadFile, contentDescription = null) },
                                onClick = {
                                    showFabMenu = false
                                    openDocumentLauncher.launch(arrayOf("*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.upload_photo)) },
                                leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                                onClick = {
                                    showFabMenu = false
                                    pickPhotoLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.new_note)) },
                                leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                                onClick = {
                                    showFabMenu = false
                                    showCreateNoteDialog = true
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(Modifier.size(12.dp))
                        navItems.forEach { (tab, label, icons) ->
                            val selected = selectedTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    if (isBusy || driveBusy || isScanningFolder) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    val activeProgressText = when {
                        isScanningFolder -> "Loading folder file list locally (nothing is uploaded yet)…"
                        batchUploadProgress != null -> batchUploadProgress
                        else -> null
                    }
                    if (activeProgressText != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = activeProgressText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (pendingApprovalCount > 0 && selectedTab != VaultNavTab.DEVICES) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.selectTab(VaultNavTab.DEVICES) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.NotificationsActive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "$pendingApprovalCount PC waiting for your approval — Tap to verify",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        when (selectedTab) {
                            VaultNavTab.VAULT -> VaultTab(
                                filesState = filesState,
                                searchQuery = searchQuery,
                                selectedFolder = selectedFolder,
                                selectedSourceFilter = selectedSourceFilter,
                                driveConnected = driveConnected,
                                driveQuota = driveQuota,
                                onConnectGoogleDrive = connectGoogleDrive,
                                onSearchChange = viewModel::updateSearchQuery,
                                onSelectFolder = viewModel::selectFolder,
                                onSelectSourceFilter = viewModel::selectSourceFilter,
                                onBrowseFolder = { openFolderTreeLauncher.launch(null) },
                                onPickDocument = { openDocumentLauncher.launch(arrayOf("*/*")) },
                                onPickPhoto = {
                                    pickPhotoLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onCreateNoteClick = { showCreateNoteDialog = true },
                                onOpenFile = { viewModel.requestSensitiveFileAction(SensitiveAction.OpenFile(it)) },
                                onSaveFile = { viewModel.requestSensitiveFileAction(SensitiveAction.SaveFile(it)) },
                                onShareFile = { viewModel.requestSensitiveFileAction(SensitiveAction.ShareFile(it)) },
                                onTogglePin = viewModel::toggleFilePinned,
                                onToggleSensitive = viewModel::toggleFileSensitive,
                                onUpdateNote = viewModel::updateNoteContent,
                                onDeleteFile = viewModel::deleteFile
                            )

                            VaultNavTab.DEVICES -> DevicesTab(
                                devicesState = devicesState,
                                currentDeviceId = viewModel.currentDeviceId,
                                userEmail = userEmail,
                                totalUsedBytes = totalUsedBytes,
                                driveConnected = driveConnected,
                                driveQuota = driveQuota,
                                onConnectGoogleDrive = connectGoogleDrive,
                                onCreatePcPairing = viewModel::createPcPairing,
                                onApproveDevice = viewModel::approveDevice,
                                onRevokeDevice = viewModel::revokeDevice,
                                onDeleteDevice = viewModel::deleteDeviceRecord,
                                onShareConnectUrl = { pcName, connectUrl, pairingCode ->
                                    val shareText = buildString {
                                        appendLine("SyncVault Direct Chrome Login ($pcName)")
                                        appendLine("Open this link directly in Google Chrome on your PC:")
                                        appendLine(connectUrl)
                                        appendLine("Sign in with ${userEmail.ifBlank { "your same Google Account" }} • Code: $pairingCode")
                                    }
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "SyncVault Chrome Login Link")
                                        putExtra(Intent.EXTRA_TEXT, shareText)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Send Chrome Login Link"))
                                },
                                onCopyFeedback = viewModel::showMessage
                            )

                            VaultNavTab.SECURITY -> SecurityTab(
                                userEmail = userEmail,
                                userDisplayName = userDisplayName,
                                config = securityConfig,
                                auditLogsState = auditLogsState,
                                onUpdatePolicies = viewModel::updateSecurityToggles,
                                onToggleTotp = { enable -> viewModel.updateTotpSetting(enable) },
                                onChangePin = { currentPin, newPin ->
                                    if (securityConfig != null) {
                                        viewModel.changeSecurityPin(currentPin, newPin, securityConfig)
                                    }
                                },
                                onLockNow = viewModel::lockVaultNow,
                                onSignOut = onSignOut,
                                onCopyFeedback = viewModel::showMessage
                            )
                        }
                    }
                }
            }
        }
    }

    if (stagedBatchFiles.isNotEmpty()) {
        SelectiveSaveSheet(
            sourceTitle = stagedBatchTitle,
            files = stagedBatchFiles,
            defaultChecked = stagedDefaultChecked,
            driveConnected = driveConnected,
            isSaving = isBusy || driveBusy,
            onConfirmSave = { chosen, folder, sensitive, pinned ->
                val totalLoaded = stagedBatchFiles.size
                stagedBatchFiles = emptyList()
                viewModel.uploadSelectedBatch(
                    context = context,
                    selectedFiles = chosen,
                    totalLoadedCount = totalLoaded,
                    folder = folder,
                    sensitive = sensitive,
                    pinned = pinned
                )
            },
            onDismiss = { stagedBatchFiles = emptyList() }
        )
    }

    if (pendingUpload != null) {
        ConfirmUploadDialog(
            upload = pendingUpload!!,
            onConfirm = { folder, sensitive, pinned ->
                val upload = pendingUpload!!
                pendingUpload = null
                viewModel.uploadPreparedFile(upload, folder, sensitive, pinned)
            },
            onDismiss = { pendingUpload = null }
        )
    }

    if (showCreateNoteDialog) {
        CreateNoteDialog(
            onSave = { title, content, folder, sensitive ->
                showCreateNoteDialog = false
                viewModel.createQuickNote(title, content, folder, sensitive)
            },
            onDismiss = { showCreateNoteDialog = false }
        )
    }

    val activeSensitiveAction = pendingSensitiveAction
    if (activeSensitiveAction != null) {
        val fileName = when (activeSensitiveAction) {
            is SensitiveAction.OpenFile -> activeSensitiveAction.file.name
            is SensitiveAction.SaveFile -> activeSensitiveAction.file.name
            is SensitiveAction.ShareFile -> activeSensitiveAction.file.name
        }
        SensitiveFileChallengeDialog(
            fileName = fileName,
            totpAvailable = securityConfig?.totpEnabled == true && !securityConfig.totpSecret.isNullOrBlank(),
            isBusy = isBusy,
            errorMessage = verificationError,
            onVerify = { code, useTotp ->
                viewModel.verifySensitiveFileChallenge(code, useTotp)
            },
            onDismiss = viewModel::dismissSensitiveChallenge
        )
    }
}
