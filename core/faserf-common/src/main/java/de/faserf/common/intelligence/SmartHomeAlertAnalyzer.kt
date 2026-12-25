// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import org.json.JSONArray
import java.util.Locale

enum class SmartHomeAlertSeverity { CRITICAL, WARNING, INFO }

enum class SmartHomeAlertKind {
    WINDOW_OPEN,
    DOOR_OPEN,
    SECURITY,
    MOTION,
    APPLIANCE_DONE,
    BATTERY_LOW,
}

data class HaEntitySnapshot(
    val entityId: String,
    val domain: String,
    val name: String,
    val state: String,
    val detail: String = "",
    val currentTemp: String = "",
    val brightness: Int = -1,
    val deviceClass: String = "",
    val unit: String = "",
)

data class SmartHomeAlert(
    val id: String,
    val severity: SmartHomeAlertSeverity,
    val kind: SmartHomeAlertKind,
    val title: String,
    val detail: String = "",
    val entityId: String = "",
)

data class SmartHomeInsightSnapshot(
    val alerts: List<SmartHomeAlert>,
    val activeLights: List<String>,
    val lightsOnCount: Int,
    val avgClimateTemp: Double?,
    val powerWatts: Int?,
    val pvWatts: Int?,
    val batterySocPct: Int?,
    val recommendedEntityIds: List<String>,
)

/**
 * Pure-Kotlin analyzer transforming HA live entities or raw `/api/states` JSON into
 * prioritized security/appliance alerts, energy telemetry, and time-of-day favorite rankings.
 */
object SmartHomeAlertAnalyzer {
    private val HOME_FAVORITE_DOMAINS = setOf("light", "climate", "scene", "media_player", "cover", "fan", "lock", "switch")
    private val NOISY_KEYWORDS = listOf(
        "5 ghz", "2.4 ghz", "radio", "wifi", "wi-fi", "router", "reboot", "update",
        "diagnostic", "rssi", "uptime", "led indicator", "status led", "child lock",
    )
    private val SECURITY_CLASSES = setOf("smoke", "gas", "moisture", "tamper", "carbon_monoxide", "problem")
    private val APPLIANCE_KEYWORDS = listOf("washer", "washing", "dryer", "dishwasher", "waschmaschine", "trockner", "spülmaschine", "geschirrspüler")
    private val DONE_STATES = setOf("done", "finished", "complete", "completed", "fertig", "beendet")

    fun fromHaStatesJson(arr: JSONArray): List<HaEntitySnapshot> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val eid = o.optString("entity_id").trim()
            if (eid.isBlank() || '.' !in eid) continue
            val attrs = o.optJSONObject("attributes")
            val domain = eid.substringBefore('.')
            val name = attrs?.optString("friendly_name")?.trim().orEmpty().ifBlank { eid.substringAfter('.') }
            val temp = attrs?.optDouble("current_temperature", Double.NaN)?.takeIf { it.isFinite() }?.let { "%.1f".format(Locale.ROOT, it) }.orEmpty()
            val bri = attrs?.optInt("brightness", -1) ?: -1
            add(
                HaEntitySnapshot(
                    entityId = eid,
                    domain = domain,
                    name = name,
                    state = o.optString("state").trim(),
                    currentTemp = temp,
                    brightness = bri,
                    deviceClass = attrs?.optString("device_class")?.trim().orEmpty(),
                    unit = attrs?.optString("unit_of_measurement")?.trim().orEmpty(),
                ),
            )
        }
    }

    fun analyze(
        entities: List<HaEntitySnapshot>,
        hourOfDay: Int = 12,
        german: Boolean = false,
        maxFavorites: Int = 6,
    ): SmartHomeInsightSnapshot {
        val alerts = mutableListOf<SmartHomeAlert>()
        val activeLights = mutableListOf<String>()
        val climateTemps = mutableListOf<Double>()
        var powerWatts: Int? = null
        var pvWatts: Int? = null
        var batterySoc: Int? = null

        for (e in entities) {
            val stLow = e.state.lowercase(Locale.ROOT)
            if (stLow == "unavailable" || stLow == "unknown" || stLow.isBlank()) continue
            val text = "${e.entityId} ${e.name}".lowercase(Locale.ROOT)
            val isNoisy = NOISY_KEYWORDS.any { text.contains(it) }

            when (e.domain.lowercase(Locale.ROOT)) {
                "light" -> if (stLow == "on" && !isNoisy) activeLights.add(e.name)
                "climate" -> e.currentTemp.toDoubleOrNull()?.let { climateTemps.add(it) }
                "lock" -> if (stLow == "unlocked") {
                    alerts.add(
                        SmartHomeAlert(
                            id = "lock_${e.entityId}",
                            severity = SmartHomeAlertSeverity.CRITICAL,
                            kind = SmartHomeAlertKind.DOOR_OPEN,
                            title = if (german) "Entriegelt: ${e.name}" else "Unlocked: ${e.name}",
                            detail = if (german) "Schloss prüfen" else "Check lock",
                            entityId = e.entityId,
                        ),
                    )
                }
                "binary_sensor" -> {
                    val dc = e.deviceClass.lowercase(Locale.ROOT)
                    if (stLow == "on") {
                        when {
                            dc in SECURITY_CLASSES -> alerts.add(
                                SmartHomeAlert(
                                    id = "sec_${e.entityId}",
                                    severity = SmartHomeAlertSeverity.CRITICAL,
                                    kind = SmartHomeAlertKind.SECURITY,
                                    title = e.name,
                                    detail = if (german) "Sicherheitsalarm" else "Security alert",
                                    entityId = e.entityId,
                                ),
                            )
                            dc == "window" || text.contains("fenster") || text.contains("window") -> alerts.add(
                                SmartHomeAlert(
                                    id = "win_${e.entityId}",
                                    severity = SmartHomeAlertSeverity.WARNING,
                                    kind = SmartHomeAlertKind.WINDOW_OPEN,
                                    title = if (german) "Offen: ${e.name}" else "Open: ${e.name}",
                                    detail = if (german) "Fensterkontakt aktiv" else "Window contact open",
                                    entityId = e.entityId,
                                ),
                            )
                            dc == "door" || dc == "garage_door" -> alerts.add(
                                SmartHomeAlert(
                                    id = "door_${e.entityId}",
                                    severity = SmartHomeAlertSeverity.WARNING,
                                    kind = SmartHomeAlertKind.DOOR_OPEN,
                                    title = if (german) "Offen: ${e.name}" else "Open: ${e.name}",
                                    detail = if (german) "Türkontakt aktiv" else "Door contact open",
                                    entityId = e.entityId,
                                ),
                            )
                            dc == "doorbell" || text.contains("klingel") || text.contains("doorbell") -> alerts.add(
                                SmartHomeAlert(
                                    id = "bell_${e.entityId}",
                                    severity = SmartHomeAlertSeverity.CRITICAL,
                                    kind = SmartHomeAlertKind.MOTION,
                                    title = if (german) "Klingel: ${e.name}" else "Doorbell: ${e.name}",
                                    detail = if (german) "Gerade aktiv" else "Triggered",
                                    entityId = e.entityId,
                                ),
                            )
                        }
                    }
                }
                "sensor" -> {
                    val num = stLow.replace(',', '.').toDoubleOrNull()
                    if (APPLIANCE_KEYWORDS.any { text.contains(it) } && stLow in DONE_STATES) {
                        alerts.add(
                            SmartHomeAlert(
                                id = "app_${e.entityId}",
                                severity = SmartHomeAlertSeverity.INFO,
                                kind = SmartHomeAlertKind.APPLIANCE_DONE,
                                title = if (german) "Fertig: ${e.name}" else "Done: ${e.name}",
                                detail = if (german) "Gerät bereit" else "Appliance finished",
                                entityId = e.entityId,
                            ),
                        )
                    } else if (e.deviceClass.equals("battery", true) && num != null && num in 1.0..15.0 && !text.contains("phone") && !text.contains("iphone")) {
                        alerts.add(
                            SmartHomeAlert(
                                id = "bat_${e.entityId}",
                                severity = SmartHomeAlertSeverity.INFO,
                                kind = SmartHomeAlertKind.BATTERY_LOW,
                                title = if (german) "Batterie schwach: ${e.name}" else "Low battery: ${e.name}",
                                detail = "${num.toInt()}%",
                                entityId = e.entityId,
                            ),
                        )
                    } else if (num != null && e.unit.equals("W", true) || e.unit.equals("kW", true)) {
                        val watts = if (e.unit.equals("kW", true)) (num ?: 0.0) * 1000.0 else (num ?: 0.0)
                        if (pvWatts == null && (text.contains("solar") || text.contains("pv") || text.contains("erzeugung"))) {
                            pvWatts = watts.toInt().coerceAtLeast(0)
                        } else if (powerWatts == null && (text.contains("power") || text.contains("verbrauch") || text.contains("consumption") || text.contains("grid") || text.contains("strom"))) {
                            powerWatts = watts.toInt()
                        }
                    } else if (batterySoc == null && num != null && e.unit == "%" && (text.contains("soc") || (text.contains("battery") && (text.contains("solar") || text.contains("pv") || text.contains("home") || text.contains("speicher"))))) {
                        batterySoc = num.toInt().coerceIn(0, 100)
                    }
                }
            }
        }

        val sortedAlerts = alerts
            .distinctBy { it.title.lowercase(Locale.ROOT) }
            .sortedBy { it.severity.ordinal }
            .take(8)

        val recommended = rankFavorites(entities, hourOfDay, maxFavorites)
        return SmartHomeInsightSnapshot(
            alerts = sortedAlerts,
            activeLights = activeLights.distinct(),
            lightsOnCount = activeLights.size,
            avgClimateTemp = climateTemps.takeIf { it.isNotEmpty() }?.average(),
            powerWatts = powerWatts,
            pvWatts = pvWatts,
            batterySocPct = batterySoc,
            recommendedEntityIds = recommended,
        )
    }

    fun rankFavorites(entities: List<HaEntitySnapshot>, hourOfDay: Int, maxItems: Int = 6): List<String> =
        entities.filter { e ->
            val dom = e.domain.lowercase(Locale.ROOT)
            val text = "${e.name} ${e.entityId}".lowercase(Locale.ROOT)
            dom in HOME_FAVORITE_DOMAINS && NOISY_KEYWORDS.none { text.contains(it) }
        }.sortedByDescending { e ->
            val dom = e.domain.lowercase(Locale.ROOT)
            val isOn = e.state.equals("on", true) || e.state.equals("playing", true) || e.state.equals("open", true)
            var score = if (isOn) 20 else 0
            score += when (hourOfDay) {
                in 5..10 -> when (dom) { "cover" -> 15; "climate" -> 12; "scene" -> 10; "light" -> 8; else -> 2 }
                in 18..23 -> when (dom) { "light" -> 15; "media_player" -> 12; "scene" -> 10; "climate" -> 7; else -> 2 }
                else -> when (dom) { "light" -> 10; "climate" -> 10; "cover" -> 8; "media_player" -> 6; else -> 2 }
            }
            if (dom == "lock" && e.state.equals("unlocked", true)) score += 30
            score
        }.take(maxItems).map { it.entityId }
}
