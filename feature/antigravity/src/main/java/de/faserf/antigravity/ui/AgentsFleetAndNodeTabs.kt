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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyNodeInstance
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.antigravity.R
import de.faserf.antigravity.android.AvfNodeController
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfServiceSetupCard
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun AgentsFleetTabContent(
    nodes: List<AgyNodeInstance>,
    activeNode: AgyNodeInstance?,
    bestSwitch: AgyAccountQuota?,
    autoRouteEnabled: Boolean,
    isTv: Boolean,
    onSelectNode: (String) -> Unit,
    onWakeNode: (String) -> Unit,
    onRestartNode: (String) -> Unit,
    onSwitchAccount: (String, String) -> Unit,
    onToggleAutoRoute: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = if (isTv) 28.dp else 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auto-Route",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Automatically pick the healthiest node with quota headroom.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = autoRouteEnabled, onCheckedChange = onToggleAutoRoute)
                }
            }
        }

        if (bestSwitch != null && activeNode != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Smart Quota Switch",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                text = "${bestSwitch.email} (${bestSwitch.tierLabel} · ${bestSwitch.effectivePct?.toInt() ?: 0}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            onClick = { onSwitchAccount(bestSwitch.email, activeNode.entryId) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Text(stringResource(R.string.agy_one_click_switch), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        if (nodes.isEmpty()) {
            item {
                FaserfServiceSetupCard(
                    icon = Icons.Rounded.Dns,
                    title = "No fleet nodes connected",
                    body = "Ensure ha-agy-headless is running in Home Assistant, then refresh.",
                    primaryActionLabel = stringResource(R.string.agy_refresh),
                    onPrimaryAction = onRefresh,
                )
            }
        } else {
            items(nodes, key = { it.entryId }) { node ->
                val selected = node.entryId == activeNode?.entryId
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .faserfFocus(RoundedCornerShape(20.dp))
                        .clickable { onSelectNode(node.entryId) },
                    shape = RoundedCornerShape(20.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f) else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        when {
                            node.needsAttention -> FaserfDarkColors.Warn
                            selected -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)
                        },
                    ),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(node.remoteName, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(
                                text = "${node.state.uppercase()} · G5h ${node.gemini5hPct?.toInt() ?: 0}%",
                                color = if (node.needsAttention) FaserfDarkColors.Warn else MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Text(
                            text = node.activeAccount.ifBlank { "No active account" },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onWakeNode(node.entryId) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                            ) { Text(stringResource(R.string.agy_wake), fontSize = 12.sp) }
                            OutlinedButton(
                                onClick = { onRestartNode(node.entryId) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                            ) { Text(stringResource(R.string.agy_restart), fontSize = 12.sp) }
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
