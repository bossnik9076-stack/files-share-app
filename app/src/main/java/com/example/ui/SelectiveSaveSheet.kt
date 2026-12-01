package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.FileCategory
import com.example.data.VaultFolders
import com.example.util.FileBridgeUtils
import com.example.util.StagedLocalFile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectiveSaveSheet(
    sourceTitle: String,
    files: List<StagedLocalFile>,
    defaultChecked: Boolean,
    driveConnected: Boolean,
    isSaving: Boolean,
    onConfirmSave: (selectedFiles: List<StagedLocalFile>, folder: String, sensitive: Boolean, pinned: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val maxBytes = if (driveConnected) FileBridgeUtils.MAX_DRIVE_RAW_BYTES.toLong() else FileBridgeUtils.MAX_RAW_BYTES.toLong()

    val checkedMap = remember(files, defaultChecked, driveConnected) {
        mutableStateMapOf<String, Boolean>().apply {
            files.forEach { file ->
                val eligible = file.sizeBytes <= maxBytes || file.category == FileCategory.NOTE
                put(file.id, defaultChecked && eligible)
            }
        }
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFolder by remember { mutableStateOf("SSC GD Docs") }
    var sensitive by remember { mutableStateOf(true) }
    var pinned by remember { mutableStateOf(false) }

    val filteredFiles = remember(files, searchQuery) {
        if (searchQuery.isBlank()) files
        else files.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.relativePath.contains(searchQuery, ignoreCase = true)
        }
    }

    val selectedFiles = files.filter { checkedMap[it.id] == true }
    val selectedTotalBytes = selectedFiles.sumOf { it.sizeBytes }

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = sourceTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Only the files you tick below will be saved & synced to your PC. Unticked files are never uploaded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search loaded files…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("selective_save_search")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Ticked: ${selectedFiles.size} / ${files.size} (${FileBridgeUtils.formatSize(selectedTotalBytes)})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            filteredFiles.forEach { file ->
                                val eligible = file.sizeBytes <= maxBytes || file.category == FileCategory.NOTE
                                if (eligible) checkedMap[file.id] = true
                            }
                        },
                        enabled = !isSaving
                    ) {
                        Text("Tick Visible")
                    }
                    TextButton(
                        onClick = {
                            files.forEach { checkedMap[it.id] = false }
                        },
                        enabled = !isSaving
                    ) {
                        Text("Clear")
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(min = 120.dp, max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredFiles, key = { it.id }) { item ->
                    val isEligible = item.sizeBytes <= maxBytes || item.category == FileCategory.NOTE
                    val isChecked = checkedMap[item.id] == true && isEligible

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isChecked) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isChecked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = isEligible && !isSaving) {
                                checkedMap[item.id] = !isChecked
                            }
                            .testTag("staged_file_row_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    if (isEligible && !isSaving) checkedMap[item.id] = checked
                                },
                                enabled = isEligible && !isSaving
                            )
                            Icon(
                                imageVector = when (item.category) {
                                    FileCategory.PDF -> Icons.Filled.PictureAsPdf
                                    FileCategory.IMAGE -> Icons.Filled.Image
                                    FileCategory.NOTE -> Icons.Filled.EditNote
                                    FileCategory.DOCUMENT -> Icons.Filled.Description
                                    FileCategory.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
                                },
                                contentDescription = item.category.label,
                                tint = if (isEligible) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = buildString {
                                    if (item.relativePath.isNotBlank() && item.relativePath != item.name) {
                                        append(item.relativePath)
                                        append(" • ")
                                    }
                                    append(FileBridgeUtils.formatSize(item.sizeBytes))
                                    if (!isEligible) {
                                        append(
                                            if (driveConnected) " • Over 25 MB limit"
                                            else " • Connect Drive for >520 KB"
                                        )
                                    }
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isEligible) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = if (driveConnected) {
                    "Save Selected To: Google Drive → SyncVault/$selectedFolder"
                } else {
                    "Save Selected To: Cloud Vault → $selectedFolder"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary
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
                Text(
                    text = "Require 2-Step Verification on Open",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(checked = sensitive, onCheckedChange = { sensitive = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        onConfirmSave(selectedFiles, selectedFolder, sensitive, pinned)
                    },
                    enabled = selectedFiles.isNotEmpty() && !isSaving,
                    modifier = Modifier
                        .weight(1.6f)
                        .testTag("confirm_selective_save_button")
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Selected (${selectedFiles.size})")
                }
            }
        }
    }
}
