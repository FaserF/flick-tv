// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.handoff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContinuityBar
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.ui.DesktopColors

/**
 * Compact Live Continuity Dock strip powered by [FaserfContinuityBar] with guaranteed high-contrast text.
 */
@Composable
fun DesktopContinuityDock(
    controller: DesktopAppController,
    modifier: Modifier = Modifier,
) {
    val handoff = controller.universalHandoff
    val activities by handoff.liveActivities.collectAsState()
    val clipHistory by controller.clipboardSync.history.collectAsState()
    val clipPopoverOpen by handoff.clipboardPopoverOpen.collectAsState()
    val cameraOpen by handoff.continuityCameraOpen.collectAsState()
    val togetherRoom by handoff.togetherRoom.collectAsState()
    val palette = LocalFaserfPalette.current

    val subtitle = when {
        togetherRoom != null -> tr("desk_ho_together_room", togetherRoom?.roomId.orEmpty())
        activities.isNotEmpty() -> activities.take(2).joinToString(" · ") { "${it.deviceName}: ${it.title.take(24)}" }
        else -> "${clipHistory.size} Clipboard · LAN / Tailscale Ready"
    }

    CompositionLocalProvider(LocalContentColor provides DesktopColors.TextPrimary) {
        FaserfContinuityBar(
            title = tr("desk_ho_continuity"),
            subtitle = subtitle,
            icon = Icons.Default.Devices,
            modifier = modifier,
            trailing = {
                if (togetherRoom != null) {
                    AssistChip(
                        onClick = { handoff.openModal() },
                        label = { Text(tr("desk_ho_together_room", togetherRoom?.roomId.orEmpty()), color = palette.text) },
                        colors = AssistChipDefaults.assistChipColors(labelColor = palette.text),
                    )
                }
                for (act in activities.take(2)) {
                    AssistChip(
                        onClick = { handoff.pullToHere(act.deviceId) },
                        label = { Text("${act.deviceName}: ${act.title.take(18)}", color = palette.text) },
                        colors = AssistChipDefaults.assistChipColors(labelColor = palette.text),
                    )
                }
                IconButton(onClick = { handoff.setClipboardPopoverOpen(true) }) {
                    Icon(
                        Icons.Default.ContentPaste,
                        contentDescription = "Clipboard history (${clipHistory.size})",
                        tint = palette.text,
                    )
                }
                IconButton(onClick = { handoff.setContinuityCameraOpen(true) }) {
                    Icon(
                        Icons.Default.Videocam,
                        contentDescription = "Continuity camera & mic",
                        tint = palette.text,
                    )
                }
                OutlinedButton(onClick = { controller.openHandoff() }) {
                    Icon(Icons.Default.Cast, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("desk_ho_handoff"))
                }
            },
        )
    }

    if (clipPopoverOpen) {
        ClipboardHistoryDialog(
            controller = controller,
            onDismiss = { handoff.setClipboardPopoverOpen(false) },
        )
    }

    if (cameraOpen) {
        AlertDialog(
            onDismissRequest = { handoff.setContinuityCameraOpen(false) },
            title = { Text(tr("desk_ho_cam_mic_title")) },
            text = {
                Text(
                    "Ready to receive live WebRTC camera/microphone feeds from paired Android devices " +
                        "via mode=continuity_camera / continuity_mic.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    handoff.setContinuityCameraOpen(false)
                    controller.navigate(de.faserf.desktop.state.DesktopRoute.PHONE_LINK)
                }) { Text(tr("desk_ho_open_phone_link")) }
            },
            dismissButton = {
                TextButton(onClick = { handoff.setContinuityCameraOpen(false) }) { Text(tr("desk_ho_close")) }
            },
        )
    }
}

@Composable
private fun ClipboardHistoryDialog(
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val allEntries by controller.clipboardSync.history.collectAsState()
    val filtered = remember(allEntries, query) { controller.clipboardSync.searchHistory(query) }
    val palette = LocalFaserfPalette.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_ho_clip_history", allEntries.size))
                IconButton(onClick = controller.clipboardSync::clearHistory) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear history")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(tr("desk_ho_search_clip")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filtered.isEmpty()) {
                    Text(tr("desk_ho_no_clip_match"), color = palette.textMuted)
                } else {
                    for (entry in filtered) {
                        Surface(
                            color = palette.surfaceElevated,
                            contentColor = palette.text,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.text.take(80), maxLines = 2, color = palette.text)
                                    Text(
                                        "${entry.kind} · ${entry.sourceDevice}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted,
                                    )
                                }
                                TextButton(onClick = {
                                    controller.clipboardSync.pasteFromHistory(entry)
                                    onDismiss()
                                }) { Text(tr("desk_ho_copy")) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("desk_ho_close")) } },
    )
}
