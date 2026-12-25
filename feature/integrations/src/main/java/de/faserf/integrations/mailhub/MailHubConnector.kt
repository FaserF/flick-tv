// SPDX-License-Identifier: MIT
package de.faserf.integrations.mailhub

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec

/**
 * HA-native Mail Hub connector (`ha-mail-hub`):
 * reads `mail_hub` unread & keepalive sensors via HA REST bridge and opens the `/mail-hub` Custom Panel.
 */
class MailHubConnector(
    private val haBridge: HaPanelAuthBridge,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.MAIL_HUB
    override val displayName: String = "Mail Hub"
    override val connectionMode: ConnectionMode
        get() = if (haBridge.isReady()) ConnectionMode.HA_BRIDGE else ConnectionMode.UNCONFIGURED

    override fun isConfigured(): Boolean = haBridge.isReady()

    override suspend fun healthCheck(): IntegrationHealth = haBridge.pingHealth()

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val states = haBridge.getStatesByPrefix("mail_hub").getOrDefault(emptyList())
        val metrics = states.take(3).map { obj ->
            val name = obj.optJSONObject("attributes")?.optString("friendly_name").orEmpty()
                .ifBlank { obj.optString("entity_id").substringAfter('.') }
            val unit = obj.optJSONObject("attributes")?.optString("unit_of_measurement").orEmpty()
            val stateVal = obj.optString("state")
            IntegrationMetric(
                label = name.take(22),
                value = "$stateVal $unit".trim(),
                isAlert = obj.optString("entity_id").contains("keepalive", ignoreCase = true) &&
                    stateVal.lowercase() in setOf("problem", "on", "overdue", "error"),
            )
        }
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = if (states.isNotEmpty()) "${states.size} live mail sensors" else "Open Mail Hub panel",
            badge = if (states.isNotEmpty()) "LIVE" else "HA",
            isAlert = metrics.any { it.isAlert },
            metrics = metrics,
        )
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? =
        haBridge.buildPanelLaunchSpec(PANEL_PATH, displayName)

    companion object {
        const val PANEL_PATH = "mail-hub"
    }
}
