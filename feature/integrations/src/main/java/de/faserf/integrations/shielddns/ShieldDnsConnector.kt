// SPDX-License-Identifier: MIT
package de.faserf.integrations.shielddns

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
import de.faserf.integration.resolveConnectionMode
import de.faserf.privatedns.DnsProviderProfile
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Dual-mode ShieldDNS connector (`ShieldDNS` direct API or `ha-shielddns` HA bridge).
 * Includes 1-tap adblock pause, quick domain allow/block, and direct bridge to `privatedns-core`
 * to activate the ShieldDNS DoT hostname as Android Private DNS.
 */
class ShieldDnsConnector(
    private val directUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val dotHostnameProvider: () -> String,
    private val haBridge: HaPanelAuthBridge,
    private val privateDnsController: PrivateDnsController? = null,
    private val client: OkHttpClient = defaultClient,
) : IntegrationConnector {
    override val id: IntegrationId = IntegrationId.SHIELD_DNS
    override val displayName: String = "ShieldDNS"
    override val connectionMode: ConnectionMode
        get() = resolveConnectionMode(directUrlProvider(), haBridge.normalizedBaseUrl(), haBridge.isReady())

    override fun isConfigured(): Boolean = connectionMode != ConnectionMode.UNCONFIGURED

    override suspend fun healthCheck(): IntegrationHealth = withContext(Dispatchers.IO) {
        val direct = directUrlProvider().trim().trimEnd('/')
        if (direct.startsWith("http")) {
            val start = System.currentTimeMillis()
            return@withContext runCatching {
                val req = Request.Builder().url("$direct/api/apps/status").apply {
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
        val direct = directUrlProvider().trim().trimEnd('/')
        val metrics = mutableListOf<IntegrationMetric>()
        if (direct.startsWith("http")) {
            val statusJson = fetchDirectStatus(direct)
            if (statusJson != null) {
                metrics.add(IntegrationMetric("Blocked", statusJson.optInt("blocked", 0).toString()))
                metrics.add(IntegrationMetric("Queries", statusJson.optInt("total", 0).toString()))
            }
        } else if (haBridge.isReady()) {
            haBridge.getStatesByPrefix("shielddns").getOrDefault(emptyList()).take(2).forEach { o ->
                metrics.add(IntegrationMetric(o.optString("entity_id").substringAfter('.').take(16), o.optString("state")))
            }
        }
        val dotHost = dotHostnameProvider().trim()
        if (dotHost.isNotEmpty()) {
            metrics.add(IntegrationMetric("DoT", dotHost.take(24)))
        }
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = dotHost.ifBlank { "DNS protection & routing" },
            badge = "DNS",
            metrics = metrics,
            quickActions = quickActions(),
        )
    }

    override fun quickActions(): List<IntegrationQuickAction> = buildList {
        add(IntegrationQuickAction("pause_5m", "Pause 5m", "pause"))
        add(IntegrationQuickAction("pause_15m", "Pause 15m", "pause"))
        add(IntegrationQuickAction("pause_60m", "Pause 1h", "pause"))
        if (dotHostnameProvider().isNotBlank() && privateDnsController != null) {
            add(IntegrationQuickAction("use_as_dot", "Use as Private DNS", "dns"))
        }
    }

    override suspend fun executeQuickAction(actionId: String): Result<String> = when (actionId) {
        "pause_5m" -> pauseProtection(5)
        "pause_15m" -> pauseProtection(15)
        "pause_60m" -> pauseProtection(60)
        "use_as_dot" -> activateAsAndroidPrivateDns()
        else -> super.executeQuickAction(actionId)
    }

    suspend fun pauseProtection(minutes: Int): Result<String> = withContext(Dispatchers.IO) {
        val direct = directUrlProvider().trim().trimEnd('/')
        if (direct.startsWith("http")) {
            val body = JSONObject().put("minutes", minutes).toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder().url("$direct/api/pause").apply {
                tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") }
            }.post(body).build()
            val directRes = runCatching {
                client.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "ShieldDNS pause HTTP ${resp.code}" }
                    "Paused for ${minutes}m"
                }
            }
            if (directRes.isSuccess) return@withContext directRes
        }
        haBridge.callService("shielddns", "block_domain", JSONObject().put("pause_minutes", minutes))
            .map { "Pause requested via HA" }
    }

    fun activateAsAndroidPrivateDns(): Result<String> {
        val ctrl = privateDnsController ?: return Result.failure(IllegalStateException("PrivateDnsController unavailable"))
        val host = dotHostnameProvider().trim().lowercase()
        if (!DnsProviderProfile.isValidHostname(host)) {
            return Result.failure(IllegalArgumentException("Invalid ShieldDNS DoT hostname: $host"))
        }
        ctrl.store.upsertProvider(
            DnsProviderProfile("shielddns", "ShieldDNS", host, isBuiltIn = false, includeInCycle = true),
        )
        return when (val res = ctrl.setMode(PrivateDnsMode.HOSTNAME, host)) {
            is PrivateDnsApplyResult.Success -> Result.success("Active DoT: $host")
            is PrivateDnsApplyResult.ElevationRequired -> Result.failure(SecurityException(res.reason))
            is PrivateDnsApplyResult.Failure -> Result.failure(IllegalStateException(res.error))
        }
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

    private fun fetchDirectStatus(base: String): JSONObject? = runCatching {
        val req = Request.Builder().url("$base/api/apps/status").apply {
            tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") }
        }.get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
        }
    }.getOrNull()

    companion object {
        const val PANEL_PATH = "shielddns"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
