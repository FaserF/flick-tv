// SPDX-License-Identifier: MIT
package de.faserf.integrations.tailscale

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HealthStatus
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationQuickAction
import de.faserf.integration.IntegrationWidgetSnapshot

class TailscaleConnector(
    private val monitor: TailscaleMonitor,
    private val apiClient: TailscaleApiClient,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.TAILSCALE
    override val displayName: String = "Tailscale"
    override val connectionMode: ConnectionMode
        get() = when {
            apiClient.isConfigured() && monitor.isTailscaleInstalled() -> ConnectionMode.HYBRID
            apiClient.isConfigured() -> ConnectionMode.DIRECT
            monitor.isTailscaleInstalled() -> ConnectionMode.LOCAL_OS
            else -> ConnectionMode.UNCONFIGURED
        }

    override fun isConfigured(): Boolean = monitor.isTailscaleInstalled() || apiClient.isConfigured()

    override suspend fun healthCheck(): IntegrationHealth {
        val vpn = monitor.checkVpnNow()
        val apiOk = if (apiClient.isConfigured()) apiClient.fetchNodes().isSuccess else true
        val status = when {
            !isConfigured() -> HealthStatus.UNCONFIGURED
            vpn && apiOk -> HealthStatus.OK
            vpn || apiOk -> HealthStatus.DEGRADED
            else -> HealthStatus.OFFLINE
        }
        return IntegrationHealth(status, connectionMode, detail = if (vpn) "VPN active" else "VPN idle")
    }

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val vpn = monitor.checkVpnNow()
        val summary = if (apiClient.isConfigured()) apiClient.fetchNodes().getOrNull() else null
        val metrics = buildList {
            add(IntegrationMetric("VPN", if (vpn) "Connected" else "Off"))
            if (summary != null) {
                add(IntegrationMetric("Nodes", "${summary.onlineNodes}/${summary.totalNodes}"))
                if (summary.exitNodesAvailable > 0) {
                    add(IntegrationMetric("Exit Nodes", summary.exitNodesAvailable.toString()))
                }
            }
        }
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = if (vpn) "Mesh VPN active" else "Disconnected",
            badge = if (vpn) "ON" else "OFF",
            metrics = metrics,
            quickActions = quickActions(),
        )
    }

    override fun quickActions(): List<IntegrationQuickAction> = listOf(
        IntegrationQuickAction("toggle", "Toggle VPN", "vpn_key"),
        IntegrationQuickAction("open", "Open App", "open_in_new"),
    )

    override suspend fun executeQuickAction(actionId: String): Result<String> = when (actionId) {
        "toggle" -> monitor.toggle().map { "Tailscale toggled" }
        "open" -> if (monitor.openTailscaleApp()) Result.success("Opened Tailscale") else Result.failure(IllegalStateException("App not installed"))
        else -> super.executeQuickAction(actionId)
    }
}
