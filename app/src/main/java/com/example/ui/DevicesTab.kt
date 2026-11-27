package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DevicePlatform
import com.example.data.DeviceStatus
import com.example.data.LinkedDevice
import com.example.data.UiState
import com.example.drive.DriveStorageQuota
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.FileBridgeUtils

private const val FREE_CLOUD_QUOTA_BYTES = 1_073_741_824L // 1 GB Firestore Free Tier

@Composable
fun DevicesTab(
    devicesState: UiState<List<LinkedDevice>>,
    currentDeviceId: String,
    userEmail: String,
    totalUsedBytes: Long,
    driveConnected: Boolean,
    driveQuota: DriveStorageQuota?,
    onConnectGoogleDrive: () -> Unit,
    onCreatePcPairing: (name: String, platform: DevicePlatform) -> Unit,
    onApproveDevice: (LinkedDevice) -> Unit,
    onRevokeDevice: (LinkedDevice) -> Unit,
    onDeleteDevice: (LinkedDevice) -> Unit,
    onExportPcPortal: () -> Unit,
    onShareConnectUrl: (pcName: String, connectUrl: String, pairingCode: String) -> Unit,
    onCopyFeedback: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var showPairDialog by remember { mutableStateOf(false) }

    val allDevices = (devicesState as? UiState.Success)?.data.orEmpty()
    val pendingApprovalDevices = allDevices.filter { it.parsedStatus() == DeviceStatus.AWAITING_APPROVAL }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Live Incoming PC Approval Requests (when PC verified same Google Account + 6-digit code)
        if (pendingApprovalDevices.isNotEmpty()) {
            items(pendingApprovalDevices, key = { "approval_${it.id}" }) { reqDevice ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "PC Verification Request",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = "'${reqDevice.name}' verified your Google Account (${userEmail.ifBlank { "same account" }}) & code ${reqDevice.pairingCode.orEmpty()}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onApproveDevice(reqDevice) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("approve_incoming_pc_button")
                            ) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Approve & Connect")
                            }
                            OutlinedButton(
                                onClick = { onRevokeDevice(reqDevice) },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Deny")
                            }
                        }
                    }
                }
            }
        }

        // PC Bridge Setup & 3-Step Guide Card
        item(key = "pc_bridge_hero") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(10.dp)
                                    .size(26.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "PC ↔ Phone Connect Bridge",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Phone Account: ${userEmail.ifBlank { "Google Verified" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // 3 Clear Connection Steps
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "How to Connect Your PC (3 Steps)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "1. Tap 'Link New PC' to generate a 6-digit Code & PC Connect URL.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "2. Share 'SyncVault_PC_Portal.html' to your PC, run 'python -m http.server 8080' in that folder, and open the Connect URL in Chrome/Edge.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "3. Sign in on PC with the EXACT SAME Google Account & enter the 6-digit code — then tap 'Approve PC' here on your phone to unlock sync!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { showPairDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pair_new_pc_button")
                        ) {
                            Icon(Icons.Filled.AddLink, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Link New PC")
                        }
                        OutlinedButton(
                            onClick = onExportPcPortal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_pc_portal_button")
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share PC Portal")
                        }
                    }
                }
            }
        }

        // Personal Google Drive (15 GB) + Cloud Vault Storage Meter
        item(key = "cloud_storage_card") {
            val activeUsed = driveQuota?.usageBytes ?: totalUsedBytes
            val activeLimit = driveQuota?.limitBytes ?: FREE_CLOUD_QUOTA_BYTES
            val fraction = (activeUsed.toFloat() / activeLimit.toFloat()).coerceIn(0f, 1f)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (driveConnected) {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (driveConnected) Icons.Filled.AddToDrive else Icons.Filled.CloudQueue,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = if (driveConnected) "Your Google Drive (SyncVault)" else "Cloud Storage",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = if (driveConnected && driveQuota != null) {
                                "${FileBridgeUtils.formatSize(driveQuota.usageBytes)} / ${FileBridgeUtils.formatSize(driveQuota.limitBytes)}"
                            } else {
                                "${FileBridgeUtils.formatSize(totalUsedBytes)} / 1 GB Index"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fraction.coerceAtLeast(0.01f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = if (driveConnected) {
                            "Connected! Files from Phone & PC are stored privately in your own Google Drive 'SyncVault' folder (up to 25 MB/file). Firestore stores only lightweight sync metadata & 2SV security."
                        } else {
                            "Connect your Google Drive to store PDFs, photos, and PC documents privately in your own 15 GB Drive instead of the 520 KB inline limit."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!driveConnected) {
                        OutlinedButton(
                            onClick = onConnectGoogleDrive,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("devices_connect_drive_button")
                        ) {
                            Icon(Icons.Filled.AddToDrive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Connect Personal Google Drive (15 GB Free)")
                        }
                    }
                }
            }
        }

        item(key = "linked_devices_header") {
            Text(
                text = "Trusted & Paired Devices",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        when (devicesState) {
            is UiState.Loading -> {
                item(key = "devices_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            is UiState.Error -> {
                item(key = "devices_error") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = devicesState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            is UiState.Success -> {
                if (devicesState.data.isEmpty()) {
                    item(key = "no_devices") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "No devices registered yet. Tap 'Link New PC' to generate a Connect URL & 6-digit code for your home computer.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(devicesState.data, key = { it.id }) { device ->
                        val isThisPhone = device.id == currentDeviceId
                        val connectUrl = if (!isThisPhone && !device.pairingCode.isNullOrBlank()) {
                            FileBridgeUtils.buildPcConnectUrl(
                                deviceId = device.id,
                                pairingCode = device.pairingCode,
                                accountEmail = userEmail
                            )
                        } else null

                        DeviceCard(
                            device = device,
                            isThisPhone = isThisPhone,
                            connectUrl = connectUrl,
                            onCopyUrl = { url ->
                                clipboard.setText(AnnotatedString(url))
                                onCopyFeedback("PC Connect URL copied! Open it on your PC browser.")
                            },
                            onShareUrl = { url ->
                                onShareConnectUrl(device.name, url, device.pairingCode.orEmpty())
                            },
                            onApprove = { onApproveDevice(device) },
                            onRevoke = { onRevokeDevice(device) },
                            onDelete = { onDeleteDevice(device) }
                        )
                    }
                }
            }
        }
    }

    if (showPairDialog) {
        LinkPcDialog(
            onConfirm = { name, platform ->
                showPairDialog = false
                onCreatePcPairing(name, platform)
            },
            onDismiss = { showPairDialog = false }
        )
    }
}

@Composable
private fun DeviceCard(
    device: LinkedDevice,
    isThisPhone: Boolean,
    connectUrl: String?,
    onCopyUrl: (String) -> Unit,
    onShareUrl: (String) -> Unit,
    onApprove: () -> Unit,
    onRevoke: () -> Unit,
    onDelete: () -> Unit
) {
    val platform = device.parsedPlatform()
    val status = device.parsedStatus()
    val statusColor = when (status) {
        DeviceStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        DeviceStatus.PENDING_PAIR -> MaterialTheme.colorScheme.secondary
        DeviceStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.tertiary
        DeviceStatus.REVOKED -> MaterialTheme.colorScheme.error
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                status == DeviceStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.tertiary
                isThisPhone -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (platform) {
                                DevicePlatform.PHONE -> Icons.Filled.Smartphone
                                DevicePlatform.MAC -> Icons.Filled.LaptopMac
                                else -> Icons.Filled.Computer
                            },
                            contentDescription = platform.label,
                            tint = statusColor
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (isThisPhone) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "THIS PHONE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "${platform.label} • Last active: ${FileBridgeUtils.formatTimestamp(device.lastSeenAt?.toDate())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if ((status == DeviceStatus.PENDING_PAIR || status == DeviceStatus.AWAITING_APPROVAL) &&
                !device.pairingCode.isNullOrBlank()
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "6-Digit Verification Code",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = device.pairingCode.chunked(3).joinToString(" "),
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (connectUrl != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = connectUrl,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onCopyUrl(connectUrl) },
                                    modifier = Modifier.testTag("copy_pc_url_${device.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copy PC Connect URL",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = { onShareUrl(connectUrl) },
                                    modifier = Modifier.testTag("share_pc_url_${device.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Share,
                                        contentDescription = "Share PC Connect URL",
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isThisPhone) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (status == DeviceStatus.PENDING_PAIR || status == DeviceStatus.AWAITING_APPROVAL) {
                        Button(
                            onClick = onApprove,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Approve PC")
                        }
                    }
                    if (status != DeviceStatus.REVOKED) {
                        OutlinedButton(
                            onClick = onRevoke,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Revoke")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Remove Revoked Device")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkPcDialog(
    onConfirm: (name: String, platform: DevicePlatform) -> Unit,
    onDismiss: () -> Unit
) {
    var pcName by remember { mutableStateOf("") }
    var selectedPlatform by remember { mutableStateOf(DevicePlatform.WINDOWS) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link New PC or Laptop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Register your home PC or laptop to generate a PC Connect URL and 6-digit verification code tied to your Google Account.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = pcName,
                    onValueChange = { pcName = it.take(80) },
                    label = { Text("Device Name (e.g. Home Windows PC)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_name_input")
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        DevicePlatform.WINDOWS,
                        DevicePlatform.MAC,
                        DevicePlatform.LINUX,
                        DevicePlatform.WEB
                    ).forEach { platform ->
                        FilterChip(
                            selected = selectedPlatform == platform,
                            onClick = { selectedPlatform = platform },
                            label = { Text(platform.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pcName, selectedPlatform) },
                enabled = pcName.isNotBlank(),
                modifier = Modifier.testTag("confirm_pair_pc_button")
            ) {
                Text("Generate Connect URL")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
