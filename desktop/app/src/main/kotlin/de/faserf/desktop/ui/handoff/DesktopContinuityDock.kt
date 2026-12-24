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
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.ui.DesktopColors

/**
 * Compact Live Continuity Dock strip showing Live Activities, Clipboard 2.0 history trigger,
 * Continuity Camera/Mic viewer trigger, and quick Universal Handoff button.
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

    Surface(
        color = DesktopColors.SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Continuity", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            if (togetherRoom != null) {
                AssistChip(
                    onClick = { handoff.openModal() },
                    label = { Text("Together ${togetherRoom?.roomId}") },
                )
            }
            for (act in activities.take(3)) {
                AssistChip(
                    onClick = { handoff.pullToHere(act.deviceId) },
                    label = { Text("${act.deviceName}: ${act.title.take(20)}") },
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { handoff.setClipboardPopoverOpen(true) }) {
                Icon(Icons.Default.ContentPaste, contentDescription = "Clipboard history (${clipHistory.size})")
            }
            IconButton(onClick = { handoff.setContinuityCameraOpen(true) }) {
                Icon(Icons.Default.Videocam, contentDescription = "Continuity camera & mic")
            }
            OutlinedButton(onClick = { controller.openHandoff() }) {
                Icon(Icons.Default.Cast, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Handoff")
            }
        }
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
            title = { Text("Continuity Camera & Mic") },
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
                }) { Text("Open Phone Link") }
            },
            dismissButton = {
                TextButton(onClick = { handoff.setContinuityCameraOpen(false) }) { Text("Close") }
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Clipboard 2.0 History (${allEntries.size}/20)")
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
                    label = { Text("Search clipboard history") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filtered.isEmpty()) {
                    Text("No clipboard entries match.", color = DesktopColors.TextMuted)
                } else {
                    for (entry in filtered) {
                        Surface(color = DesktopColors.SurfaceElevated, shape = RoundedCornerShape(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.text.take(80), maxLines = 2)
                                    Text(
                                        "${entry.kind} · ${entry.sourceDevice}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = DesktopColors.TextMuted,
                                    )
                                }
                                TextButton(onClick = {
                                    controller.clipboardSync.pasteFromHistory(entry)
                                    onDismiss()
                                }) { Text("Copy") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
