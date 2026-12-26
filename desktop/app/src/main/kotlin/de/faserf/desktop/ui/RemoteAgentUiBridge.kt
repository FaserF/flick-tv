// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import de.faserf.desktop.remote.ApprovalMode
import de.faserf.desktop.remote.RemoteTier
import de.faserf.desktop.state.DesktopRemoteAgentController
import de.faserf.desktop.state.DesktopRemoteAgentSnapshot

/** Maps [DesktopRemoteAgentSnapshot] to the Compose Settings & Approval dialog UI state. */
fun DesktopRemoteAgentSnapshot.toPanelState(): RemoteAgentPanelState {
    val killSwitch = !policy.enabled
    val uiStatus = when {
        killSwitch -> RemoteAgentStatus.KILL_SWITCH
        !running -> RemoteAgentStatus.STOPPED
        mcpBound -> RemoteAgentStatus.LISTENING
        else -> RemoteAgentStatus.FALLBACK
    }
    val pendingList = pendingApproval?.let { p ->
        listOf(
            RemotePendingApproval(
                id = p.id,
                caller = p.caller,
                tier = p.tier.ordinal,
                action = p.action,
                detail = "${p.tier.name} · ${p.action}",
                timestamp = p.requestedAtIso,
            ),
        )
    }.orEmpty()
    val auditList = auditEntries.mapIndexed { idx, entry ->
        RemoteAuditEntry(
            id = "${entry.timestampIso}-$idx",
            timestamp = entry.timestampIso,
            caller = entry.caller,
            tier = entry.tier.ordinal,
            action = entry.action,
            allowed = entry.allowed,
            reason = entry.reason,
        )
    }
    val message = when {
        killSwitch -> "Kill-switch active — all remote actions blocked"
        mcpBindError != null -> "Port $mcpPort busy ($mcpBindError); serving /mcp on :$companionPort"
        mcpBound -> "$toolCount MCP tools active on :$mcpBoundPort/mcp"
        else -> ""
    }
    return RemoteAgentPanelState(
        status = uiStatus,
        enabled = enabled,
        killSwitchActive = killSwitch,
        host = host,
        mcpPort = mcpPort,
        fallbackPort = companionPort,
        activePort = if (mcpBound && mcpBoundPort > 0) mcpBoundPort else companionPort,
        tokenConfigured = tokenFingerprint.isNotBlank(),
        policy = RemoteTierPolicy(
            tier0Mode = policy.tier0.approvalMode.toUiMode(),
            tier1Mode = policy.tier1.approvalMode.toUiMode(),
            tier2Mode = policy.tier2.approvalMode.toUiMode(),
        ),
        pendingApprovals = pendingList,
        auditLog = auditList,
        statusMessage = message,
    )
}

/** Creates Settings panel & global approval dialog callbacks backed by [DesktopRemoteAgentController]. */
fun DesktopRemoteAgentController.toPanelCallbacks(): RemoteAgentPanelCallbacks = RemoteAgentPanelCallbacks(
    onSetEnabled = { setEnabled(it) },
    onSetKillSwitch = { active -> setEnabled(!active) },
    onUpdateMcpPort = { setMcpPort(it) },
    onRotateToken = { rotateToken() },
    onCopyToken = { copyMcpToken() != null },
    onUpdatePolicy = { uiPolicy ->
        setTierMode(RemoteTier.TIER_0_READ, uiPolicy.tier0Mode.toCoreMode())
        setTierMode(RemoteTier.TIER_1_INTERACTIVE, uiPolicy.tier1Mode.toCoreMode())
        setTierMode(RemoteTier.TIER_2_PRIVILEGED, uiPolicy.tier2Mode.toCoreMode())
    },
    onApprovePending = { approvePending() },
    onDenyPending = { denyPending() },
    onRefresh = { refreshSnapshot() },
)

private fun ApprovalMode.toUiMode(): RemoteApprovalMode =
    RemoteApprovalMode.entries.firstOrNull { it.name == name } ?: RemoteApprovalMode.LOCAL_PROMPT

private fun RemoteApprovalMode.toCoreMode(): ApprovalMode =
    ApprovalMode.entries.firstOrNull { it.name == name } ?: ApprovalMode.LOCAL_PROMPT
