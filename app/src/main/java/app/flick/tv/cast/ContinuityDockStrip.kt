// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Compact Live Continuity Dock & Live Activities strip across Phone & Android TV,
 * with quick Clipboard 2.0 drawer and hardware-aware NFC Tag Writer triggers.
 */
@Composable
fun ContinuityDockStrip(
    coordinator: UniversalHandoffCoordinator,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTv = remember(context) {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }
    val hasNfc = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
    }
    val liveActivities by coordinator.liveActivities.collectAsState()
    val continuity by coordinator.continuityEntries.collectAsState()
    val together by coordinator.togetherRoom.collectAsState()
    val clipboardHistory by coordinator.clipboardHistory.collectAsState()
    val syncEnabled by coordinator.clipboardService.syncEnabled.collectAsState()
    var showClipboard by remember { mutableStateOf(false) }
    var dismissedOnTv by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val localId = coordinator.localDeviceId
    val localName = coordinator.localDeviceName
    val validLive = remember(liveActivities, localId, localName) {
        liveActivities.filter { act ->
            val t = act.title.trim()
            val isSelf = (localId.isNotBlank() && act.deviceId == localId) ||
                (localName.isNotBlank() && act.deviceName.equals(localName, ignoreCase = true))
            !isSelf && t.isNotBlank() && t != "-"
        }
    }
    val validContinuity = remember(continuity, localId, localName) {
        continuity.filter { entry ->
            val t = entry.title.trim()
            val isSelf = (localId.isNotBlank() && entry.deviceId == localId) ||
                (localName.isNotBlank() && entry.deviceName.equals(localName, ignoreCase = true))
            !isSelf && t.isNotBlank() && t != "-"
        }
    }
    val hasAny = if (isTv) {
        !dismissedOnTv && (together != null || validLive.isNotEmpty())
    } else {
        together != null || validLive.isNotEmpty() || validContinuity.isNotEmpty() || clipboardHistory.isNotEmpty()
    }
    AnimatedVisibility(visible = hasAny, modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            together?.let { room ->
                DockChip(
                    icon = Icons.Rounded.Groups,
                    label = "Together · ${room.title.ifBlank { room.roomId }}",
                    accent = Color(0xFFA78BFA),
                    onClick = { coordinator.requestPull(room.hostDeviceId) },
                )
            }
            validLive.take(3).forEach { act ->
                DockChip(
                    icon = Icons.Rounded.PlayArrow,
                    label = "${act.deviceName}: ${act.title}",
                    accent = FaserfDarkColors.Ok,
                    onClick = { if (act.canPull) coordinator.requestPull(act.deviceId) },
                )
            }
            if (!isTv) {
                validContinuity.take(3).forEach { entry ->
                    DockChip(
                        icon = Icons.Rounded.Devices,
                        label = "${entry.deviceName} · ${entry.title}",
                        accent = M3ExpressiveTokens.AccentPrimary,
                        onClick = { coordinator.requestPull(entry.deviceId) },
                    )
                }
            }
            if (clipboardHistory.isNotEmpty()) {
                DockChip(
                    icon = Icons.Rounded.ContentPaste,
                    label = "Clipboard (${clipboardHistory.size})",
                    accent = FaserfDarkColors.Warn,
                    onClick = { showClipboard = true },
                )
            }
            if (hasNfc && !isTv) {
                DockChip(
                    icon = Icons.Rounded.Nfc,
                    label = "NFC Tag",
                    accent = FaserfDarkColors.Info,
                    onClick = {
                        val target = coordinator.activeRemoteSession.value?.targetId
                            ?: coordinator.allTargets.value.firstOrNull()?.id
                            ?: "default"
                        coordinator.openNfcTagWriter(target)
                    },
                )
            }
            if (isTv) {
                DockChip(
                    icon = Icons.Rounded.Close,
                    label = "Dismiss",
                    accent = Color(0xFF94A3B8),
                    onClick = { dismissedOnTv = true },
                )
            }
        }
    }

    if (showClipboard) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color(0x99020617)).clickable { showClipboard = false },
            contentAlignment = Alignment.Center,
        ) {
            ClipboardHistoryDrawer(
                entries = clipboardHistory,
                syncEnabled = syncEnabled,
                onToggleSync = coordinator.clipboardService::setEnabled,
                onCopy = {
                    coordinator.clipboardService.copyToLocal(it)
                    showClipboard = false
                },
                onDelete = { id -> scope.launch { coordinator.clipboardService.deleteEntry(id) } },
                onDismiss = { showClipboard = false },
            )
        }
    }
}

/** Single-line shell attachment bundling Remote Bar, Continuity Dock, and Universal Handoff Sheet. */
@Composable
fun HandoffOverlayCluster(
    coordinator: UniversalHandoffCoordinator,
    onOpenVirtualApp: (VirtualAppSyncBanner) -> Unit = {},
    onResultMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    androidx.compose.foundation.layout.Box(modifier = modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ContinuityDockStrip(coordinator = coordinator)
            ActiveHandoffRemoteBar(coordinator = coordinator, onOpenVirtualApp = onOpenVirtualApp)
        }
        UniversalHandoffSheetHost(coordinator = coordinator, onResultMessage = onResultMessage)
    }
}

@Composable
private fun DockChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(999.dp),
        color = if (focused) accent.copy(alpha = 0.28f) else Color(0xCC0F172A),
        border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused) Color.White else accent.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
