// SPDX-License-Identifier: MIT
package de.faserf.integrations.openwrt

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationQuickAction
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec
import org.json.JSONObject

/**
 * HA-native OpenWrt connector (`ha-openwrt`):
 * reads router vitals, offers 1-tap Wake-on-LAN & Guest Wi-Fi toggle, and launches `/openwrt` panel.
 */
class OpenWrtConnector(
    private val haBridge: HaPanelAuthBridge,
    private val defaultWolMacProvider: () -> String = { "" },
    private val guestWifiEntityProvider: () -> String = { "" },
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.OPENWRT
    override val displayName: String = "OpenWrt"
    override val connectionMode: ConnectionMode
        get() = if (haBridge.isReady()) ConnectionMode.HA_BRIDGE else ConnectionMode.UNCONFIGURED

    override fun isConfigured(): Boolean = haBridge.isReady()

    override suspend fun healthCheck(): IntegrationHealth = haBridge.pingHealth()

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val states = haBridge.getStatesByPrefix("openwrt").getOrDefault(emptyList())
        val metrics = states.take(3).map { obj ->
            val attrs = obj.optJSONObject("attributes")
            val name = attrs?.optString("friendly_name").orEmpty().ifBlank { obj.optString("entity_id").substringAfter('.') }
            val unit = attrs?.optString("unit_of_measurement").orEmpty()
            IntegrationMetric(label = name.take(20), value = "${obj.optString("state")} $unit".trim())
        }
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = if (states.isNotEmpty()) "${states.size} router entities" else "Open OpenWrt panel",
            badge = if (states.isNotEmpty()) "OK" else "HA",
            metrics = metrics,
            quickActions = quickActions(),
        )
    }

    override fun quickActions(): List<IntegrationQuickAction> = buildList {
        add(IntegrationQuickAction("wol", "Wake-on-LAN", "power_settings_new"))
        if (guestWifiEntityProvider().isNotBlank()) {
            add(IntegrationQuickAction("guest_wifi", "Toggle Guest Wi-Fi", "wifi"))
        }
    }

    override suspend fun executeQuickAction(actionId: String): Result<String> = when (actionId) {
        "wol" -> {
            val mac = defaultWolMacProvider().trim()
            val payload = if (mac.isNotEmpty()) JSONObject().put("mac", mac) else JSONObject()
            haBridge.callService("openwrt", "wake_on_lan", payload).map { "WoL sent" }
        }
        "guest_wifi" -> {
            val entity = guestWifiEntityProvider().trim()
            if (entity.isEmpty()) Result.failure(IllegalStateException("Guest Wi-Fi entity not configured"))
            else haBridge.callService("switch", "toggle", JSONObject().put("entity_id", entity)).map { "Guest Wi-Fi toggled" }
        }
        else -> super.executeQuickAction(actionId)
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? =
        haBridge.buildPanelLaunchSpec(PANEL_PATH, displayName)

    companion object {
        const val PANEL_PATH = "openwrt"
    }
}
