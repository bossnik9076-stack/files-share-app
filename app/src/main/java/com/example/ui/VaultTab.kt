package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FileCategory
import com.example.data.UiState
import com.example.data.VaultFile
import com.example.data.VaultFolders
import com.example.drive.DriveStorageQuota
import com.example.util.FileBridgeUtils
import com.example.util.PreparedUpload

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultTab(
    filesState: UiState<List<VaultFile>>,
    searchQuery: String,
    selectedFolder: String,
    selectedSourceFilter: String,
    driveConnected: Boolean,
    driveQuota: DriveStorageQuota?,
    onConnectGoogleDrive: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectFolder: (String) -> Unit,
    onSelectSourceFilter: (String) -> Unit,
    onBrowseFolder: () -> Unit,
    onPickDocument: () -> Unit,
    onPickPhoto: () -> Unit,
    onCreateNoteClick: () -> Unit,
    onOpenFile: (VaultFile) -> Unit,
    onSaveFile: (VaultFile) -> Unit,
    onShareFile: (VaultFile) -> Unit,
    onTogglePin: (VaultFile) -> Unit,
    onToggleSensitive: (VaultFile) -> Unit,
    onUpdateNote: (VaultFile, String, String, String) -> Unit,
    onDeleteFile: (VaultFile) -> Unit
) {
    var inspectedFile by remember { mutableStateOf<VaultFile?>(null) }

    val allFiles = (filesState as? UiState.Success)?.data.orEmpty()
    val pcCount = allFiles.count { it.sourcePlatform == "PC" || it.sourcePlatform == "WEB" }
    val phoneCount = allFiles.count { it.sourcePlatform == "PHONE" }

    val filteredFiles = remember(allFiles, searchQuery, selectedFolder, selectedSourceFilter) {
        allFiles.filter { file ->
            val matchesQuery = searchQuery.isBlank() ||
                file.name.contains(searchQuery, ignoreCase = true) ||
                file.folder.contains(searchQuery, ignoreCase = true) ||
                file.sourceDeviceName.contains(searchQuery, ignoreCase = true)
            val matchesFolder = selectedFolder == "All" || file.folder.equals(selectedFolder, ignoreCase = true)
            val matchesSource = when (selectedSourceFilter) {
                "PC" -> file.sourcePlatform == "PC" || file.sourcePlatform == "WEB"
                "PHONE" -> file.sourcePlatform == "PHONE"
                else -> true
            }
            matchesQuery && matchesFolder && matchesSource
        }
    }

    // Keep inspected sheet in sync with live Firestore updates
    val liveInspectedFile = inspectedFile?.let { current ->
        allFiles.firstOrNull { it.id == current.id }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Vault Status Overview Banner
        item(key = "vault_summary_card") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                color = MaterialTheme.colorScheme.surface
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    MaterialTheme.colorScheme.surface
                                )
                            )
                        )
                        .padding(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Cloud Synced Vault",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Accessible anywhere on Phone & PC",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.VerifiedUser,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "2SV ARMED",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            VaultStatPill(
                                label = "Total Files",
                                value = allFiles.size.toString(),
                                modifier = Modifier.weight(1f)
                            )
                            VaultStatPill(
                                label = "From PC",
                                value = pcCount.toString(),
                                modifier = Modifier.weight(1f)
                            )
                            VaultStatPill(
                                label = "From Phone",
                                value = phoneCount.toString(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // Personal Google Drive Storage Connection Banner (15 GB Free)
        item(key = "google_drive_banner") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (driveConnected) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surface
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (driveConnected) {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (driveConnected) Icons.Filled.CloudDone else Icons.Filled.AddToDrive,
                        contentDescription = null,
                        tint = if (driveConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (driveConnected) {
                                "Google Drive Connected • SyncVault Folder"
                            } else {
                                "Connect Your Google Drive (15 GB Free)"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val subtitle = if (driveConnected) {
                            if (driveQuota != null) {
                                "${FileBridgeUtils.formatSize(driveQuota.usageBytes)} / ${FileBridgeUtils.formatSize(driveQuota.limitBytes)} used • Up to 25 MB/file"
                            } else {
                                "Files save privately in your personal Drive • Up to 25 MB/file"
                            }
                        } else {
                            "Save large PDFs & photos (up to 25 MB) privately in your own Google Drive."
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!driveConnected) {
                        Button(
                            onClick = onConnectGoogleDrive,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("connect_google_drive_button")
                        ) {
                            Text("Connect")
                        }
                    }
                }
            }
        }

        // Search Bar
        item(key = "search_bar") {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search admit cards, PDFs, folders, PC files…") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_search_input")
            )
        }

        // Device Source Filter Row
        item(key = "source_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("ALL" to "All Devices", "PC" to "PC / Laptop", "PHONE" to "Phone").forEach { (key, label) ->
                    FilterChip(
                        selected = selectedSourceFilter == key,
                        onClick = { onSelectSourceFilter(key) },
                        label = { Text(label) },
                        leadingIcon = if (key != "ALL") {
                            {
                                Icon(
                                    imageVector = if (key == "PC") Icons.Filled.Computer else Icons.Filled.Smartphone,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }
        }

        // Folder Chips Row
        item(key = "folder_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VaultFolders.defaultFolders.forEach { folder ->
                    FilterChip(
                        selected = selectedFolder == folder,
                        onClick = { onSelectFolder(folder) },
                        label = { Text(folder) },
                        leadingIcon = if (folder != "All") {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }
        }

        when (filesState) {
            is UiState.Loading -> {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            is UiState.Error -> {
                item(key = "error") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = filesState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            is UiState.Success -> {
                if (filteredFiles.isEmpty()) {
                    item(key = "empty_state") {
                        EmptyVaultCard(
                            hasAnyFiles = allFiles.isNotEmpty(),
                            onBrowseFolder = onBrowseFolder,
                            onPickDocument = onPickDocument,
                            onPickPhoto = onPickPhoto,
                            onCreateNoteClick = onCreateNoteClick
                        )
                    }
                } else {
                    items(filteredFiles, key = { it.id }) { file ->
                        VaultFileCard(
                            file = file,
                            onClick = { inspectedFile = file },
                            onQuickPin = { onTogglePin(file) }
                        )
                    }
                }
            }
        }
    }

    if (liveInspectedFile != null) {
        ModalBottomSheet(
            onDismissRequest = { inspectedFile = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            FileDetailSheetContent(
                file = liveInspectedFile,
                onOpen = {
                    inspectedFile = null
                    onOpenFile(liveInspectedFile)
                },
                onSave = {
                    inspectedFile = null
                    onSaveFile(liveInspectedFile)
                },
                onShare = {
                    inspectedFile = null
                    onShareFile(liveInspectedFile)
                },
                onTogglePin = { onTogglePin(liveInspectedFile) },
                onToggleSensitive = { onToggleSensitive(liveInspectedFile) },
                onUpdateNote = { newName, newFolder, newText ->
                    onUpdateNote(liveInspectedFile, newName, newFolder, newText)
                },
                onDelete = {
                    inspectedFile = null
                    onDeleteFile(liveInspectedFile)
                }
            )
        }
    }
}

@Composable
private fun VaultStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun VaultFileCard(
    file: VaultFile,
    onClick: () -> Unit,
    onQuickPin: () -> Unit
) {
    val category = file.parsedCategory()
    val (icon, tint, containerTint) = when (category) {
        FileCategory.PDF -> Triple(
            Icons.Filled.PictureAsPdf,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
        )
        FileCategory.IMAGE -> Triple(
            Icons.Filled.Image,
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        )
        FileCategory.NOTE -> Triple(
            Icons.Filled.EditNote,
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        )
        FileCategory.DOCUMENT -> Triple(
            Icons.Filled.Description,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        )
        FileCategory.OTHER -> Triple(
            Icons.Filled.InsertDriveFile,
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant
        )
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (file.pinned) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("vault_file_card_${file.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = containerTint,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = category.label,
                        tint = tint,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (file.sensitive) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "2-Step Locked File",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (file.sourcePlatform == "PHONE") {
                                    Icons.Filled.Smartphone
                                } else {
                                    Icons.Filled.Computer
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = file.sourceDeviceName.ifBlank { file.sourcePlatform },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    Text(
                        text = "${file.folder} • ${FileBridgeUtils.formatSize(file.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (file.storedInGoogleDrive()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AddToDrive,
                            contentDescription = "Stored in Google Drive",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Saved in Your Google Drive",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            IconButton(onClick = onQuickPin) {
                Icon(
                    imageVector = if (file.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    contentDescription = if (file.pinned) "Unpin file" else "Pin file",
                    tint = if (file.pinned) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Composable
private fun EmptyVaultCard(
    hasAnyFiles: Boolean,
    onBrowseFolder: () -> Unit,
    onPickDocument: () -> Unit,
    onPickPhoto: () -> Unit,
    onCreateNoteClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!hasAnyFiles) {
                Image(
                    painter = painterResource(id = R.drawable.img_empty_vault_1795790996905),
                    contentDescription = stringResource(R.string.cd_empty_vault),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            }
            Text(
                text = if (hasAnyFiles) "No matching files" else stringResource(R.string.empty_vault_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (hasAnyFiles) {
                    "Try clearing your search or selecting the 'All' folder."
                } else {
                    stringResource(R.string.empty_vault_subtitle)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!hasAnyFiles) {
                Button(
                    onClick = onBrowseFolder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("empty_browse_folder_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Load Phone Folder (Tick & Save)")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPickDocument,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("empty_upload_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick Files")
                    }
                    OutlinedButton(
                        onClick = onPickPhoto,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("empty_upload_photo_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Image,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Photos")
                    }
                }
                TextButton(
                    onClick = onCreateNoteClick,
                    modifier = Modifier.testTag("empty_create_note_button")
                ) {
                    Text("Or create a Quick Secure Note")
                }
            }
        }
    }
}

@Composable
private fun FileDetailSheetContent(
    file: VaultFile,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleSensitive: () -> Unit,
    onUpdateNote: (String, String, String) -> Unit,
    onDelete: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf(false) }
    var draftText by remember(file.id, file.noteText) { mutableStateOf(file.noteText.orEmpty()) }
    val previewBitmap = remember(file.id, file.contentBase64) {
        if (!file.sensitive) FileBridgeUtils.decodePreviewBitmap(file) else null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = file.name,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        val storageTag = if (file.storedInGoogleDrive()) "Personal Google Drive" else "Cloud Vault"
        Text(
            text = "${file.folder} • ${FileBridgeUtils.formatSize(file.sizeBytes)} • $storageTag • From ${file.sourceDeviceName} • ${FileBridgeUtils.formatTimestamp(file.updatedAt?.toDate() ?: file.createdAt?.toDate())}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (file.sensitive) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = "2-Step File Lock is ON. Preview is hidden until you verify to Open, Save, or Share.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        } else {
            if (previewBitmap != null) {
                Image(
                    bitmap = previewBitmap.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            }
            if (file.noteText != null) {
                if (editingNote) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        label = { Text("Note Content") },
                        minLines = 4,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            onUpdateNote(file.name, file.folder, draftText)
                            editingNote = false
                        }) {
                            Text("Save Changes")
                        }
                        TextButton(onClick = {
                            draftText = file.noteText
                            editingNote = false
                        }) {
                            Text("Cancel")
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = file.noteText.ifBlank { "(Empty note)" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            TextButton(onClick = { editingNote = true }) {
                                Text("Edit Note")
                            }
                        }
                    }
                }
            }
        }

        // Primary Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onOpen,
                modifier = Modifier
                    .weight(1f)
                    .testTag("file_open_button")
            ) {
                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open")
            }
            OutlinedButton(
                onClick = onSave,
                modifier = Modifier
                    .weight(1f)
                    .testTag("file_save_button")
            ) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save")
            }
            OutlinedButton(
                onClick = onShare,
                modifier = Modifier
                    .weight(1f)
                    .testTag("file_share_button")
            ) {
                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onTogglePin,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (file.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (file.pinned) "Unpin" else "Pin Top")
            }
            OutlinedButton(
                onClick = onToggleSensitive,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (file.sensitive) Icons.Filled.Lock else Icons.Outlined.LockOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (file.sensitive) "2SV Locked" else "Add 2SV Lock")
            }
        }

        if (confirmDelete) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Permanently delete from cloud?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                    Button(
                        onClick = onDelete,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("Delete")
                    }
                }
            }
        } else {
            TextButton(
                onClick = { confirmDelete = true },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.align(Alignment.End)
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Delete File")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun ConfirmUploadDialog(
    upload: PreparedUpload,
    onConfirm: (folder: String, sensitive: Boolean, pinned: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedFolder by remember { mutableStateOf("SSC GD Docs") }
    var sensitive by remember { mutableStateOf(true) }
    var pinned by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sync File to Cloud Vault") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "${upload.name} (${FileBridgeUtils.formatSize(upload.sizeBytes)})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (upload.targetGoogleDrive) {
                        "Destination: Your Google Drive → SyncVault/$selectedFolder"
                    } else {
                        "Destination: Instant Cloud Vault"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "Choose Folder",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VaultFolders.uploadFolders.forEach { folder ->
                        FilterChip(
                            selected = selectedFolder == folder,
                            onClick = { selectedFolder = folder },
                            label = { Text(folder) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Require 2-Step Verification on Open", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = sensitive, onCheckedChange = { sensitive = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Pin to Top of Vault", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedFolder, sensitive, pinned) },
                modifier = Modifier.testTag("confirm_upload_button")
            ) {
                Text("Sync Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun CreateNoteDialog(
    onSave: (title: String, content: String, folder: String, sensitive: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("Notes") }
    var sensitive by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Secure Cloud Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(120) },
                    label = { Text("Title (e.g. SSC Roll Number & Details)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("note_title_input")
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Content") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("note_content_input")
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VaultFolders.uploadFolders.forEach { f ->
                        FilterChip(
                            selected = folder == f,
                            onClick = { folder = f },
                            label = { Text(f) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("2-Step File Lock", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = sensitive, onCheckedChange = { sensitive = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, content, folder, sensitive) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("save_note_button")
            ) {
                Text("Save Note")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
