// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import org.json.JSONObject

/**
 * Pure JSON parser for HA Integration SSoT `GET /api/smarthome_launcher/ambient_snapshot?device_id=...`
 * responses, keeping [HermesTvDreamConfig] concise and making snapshot parsing unit-testable.
 */
internal object HermesTvDreamSnapshotParser {
    fun parseAmbientSnapshot(
        json: JSONObject,
        settings: TvDreamSettings,
        fallbackWallpapers: List<TvDreamWallpaper> = HermesTvDreamConfig.FALLBACK_WALLPAPERS,
    ): TvDreamIntelligence {
        val wallpapers = mutableListOf<TvDreamWallpaper>()
        if (settings.customUrl.startsWith("http")) {
            wallpapers.add(TvDreamWallpaper(settings.customUrl, "Custom Backdrop", "Custom"))
        }
        json.optJSONArray("wallpapers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url")
                if (u.startsWith("http")) {
                    wallpapers.add(
                        TvDreamWallpaper(
                            url = u,
                            title = o.optString("title", "Ambient Backdrop"),
                            source = o.optString("source", "Home Assistant"),
                            author = o.optString("author", ""),
                        ),
                    )
                }
            }
        }
        if (wallpapers.isEmpty()) wallpapers.addAll(fallbackWallpapers)

        val weather = json.optJSONObject("weather") ?: JSONObject()
        val weatherFormatted = weather.optString("formatted")
            .ifBlank { json.optString("weather_formatted") }
            .ifBlank {
                val temp = weather.optString("temp").ifBlank { weather.optString("temperature") }
                val icon = weather.optString("icon")
                if (temp.isNotBlank()) listOf(icon, "${temp}°C").filter(String::isNotBlank).joinToString(" ") else ""
            }
        val weatherSubtitle = weather.optString("subtitle")
            .ifBlank {
                listOf(weather.optString("label"), weather.optString("condition"))
                    .firstOrNull(String::isNotBlank)
                    .orEmpty()
            }
        val location = weather.optString("location").ifBlank { weather.optString("location_label") }

        val hourly = buildList {
            (weather.optJSONArray("hourly_forecast") ?: json.optJSONArray("hourly_forecast"))?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    add(
                        TvDreamHourlyForecast(
                            time = h.optString("time"),
                            icon = h.optString("icon", "🌤"),
                            temp = h.optString("temp"),
                        ),
                    )
                }
            }
        }

        val insights = buildList {
            json.optJSONArray("insights")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = o.optString("category", "INSIGHT")
                    if (!settings.showSmartHome && cat.contains("SMART HOME", true)) continue
                    if (!settings.showAgents && cat.contains("SWARM", true)) continue
                    if (!settings.showMedia && cat.contains("PLAYING", true)) continue
                    if (!settings.showCalendar && cat.contains("CALENDAR", true)) continue
                    if (!settings.showNews && cat.contains("NEWS", true)) continue
                    if (!settings.showTransit && (cat.contains("COMMUTE", true) || cat.contains("TRANSIT", true))) continue
                    if (!settings.showTimers && cat.contains("TIMER", true)) continue
                    if (!settings.showAlerts && cat.contains("ALERT", true)) continue
                    add(
                        TvDreamInsightCard(
                            category = cat,
                            icon = o.optString("icon", "✨"),
                            title = o.optString("title"),
                            subtitle = o.optString("subtitle"),
                            accentHex = o.optString("accent_hex").ifBlank { o.optString("accent", "#06B6D4") },
                            qrUrl = o.optString("qr_url").ifBlank { o.optString("qrUrl") }.trim(),
                            qrCaption = o.optString("qr_caption").ifBlank { o.optString("qrCaption") }.trim(),
                        ),
                    )
                }
            }
        }

        val kpis = buildList {
            json.optJSONArray("kpis")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        val sh = json.optJSONObject("smarthome") ?: JSONObject()
        val media = buildList {
            sh.optJSONArray("media_playing")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        val energyObj = json.optJSONObject("energy")
        val powerWatts = energyObj?.optInt("watts", -1)?.takeIf { it >= 0 }
        val activeLights = buildList {
            (energyObj?.optJSONArray("active_lights") ?: json.optJSONArray("active_lights"))?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        val mediaObj = json.optJSONObject("media")
        val parsedMediaTitles = buildList {
            addAll(media)
            val mTitle = mediaObj?.optString("title")?.trim().orEmpty()
            if (mTitle.isNotEmpty() && mTitle !in media) add(mTitle)
        }

        val warning = json.optString("warning")
            .ifBlank { weather.optString("warning") }
            .ifBlank { weather.optString("dwd_warning_headline") }
            .ifBlank { weather.optString("dwd_warning") }
            .trim()
        val commuteObj = json.optJSONObject("commute")
        val commute = commuteObj?.optString("formatted")?.trim().orEmpty()
            .ifBlank { json.optString("commute_status") }
            .ifBlank { if (commuteObj == null) json.optString("commute") else "" }
            .trim()
        val briefing = json.optJSONObject("ai_briefing") ?: JSONObject()
        val (liveCards, liveKpis) = HermesTvDreamLiveHelper.extractLiveCardsAndKpis(json)

        val extraNews = buildList {
            json.optJSONArray("news_items")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 4)) {
                    val n = arr.optJSONObject(i) ?: continue
                    val title = n.optString("title").trim()
                    if (title.isBlank()) continue
                    val src = n.optString("source", "Google News").trim()
                    val url = n.optString("url").trim()
                    add(TvDreamInsightCard(category = n.optString("category", "NEWS"), icon = "📰", title = title, subtitle = src, accentHex = n.optString("accent", "#38BDF8"), qrUrl = url, qrCaption = "Scan"))
                }
            }
        }
        json.optJSONArray("active_notices")?.let { arr ->
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i) ?: continue
                runCatching {
                    de.faserf.common.notify.LauncherNotificationHub.upsert(
                        de.faserf.notify.NotificationEnvelope.fromJson(n),
                        origin = de.faserf.notify.inbox.UnifiedNotificationInbox.ORIGIN_HA,
                    )
                }
            }
        }
        val extraAlerts = buildList {
            json.optJSONArray("alerts")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 3)) {
                    val a = arr.optJSONObject(i) ?: continue
                    val title = a.optString("title").trim()
                    if (title.isBlank()) continue
                    add(TvDreamInsightCard(category = "SMART HOME ALERT", icon = "⚠️", title = title, subtitle = a.optString("detail"), accentHex = "#F87171"))
                }
            }
        }
        return TvDreamIntelligence(
            weatherFormatted = weatherFormatted,
            weatherSubtitle = weatherSubtitle,
            location = location,
            warning = warning,
            hourlyForecast = hourly,
            commuteStatus = commute,
            mediaPlaying = parsedMediaTitles,
            aiGreeting = briefing.optString("greeting").trim(),
            aiNarrative = briefing.optString("narrative").trim(),
            activeAgents = json.optJSONObject("fleet")?.optInt("paseo_running", 0)
                ?: json.optInt("active_agents", 0),
            insights = (liveCards + extraAlerts + insights + extraNews).distinctBy { "${it.category}:${it.title}" },
            kpis = (liveKpis + kpis).distinct(),
            wallpapers = wallpapers.distinctBy { it.url },
            powerWatts = powerWatts,
            activeLights = activeLights,
            scenarioOverride = json.optString("scenario").trim().lowercase(),
            isFallback = false,
        )
    }
}
