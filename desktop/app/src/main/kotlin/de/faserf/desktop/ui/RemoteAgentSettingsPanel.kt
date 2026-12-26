// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand

/** Live runtime status for the Desktop Remote Agent / MCP host. */
enum class RemoteAgentStatus {
    LISTENING,
    FALLBACK,
    STOPPED,
    KILL_SWITCH,
}

/** 3-tier approval modes for remote MCP/Companion actions. */
enum class RemoteApprovalMode(val wireId: String, val label: String) {
    DISABLED("DISABLED", "Disabled"),
    LOCAL_PROMPT("LOCAL_PROMPT", "Local Prompt"),
    PAIRED_TOKEN("PAIRED_TOKEN", "Paired Token"),
    TELEGRAM_APPROVAL("TELEGRAM_APPROVAL", "Telegram Approval"),
}

/** Per-tier policy settings (Tier 0 = Read, Tier 1 = Interactive, Tier 2 = Privileged). */
data class RemoteTierPolicy(
    val tier0Mode: RemoteApprovalMode = RemoteApprovalMode.PAIRED_TOKEN,
    val tier1Mode: RemoteApprovalMode = RemoteApprovalMode.PAIRED_TOKEN,
    val tier2Mode: RemoteApprovalMode = RemoteApprovalMode.LOCAL_PROMPT,
)

/** Pending Tier 2 interactive approval waiting for local user confirmation. */
data class RemotePendingApproval(
    val id: String,
    val caller: String,
    val tier: Int,
    val action: String,
    val detail: String,
    val timestamp: String,
)

/** Immutable audit row displayed in the Remote Agent audit log table. */
data class RemoteAuditEntry(
    val id: String,
    val timestamp: String,
    val caller: String,
    val tier: Int,
    val action: String,
    val allowed: Boolean,
    val reason: String,
)

/** UI snapshot passed into [RemoteAgentSettingsPanel] and [RemoteApprovalDialog]. */
data class RemoteAgentPanelState(
    val status: RemoteAgentStatus = RemoteAgentStatus.STOPPED,
    val enabled: Boolean = false,
    val killSwitchActive: Boolean = false,
    val host: String = "localhost",
    val mcpPort: Int = 8000,
    val fallbackPort: Int = 8765,
    val activePort: Int = 8000,
    val tokenConfigured: Boolean = false,
    val policy: RemoteTierPolicy = RemoteTierPolicy(),
    val pendingApprovals: List<RemotePendingApproval> = emptyList(),
    val auditLog: List<RemoteAuditEntry> = emptyList(),
    val statusMessage: String = "",
) {
    val mcpUrl: String get() = "http://$host:$activePort/mcp"
    val companionUrl: String get() = "http://$host:$fallbackPort"
    val statusLabel: String
        get() = when {
            killSwitchActive || status == RemoteAgentStatus.KILL_SWITCH -> "Kill-Switch Active"
            status == RemoteAgentStatus.LISTENING -> "Listening :$activePort/mcp"
            status == RemoteAgentStatus.FALLBACK -> "Fallback :$fallbackPort/mcp"
            else -> "Stopped"
        }
}

/** Optional wiring callbacks allowing `Main.kt` to connect `DesktopRemoteAgentController`. */
data class RemoteAgentPanelCallbacks(
    val onSetEnabled: (Boolean) -> Unit = {},
    val onSetKillSwitch: (Boolean) -> Unit = {},
    val onUpdateMcpPort: (Int) -> Unit = {},
    val onRotateToken: () -> Unit = {},
    val onCopyToken: () -> Boolean = { false },
    val onUpdatePolicy: (RemoteTierPolicy) -> Unit = {},
    val onApprovePending: (String) -> Unit = {},
    val onDenyPending: (String) -> Unit = {},
    val onRefresh: () -> Unit = {},
)

/**
 * Settings card for the Windows Remote Control & MCP Server (`:8000/mcp` + `:8765` Companion v2):
 * live status badge, copyable URLs, master enable / kill-switch, port & token controls,
 * 3-tier approval policies, inline pending approval prompt, and scrollable audit log.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteAgentSettingsPanel(
    state: RemoteAgentPanelState = RemoteAgentPanelState(),
    callbacks: RemoteAgentPanelCallbacks = RemoteAgentPanelCallbacks(),
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    var portInput by remember(state.mcpPort) { mutableStateOf(state.mcpPort.toString()) }
    var feedback by remember { mutableStateOf("") }

    val badgeColor = when {
        state.killSwitchActive || state.status == RemoteAgentStatus.KILL_SWITCH -> palette.error
        state.status == RemoteAgentStatus.LISTENING -> palette.success
        state.status == RemoteAgentStatus.FALLBACK -> DesktopColors.Warning
        else -> palette.textMuted
    }

    GlassCard(modifier = modifier.fillMaxWidth().testTag("settings/remote_agent")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = badgeColor, modifier = Modifier.size(20.dp))
                    Text("Remote Control & MCP Agent", fontWeight = FontWeight.SemiBold, color = palette.text)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteStatusBadge(label = state.statusLabel, color = badgeColor)
                    TooltipIconButton(
                        icon = Icons.Default.Refresh,
                        tooltip = "Refresh Remote Agent status",
                        onClick = callbacks.onRefresh,
                    )
                }
            }

            // Copyable endpoint URLs
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CopyableEndpointChip(
                    label = "MCP",
                    url = state.mcpUrl,
                    onCopied = { feedback = "Copied MCP URL" },
                )
                CopyableEndpointChip(
                    label = "Companion v2",
                    url = state.companionUrl,
                    onCopied = { feedback = "Copied Companion v2 URL" },
                )
            }

            // Master Enable + Kill-Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Enable Remote Agent / MCP", color = palette.text, style = MaterialTheme.typography.bodyMedium)
                    Text("Expose authorized tools on :${state.mcpPort}/mcp", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.enabled && !state.killSwitchActive,
                    onCheckedChange = callbacks.onSetEnabled,
                    modifier = Modifier.faserfPointerHand().testTag("remote_agent/enable"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Emergency Kill-Switch", color = if (state.killSwitchActive) palette.error else palette.text, style = MaterialTheme.typography.bodyMedium)
                    Text("Immediately blocks all remote & MCP requests", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.killSwitchActive,
                    onCheckedChange = callbacks.onSetKillSwitch,
                    modifier = Modifier.faserfPointerHand().testTag("remote_agent/kill_switch"),
                )
            }

            // Port + Token actions
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                    label = { Text("MCP Port") },
                    singleLine = true,
                    modifier = Modifier.width(120.dp),
                )
                Button(
                    modifier = Modifier.faserfPointerHand(),
                    onClick = {
                        val parsed = portInput.toIntOrNull()?.coerceIn(1024, 65535) ?: 8000
                        portInput = parsed.toString()
                        callbacks.onUpdateMcpPort(parsed)
                        feedback = "Updated MCP port to $parsed"
                    },
                ) { Text("Apply Port") }
                OutlinedButton(
                    modifier = Modifier.faserfPointerHand().testTag("remote_agent/rotate_token"),
                    onClick = {
                        callbacks.onRotateToken()
                        feedback = "Token rotated"
                    },
                ) { Text("Rotate Token") }
                FaserfTooltipBox(text = "Copies bearer token to clipboard without logging it") {
                    OutlinedButton(
                        modifier = Modifier.faserfPointerHand().testTag("remote_agent/copy_token"),
                        onClick = {
                            val ok = callbacks.onCopyToken()
                            feedback = if (ok) "Token copied to clipboard" else "No token available to copy"
                        },
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.tokenConfigured) "Copy Token" else "Copy Token (Unset)")
                    }
                }
            }

            // 3-Tier Policy controls
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.surfaceElevated.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, palette.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("3-Tier Approval Policy", fontWeight = FontWeight.SemiBold, color = palette.text, style = MaterialTheme.typography.titleSmall)
                    TierPolicyRow(
                        label = "Tier 0 · Read",
                        description = "Screenshots, status, listings",
                        selected = state.policy.tier0Mode,
                        onSelect = { callbacks.onUpdatePolicy(state.policy.copy(tier0Mode = it)) },
                    )
                    TierPolicyRow(
                        label = "Tier 1 · Interactive",
                        description = "Clicks, typing, launch apps, media",
                        selected = state.policy.tier1Mode,
                        onSelect = { callbacks.onUpdatePolicy(state.policy.copy(tier1Mode = it)) },
                    )
                    TierPolicyRow(
                        label = "Tier 2 · Privileged",
                        description = "Shell commands, file writes, uninstall",
                        selected = state.policy.tier2Mode,
                        onSelect = { callbacks.onUpdatePolicy(state.policy.copy(tier2Mode = it)) },
                    )
                }
            }

            // Inline pending approval banner(s)
            for (req in state.pendingApprovals) {
                InlinePendingApprovalCard(
                    request = req,
                    onApprove = { callbacks.onApprovePending(req.id) },
                    onDeny = { callbacks.onDenyPending(req.id) },
                )
            }

            // Scrollable Audit Log
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Audit Log (${state.auditLog.size})", fontWeight = FontWeight.SemiBold, color = palette.text, style = MaterialTheme.typography.titleSmall)
                if (state.auditLog.isEmpty()) {
                    Text("No remote or MCP requests recorded yet.", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.surfaceElevated.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, palette.hairline),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 220.dp),
                    ) {
                        FaserfScrollableLazyColumn(
                            modifier = Modifier.fillMaxWidth().padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(state.auditLog.size, key = { state.auditLog[it].id }) { idx ->
                                val entry = state.auditLog[idx]
                                AuditLogRow(entry)
                            }
                        }
                    }
                }
            }

            val note = feedback.ifBlank { state.statusMessage }
            if (note.isNotBlank()) {
                Text(note, color = palette.accent, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun RemoteStatusBadge(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
            Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
        }
    }
}

@Composable
private fun CopyableEndpointChip(label: String, url: String, onCopied: () -> Unit) {
    val palette = LocalFaserfPalette.current
    FaserfContextMenuArea(
        items = { desktopContextMenuItems(copyLabel = "Copy $label URL", copyText = url) },
    ) {
        FaserfTooltipBox(text = "Click or right-click to copy $url") {
            OutlinedButton(
                modifier = Modifier.faserfPointerHand(),
                onClick = { if (copyTextToDesktopClipboard(url)) onCopied() },
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "$label: $url",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TierPolicyRow(
    label: String,
    description: String,
    selected: RemoteApprovalMode,
    onSelect: (RemoteApprovalMode) -> Unit,
) {
    val palette = LocalFaserfPalette.current
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = palette.text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(description, color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
        }
        Box {
            OutlinedButton(
                modifier = Modifier.faserfPointerHand(),
                onClick = { expanded = true },
            ) { Text(selected.label, style = MaterialTheme.typography.labelSmall) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (mode in RemoteApprovalMode.entries) {
                    DropdownMenuItem(
                        text = { Text(mode.label) },
                        onClick = {
                            expanded = false
                            onSelect(mode)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun InlinePendingApprovalCard(
    request: RemotePendingApproval,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val palette = LocalFaserfPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = DesktopColors.Warning.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, DesktopColors.Warning.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().testTag("remote_agent/pending_approval/${request.id}"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = DesktopColors.Warning, modifier = Modifier.size(18.dp))
                Text("Tier ${request.tier} Approval Requested · ${request.caller}", fontWeight = FontWeight.SemiBold, color = palette.text)
            }
            Text("${request.action}: ${request.detail}", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = palette.text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(modifier = Modifier.faserfPointerHand(), onClick = onApprove) { Text("Approve Once") }
                OutlinedButton(
                    modifier = Modifier.faserfPointerHand(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.error),
                    onClick = onDeny,
                ) { Text("Deny") }
            }
        }
    }
}

@Composable
private fun AuditLogRow(entry: RemoteAuditEntry) {
    val palette = LocalFaserfPalette.current
    val statusColor = if (entry.allowed) palette.success else palette.error
    val copyLine = "${entry.timestamp} | ${entry.caller} | T${entry.tier} | ${entry.action} | ${if (entry.allowed) "ALLOWED" else "BLOCKED"} | ${entry.reason}"
    FaserfContextMenuArea(
        items = { desktopContextMenuItems(copyLabel = "Copy Audit Row", copyText = copyLine) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(entry.timestamp, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = palette.textMuted, maxLines = 1)
            Text(entry.caller, style = MaterialTheme.typography.labelSmall, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.22f))
            Text("T${entry.tier}", style = MaterialTheme.typography.labelSmall, color = palette.accent, maxLines = 1)
            Text(entry.action, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.32f))
            Text(if (entry.allowed) "ALLOW" else "BLOCK", style = MaterialTheme.typography.labelSmall, color = statusColor, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(entry.reason, style = MaterialTheme.typography.labelSmall, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.32f))
        }
    }
}

/** Modal confirmation dialog for `LOCAL_PROMPT` Tier 2 remote requests. */
@Composable
fun RemoteApprovalDialog(
    request: RemotePendingApproval,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text("Tier ${request.tier} Remote Approval", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Caller: ${request.caller}")
                Text("Time: ${request.timestamp}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Text("Action: ${request.action}", fontWeight = FontWeight.Medium)
                Text(request.detail, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        },
        confirmButton = { Button(modifier = Modifier.faserfPointerHand(), onClick = onApprove) { Text("Approve Once") } },
        dismissButton = { TextButton(modifier = Modifier.faserfPointerHand(), onClick = onDeny) { Text("Deny") } },
    )
}
