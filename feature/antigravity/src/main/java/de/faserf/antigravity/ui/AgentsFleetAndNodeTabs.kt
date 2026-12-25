// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.agy.model.AgyNodeInstance
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.antigravity.R
import de.faserf.antigravity.android.AvfNodeController
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfServiceSetupCard

@Composable
internal fun AgentsFleetTabContent(
    nodes: List<AgyNodeInstance>,
    paseoWorkers: List<AgyPaseoWorker>,
    hubConfigured: Boolean,
    activeNode: AgyNodeInstance?,
    bestSwitch: AgyAccountQuota?,
    autoRouteEnabled: Boolean,
    isTv: Boolean,
    onSelectNode: (String) -> Unit,
    onWakeNode: (String) -> Unit,
    onRestartNode: (String) -> Unit,
    onSwitchAccount: (String, String) -> Unit,
    onToggleAutoRoute: (Boolean) -> Unit,
    onDispatchPaseoTask: (String) -> Unit,
    onStopPaseoWorker: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var paseoDraft by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isTv) 28.dp else 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "auto_route_card") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cs.surfaceContainer,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Route", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                        Text(
                            "Automatically pick the healthiest node with quota headroom.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Switch(checked = autoRouteEnabled, onCheckedChange = onToggleAutoRoute)
                }
            }
        }

        if (bestSwitch != null && activeNode != null) {
            item(key = "smart_switch_card") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Smart Quota Switch", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer)
                            Text(
                                "${bestSwitch.email} (${bestSwitch.tierLabel} · ${bestSwitch.effectivePct?.toInt() ?: 0}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(onClick = { onSwitchAccount(bestSwitch.email, activeNode.entryId) }, modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp))) {
                            Text(stringResource(R.string.agy_one_click_switch), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        if (nodes.isEmpty()) {
            item(key = "empty_fleet") {
                FaserfServiceSetupCard(
                    icon = Icons.Rounded.Dns,
                    title = "No fleet nodes connected",
                    body = "Ensure ha-agy-headless or Hermes Hub is reachable, then refresh.",
                    primaryActionLabel = stringResource(R.string.agy_refresh),
                    onPrimaryAction = onRefresh,
                )
            }
        } else {
            items(nodes, key = { it.entryId }) { node ->
                val selected = node.entryId == activeNode?.entryId
                val pct = ((node.gemini5hPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val statusColor = when {
                    node.needsAttention -> cs.error
                    node.running -> Color(0xFF10B981)
                    node.online -> cs.primary
                    else -> cs.onSurfaceVariant
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().faserfFocus(RoundedCornerShape(20.dp)).clickable { onSelectNode(node.entryId) },
                    shape = RoundedCornerShape(20.dp),
                    color = if (selected) cs.primaryContainer.copy(alpha = 0.35f) else cs.surfaceContainer,
                    border = BorderStroke(1.dp, when { node.needsAttention -> cs.error; selected -> cs.primary; else -> cs.outlineVariant.copy(alpha = 0.3f) }),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(node.remoteName, color = cs.onSurface, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                            Surface(shape = RoundedCornerShape(999.dp), color = statusColor.copy(alpha = 0.16f)) {
                                Text(
                                    text = "${node.state.uppercase()} · ${node.gemini5hPct?.toInt() ?: 0}%",
                                    color = statusColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { pct },
                            modifier = Modifier.fillMaxWidth(),
                            color = statusColor,
                            trackColor = cs.surfaceContainerHighest,
                        )
                        Text(node.activeAccount.ifBlank { "No active account" }, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onWakeNode(node.entryId) }, modifier = Modifier.weight(1f).faserfFocus(RoundedCornerShape(999.dp))) {
                                Text(stringResource(R.string.agy_wake), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(onClick = { onRestartNode(node.entryId) }, modifier = Modifier.weight(1f).faserfFocus(RoundedCornerShape(999.dp))) {
                                Text(stringResource(R.string.agy_restart), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        if (hubConfigured || paseoWorkers.isNotEmpty()) {
            item(key = "paseo_section_header") {
                Text(
                    text = stringResource(R.string.agy_paseo_section_title),
                    color = cs.primary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                )
            }
            if (hubConfigured) {
                item(key = "paseo_dispatch") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = paseoDraft,
                            onValueChange = { paseoDraft = it },
                            placeholder = { Text(stringResource(R.string.agy_paseo_dispatch_hint), maxLines = 1) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = paseoDraft.isNotBlank(),
                            onClick = {
                                val p = paseoDraft.trim()
                                paseoDraft = ""
                                onDispatchPaseoTask(p)
                            },
                            shape = RoundedCornerShape(16.dp),
                        ) { Icon(Icons.Rounded.Send, contentDescription = "Dispatch") }
                    }
                }
            }
            items(paseoWorkers, key = { "fleet_paseo_${it.id}" }) { worker ->
                Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainer, border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.3f))) {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(worker.title, color = cs.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${worker.status.uppercase()} · ${worker.node}", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { onStopPaseoWorker(worker.id) }) {
                            Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = cs.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgentsNodeTabContent(
    localStatus: AgyLocalAndroidStatus,
    avfController: AvfNodeController,
    avfEnabled: Boolean,
    haUrl: String,
    haToken: String,
    isTv: Boolean,
    onRefresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isTv) 28.dp else 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (avfEnabled && avfController.isAndroid17OrAvfCapable()) {
            item {
                AndroidAvfNodeCard(
                    status = localStatus,
                    avfController = avfController,
                    haUrl = haUrl,
                    haToken = haToken,
                    onRefresh = onRefresh,
                )
            }
        } else {
            item {
                FaserfServiceSetupCard(
                    icon = Icons.Rounded.PhoneAndroid,
                    title = "Local Android Node",
                    body = "AVF Debian node control requires Android 17+ with AVF enabled on this device.",
                    primaryActionLabel = stringResource(R.string.agy_refresh),
                    onPrimaryAction = onRefresh,
                    accentColor = Color(0xFF8B5CF6),
                )
            }
        }
    }
}
