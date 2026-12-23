// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HealthStatus
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec

class DbfConnector(
    private val client: DbfApiClient,
    private val favoriteStationsProvider: () -> List<String>,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.DBF
    override val displayName: String = "DBF Departures"
    override val connectionMode: ConnectionMode = ConnectionMode.DIRECT

    override fun isConfigured(): Boolean = favoriteStationsProvider().any { it.isNotBlank() }

    override suspend fun healthCheck(): IntegrationHealth {
        val station = favoriteStationsProvider().firstOrNull { it.isNotBlank() }
            ?: return IntegrationHealth(HealthStatus.UNCONFIGURED, connectionMode, detail = "No station set")
        val start = System.currentTimeMillis()
        return client.fetchDepartures(station, limit = 1).fold(
            onSuccess = {
                IntegrationHealth(HealthStatus.OK, connectionMode, System.currentTimeMillis() - start, station)
            },
            onFailure = { err ->
                IntegrationHealth(HealthStatus.OFFLINE, connectionMode, System.currentTimeMillis() - start, err.message.orEmpty())
            },
        )
    }

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val station = favoriteStationsProvider().firstOrNull { it.isNotBlank() } ?: "Station"
        val board = client.fetchDepartures(station, limit = 3).getOrNull()
        val first = board?.departures?.firstOrNull()
        val alert = board?.nextAlertDeparture(minDelayMinutes = 5)
        val metrics = board?.departures?.take(3)?.map { dep ->
            val delay = if (dep.isCancelled) "CANCEL" else if (dep.effectiveDelayMinutes > 0) "+${dep.effectiveDelayMinutes}m" else "OK"
            IntegrationMetric(
                label = "${dep.train} → ${dep.destination}".take(24),
                value = "${dep.scheduledDeparture} $delay",
                isAlert = dep.isCancelled || dep.effectiveDelayMinutes >= 5,
            )
        }.orEmpty()
        return IntegrationWidgetSnapshot(
            id = id,
            title = station,
            subtitle = first?.let { "${it.train} ${it.scheduledDeparture} • Pl. ${it.platform}" } ?: "No departures",
            badge = alert?.let { if (it.isCancelled) "CANCEL" else "+${it.effectiveDelayMinutes}m" } ?: "LIVE",
            isAlert = alert != null,
            metrics = metrics,
        )
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec {
        val station = favoriteStationsProvider().firstOrNull { it.isNotBlank() }.orEmpty()
        val url = if (station.isNotBlank()) "${client.normalizedBaseUrl()}/$station" else client.normalizedBaseUrl()
        return PwaLaunchSpec(url = url, title = "DBF Departures")
    }
}
