package de.faserf.hermesjarvis

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.SmartFeedEngine
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HermesInsight(
    val id: String,
    val badge: String,
    val title: String,
    val body: String,
    val accentHex: String = "#38BDF8",
    val timestamp: String = nowLabel(),
)

data class EcosystemServiceHealth(
    val name: String,
    val detail: String,
    val ok: Boolean,
)

private fun nowLabel(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

/**
 * Aggregates live Home Assistant context, Seerr recommendations, Hermes Hub tips,
 * OmniRoute AI suggestions, and local ecosystem health into structured insights for the TV UI.
 */
object HermesIntelligenceClient {
    fun buildServiceHealth(cfg: FaserfRuntimeConfig, ambilightEnabled: Boolean): List<EcosystemServiceHealth> = listOf(
        EcosystemServiceHealth("HA", if (cfg.haConfigured) "Connected" else "Setup", cfg.haConfigured),
        EcosystemServiceHealth("MQTT", if (cfg.mqttConfigured) "Live" else "Off", cfg.mqttConfigured),
        EcosystemServiceHealth("Media Hub", if (cfg.mediaHubConfigured) "Linked" else "Auto", cfg.mediaHubConfigured),
        EcosystemServiceHealth("Hermes", if (cfg.hermesConfigured) "Ready" else "Local", cfg.hermesConfigured),
        EcosystemServiceHealth("ADB", if (cfg.localAdbEnabled) "On" else "Off", cfg.localAdbEnabled),
        EcosystemServiceHealth("Ambilight", if (ambilightEnabled) "Active" else "Off", ambilightEnabled),
    )

    suspend fun fetchAutoBriefing(
        cfg: FaserfRuntimeConfig,
        vitals: JSONObject,
        ambilightEnabled: Boolean,
    ): HermesInsight {
        val haCards = SmartFeedEngine.fetchHaBriefingCards(cfg)
        val hub = SmartFeedEngine.fetchHermesHubTip(cfg, isPhone = false)
        val omni = SmartFeedEngine.fetchOmniRouteTip(cfg, isPhone = false)
        val seerrPick = SeerrWallpaperEngine.peekCached().firstOrNull()
        val ramPct = vitals.optInt("ram_used_pct", 0)
        val freeGb = "%.1f".format(vitals.optDouble("storage_free_gb", 0.0))

        val lines = buildList {
            if (haCards.isNotEmpty()) {
                haCards.forEach { card ->
                    add("• ${card.badge}: ${card.title} (${card.subtitle})")
                }
            } else if (cfg.haConfigured) {
                add("• Home Assistant connected — no active alerts reported.")
            } else {
                add("• Pair Home Assistant via QR Sign-In to see live lights, sensors & weather.")
            }
            add("• Ambilight: ${if (ambilightEnabled) "Active — syncing screen colors to enabled lights" else "Standby — tap Ambilight chip above to start"}")
            if (seerrPick != null) {
                add("• Tonight's Pick: ${seerrPick.title}${if (seerrPick.rating.isNotBlank()) " (★ ${seerrPick.rating})" else ""}")
            }
            if (hub != null) add("• Hermes Hub: ${hub.title} — ${hub.subtitle}")
            if (!omni.isNullOrBlank()) add("• AI Suggestion: $omni")
            add("• TV Health: RAM $ramPct% · Storage Free $freeGb GB")
        }

        return HermesInsight(
            id = "auto_${System.currentTimeMillis()}",
            badge = "LIVE OVERVIEW",
            title = "Smart Home & TV Briefing",
            body = lines.joinToString("\n"),
            accentHex = "#38BDF8",
        )
    }

    suspend fun fetchLightsInsight(cfg: FaserfRuntimeConfig, ambilightEnabled: Boolean): HermesInsight {
        val haCards = SmartFeedEngine.fetchHaBriefingCards(cfg)
        val lights = haCards.firstOrNull { it.id == "ha_lights" }
        val alert = haCards.firstOrNull { it.id == "ha_alert" }
        val weather = haCards.firstOrNull { it.id == "ha_weather" }
        val text = buildString {
            appendLine(lights?.title ?: "No active lights reported (or HA unavailable).")
            appendLine("Ambilight sync: ${if (ambilightEnabled) "ON" else "OFF"}")
            alert?.let { appendLine("Active alert: ${it.title}") }
            weather?.let { appendLine("Weather: ${it.title} · ${it.subtitle}") }
        }.trim()
        return HermesInsight(
            id = "lights_${System.currentTimeMillis()}",
            badge = "LIGHTS & ROOMS",
            title = "Lighting & Ambilight Status",
            body = text,
            accentHex = "#FBBF24",
        )
    }

    suspend fun fetchMovieInsight(cfg: FaserfRuntimeConfig): HermesInsight {
        val seerr = SeerrWallpaperEngine.fetchRecommendations(cfg).ifEmpty { SeerrWallpaperEngine.peekCached() }
        val omni = SmartFeedEngine.fetchOmniRouteTip(cfg, isPhone = false)
        val body = buildString {
            if (seerr.isNotEmpty()) {
                seerr.take(3).forEachIndexed { idx, item ->
                    val meta = listOf(item.year, if (item.rating.isNotBlank()) "★ ${item.rating}" else "").filter { it.isNotBlank() }.joinToString(" · ")
                    appendLine("${idx + 1}. ${item.title}${if (meta.isNotBlank()) " ($meta)" else ""}")
                }
            } else {
                appendLine("Open Movies & TV to browse Jellyfin Continue Watching, Live TV & Seerr.")
            }
            if (!omni.isNullOrBlank()) appendLine("\nAI Pick: $omni")
        }.trim()
        return HermesInsight(
            id = "movie_${System.currentTimeMillis()}",
            badge = "CINEMA PICKS",
            title = "Recommended for Tonight",
            body = body,
            accentHex = "#818CF8",
        )
    }

    fun buildFleetInsight(cfg: FaserfRuntimeConfig, vitals: JSONObject, ambilightEnabled: Boolean): HermesInsight {
        val ramPct = vitals.optInt("ram_used_pct", 0)
        val freeGb = "%.1f".format(vitals.optDouble("storage_free_gb", 0.0))
        val body = buildString {
            appendLine("Device: ${vitals.optString("manufacturer")} ${vitals.optString("model")} (Android ${vitals.optString("android_version")})")
            appendLine("CPU: ${vitals.optInt("cpu_percent")}%  ·  RAM: $ramPct%  ·  Free Storage: $freeGb GB")
            appendLine("Home Assistant: ${if (cfg.haConfigured) "Connected" else "Pending"}  ·  MQTT: ${if (cfg.mqttConfigured) "Live" else "Off"}")
            appendLine("Media Hub: ${if (cfg.mediaHubConfigured) "Linked" else "Auto"}  ·  Local ADB: ${if (cfg.localAdbEnabled) "On" else "Off"}  ·  Ambilight: ${if (ambilightEnabled) "ON" else "OFF"}")
        }.trim()
        return HermesInsight(
            id = "fleet_${System.currentTimeMillis()}",
            badge = "FLEET & TV HEALTH",
            title = "Diagnostics Snapshot",
            body = body,
            accentHex = "#2DD4BF",
        )
    }
}
