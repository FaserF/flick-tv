// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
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
    val lastChangedMs: Long = 0L,
    val richDetail: String = "",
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
 * prioritized security/appliance alerts with rich human-readable details (incl. sibling
 * entity correlation), energy telemetry, and time-of-day favorite rankings.
 */
object SmartHomeAlertAnalyzer {
    private val HOME_FAVORITE_DOMAINS = setOf("light", "climate", "scene", "media_player", "cover", "fan", "lock", "switch")
    private val NOISY_KEYWORDS = listOf(
        "5 ghz", "2.4 ghz", "radio", "wifi", "wi-fi", "router", "reboot", "update",
        "diagnostic", "rssi", "uptime", "led indicator", "status led", "child lock",
        "led blue", "blue:network", "blue:system", "ax3600", "status_led",
        "programm", "program", "last_done", "letzter", "remind", "assistent",
    )
    private val SECURITY_CLASSES = setOf("smoke", "gas", "moisture", "tamper", "carbon_monoxide")
    private val APPLIANCE_KEYWORDS = listOf(
        "washer", "washing", "dryer", "dishwasher", "waschmaschine", "trockner", "spülmaschine", "geschirrspüler",
        "reiskocher", "rice_cooker", "airfryer", "air_fryer", "fritteuse", "heissluft", "heißluft",
    )
    private val APPLIANCE_HELPER_KEYWORDS = listOf(
        "programm", "program", "last_done", "letzter", "remind", "assistent", "auto_keep_warm", "cancel",
    )
    private val DONE_STATES = setOf("done", "finished", "complete", "completed", "fertig", "beendet")
    private const val DONE_RECENCY_MS = 45L * 60_000L
    private val HEX_HASH_RE = Regex("""\b[0-9a-fA-F]{12,}\b""")
    private val TRIVIAL_DETAILS = setOf("on", "off", "problem", "unavailable", "unknown", "none", "null")
    private val DETAIL_ATTR_KEYS = listOf(
        "message", "reason", "summary", "detail", "description", "warning", "warnings", "error", "last_error", "status_text",
    )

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
            val changedMs = o.optString("last_changed").trim().takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
            } ?: 0L
            val richDetail = attrs?.let(::extractRichDetail).orEmpty()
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
                    lastChangedMs = changedMs,
                    richDetail = richDetail,
                ),
            )
        }
    }

    internal fun extractRichDetail(attrs: JSONObject): String {
        val adv = attrs.optJSONArray("advisories")
        if (adv != null && adv.length() > 0) {
            val names = (0 until adv.length()).mapNotNull { idx ->
                val obj = adv.optJSONObject(idx) ?: return@mapNotNull null
                val raw = obj.optString("integration_name")
                    .ifBlank { obj.optString("title") }
                    .ifBlank { obj.optString("summary") }
                    .ifBlank { obj.optString("domain") }
                sanitizeDetail(raw)
            }.distinct()
            val critCount = attrs.optInt("critical_or_high_count", adv.length())
            val joined = names.take(2).joinToString(", ")
            return when {
                critCount > 0 && joined.isNotBlank() -> "$critCount kritisch: $joined"
                joined.isNotBlank() -> joined
                critCount > 0 -> "$critCount Hinweise"
                else -> ""
            }
        }
        val findings = attrs.optJSONArray("findings")
        if (findings != null && findings.length() > 0) {
            val names = (0 until findings.length()).mapNotNull { idx ->
                val obj = findings.optJSONObject(idx) ?: return@mapNotNull null
                val raw = obj.optString("integration_name")
                    .ifBlank { obj.optString("title") }
                    .ifBlank { obj.optString("domain") }
                sanitizeDetail(raw)
            }.distinct()
            val joined = names.take(2).joinToString(", ")
            return if (joined.isNotBlank()) "${findings.length()} Befunde: $joined" else "${findings.length()} Befunde"
        }
        for (key in DETAIL_ATTR_KEYS) {
            val raw = attrs.opt(key)
            val txt = when (raw) {
                is JSONArray -> (0 until raw.length()).mapNotNull { sanitizeDetail(raw.optString(it)) }.take(2).joinToString(" · ")
                is String -> sanitizeDetail(raw)
                else -> ""
            }
            if (txt.isNotBlank()) return txt
        }
        val count = attrs.optInt("count", 0)
        if (count > 0) {
            val age = attrs.optInt("age_minutes", 0)
            return if (age > 0) "$count offen (${age}m)" else "$count offen"
        }
        return ""
    }

    internal fun sanitizeDetail(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isBlank()) return ""
        if (clean.lowercase(Locale.ROOT) in TRIVIAL_DETAILS) return ""
        if (clean.contains('{') || clean.contains('}')) return ""
        val scrubbed = HEX_HASH_RE.replace(clean, "").replace(Regex("""\s{2,}"""), " ").trim(' ', ',', '·', ':', '-')
        return scrubbed.take(120)
    }

    fun analyze(
        entities: List<HaEntitySnapshot>,
        hourOfDay: Int = 12,
        german: Boolean = false,
        maxFavorites: Int = 6,
        nowMs: Long = System.currentTimeMillis(),
    ): SmartHomeInsightSnapshot {
        val alerts = mutableListOf<SmartHomeAlert>()
        val activeLights = mutableListOf<String>()
        val climateTemps = mutableListOf<Double>()
        var powerWatts: Int? = null
        var pvWatts: Int? = null
        var batterySoc: Int? = null

        val allSensorsByPrefix = entities
            .filter { it.domain.equals("sensor", true) && it.state.lowercase(Locale.ROOT) !in setOf("unavailable", "unknown", "") }
            .groupBy { entityPrefix(it.entityId) }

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
                            dc in SECURITY_CLASSES || dc == "problem" -> {
                                val resolvedDetail = resolveProblemDetail(e, allSensorsByPrefix, german, dc)
                                if (dc == "problem" && resolvedDetail.isBlank()) {
                                    // Drop vague detail-less diagnostic problems so users never see meaningless alarms.
                                    continue
                                }
                                alerts.add(
                                    SmartHomeAlert(
                                        id = "sec_${e.entityId}",
                                        severity = if (dc == "problem") SmartHomeAlertSeverity.WARNING else SmartHomeAlertSeverity.CRITICAL,
                                        kind = SmartHomeAlertKind.SECURITY,
                                        title = e.name,
                                        detail = resolvedDetail,
                                        entityId = e.entityId,
                                    ),
                                )
                            }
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
                    if (APPLIANCE_KEYWORDS.any { text.contains(it) } &&
                        APPLIANCE_HELPER_KEYWORDS.none { text.contains(it) } &&
                        stLow in DONE_STATES
                    ) {
                        val isStale = e.lastChangedMs > 0L && (nowMs - e.lastChangedMs) > DONE_RECENCY_MS
                        val prefix = entityPrefix(e.entityId)
                        val siblingOff = allSensorsByPrefix[prefix].orEmpty().any { sib ->
                            sib.entityId != e.entityId &&
                                sib.state.lowercase(Locale.ROOT) in setOf("off", "standby", "unavailable")
                        }
                        if (!isStale && !siblingOff) {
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
                        }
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
                    } else if (num != null && (e.unit.equals("W", true) || e.unit.equals("kW", true))) {
                        val watts = if (e.unit.equals("kW", true)) num * 1000.0 else num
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

    private fun entityPrefix(entityId: String): String {
        val obj = entityId.substringAfter('.', entityId).lowercase(Locale.ROOT)
        val tokens = obj.split('_').filter { it.isNotBlank() }
        return if (tokens.size >= 2) "${tokens[0]}_${tokens[1]}" else obj
    }

    private fun resolveProblemDetail(
        entity: HaEntitySnapshot,
        sensorsByPrefix: Map<String, List<HaEntitySnapshot>>,
        german: Boolean,
        deviceClass: String,
    ): String {
        sanitizeDetail(entity.richDetail).takeIf { it.isNotBlank() }?.let { return it }
        sanitizeDetail(entity.detail).takeIf { it.isNotBlank() }?.let { return it }
        val siblings = sensorsByPrefix[entityPrefix(entity.entityId)].orEmpty()
        val parts = mutableListOf<String>()
        for (sib in siblings) {
            val idLow = sib.entityId.lowercase(Locale.ROOT)
            val valStr = sanitizeDetail(sib.state)
            if (valStr.isBlank()) continue
            when {
                "freier_speicherplatz" in idLow || "free_space" in idLow || "disk_free" in idLow ->
                    parts += if (german) "Freier Speicher: $valStr${if (sib.unit.isNotBlank()) " ${sib.unit}" else ""}"
                    else "Free disk: $valStr${if (sib.unit.isNotBlank()) " ${sib.unit}" else ""}"
                idLow.endsWith("_status") -> parts += "Status: $valStr"
                "last_failure_diagnosis" in idLow && !valStr.equals("none", true) -> parts += valStr
            }
            if (parts.size >= 2) break
        }
        if (parts.isNotEmpty()) return parts.joinToString(" · ")
        return when (deviceClass) {
            "problem" -> ""
            "smoke" -> if (german) "Rauchmelder ausgelöst" else "Smoke alarm triggered"
            "gas" -> if (german) "Gasalarm aktiv" else "Gas alert active"
            "moisture" -> if (german) "Wasserleck erkannt" else "Water leak detected"
            "tamper" -> if (german) "Manipulation erkannt" else "Tamper detected"
            "carbon_monoxide" -> if (german) "CO-Warnung aktiv" else "CO warning active"
            else -> if (german) "Sensor ausgelöst" else "Sensor triggered"
        }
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
