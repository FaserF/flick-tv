package de.faserf.hermesjarvis

import android.content.Context
import de.faserf.notify.AutopilotStatusBadge
import de.faserf.notify.ScreensaverApplianceCard
import org.json.JSONObject
import java.io.File

/**
 * Live-Cards parser (`appliances` + `autopilot`) and offline retry-cache helper for
 * [HermesTvDreamService] and [HermesTvDreamConfig].
 */
internal object HermesTvDreamLiveHelper {
    private const val BASE_REFRESH_MS = 60_000L
    private const val MAX_RETRY_BACKOFF_MS = 300_000L
    private const val CACHE_TTL_MS = 12 * 3600_000L

    fun computeRefreshDelayMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return BASE_REFRESH_MS
        val shift = (consecutiveFailures - 1).coerceIn(0, 3)
        return (BASE_REFRESH_MS * (1L shl shift)).coerceAtMost(MAX_RETRY_BACKOFF_MS)
    }

    fun extractLiveCardsAndKpis(json: JSONObject): Pair<List<TvDreamInsightCard>, List<String>> {
        val cards = mutableListOf<TvDreamInsightCard>()
        val kpis = mutableListOf<String>()

        json.optJSONObject("autopilot")?.let { apObj ->
            val badge = AutopilotStatusBadge.fromJson(apObj)
            if (badge.label.isNotBlank()) {
                val pill = if (badge.pendingApprovals > 0) {
                    "⚡ ${badge.label}: ${badge.pendingApprovals}"
                } else {
                    "⚡ ${badge.label}"
                }
                kpis.add(pill)
            }
        }

        val appArr = json.optJSONArray("appliances")
            ?: json.optJSONObject("smarthome")?.optJSONArray("appliance_cards")
        if (appArr != null) {
            for (i in 0 until appArr.length()) {
                val obj = appArr.optJSONObject(i) ?: continue
                val item = ScreensaverApplianceCard.fromJson(obj)
                if (item.name.isBlank()) continue
                val progress = item.progressPercent?.let { "$it%" }.orEmpty()
                val eta = item.etaLabel.ifBlank { item.etaMinutes?.let { "${it}m" }.orEmpty() }
                val sub = listOf(item.stateLabel, progress, eta).filter(String::isNotBlank).joinToString(" · ")
                cards.add(
                    TvDreamInsightCard(
                        category = if (item.urgent) "KÜCHE · DRINGEND" else "KÜCHE & GERÄTE",
                        icon = item.icon.ifBlank { "🍳" },
                        title = item.name,
                        subtitle = sub.ifBlank { item.stateLabel },
                        accentHex = if (item.urgent) "#EF4444" else item.accentHex,
                    ),
                )
                kpis.add("${item.icon.ifBlank { "🍳" }} ${item.name}: ${eta.ifBlank { item.stateLabel }}")
            }
        }
        return cards to kpis
    }

    fun isCacheFresh(file: File, nowMs: Long = System.currentTimeMillis()): Boolean =
        file.exists() && file.length() >= 10 && (nowMs - file.lastModified()) <= CACHE_TTL_MS
}
