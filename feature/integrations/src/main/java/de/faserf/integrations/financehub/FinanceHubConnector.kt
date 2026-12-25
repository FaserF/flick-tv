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

data class FinanceSearchHit(
    val id: String,
    val title: String,
    val valueText: String,
    val subtitle: String,
    val isInvoiceOrBill: Boolean,
    val panelPath: String = FinanceHubConnector.PANEL_PATH,
)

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

    suspend fun searchFinance(query: String, maxResults: Int = 8): List<FinanceSearchHit> {
        val ql = query.trim().lowercase()
        val quickShortcuts = listOf(
            FinanceSearchHit("fin:nav:invoices", "Rechnungen & offene Posten", "Öffnen", "Finance Hub · Rechnungen", true, "$PANEL_PATH?tab=invoices"),
            FinanceSearchHit("fin:nav:transactions", "Transaktionen & Ausgaben", "Öffnen", "Finance Hub · Buchungen", false, "$PANEL_PATH?tab=transactions"),
            FinanceSearchHit("fin:nav:accounts", "Konten & Salden", "Öffnen", "Finance Hub · Konten", false, "$PANEL_PATH?tab=accounts"),
            FinanceSearchHit("fin:nav:portfolio", "Depot & Portfolio", "Öffnen", "Finance Hub · Assets", false, "$PANEL_PATH?tab=portfolio"),
        )
        val hits = mutableListOf<FinanceSearchHit>()
        if (isConfigured()) {
            val states = haBridge.getStatesByPrefix("finance_hub").getOrDefault(emptyList())
            states.forEach { obj ->
                val eid = obj.optString("entity_id")
                val attrs = obj.optJSONObject("attributes")
                val name = attrs?.optString("friendly_name").orEmpty().ifBlank { eid.substringAfter('.') }
                val stateVal = obj.optString("state")
                val unit = attrs?.optString("unit_of_measurement").orEmpty()
                val rawAttrs = attrs?.toString().orEmpty().lowercase()
                val isInvoice = eid.contains("invoice", true) || eid.contains("bill", true) ||
                    eid.contains("rechnung", true) || name.contains("rechnung", true)
                val matches = ql.isEmpty() ||
                    name.lowercase().contains(ql) ||
                    eid.lowercase().contains(ql) ||
                    rawAttrs.contains(ql) ||
                    isGeneralFinanceKeyword(ql)
                if (matches && stateVal !in setOf("unavailable", "unknown")) {
                    hits += FinanceSearchHit(
                        id = "fin:$eid",
                        title = name,
                        valueText = "$stateVal $unit".trim(),
                        subtitle = if (isInvoice) "Finance Hub · Rechnung" else "Finance Hub · Live",
                        isInvoiceOrBill = isInvoice,
                    )
                }
            }
        }
        val matchedShortcuts = quickShortcuts.filter { sc ->
            ql.isEmpty() || isGeneralFinanceKeyword(ql) || sc.title.lowercase().contains(ql) || sc.subtitle.lowercase().contains(ql)
        }
        return (hits + matchedShortcuts).distinctBy { it.id }.take(maxResults)
    }

    private fun isGeneralFinanceKeyword(ql: String): Boolean =
        ql in setOf("finanz", "finanzen", "finance", "geld", "konto", "konten", "bank", "rechnung", "rechnungen", "invoice", "bill", "budget", "depot", "ausgaben", "money")

    override fun pwaLaunchSpec(): PwaLaunchSpec? =
        haBridge.buildPanelLaunchSpec(PANEL_PATH, displayName)

    companion object {
        const val PANEL_PATH = "finance-hub"
    }
}
