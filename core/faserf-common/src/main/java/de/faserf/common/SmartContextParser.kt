package de.faserf.common

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class DreamInsightItem(
    val badge: String,
    val title: String,
    val detail: String,
    val accentHex: String = "#38BDF8",
)

/**
 * Shared intelligent parser turning raw Home Assistant `/api/states` into rich,
 * human-readable cards and screensaver insights across Launcher, Hermes AI, and DreamService:
 *  - Extracts MyDealz deal title, temperature (°), price/Gratis, merchant, product image & deal URL
 *  - Lists active real light names (skipping router/system/unavailable LEDs)
 *  - Surfaces genuine home security/sensor alerts (never MyDealz/router noise)
 *  - Enriches weather with humidity/wind when present
 */
object SmartContextParser {
    private val noisyKeywords = listOf("xiaomi", "ax3600", "router", "connectivity", "update", "ssid", "adaptive_lighting", "logitech", "shielddns", "adguard", "pihole")

    fun parseHaStatesToCards(
        arr: JSONArray,
        haBaseUrl: String,
        haDashboardPath: String,
        isPhone: Boolean = false,
    ): List<SmartFeedCard> {
        val base = haBaseUrl.trimEnd('/')
        val dummyCfg = FaserfRuntimeConfig(haUrl = base, haDashboardPath = haDashboardPath)
        val activeLightNames = mutableListOf<String>()
        val activeLightIds = mutableListOf<String>()
        var weatherCard: SmartFeedCard? = null
        var alertCard: SmartFeedCard? = null
        val calendarEvents = mutableListOf<CalendarEventItem>()
        val dealCards = mutableListOf<Pair<Double, SmartFeedCard>>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val eid = obj.optString("entity_id")
            val state = obj.optString("state")
            val attrs = obj.optJSONObject("attributes") ?: JSONObject()
            val friendly = attrs.optString("friendly_name", eid).trim()
            val lowerEid = eid.lowercase(Locale.ROOT)

            when {
                // 1. MyDealz intelligent deal extraction (title, temperature°, price/Gratis, merchant, image, QR URL)
                lowerEid.contains("mydealz") && state == "on" -> {
                    val deals = attrs.optJSONArray("deals") ?: continue
                    val best = pickHottestActiveDeal(deals) ?: continue
                    val card = formatMyDealzCard(best.second, best.first)
                    if (dealCards.none { it.second.title == card.title }) {
                        dealCards.add(best.first to card)
                    }
                }

                // 2. Active real lights (ignore router LEDs / unavailable / segments)
                lowerEid.startsWith("light.") && state == "on" &&
                    !lowerEid.contains("_segment_") &&
                    noisyKeywords.none { it in lowerEid } -> {
                    val clean = friendly.removePrefix("Fernseher ").let { friendly }
                    activeLightNames.add(clean)
                    activeLightIds.add(eid)
                }

                // 3. Weather with extra details
                weatherCard == null && lowerEid.startsWith("weather.") && state.isNotBlank() && state != "unavailable" -> {
                    val temp = attrs.optString("temperature")
                    val unit = attrs.optString("temperature_unit", "°C")
                    val humidity = attrs.optString("humidity").takeIf { it.isNotBlank() && it != "null" }
                    val wind = attrs.optString("wind_speed").takeIf { it.isNotBlank() && it != "null" }
                    val windUnit = attrs.optString("wind_speed_unit", "km/h")
                    val details = listOfNotNull(
                        friendly.takeIf { it.isNotBlank() },
                        humidity?.let { "Humidity $it%" },
                        wind?.let { "Wind $it $windUnit" },
                    ).joinToString(" · ")
                    weatherCard = SmartFeedCard(
                        id = "ha_weather",
                        badge = "WEATHER",
                        title = if (temp.isNotBlank()) "$temp$unit · ${state.replaceFirstChar { it.uppercase() }}" else state.replaceFirstChar { it.uppercase() },
                        subtitle = details.ifBlank { "Home Assistant Weather" },
                        actionType = "tab_ha",
                        accentHex = "#38BDF8",
                        qrUrl = SmartFeedQrLinkBuilder.haEntityDirectUrl(dummyCfg, eid),
                        qrCaption = DeviceCopy.openTarget(isPhone, "weather & forecast"),
                        iconKey = "weather:$state",
                    )
                }

                // 4. Genuine home alerts interpreted into What happened / Meaning / Action
                alertCard == null && lowerEid.startsWith("binary_sensor.") && state == "on" &&
                    !lowerEid.contains("mydealz") &&
                    !HaAlertInterpreter.isSnoozed(eid) &&
                    noisyKeywords.none { it in lowerEid || it in friendly.lowercase(Locale.ROOT) } &&
                    (lowerEid.contains("door") || lowerEid.contains("window") || lowerEid.contains("fenster") ||
                        lowerEid.contains("tur") || lowerEid.contains("smoke") || lowerEid.contains("leak") ||
                        lowerEid.contains("water") || lowerEid.contains("rauch") || lowerEid.contains("problem") ||
                        lowerEid.contains("tank") || lowerEid.contains("attachment")) -> {
                    val interpreted = HaAlertInterpreter.interpret(eid, friendly, state)
                    alertCard = SmartFeedCard(
                        id = "ha_alert",
                        badge = "HOME ALERT · ${interpreted.severity.uppercase(Locale.ROOT)}",
                        title = interpreted.whatHappened,
                        subtitle = "${interpreted.whatItMeans} → ${interpreted.whatToDo}",
                        actionType = interpreted.quickActionType,
                        target = eid,
                        accentHex = interpreted.accentHex,
                        qrUrl = SmartFeedQrLinkBuilder.haEntityDirectUrl(dummyCfg, eid),
                        qrCaption = DeviceCopy.inspectTarget(isPhone, "alert in Home Assistant"),
                        iconKey = interpreted.iconKey,
                        quickActions = listOf(
                            SmartFeedAction("ha_open_alert", "In HA", "tab_ha", eid),
                            SmartFeedAction("ha_snooze_alert", "2h Snooze", "snooze_alert", eid),
                        ),
                    )
                }

                // 5. HA Calendar entities fed through SmartCalendarEngine (filter utility sensors like Workday Sensor)
                lowerEid.startsWith("calendar.") && (state == "on" || attrs.optString("message").isNotBlank()) -> {
                    val msg = attrs.optString("message").trim()
                    val msgLower = msg.lowercase(Locale.ROOT)
                    if (lowerEid.contains("workday") || lowerEid.contains("feiertag") ||
                        msgLower.contains("workday") || msgLower.contains("sensor")
                    ) {
                        continue
                    }
                    val startRaw = attrs.optString("start_time").trim()
                    val startMs = parseHaDateTime(startRaw) ?: System.currentTimeMillis()
                    val endRaw = attrs.optString("end_time").trim()
                    val endMs = parseHaDateTime(endRaw) ?: startMs
                    val allDay = attrs.optBoolean("all_day", startRaw.length <= 10)
                    if (msg.isNotBlank()) {
                        calendarEvents.add(
                            CalendarEventItem(
                                title = msg,
                                description = attrs.optString("description").trim(),
                                location = attrs.optString("location").trim(),
                                startEpochMs = startMs,
                                endEpochMs = endMs,
                                isAllDay = allDay,
                            ),
                        )
                    }
                }
            }
        }

        val calSummary = SmartCalendarEngine.summarize(calendarEvents)
        return buildList {
            alertCard?.let(::add)
            if (calSummary != null) {
                val upcoming = calSummary.upcomingLines.take(2).joinToString(" · ")
                val detail = listOf(calSummary.primaryDetail, upcoming).filter { it.isNotBlank() }.joinToString("  •  ")
                add(
                    SmartFeedCard(
                        id = "ha_calendar",
                        badge = calSummary.badge,
                        title = calSummary.primaryTitle,
                        subtitle = detail,
                        actionType = "tab_ha",
                        accentHex = calSummary.accentHex,
                        qrUrl = SmartFeedQrLinkBuilder.haCalendarDirectUrl(dummyCfg),
                        qrCaption = DeviceCopy.openTarget(isPhone, "calendar events"),
                        iconKey = "calendar",
                    ),
                )
            }
            weatherCard?.let(::add)
            if (activeLightNames.isNotEmpty()) {
                val count = activeLightNames.size
                val summary = activeLightNames.take(3).joinToString(", ") +
                    if (count > 3) " +${count - 3}" else ""
                add(
                    SmartFeedCard(
                        id = "ha_lights",
                        badge = "LIGHTS ON",
                        title = "$count light${if (count == 1) "" else "s"} active",
                        subtitle = summary,
                        actionType = "tab_ha",
                        accentHex = "#FBBF24",
                        qrUrl = SmartFeedQrLinkBuilder.haLightsDirectUrl(dummyCfg, activeLightIds),
                        qrCaption = DeviceCopy.openTarget(isPhone, "light controls"),
                        iconKey = "lights",
                        quickActions = listOf(
                            SmartFeedAction("ha_ctrl", "Lights", "tab_ha"),
                            SmartFeedAction("ha_ambi", "Ambilight", "ambilight_toggle"),
                        ),
                    ),
                )
            }
            dealCards.sortedByDescending { it.first }.take(1).forEach { add(it.second) }
        }
    }

    private fun parseHaDateTime(raw: String): Long? {
        if (raw.isBlank()) return null
        val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd")
        for (p in patterns) {
            val parsed = runCatching {
                java.text.SimpleDateFormat(p, Locale.ROOT).parse(raw.take(p.length))?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    fun buildDreamInsights(arr: JSONArray): List<DreamInsightItem> {
        val cards = parseHaStatesToCards(arr, haBaseUrl = "", haDashboardPath = "")
        return cards.map { c ->
            DreamInsightItem(
                badge = c.badge,
                title = c.title,
                detail = c.subtitle,
                accentHex = c.accentHex,
            )
        }
    }

    private fun pickHottestActiveDeal(deals: JSONArray): Pair<Double, JSONObject>? {
        var bestTemp = Double.NEGATIVE_INFINITY
        var bestDeal: JSONObject? = null
        for (j in 0 until deals.length()) {
            val d = deals.optJSONObject(j) ?: continue
            if (d.optBoolean("is_expired", false)) continue
            val title = d.optString("title").trim()
            if (title.isBlank()) continue
            val temp = d.optDouble("temperature", 0.0)
            if (temp > bestTemp) {
                bestTemp = temp
                bestDeal = d
            }
        }
        return bestDeal?.let { bestTemp to it }
    }

    private fun formatMyDealzCard(deal: JSONObject, temp: Double): SmartFeedCard {
        val title = deal.optString("title").trim().take(64)
        val price = deal.optDouble("price", Double.NaN)
        val nextBest = deal.optDouble("next_best_price", Double.NaN)
        val merchant = deal.optString("merchant").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val url = deal.optString("url").takeIf { it.startsWith("http") }.orEmpty()
        val imageUrl = deal.optString("image_url").takeIf { it.startsWith("http") }.orEmpty()
        val tempInt = temp.toInt()
        val priceText = when {
            price.isNaN() -> ""
            price <= 0.0 -> "Gratis"
            else -> {
                val fmt = String.format(Locale.GERMANY, "%.2f €", price)
                if (!nextBest.isNaN() && nextBest > price) {
                    "$fmt (statt ${String.format(Locale.GERMANY, "%.2f €", nextBest)})"
                } else fmt
            }
        }
        val subtitle = listOf(priceText, merchant).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { "MyDealz Top Deal" }
        return SmartFeedCard(
            id = "mydealz_${deal.optString("id", tempInt.toString())}",
            badge = "🔥 MYDEALZ · ${tempInt}°",
            title = title,
            subtitle = subtitle,
            actionType = if (url.isNotBlank()) "qr_card" else "tab_ha",
            accentHex = "#FB7185",
            qrUrl = url,
            qrCaption = "Open $tempInt° deal on your phone",
            imageUrl = imageUrl,
            iconKey = "deal",
        )
    }
}
