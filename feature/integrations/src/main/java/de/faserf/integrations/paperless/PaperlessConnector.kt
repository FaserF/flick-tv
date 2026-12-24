// SPDX-License-Identifier: MIT
package de.faserf.integrations.paperless

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HealthStatus
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationQuickAction
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec

class PaperlessConnector(
    private val baseUrlProvider: () -> String,
    private val client: PaperlessClient,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.PAPERLESS_NGX
    override val displayName: String = "Paperless-ngx"
    override val connectionMode: ConnectionMode
        get() = if (client.isConfigured()) ConnectionMode.DIRECT else ConnectionMode.UNCONFIGURED

    override fun isConfigured(): Boolean = client.isConfigured()

    override suspend fun healthCheck(): IntegrationHealth {
        if (!isConfigured()) return IntegrationHealth(HealthStatus.UNCONFIGURED, connectionMode, detail = "Not configured")
        val start = System.currentTimeMillis()
        return client.fetchRecentDocuments(pageSize = 1).fold(
            onSuccess = { (count, _) ->
                IntegrationHealth(HealthStatus.OK, connectionMode, System.currentTimeMillis() - start, "$count docs")
            },
            onFailure = { err ->
                IntegrationHealth(HealthStatus.OFFLINE, connectionMode, System.currentTimeMillis() - start, err.message.orEmpty())
            },
        )
    }

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val recent = client.fetchRecentDocuments(pageSize = 3).getOrNull()
        val count = recent?.first ?: 0
        val docs = recent?.second.orEmpty()
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = docs.firstOrNull()?.title ?: "Ready to upload PDFs & scans",
            badge = if (count > 0) "$count" else "DOC",
            metrics = docs.map { IntegrationMetric(it.title.take(22), it.created.take(10)) },
            quickActions = quickActions(),
        )
    }

    override fun quickActions(): List<IntegrationQuickAction> = listOf(
        IntegrationQuickAction("scan", "Scan Document", "document_scanner"),
    )

    override suspend fun executeQuickAction(actionId: String): Result<String> = when (actionId) {
        "scan" -> Result.success("open_document_picker")
        else -> super.executeQuickAction(actionId)
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (!base.startsWith("http")) return null
        return PwaLaunchSpec(url = base, title = displayName)
    }
}
