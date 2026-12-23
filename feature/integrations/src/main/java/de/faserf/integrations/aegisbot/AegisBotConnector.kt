// SPDX-License-Identifier: MIT
package de.faserf.integrations.aegisbot

import de.faserf.integration.ConnectionMode
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.HealthStatus
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationHealth
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec
import de.faserf.integration.resolveConnectionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Dual-mode AegisBot connector (`AegisBot` direct `:8077/api/v1/...` or `ha-aegisbot` HA panel).
 */
class AegisBotConnector(
    private val directUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val haBridge: HaPanelAuthBridge,
    private val client: OkHttpClient = defaultClient,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.AEGIS_BOT
    override val displayName: String = "AegisBot"
    override val connectionMode: ConnectionMode
        get() = resolveConnectionMode(directUrlProvider(), haBridge.normalizedBaseUrl(), haBridge.isReady())

    override fun isConfigured(): Boolean = connectionMode != ConnectionMode.UNCONFIGURED

    override suspend fun healthCheck(): IntegrationHealth = withContext(Dispatchers.IO) {
        val direct = directUrlProvider().trim().trimEnd('/')
        if (direct.startsWith("http")) {
            val start = System.currentTimeMillis()
            return@withContext runCatching {
                val req = Request.Builder().url("$direct/api/v1/health").apply {
                    tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") }
                }.get().build()
                client.newCall(req).execute().use { resp ->
                    val status = if (resp.isSuccessful) HealthStatus.OK else HealthStatus.DEGRADED
                    IntegrationHealth(status, connectionMode, System.currentTimeMillis() - start, "HTTP ${resp.code}")
                }
            }.getOrElse { err ->
                IntegrationHealth(HealthStatus.OFFLINE, connectionMode, System.currentTimeMillis() - start, err.message.orEmpty())
            }
        }
        haBridge.pingHealth()
    }

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val metrics = mutableListOf<IntegrationMetric>()
        var alertCount = 0
        val direct = directUrlProvider().trim().trimEnd('/')
        if (direct.startsWith("http")) {
            val status = fetchDirectSummary(direct)
            if (status != null) {
                alertCount = status.optInt("open_incidents", 0)
                metrics.add(IntegrationMetric("Incidents", alertCount.toString(), isAlert = alertCount > 0))
                metrics.add(IntegrationMetric("Status", status.optString("status", "ok")))
            }
        } else if (haBridge.isReady()) {
            haBridge.getStatesByPrefix("aegisbot").getOrDefault(emptyList()).take(2).forEach { o ->
                metrics.add(IntegrationMetric(o.optString("entity_id").substringAfter('.').take(16), o.optString("state")))
            }
        }
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = if (alertCount > 0) "$alertCount open alerts" else "Security nominal",
            badge = if (alertCount > 0) "$alertCount" else "OK",
            isAlert = alertCount > 0,
            metrics = metrics,
        )
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? {
        val direct = directUrlProvider().trim().trimEnd('/')
        if (direct.startsWith("http")) {
            val headers = tokenProvider().trim().takeIf { it.isNotEmpty() }
                ?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
            return PwaLaunchSpec(url = direct, title = displayName, authHeaders = headers)
        }
        return haBridge.buildPanelLaunchSpec(PANEL_PATH, displayName)
    }

    private fun fetchDirectSummary(base: String): JSONObject? = runCatching {
        val req = Request.Builder().url("$base/api/v1/status").apply {
            tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") }
        }.get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
        }
    }.getOrNull()

    companion object {
        const val PANEL_PATH = "aegisbot"
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
