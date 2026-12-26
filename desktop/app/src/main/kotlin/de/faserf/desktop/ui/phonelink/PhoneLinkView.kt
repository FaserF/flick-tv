// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.ProviderPill
import de.faserf.desktop.ui.SectionHeader
import de.faserf.desktop.ui.remote.TvAppsPanel
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class PhoneLinkTab(val label: String) {
    SCREEN("Screen Stream"),
    APPS("Apps & Install"),
    FILES("Files"),
    NOTIFICATIONS("Notifications"),
    INBOX("SMS & Chats"),
    PHOTOS("Photos"),
    MEDIA("Volume & Media"),
    SHELL("Shell Runner"),
}

/**
 * Full Windows Link (Phone Link) workspace connecting Android Phone/TV via LAN P2P + Hub fallback.
 * Responsive `FlowRow` tabs and scrollable inner panels keep everything usable at 1366x768+.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneLinkView(
    client: DesktopPhoneLinkClient,
    onHandoff: (de.faserf.cast.handoff.HandoffContentKind, String, String) -> Unit = { _, _, _ -> },
) {
    val state by client.state.collectAsState()
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(PhoneLinkTab.NOTIFICATIONS) }
    var showPairDialog by remember { mutableStateOf(false) }
    var pairHost by remember { mutableStateOf("") }
    var pairPort by remember { mutableStateOf("8766") }
    var pairPin by remember { mutableStateOf("") }
    var dismissedCallKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        client.startDiscovery()
        client.refreshAll()
    }
    LaunchedEffect(state.incomingCall) {
        if (state.incomingCall == null) dismissedCallKey = null
    }

    val selected = state.devices.firstOrNull { it.deviceId == state.selectedDeviceId }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionHeader(
                title = "Phone Link",
                subtitle = selected?.let {
                    val mode = if (it.directLan) "Direct LAN" else if (it.online) "Hub WS" else "Offline"
                    "${it.name} · $mode" + (it.batteryPct?.let { b -> " · $b%" } ?: "")
                } ?: "Pair an Android phone or TV via LAN PIN or Hub URL",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                de.faserf.desktop.ui.handoff.HandoffActionButton(
                    onClick = {
                        onHandoff(
                            de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                            selected?.name ?: "Phone Link",
                            "",
                        )
                    },
                )
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { showPairDialog = true }) {
                    Text(tr("desk_pl_pair_lan"))
                }
                Button(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.refreshAll() } }) {
                    Text(tr("desk_pl_refresh"))
                }
            }
        }

        if (state.devices.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (dev in state.devices) {
                    ProviderPill(
                        label = if (dev.directLan) "${dev.name} (LAN)" else dev.name,
                        selected = dev.deviceId == state.selectedDeviceId,
                        onClick = { client.selectDevice(dev.deviceId) },
                    )
                }
            }
        }

        // Quick hardware & clipboard bar (wraps cleanly on 1366x768)
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("set_ringer", JSONObject().put("mode", "normal")) } }) { Text(tr("desk_pl_ring")) }
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("set_ringer", JSONObject().put("mode", "vibrate")) } }) { Text(tr("desk_pl_vibrate")) }
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("set_ringer", JSONObject().put("mode", "silent")) } }) { Text(tr("desk_pl_silent")) }
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.sendRpc("set_torch", JSONObject().put("enabled", true)) } }) { Text(tr("desk_pl_torch_on")) }
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.pullClipboard() } }) { Text(tr("desk_pl_pull_clip")) }
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { scope.launch { client.pushClipboard(state.clipboardText) } }) { Text(tr("desk_pl_push_clip")) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = state.autoClipboardSync, onCheckedChange = { client.setAutoClipboard(it) }, modifier = Modifier.faserfPointerHand())
                    Text(tr("desk_pl_auto_clip"), color = DesktopColors.TextMuted)
                }
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (tab in PhoneLinkTab.entries) {
                ProviderPill(label = tab.label, selected = activeTab == tab, onClick = { activeTab = tab })
            }
        }

        if (state.statusNote.isNotBlank()) {
            Text(state.statusNote, color = DesktopColors.AccentSecondary)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                PhoneLinkTab.NOTIFICATIONS -> PhoneNotificationsTab(state, client)
                PhoneLinkTab.INBOX -> PhoneCommsInboxTab(state, client)
                PhoneLinkTab.PHOTOS -> PhonePhotosTab(state, client)
                PhoneLinkTab.FILES -> PhoneFilesTab(state, client)
                PhoneLinkTab.APPS -> TvAppsPanel(client)
                PhoneLinkTab.MEDIA -> PhoneMediaControlsTab(client)
                PhoneLinkTab.SHELL -> PhoneShellRunnerTab(client)
                PhoneLinkTab.SCREEN -> PhoneScreenStreamTab(
                    state = state,
                    client = client,
                    onHandoff = {
                        onHandoff(
                            de.faserf.cast.handoff.HandoffContentKind.SCREEN_MIRROR,
                            selected?.name?.let { "$it Screen" } ?: "Screen Stream",
                            "",
                        )
                    },
                )
            }
        }
    }

    if (showPairDialog) {
        AlertDialog(
            onDismissRequest = { showPairDialog = false },
            title = { Text(tr("desk_pl_pair_android_device_direct_lan")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = pairHost, onValueChange = { pairHost = it }, label = { Text(tr("desk_pl_phone_ip_hostname")) }, singleLine = true)
                    OutlinedTextField(value = pairPort, onValueChange = { pairPort = it }, label = { Text(tr("desk_pl_port_default_8766")) }, singleLine = true)
                    OutlinedTextField(value = pairPin, onValueChange = { pairPin = it }, label = { Text(tr("desk_pl_6_digit_pin")) }, singleLine = true)
                }
            },
            confirmButton = {
                Button(modifier = Modifier.faserfPointerHand(), onClick = {
                    val port = pairPort.toIntOrNull() ?: 8766
                    scope.launch {
                        if (client.pairLanPeer(pairHost.trim(), port, pairPin.trim())) {
                            showPairDialog = false
                            client.refreshAll()
                        }
                    }
                }) { Text(tr("desk_pl_pair")) }
            },
            dismissButton = { TextButton(modifier = Modifier.faserfPointerHand(), onClick = { showPairDialog = false }) { Text(tr("desk_pl_cancel")) } },
        )
    }

    state.incomingCall?.let { call ->
        val callKey = "${call.number}:${call.state}"
        if (dismissedCallKey != callKey) {
            AlertDialog(
                onDismissRequest = { dismissedCallKey = callKey },
                title = { Text(tr("desk_pl_incoming_call"), fontWeight = FontWeight.Bold) },
                text = { Text("${call.number} (${call.state})") },
                confirmButton = {
                    TextButton(modifier = Modifier.faserfPointerHand(), onClick = { dismissedCallKey = callKey }) { Text("OK") }
                },
            )
        }
    }
}
