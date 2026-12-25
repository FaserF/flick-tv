// SPDX-License-Identifier: MIT
package de.faserf.integrations.virtualandroid

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.HealthStatus
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationQuickAction
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec

/**
 * Opt-in Virtual Android connector surfacing live ADB status, foreground app,
 * mirrored notification count, and optional HA `mail_hub` keepalive status in the Hub.
 */
class VirtualAndroidConnector(
    private val enabledProvider: () -> Boolean,
    private val apiClient: VirtualAndroidApiClient,
    private val haBridge: HaPanelAuthBridge? = null,
    private val mailHubBadgeEnabledProvider: () -> Boolean = { true },
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.VIRTUAL_ANDROID
    override val displayName: String = "Virtual Android"
    override val connectionMode: ConnectionMode
        get() = when {
            !enabledProvider() || !apiClient.hasUrl() -> ConnectionMode.UNCONFIGURED
            apiClient.isConfigured() -> ConnectionMode.DIRECT
            else -> ConnectionMode.DIRECT
        }

    override fun isConfigured(): Boolean = enabledProvider() && apiClient.hasUrl()

    override suspend fun healthCheck(): IntegrationHealth {
        if (!isConfigured()) {
            return IntegrationHealth(HealthStatus.UNCONFIGURED, ConnectionMode.UNCONFIGURED, detail = "Opt-in disabled")
        }
        val t0 = System.currentTimeMillis()
        val status = apiClient.fetchStatus()
        val latency = System.currentTimeMillis() - t0
        return status.fold(
            onSuccess = {
                IntegrationHealth(
                    status = if (it.adbConnected) HealthStatus.OK else HealthStatus.DEGRADED,
                    mode = ConnectionMode.DIRECT,
                    latencyMs = latency,
                    detail = if (it.adbConnected) "ADB online" else "ADB offline",
                )
            },
            onFailure = {
                IntegrationHealth(HealthStatus.OFFLINE, ConnectionMode.DIRECT, latency, it.message.orEmpty())
            },
        )
    }

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        if (!isConfigured()) {
            return IntegrationWidgetSnapshot(
                id = id,
                title = displayName,
                subtitle = "Opt-in · disabled",
                badge = "OFF",
            )
        }
        val metrics = mutableListOf<IntegrationMetric>()
        var badge = "PWA"
        var subtitle = "Remote Android ready"
        var isAlert = false

        val status = apiClient.fetchStatus().getOrNull()
        if (status != null) {
            badge = if (status.adbConnected) "ONLINE" else "OFFLINE"
            isAlert = !status.adbConnected
            subtitle = if (status.foregroundLabel.isNotBlank()) {
                "Active: ${status.foregroundLabel}"
            } else {
                "${status.width}x${status.height} · ${if (status.awake) "Awake" else "Asleep"}"
            }
            metrics += IntegrationMetric("Screen", if (status.awake) "Awake" else "Sleep")
            metrics += IntegrationMetric("Alerts", status.notificationCount.toString())
        }

        if (mailHubBadgeEnabledProvider() && haBridge?.isReady() == true) {
            val mailBadge = fetchMailHubBadge(haBridge)
            if (mailBadge != null) {
                metrics += IntegrationMetric(
                    label = "Mail Hub",
                    value = mailBadge.label,
                    isAlert = mailBadge.keepaliveAlert,
                )
                if (mailBadge.keepaliveAlert) isAlert = true
            }
        }

        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = subtitle,
            badge = badge,
            isAlert = isAlert,
            metrics = metrics.take(3),
            quickActions = listOf(
                IntegrationQuickAction("open", "Open", "phone_android"),
                IntegrationQuickAction("wake", "Wake", "bolt"),
            ),
        )
    }

    override suspend fun executeQuickAction(actionId: String): Result<String> = when (actionId) {
        "wake" -> apiClient.sendAction(VirtualAndroidAction.WAKE).map { "Virtual Android woken" }
        "home" -> apiClient.sendAction(VirtualAndroidAction.HOME).map { "Home sent" }
        else -> Result.failure(IllegalArgumentException("Unsupported action: $actionId"))
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? {
        val url = apiClient.baseUrl()
        if (!enabledProvider() || url.isEmpty()) return null
        return PwaLaunchSpec(url = url, title = displayName, allowEmbedded = true)
    }

    companion object {
        suspend fun fetchMailHubBadge(haBridge: HaPanelAuthBridge): VirtualAndroidMailHubBadge? {
            if (!haBridge.isReady()) return null
            val states = haBridge.getStatesByPrefix("mail_hub").getOrDefault(emptyList())
            if (states.isEmpty()) return null
            var unread = 0
            var keepaliveAlert = false
            states.forEach { obj ->
                val eid = obj.optString("entity_id").lowercase()
                val stateVal = obj.optString("state").trim().lowercase()
                if (eid.contains("unread") && eid.startsWith("sensor.")) {
                    val parsed = stateVal.toIntOrNull()
                    if (parsed != null && parsed > unread) unread = parsed
                }
                if (eid.contains("keepalive") && stateVal in setOf("problem", "on", "overdue", "error", "warning")) {
                    keepaliveAlert = true
                }
            }
            val label = when {
                keepaliveAlert -> "Keepalive!"
                unread > 0 -> "$unread unread"
                else -> "OK"
            }
            return VirtualAndroidMailHubBadge(unreadCount = unread, keepaliveAlert = keepaliveAlert, label = label)
        }
    }
}
