// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.handoff

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceGroup
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.ExternalPairingPrompt
import de.faserf.desktop.state.PendingWanApproval
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.i18n.tr
import kotlinx.coroutines.launch
import java.io.File
import javax.swing.JFileChooser

/**
 * Full Universal Cross-Device Handoff picker dialog:
 * deduplicated device groups, expandable manual Protocol Override, Multi-Room checkboxes,
 * Pull-to-Here, Clipboard/URL/File Drop, and Together Mode.
 */
@Composable
fun DesktopHandoffModal(
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    val handoff = controller.universalHandoff
    val groups by handoff.deviceGroups.collectAsState()
    val discovering by handoff.isDiscovering.collectAsState()
    val draft by handoff.draftPayload.collectAsState()
    val togetherRoom by handoff.togetherRoom.collectAsState()
    val activeRemote by handoff.activeRemoteSession.collectAsState()
    val scope = rememberCoroutineScope()

    val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }
    val selectedMultiRoom = remember { mutableStateMapOf<String, Boolean>() }
    var quickInput by remember { mutableStateOf("") }
    var togetherEnabled by remember { mutableStateOf(togetherRoom != null) }
    var togetherCode by remember { mutableStateOf("") }

    val fallbackPayload = draft ?: UniversalHandoffPayload(
        kind = HandoffContentKind.MUSIC_AUDIO,
        title = controller.state.value.playback?.title ?: "Desktop Session",
        streamUrl = controller.state.value.playback?.streamUrl.orEmpty(),
        positionMs = ((controller.state.value.playback?.positionSeconds ?: 0.0) * 1000.0).toLong(),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_ho_title"), fontWeight = FontWeight.Bold)
                IconButton(onClick = { scope.launch { handoff.refreshTargets(fallbackPayload.kind) } }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh targets")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        fallbackPayload.title.ifBlank { fallbackPayload.kind.name },
                        color = DesktopColors.TextMuted,
                        modifier = Modifier.weight(1f),
                    )
                    if (activeRemote != null) {
                        OutlinedButton(onClick = { handoff.pullToHere() }) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(tr("desk_ho_pull_here"))
                        }
                    }
                }

                // Multi-Room send bar when >= 2 targets are checked.
                val checkedIds = selectedMultiRoom.filterValues { it }.keys.toList()
                if (checkedIds.size >= 2) {
                    Button(
                        onClick = {
                            scope.launch {
                                handoff.dispatchMultiRoom(checkedIds, fallbackPayload)
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("desk_ho_send_rooms", checkedIds.size)) }
                }

                if (discovering && groups.isEmpty()) {
                    Text(tr("desk_ho_discovering"), color = DesktopColors.TextMuted)
                } else if (groups.isEmpty()) {
                    Text(tr("desk_ho_no_devices"), color = DesktopColors.TextMuted)
                } else {
                    for (group in groups) {
                        DeviceGroupRow(
                            group = group,
                            expanded = expandedGroups[group.groupId] == true,
                            checked = selectedMultiRoom[group.primaryRoute.targetId] == true,
                            onToggleChecked = { selectedMultiRoom[group.primaryRoute.targetId] = it },
                            onToggleExpand = { expandedGroups[group.groupId] = !(expandedGroups[group.groupId] ?: false) },
                            onDispatchRoute = { route ->
                                scope.launch {
                                    handoff.dispatch(route, fallbackPayload, group.name)
                                    onDismiss()
                                }
                            },
                        )
                    }
                }

                HorizontalDivider()

                // Clipboard / URL / FaserF Drop section.
                Text(tr("desk_ho_clip_drop_title"), fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quickInput,
                        onValueChange = { quickInput = it },
                        label = { Text(tr("desk_ho_paste_hint")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        enabled = quickInput.isNotBlank(),
                        onClick = {
                            val trimmed = quickInput.trim()
                            val isUrl = trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)
                            if (isUrl) {
                                handoff.openModal(
                                    UniversalHandoffPayload(kind = HandoffContentKind.WEB_URL, title = trimmed, webUrl = trimmed),
                                )
                            } else {
                                val ok = controller.clipboardSync.applyRemoteText(trimmed, "manual")
                                if (ok) scope.launch { handoff.bridge.pushClipboard(trimmed) }
                            }
                            quickInput = ""
                        },
                    ) { Text(tr("desk_ho_send")) }
                }
                OutlinedButton(
                    onClick = {
                        val chooser = JFileChooser()
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val selected: File = chooser.selectedFile
                            scope.launch {
                                val res = controller.clipboardSync.uploadDropFile(
                                    baseUrl = controller.state.value.preferences.launcherAccountBaseUrl
                                        .ifBlank { controller.state.value.preferences.mediaHubBaseUrl },
                                    authToken = controller.getSecret("launcher_bearer_token"),
                                    file = selected,
                                    sourceDeviceId = controller.state.value.preferences.receiverName,
                                    targetIds = checkedIds,
                                )
                                if (res.ok) {
                                    handoff.openModal(
                                        UniversalHandoffPayload(
                                            kind = HandoffContentKind.SHARED_FILE,
                                            title = res.fileName,
                                            fileName = res.fileName,
                                            fileTransferUrl = res.downloadUrl,
                                        ),
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("desk_ho_drop_file"))
                }

                HorizontalDivider()

                // Together Mode toggle.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Groups, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("desk_ho_together_mode"), fontWeight = FontWeight.SemiBold)
                    }
                    Switch(
                        checked = togetherEnabled,
                        onCheckedChange = {
                            togetherEnabled = it
                            if (!it) handoff.leaveTogetherRoom()
                        },
                    )
                }
                if (togetherEnabled) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = togetherCode,
                            onValueChange = { togetherCode = it },
                            label = { Text(togetherRoom?.roomId?.let { "Active: $it" } ?: "Room code (blank = new)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { handoff.createOrJoinTogether(togetherCode.takeIf { it.isNotBlank() }) }) {
                            Text(if (togetherCode.isBlank()) "Create" else "Join")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("desk_ho_close")) } },
    )
}

@Composable
private fun DeviceGroupRow(
    group: HandoffDeviceGroup,
    expanded: Boolean,
    checked: Boolean,
    onToggleChecked: (Boolean) -> Unit,
    onToggleExpand: () -> Unit,
    onDispatchRoute: (de.faserf.cast.handoff.HandoffTargetRoute) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = DesktopColors.SurfaceElevated,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = onToggleChecked)
                Column(modifier = Modifier.weight(1f)) {
                    Text(group.name, fontWeight = FontWeight.Medium)
                    Text(
                        "${group.primaryRoute.protocol.badgeLabel}${group.roomName?.let { " · $it" }.orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesktopColors.TextMuted,
                    )
                }
                Button(onClick = { onDispatchRoute(group.primaryRoute) }) { Text(tr("desk_ho_send")) }
                if (group.routes.size > 1) {
                    IconButton(onClick = onToggleExpand) {
                        Icon(
                            if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "Protocol override",
                        )
                    }
                }
            }
            if (expanded) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 44.dp).background(DesktopColors.Backdrop, RoundedCornerShape(6.dp)).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(tr("desk_ho_protocol_override"), style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted)
                    for (route in group.routes) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(route.protocol.badgeLabel, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { onDispatchRoute(route) }) { Text(tr("desk_ho_use")) }
                        }
                    }
                }
            }
        }
    }
}

/** Explicit WAN handoff approval dialog for `TrustZone.REMOTE_WAN` peers. */
@Composable
fun DesktopWanApprovalDialog(
    approval: PendingWanApproval,
    onDecision: (approved: Boolean, remember: Boolean) -> Unit,
) {
    var rememberPeer by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDecision(false, false) },
        title = { Text(tr("desk_ho_wan_title")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("desk_ho_peer_fmt", approval.peerName), fontWeight = FontWeight.SemiBold)
                Text(tr("desk_ho_zone_fmt", approval.trustZone), color = DesktopColors.TextMuted)
                Text(approval.summary)
                if (approval.verificationCode.isNotBlank()) {
                    Text(tr("desk_ho_code_fmt", approval.verificationCode), fontWeight = FontWeight.Bold)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberPeer, onCheckedChange = { rememberPeer = it })
                    Text(tr("desk_ho_remember_peer"))
                }
            }
        },
        confirmButton = { Button(onClick = { onDecision(true, rememberPeer) }) { Text(tr("desk_ho_approve")) } },
        dismissButton = { OutlinedButton(onClick = { onDecision(false, false) }) { Text(tr("desk_ho_reject")) } },
    )
}

/** AirPlay 2 PIN or Matter UDC setup-code pairing prompt dialog. */
@Composable
fun DesktopExternalPairingDialog(
    prompt: ExternalPairingPrompt,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("desk_ho_pair_title", prompt.protocol.badgeLabel)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("desk_ho_device_fmt", prompt.targetName))
                if (prompt.message.isNotBlank()) Text(prompt.message, color = DesktopColors.TextMuted)
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(tr("desk_ho_pin_hint")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { Button(enabled = code.isNotBlank(), onClick = { onSubmit(code) }) { Text(tr("desk_ho_pair")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("desk_ho_cancel")) } },
    )
}
