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
    private val noisyKeywords = listOf("xiaomi", "ax3600", "router", "connectivity", "update", "ssid", "adaptive_lighting", "logitech")

    fun parseHaStatesToCards(
        arr: JSONArray,
        haBaseUrl: String,
        haDashboardPath: String,
        isPhone: Boolean = false,
    ): List<SmartFeedCard> {
        val base = haBaseUrl.trimEnd('/')
        val dashUrl = if (base.isNotBlank()) "$base$haDashboardPath" else ""
        val activeLightNames = mutableListOf<String>()
        var weatherCard: SmartFeedCard? = null
        var alertCard: SmartFeedCard? = null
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
                        qrUrl = dashUrl,
                        qrCaption = DeviceCopy.openTarget(isPhone, "weather & dashboard"),
                        iconKey = "weather:$state",
                    )
                }

                // 4. Genuine home alerts only (doors, windows, smoke, leak, motion — never MyDealz or routers)
                alertCard == null && lowerEid.startsWith("binary_sensor.") && state == "on" &&
                    !lowerEid.contains("mydealz") &&
                    noisyKeywords.none { it in lowerEid } &&
                    (lowerEid.contains("door") || lowerEid.contains("window") || lowerEid.contains("fenster") ||
                        lowerEid.contains("tur") || lowerEid.contains("smoke") || lowerEid.contains("leak") ||
                        lowerEid.contains("water") || lowerEid.contains("rauch")) -> {
                    alertCard = SmartFeedCard(
                        id = "ha_alert",
                        badge = "HOME ALERT",
                        title = friendly,
                        subtitle = "Active right now · ${DeviceCopy.inspectTarget(isPhone, "Home Assistant")}",
                        actionType = "tab_ha",
                        accentHex = "#FB7185",
                        qrUrl = dashUrl,
                        qrCaption = DeviceCopy.inspectTarget(isPhone, "in Home Assistant"),
                        iconKey = "alert",
                    )
                }
            }
        }

        return buildList {
            alertCard?.let(::add)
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
                        qrUrl = dashUrl,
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
