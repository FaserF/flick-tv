// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import androidx.compose.ui.graphics.Color
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.integration.IntegrationId
import de.faserf.integration.live.LiveIntegrationFormatter
import de.faserf.integration.live.LiveIntegrationHealth
import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitStationBoard
import de.faserf.integrations.IntegrationsRegistryFactory
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal data class LiveWidgetCardData(
    val title: String,
    val subtitle: String,
    val badge: String,
    val metrics: List<String> = emptyList(),
    val health: LiveIntegrationHealth = LiveIntegrationHealth.OK,
)

internal data class DbfWidgetState(
    val board: TransitStationBoard,
    val displayDepartures: List<TransitDeparture>,
    val walkMinutes: Int,
)

private val liveWidgetHttpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)

private val directConnectorMap = listOf(
    IntegrationId.TAILSCALE to SmartWidgetId.TAILSCALE,
    IntegrationId.SHIELD_DNS to SmartWidgetId.SHIELD_DNS,
    IntegrationId.AEGIS_BOT to SmartWidgetId.AEGIS_BOT,
    IntegrationId.PAPERLESS_NGX to SmartWidgetId.PAPERLESS_NGX,
    IntegrationId.FINANCE_HUB to SmartWidgetId.FINANCE_HUB,
    IntegrationId.OPENWRT to SmartWidgetId.OPENWRT,
)

private val haSnapshotKeyMap = listOf(
    "finance_hub" to SmartWidgetId.FINANCE_HUB,
    "openwrt" to SmartWidgetId.OPENWRT,
    "shield_dns" to SmartWidgetId.SHIELD_DNS,
    "aegis_bot" to SmartWidgetId.AEGIS_BOT,
    "paperless_ngx" to SmartWidgetId.PAPERLESS_NGX,
    "tailscale" to SmartWidgetId.TAILSCALE,
)

internal fun liveHealthAccent(health: LiveIntegrationHealth): Color = when (health) {
    LiveIntegrationHealth.OK -> Color(0xFF34D399)
    LiveIntegrationHealth.WARN -> Color(0xFFFBBF24)
    LiveIntegrationHealth.ERROR -> Color(0xFFF87171)
    LiveIntegrationHealth.OFFLINE -> Color(0xFF94A3B8)
}

internal fun walkAdviceColor(reachability: TransitReachability): Color = when (reachability) {
    TransitReachability.LEAVE_IN_X -> Color(0xFF34D399)
    TransitReachability.LEAVE_NOW -> Color(0xFFFBBF24)
    TransitReachability.UNREACHABLE -> Color(0xFFFA233B)
    TransitReachability.UNKNOWN -> Color(0xFF94A3B8)
}

/**
 * Loads live integration card snapshots using Smart Split routing:
 * 1) Local OS state for Private DNS
 * 2) Direct API connectors via [IntegrationsRegistryFactory]
 * 3) Home Assistant `/api/states` fallback/enrichment via [LiveIntegrationFormatter]
 */
internal suspend fun loadLiveIntegrationCards(
    context: Context,
    german: Boolean,
): Map<SmartWidgetId, LiveWidgetCardData> = withContext(Dispatchers.IO) {
    val result = LinkedHashMap<SmartWidgetId, LiveWidgetCardData>()
    val configStore = EcosystemConfigStore.get(context)
    val eco = configStore.current

    // 1) Local OS Private DNS status
    runCatching {
        val state = PrivateDnsController.create(context).currentState()
        val label = state.displayLabel()
        val subtitle = when (state.mode) {
            PrivateDnsMode.OFF -> if (german) "Deaktiviert · Tippen zum Wechseln" else "Disabled · Tap to cycle"
            PrivateDnsMode.OPPORTUNISTIC -> if (german) "Automatisch (System DoT)" else "Automatic (System DoT)"
            PrivateDnsMode.HOSTNAME -> if (german) "DoT aktiv: $label" else "DoT active: $label"
        }
        val badge = when (state.mode) {
            PrivateDnsMode.OFF -> if (german) "AUS" else "OFF"
            PrivateDnsMode.OPPORTUNISTIC -> "AUTO"
            PrivateDnsMode.HOSTNAME -> "DoT"
        }
        val health = if (state.mode == PrivateDnsMode.OFF) LiveIntegrationHealth.WARN else LiveIntegrationHealth.OK
        val tierLabel = state.elevationTier.name.lowercase().replace('_', ' ')
        result[SmartWidgetId.PRIVATE_DNS] = LiveWidgetCardData(
            title = "Private DNS",
            subtitle = subtitle,
            badge = badge,
            metrics = listOf(label, tierLabel),
            health = health,
        )
    }

    // 2) Direct API connectors
    val registry = runCatching { IntegrationsRegistryFactory.build(context, configStore) }.getOrNull()
    if (registry != null) {
        for ((integrationId, widgetId) in directConnectorMap) {
            val connector = registry.get(integrationId) ?: continue
            if (!runCatching { connector.isConfigured() }.getOrDefault(false)) continue
            val snapshot = runCatching { connector.fetchWidgetSnapshot() }.getOrNull() ?: continue
            val hasData = snapshot.metrics.isNotEmpty() || snapshot.subtitle.isNotBlank() || snapshot.badge.isNotBlank()
            if (!hasData) continue
            val badgeLower = snapshot.badge.lowercase()
            val hasAlert = snapshot.isAlert || snapshot.metrics.any { it.isAlert }
            val health = when {
                hasAlert -> LiveIntegrationHealth.ERROR
                badgeLower.contains("offline") -> LiveIntegrationHealth.OFFLINE
                badgeLower.contains("warn") || badgeLower.contains("off") || badgeLower.contains("pause") ->
                    LiveIntegrationHealth.WARN
                else -> LiveIntegrationHealth.OK
            }
            val metrics = snapshot.metrics.take(3).map { metric ->
                if (metric.label.isNotBlank() && metric.value.isNotBlank()) "${metric.label}: ${metric.value}"
                else metric.value.ifBlank { metric.label }
            }
            result[widgetId] = LiveWidgetCardData(
                title = snapshot.title.ifBlank { widgetFallbackTitle(widgetId) },
                subtitle = snapshot.subtitle.ifBlank { widgetFallbackSubtitle(widgetId, german) },
                badge = snapshot.badge.ifBlank { LiveIntegrationFormatter.formatHealthBadge(health, german) },
                metrics = metrics,
                health = health,
            )
        }
    }

    // 3) Home Assistant /api/states enrichment/fallback
    val haUrl = eco.haUrl.trim().trimEnd('/')
    if (haUrl.startsWith("http") && eco.haToken.isNotBlank()) {
        val haSnapshots = runCatching {
            val req = Request.Builder()
                .url("$haUrl/api/states")
                .header("Authorization", "Bearer ${eco.haToken}")
                .build()
            liveWidgetHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyMap()
                val arr = JSONArray(resp.body?.string().orEmpty())
                LiveIntegrationFormatter.extractFromHaStates(arr, german)
            }
        }.getOrDefault(emptyMap())

        for ((haKey, widgetId) in haSnapshotKeyMap) {
            val snap = haSnapshots[haKey] ?: continue
            val existing = result[widgetId]
            if (existing == null || existing.metrics.isEmpty() || existing.health == LiveIntegrationHealth.OFFLINE) {
                val subtitle = listOf(snap.headline, snap.subtitle)
                    .filter(String::isNotBlank)
                    .joinToString(" · ")
                    .ifBlank { widgetFallbackSubtitle(widgetId, german) }
                result[widgetId] = LiveWidgetCardData(
                    title = snap.title.ifBlank { widgetFallbackTitle(widgetId) },
                    subtitle = subtitle,
                    badge = snap.badge.ifBlank { LiveIntegrationFormatter.formatHealthBadge(snap.health, german) },
                    metrics = snap.metrics.take(3),
                    health = snap.health,
                )
            }
        }
    }

    result
}

internal suspend fun loadDbfWidgetBoard(
    baseUrl: String,
    station: String,
    walkMinutes: Int,
    german: Boolean,
): DbfWidgetState? = withContext(Dispatchers.IO) {
    if (station.isBlank()) return@withContext null
    runCatching {
        val encoded = URLEncoder.encode(station, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val req = Request.Builder()
            .url("$baseUrl/$encoded.json")
            .header("Accept", "application/json")
            .build()
        liveWidgetHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = normalizeDbfCancelFlags(resp.body?.string().orEmpty())
            val board = TransitDepartureFormatter.parseDbfJson(station, raw, limit = 8)
                .takeIf { it.departures.isNotEmpty() } ?: return@use null
            val groups = TransitLocationResolver.groupByDirection(board.departures, german)
            val reachableByDir = groups.mapNotNull { group ->
                group.departures.firstOrNull { dep ->
                    val reach = TransitLocationResolver.computeWalkAdvice(dep, walkMinutes, german).reachability
                    reach != TransitReachability.UNREACHABLE
                }
            }.take(2)
            val display = reachableByDir.ifEmpty { board.departures.take(2) }
            DbfWidgetState(board = board, displayDepartures = display, walkMinutes = walkMinutes)
        }
    }.getOrNull()
}

private fun normalizeDbfCancelFlags(json: String): String {
    if (!json.contains("\"isCancelled\"") && !json.contains("\"cancelled\"")) return json
    return runCatching {
        val normalize: (JSONArray) -> Unit = { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                for (k in arrayOf("isCancelled", "cancelled")) {
                    val v = obj.opt(k)
                    if (v is Number) obj.put(k, v.toInt() == 1)
                }
            }
        }
        val trimmed = json.trim()
        if (trimmed.startsWith("[")) JSONArray(trimmed).also(normalize).toString()
        else JSONObject(trimmed).also { it.optJSONArray("departures")?.let(normalize) }.toString()
    }.getOrDefault(json)
}

internal fun widgetFallbackTitle(id: SmartWidgetId): String = when (id) {
    SmartWidgetId.PRIVATE_DNS -> "Private DNS"
    SmartWidgetId.TAILSCALE -> "Tailscale"
    SmartWidgetId.FINANCE_HUB -> "Finance Hub"
    SmartWidgetId.OPENWRT -> "OpenWrt"
    SmartWidgetId.SHIELD_DNS -> "Shield DNS"
    SmartWidgetId.AEGIS_BOT -> "Aegis Bot"
    SmartWidgetId.PAPERLESS_NGX -> "Paperless-ngx"
    else -> id.name
}

internal fun widgetFallbackSubtitle(id: SmartWidgetId, german: Boolean): String = when (id) {
    SmartWidgetId.PRIVATE_DNS -> if (german) "Status nicht verfügbar · Tippen zum Wechseln" else "Status unavailable · Tap to cycle"
    SmartWidgetId.TAILSCALE -> if (german) "Nicht konfiguriert oder offline" else "Not configured or offline"
    SmartWidgetId.FINANCE_HUB -> if (german) "Keine HA-Finanzsensoren gefunden" else "No HA finance sensors found"
    SmartWidgetId.OPENWRT -> if (german) "Keine Router-Telemetrie verfügbar" else "No router telemetry available"
    SmartWidgetId.SHIELD_DNS -> if (german) "Nicht konfiguriert oder offline" else "Not configured or offline"
    SmartWidgetId.AEGIS_BOT -> if (german) "Nicht konfiguriert oder offline" else "Not configured or offline"
    SmartWidgetId.PAPERLESS_NGX -> if (german) "Nicht konfiguriert oder offline" else "Not configured or offline"
    else -> ""
}

internal fun widgetFallbackBadge(id: SmartWidgetId, german: Boolean): String = when (id) {
    SmartWidgetId.PRIVATE_DNS -> "DNS"
    SmartWidgetId.TAILSCALE -> "VPN"
    SmartWidgetId.FINANCE_HUB -> "HA"
    SmartWidgetId.OPENWRT -> "NET"
    SmartWidgetId.SHIELD_DNS -> "SEC"
    SmartWidgetId.AEGIS_BOT -> "BOT"
    SmartWidgetId.PAPERLESS_NGX -> "DOC"
    else -> if (german) "Offline" else "Offline"
}
