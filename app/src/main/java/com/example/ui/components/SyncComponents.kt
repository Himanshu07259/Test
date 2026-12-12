package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ConnectedDevice
import com.example.model.DriveStorageQuota
import com.example.model.ReadingPreferences
import com.example.model.ScrollMode
import com.example.model.SyncPhase
import com.example.model.SyncStatusUi
import com.example.ui.theme.ScholarAppTheme
import com.example.ui.theme.ThemeAppearanceMode
import com.example.ui.theme.colorScheme
import com.example.ui.theme.resolveDarkTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SyncStatusPill(
    syncStatus: SyncStatusUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = when (syncStatus.phase) {
            SyncPhase.SYNCED -> MaterialTheme.colorScheme.secondaryContainer
            SyncPhase.SYNCING -> MaterialTheme.colorScheme.primaryContainer
            SyncPhase.OFFLINE -> MaterialTheme.colorScheme.surfaceVariant
            SyncPhase.SYNC_FAILED -> MaterialTheme.colorScheme.errorContainer
        },
        label = "syncPillBg"
    )
    val fgColor = when (syncStatus.phase) {
        SyncPhase.SYNCED -> MaterialTheme.colorScheme.onSecondaryContainer
        SyncPhase.SYNCING -> MaterialTheme.colorScheme.onPrimaryContainer
        SyncPhase.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
        SyncPhase.SYNC_FAILED -> MaterialTheme.colorScheme.onErrorContainer
    }
    val label = syncStatus.statusLabelOverride ?: when {
        syncStatus.isPaused -> "Paused"
        syncStatus.isLocalOnly -> "Local only"
        else -> when (syncStatus.phase) {
            SyncPhase.SYNCED -> when {
                !syncStatus.driveAuthorized && syncStatus.pendingCount > 0 -> "Notes Synced"
                syncStatus.pendingCount > 0 -> "Synced (${syncStatus.pendingCount})"
                else -> "Synced"
            }
            SyncPhase.SYNCING -> "Syncing…"
            SyncPhase.OFFLINE -> if (syncStatus.pendingCount > 0) "Offline • ${syncStatus.pendingCount}" else "Offline"
            SyncPhase.SYNC_FAILED -> "Sync issue"
        }
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .testTag("sync_status_pill"),
        color = bgColor,
        shape = RoundedCornerShape(50)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when {
                syncStatus.isPaused -> Icon(
                    Icons.Filled.PauseCircleOutline,
                    "Sync paused",
                    tint = fgColor,
                    modifier = Modifier.size(16.dp)
                )
                syncStatus.isLocalOnly -> Icon(
                    Icons.Filled.Smartphone,
                    "Local only",
                    tint = fgColor,
                    modifier = Modifier.size(16.dp)
                )
                else -> when (syncStatus.phase) {
                    SyncPhase.SYNCED -> Icon(Icons.Filled.CloudDone, "Synced", tint = fgColor, modifier = Modifier.size(16.dp))
                    SyncPhase.SYNCING -> CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = fgColor
                    )
                    SyncPhase.OFFLINE -> Icon(Icons.Filled.CloudOff, "Offline", tint = fgColor, modifier = Modifier.size(16.dp))
                    SyncPhase.SYNC_FAILED -> Icon(Icons.Filled.ErrorOutline, "Sync failed", tint = fgColor, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = fgColor,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncCenterSheet(
    userEmail: String?,
    syncStatus: SyncStatusUi,
    preferences: ReadingPreferences,
    appTheme: ScholarAppTheme = ScholarAppTheme.RETRO_AMBER_SLATE,
    themeAppearance: ThemeAppearanceMode = ThemeAppearanceMode.AUTO,
    syncViewingSettings: Boolean,
    connectedDevices: List<ConnectedDevice>,
    currentDeviceId: String,
    onDismiss: () -> Unit,
    onSyncNow: () -> Unit,
    onAuthorizeDrive: () -> Unit,
    onUpdatePreferences: ((ReadingPreferences) -> ReadingPreferences) -> Unit,
    onSelectAppTheme: (ScholarAppTheme) -> Unit = {},
    onSelectThemeAppearance: (ThemeAppearanceMode) -> Unit = {},
    onToggleSyncViewingSettings: (Boolean) -> Unit,
    onClearCache: () -> Unit,
    onRemoveDevice: (String) -> Unit,
    onSignOut: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cloud Sync & Preferences",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    if (!userEmail.isNullOrBlank()) {
                        Text(
                            text = userEmail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Button(
                    onClick = onSyncNow,
                    enabled = syncStatus.phase != SyncPhase.SYNCING,
                    modifier = Modifier.testTag("sync_now_button")
                ) {
                    Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sync Now")
                }
            }

            // Status summary card
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudSync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        val syncTimeStr = if (syncStatus.lastSyncMs > 0L) {
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(syncStatus.lastSyncMs))
                        } else "Pending initial sync"
                        Text(
                            text = "Last synced: $syncTimeStr • Queued: ${syncStatus.pendingCount}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (!syncStatus.lastError.isNullOrBlank()) {
                        Text(
                            text = syncStatus.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Filled.FolderSpecial,
                                contentDescription = null,
                                tint = if (syncStatus.driveAuthorized) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Google Drive App Folder",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = if (syncStatus.driveAuthorized) {
                                        "Connected — PDF binaries sync privately"
                                    } else {
                                        "Notes sync automatically. Connect Drive to sync PDFs across devices (requires OAuth Test User access while Testing)."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (!syncStatus.driveAuthorized) {
                            OutlinedButton(
                                onClick = onAuthorizeDrive,
                                modifier = Modifier.testTag("connect_drive_button")
                            ) {
                                Text("Connect")
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary)
                            )
                        }
                    }
                    if (syncStatus.driveAuthorized) {
                        val quota = syncStatus.driveStorageQuota
                        if (quota != null) {
                            Spacer(Modifier.height(4.dp))
                            DriveStorageQuotaBar(quota = quota)
                        } else if (syncStatus.isOnline) {
                            Text(
                                text = "Checking Google Drive storage…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // UI Theme & Appearance
            ThemeSelectorSection(
                selectedTheme = appTheme,
                selectedAppearance = themeAppearance,
                legacyDarkStudyTheme = preferences.darkStudyTheme,
                onSelectTheme = onSelectAppTheme,
                onSelectAppearance = onSelectThemeAppearance
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Reading & Sync Settings
            Text("Reading & Sync Settings", style = MaterialTheme.typography.titleMedium)

            SettingSwitchRow(
                title = "Sync App & Viewing Settings",
                subtitle = "Sync theme mode, screen-on, scroll mode, zoom, and rotation across devices. PDFs and highlights always sync.",
                checked = syncViewingSettings,
                icon = Icons.Filled.Sync,
                switchModifier = Modifier.testTag("setting_sync_viewing_settings"),
                onCheckedChange = onToggleSyncViewingSettings
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Default Scrolling Mode", style = MaterialTheme.typography.bodyMedium)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = preferences.defaultScrollMode == ScrollMode.VERTICAL_CONTINUOUS,
                        onClick = { onUpdatePreferences { it.copy(defaultScrollMode = ScrollMode.VERTICAL_CONTINUOUS) } },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) {
                        Text("Vertical Scroll")
                    }
                    SegmentedButton(
                        selected = preferences.defaultScrollMode == ScrollMode.HORIZONTAL_PAGER,
                        onClick = { onUpdatePreferences { it.copy(defaultScrollMode = ScrollMode.HORIZONTAL_PAGER) } },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) {
                        Text("Horizontal Page")
                    }
                }
            }

            Column {
                Text(
                    text = "Page Spacing (${preferences.pageSpacingDp} dp)",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = preferences.pageSpacingDp.toFloat(),
                    onValueChange = { v -> onUpdatePreferences { it.copy(pageSpacingDp = v.toInt()) } },
                    valueRange = 0f..32f,
                    steps = 7
                )
            }

            SettingSwitchRow(
                title = "Wi-Fi Only Sync",
                subtitle = "Pause cloud transfers on metered mobile data",
                checked = preferences.wifiOnlySync,
                icon = Icons.Filled.Wifi,
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(wifiOnlySync = checked) } }
            )

            SettingSwitchRow(
                title = "Open PDFs in Multiple Windows",
                subtitle = "Open each PDF in its own window switchable via system Recents",
                checked = preferences.openMultipleWindows,
                icon = Icons.Filled.FilterNone,
                switchModifier = Modifier.testTag("setting_open_multiple_windows"),
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(openMultipleWindows = checked) } }
            )

            SettingSwitchRow(
                title = "Extended Screen On (+10 min)",
                subtitle = "Keep screen awake for 10 minutes longer than system timeout while reading",
                checked = preferences.extendedScreenOn,
                icon = Icons.Filled.Timer,
                switchModifier = Modifier.testTag("setting_extended_screen_on"),
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(extendedScreenOn = checked) } }
            )

            // Connected Devices
            Text("Connected Devices (${connectedDevices.size})", style = MaterialTheme.typography.titleMedium)
            if (connectedDevices.isEmpty()) {
                Text(
                    text = "This device will appear once initial sync completes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    connectedDevices.forEach { dev ->
                        val isThisDevice = dev.id == currentDeviceId
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Smartphone, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isThisDevice) "${dev.deviceName} (This device)" else dev.deviceName,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(Date(dev.lastSyncMs))
                                    Text(
                                        text = "Active $time",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!isThisDevice) {
                                    IconButton(onClick = { onRemoveDevice(dev.id) }) {
                                        Icon(Icons.Filled.DeleteOutline, "Remove device")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onClearCache,
                    modifier = Modifier.testTag("clear_cache_button")
                ) {
                    Text("Clear Local Cache")
                }
                OutlinedButton(
                    onClick = onSignOut,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sign Out")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeSelectorSection(
    selectedTheme: ScholarAppTheme,
    selectedAppearance: ThemeAppearanceMode,
    legacyDarkStudyTheme: Boolean,
    onSelectTheme: (ScholarAppTheme) -> Unit,
    onSelectAppearance: (ThemeAppearanceMode) -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val previewDark = resolveDarkTheme(selectedAppearance, legacyDarkStudyTheme, systemDark)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Palette,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("UI Theme", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${selectedTheme.displayName} • ${if (previewDark) "Dark" else "Light"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Appearance Mode", style = MaterialTheme.typography.bodyMedium)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ThemeAppearanceMode.entries.forEachIndexed { idx, mode ->
                    SegmentedButton(
                        selected = selectedAppearance == mode,
                        onClick = { onSelectAppearance(mode) },
                        shape = SegmentedButtonDefaults.itemShape(idx, ThemeAppearanceMode.entries.size),
                        modifier = Modifier.testTag("theme_appearance_${mode.name}")
                    ) {
                        Text(mode.label, maxLines = 1)
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ScholarAppTheme.entries.chunked(2).forEach { rowThemes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowThemes.forEach { theme ->
                        ThemeOptionCard(
                            theme = theme,
                            selected = theme == selectedTheme,
                            previewDark = previewDark,
                            onClick = { onSelectTheme(theme) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowThemes.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeOptionCard(
    theme: ScholarAppTheme,
    selected: Boolean,
    previewDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeScheme = theme.colorScheme(previewDark)
    val companionScheme = theme.colorScheme(!previewDark)
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else activeScheme.outline
    val borderWidth = if (selected) 2.dp else 1.dp

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = activeScheme.surfaceVariant,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(borderWidth, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("theme_option_${theme.name}")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Mini UI preview strip reflecting the theme's Light or Dark colorway
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(activeScheme.background)
                    .border(1.dp, activeScheme.outline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(activeScheme.primary)
                        )
                        Box(
                            modifier = Modifier
                                .width(28.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(activeScheme.surface)
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(activeScheme.secondary)
                        )
                    }
                    // Companion colorway dot (Dark when viewing Light, Light when viewing Dark)
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(companionScheme.background)
                            .border(2.dp, companionScheme.primary, CircleShape)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = theme.displayName,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
                        ),
                        color = activeScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (theme == ScholarAppTheme.RETRO_AMBER_SLATE) "Default • ${theme.subtitle}" else theme.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = activeScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Selected theme",
                        tint = activeScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    switchModifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = switchModifier
        )
    }
}

@Composable
fun DriveStorageQuotaBar(
    quota: DriveStorageQuota,
    modifier: Modifier = Modifier
) {
    val limit = quota.limitBytes
    val fraction = if (limit != null && limit > 0L) {
        (quota.usedBytes.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val usedText = formatStorageBytes(quota.usedBytes)
    val labelText = if (limit != null && limit > 0L) {
        "$usedText of ${formatStorageBytes(limit)} used"
    } else {
        "$usedText used (Unlimited)"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("drive_storage_bar"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Google Drive Storage",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = if (fraction > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

fun formatStorageBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    val tb = gb * 1024.0
    return when {
        safe >= tb -> String.format(Locale.US, "%.2f TB", safe / tb)
        safe >= gb -> String.format(Locale.US, "%.2f GB", safe / gb)
        safe >= mb -> String.format(Locale.US, "%.1f MB", safe / mb)
        safe >= kb -> String.format(Locale.US, "%.0f KB", safe / kb)
        else -> "$safe B"
    }
}
