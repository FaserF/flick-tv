// SPDX-License-Identifier: MIT
package de.faserf.integrations.financehub

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.HealthStatus
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec

/**
 * HA-native Finance Hub connector (`ha-finance-hub`):
 * reads `finance_hub` sensors via HA REST bridge and opens the `/finance-hub` Custom Panel.
 */
class FinanceHubConnector(
    private val haBridge: HaPanelAuthBridge,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.FINANCE_HUB
    override val displayName: String = "Finance Hub"
    override val connectionMode: ConnectionMode
        get() = if (haBridge.isReady()) ConnectionMode.HA_BRIDGE else ConnectionMode.UNCONFIGURED

    override fun isConfigured(): Boolean = haBridge.isReady()

    override suspend fun healthCheck(): IntegrationHealth = haBridge.pingHealth()

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val states = haBridge.getStatesByPrefix("finance_hub").getOrDefault(emptyList())
        val metrics = states.take(3).map { obj ->
            val name = obj.optJSONObject("attributes")?.optString("friendly_name").orEmpty()
                .ifBlank { obj.optString("entity_id").substringAfter('.') }
            val unit = obj.optJSONObject("attributes")?.optString("unit_of_measurement").orEmpty()
            IntegrationMetric(
                label = name.take(22),
                value = "${obj.optString("state")} $unit".trim(),
            )
        }
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = if (states.isNotEmpty()) "${states.size} live finance sensors" else "Open Finance Hub panel",
            badge = if (states.isNotEmpty()) "LIVE" else "HA",
            metrics = metrics,
        )
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? =
        haBridge.buildPanelLaunchSpec(PANEL_PATH, displayName)

    companion object {
        const val PANEL_PATH = "finance-hub"
    }
}
