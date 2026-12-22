package de.faserf.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

data class SmartFeedCard(
    val id: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val actionType: String, // "tab_ha" | "tab_media" | "tab_hermes" | "app" | "qr_login" | "qr_card" | "settings"
    val target: String = "",
    val accentHex: String = "#38BDF8",
    val qrUrl: String = "",
    val qrCaption: String = "",
)

/**
 * Screensaver-level dynamic Smart Feed engine.
 * Priority: Home Assistant live context -> optional Hermes Hub -> OmniRoute AI -> local context.
 * Cards may attach dynamic QR payloads so tapping them opens a scannable QR card on TV.
 */
object SmartFeedEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun buildLocalFeed(
        cfg: FaserfRuntimeConfig,
        isPhone: Boolean,
        installedPackages: Set<String> = emptySet(),
    ): List<SmartFeedCard> {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val period = when (hour) {
            in 5..11 -> "MORNING"
            in 12..17 -> "AFTERNOON"
            in 18..22 -> "EVENING"
            else -> "NIGHT"
        }
        val list = mutableListOf<SmartFeedCard>()

        val heroTitle = when (period) {
            "MORNING" -> if (isPhone) "Morning briefing & commute" else "Good morning — TV briefing"
            "AFTERNOON" -> if (isPhone) "Quick controls & media" else "Afternoon mix & live TV"
            "EVENING" -> "Cinema & relaxing mood"
            else -> "Night mode — quiet ambient"
        }
        val haQr = cfg.haUrl.trimEnd('/').takeIf { it.isNotBlank() }?.let { "$it${cfg.haDashboardPath}" }.orEmpty()
        list.add(
            SmartFeedCard(
                id = "context_now",
                badge = period,
                title = heroTitle,
                subtitle = if (cfg.haConfigured) "Open Home Assistant dashboard & lights" else "Scan QR to connect Home Assistant",
                actionType = if (cfg.haConfigured) "tab_ha" else "qr_login",
                accentHex = "#38BDF8",
                qrUrl = haQr,
                qrCaption = "Open Home Assistant dashboard on your phone",
            ),
        )

        val hubUrl = cfg.mediaHubUrl.trimEnd('/')
        list.add(
            SmartFeedCard(
                id = "media_hub_smart",
                badge = "MEDIA HUB",
                title = if (period == "EVENING") "Continue Movies & Seerr" else "Music, IPTV & DJ Mix",
                subtitle = "Crossfade ${cfg.crossfadeSeconds}s · ${if (cfg.djMixEnabled) "DJ AutoMix On" else "Gapless Ready"}",
                actionType = "tab_media",
                accentHex = "#818CF8",
                qrUrl = hubUrl,
                qrCaption = "Control Media Hub from your phone",
            ),
        )

        val hermesQr = cfg.hermesHubUrl.trimEnd('/').ifBlank { cfg.hermesUrl.trimEnd('/') }
        list.add(
            SmartFeedCard(
                id = "hermes_brief",
                badge = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "GEMINI AI" else "HERMES AI",
                title = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Ask Google Gemini" else "Fleet status & quick actions",
                subtitle = when {
                    cfg.hermesHubEnabled && cfg.hermesHubUrl.isNotBlank() -> "Hermes Hub connected"
                    cfg.hermesConfigured -> "Oracle, Dell & TV inspector ready"
                    else -> "Open AI assistant & device vitals"
                },
                actionType = "tab_hermes",
                accentHex = "#2DD4BF",
                qrUrl = hermesQr,
                qrCaption = "Open Hermes Hub on your phone",
            ),
        )

        val recommendedSeerr = SeerrWallpaperEngine.peekCached().firstOrNull()
        if (recommendedSeerr != null) {
            val ratingTag = if (recommendedSeerr.rating.isNotBlank()) "★ ${recommendedSeerr.rating}" else recommendedSeerr.year
            val seerrBase = cfg.seerrUrl.trimEnd('/')
            list.add(
                SmartFeedCard(
                    id = "seerr_pick",
                    badge = "PICK FOR ${recommendedSeerr.recommendedFor.uppercase()}",
                    title = recommendedSeerr.title,
                    subtitle = listOf(ratingTag, recommendedSeerr.genres.joinToString(" · "))
                        .filter { it.isNotBlank() }
                        .joinToString("  •  ")
                        .ifBlank { "Recommended via Seerr" },
                    actionType = if (seerrBase.isNotBlank()) "qr_card" else "tab_media",
                    accentHex = "#FBBF24",
                    qrUrl = seerrBase,
                    qrCaption = "Open ${recommendedSeerr.title} in Seerr",
                ),
            )
        }

        val recommendedPkg = when {
            period == "EVENING" && "com.edde746.plezy" in installedPackages -> "com.edde746.plezy" to "Plezy"
            period == "EVENING" && "org.jellyfin.androidtv" in installedPackages -> "org.jellyfin.androidtv" to "Jellyfin"
            "org.smarttube.stable" in installedPackages -> "org.smarttube.stable" to "SmartTube"
            "com.spotify.tv.android" in installedPackages -> "com.spotify.tv.android" to "Spotify"
            else -> null
        }
        if (recommendedPkg != null) {
            list.add(
                SmartFeedCard(
                    id = "app_rec",
                    badge = "FOR NOW",
                    title = "Open ${recommendedPkg.second}",
                    subtitle = "Suggested for this time of day",
                    actionType = "app",
                    target = recommendedPkg.first,
                    accentHex = "#F59E0B",
                ),
            )
        }
        return list
    }

    /** Primary live source: pull weather, active lights/alerts & summary directly from Home Assistant. */
    suspend fun fetchHaBriefingCards(cfg: FaserfRuntimeConfig): List<SmartFeedCard> = withContext(Dispatchers.IO) {
        val base = cfg.haUrl.trimEnd('/')
        if (base.isBlank() || cfg.haToken.isBlank()) return@withContext emptyList()
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states")
                .header("Authorization", "Bearer ${cfg.haToken}")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                val out = mutableListOf<SmartFeedCard>()
                var lightsOn = 0
                var weatherCard: SmartFeedCard? = null
                var alertCard: SmartFeedCard? = null
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val eid = obj.optString("entity_id")
                    val state = obj.optString("state")
                    val attrs = obj.optJSONObject("attributes") ?: JSONObject()
                    if (eid.startsWith("light.") && state == "on") {
                        lightsOn++
                    } else if (weatherCard == null && eid.startsWith("weather.") && state.isNotBlank() && state != "unavailable") {
                        val temp = attrs.optString("temperature")
                        val unit = attrs.optString("temperature_unit", "°C")
                        val friendly = attrs.optString("friendly_name", "Weather")
                        weatherCard = SmartFeedCard(
                            id = "ha_weather",
                            badge = "HA WEATHER",
                            title = if (temp.isNotBlank()) "$temp$unit · ${state.replaceFirstChar { it.uppercase() }}" else state.replaceFirstChar { it.uppercase() },
                            subtitle = friendly,
                            actionType = "tab_ha",
                            accentHex = "#38BDF8",
                            qrUrl = "$base${cfg.haDashboardPath}",
                            qrCaption = "Open weather & home dashboard",
                        )
                    } else if (alertCard == null && eid.startsWith("binary_sensor.") && state == "on" &&
                        (eid.contains("door") || eid.contains("window") || eid.contains("alert") || eid.contains("motion"))
                    ) {
                        val friendly = attrs.optString("friendly_name", eid)
                        alertCard = SmartFeedCard(
                            id = "ha_alert",
                            badge = "HA ALERT",
                            title = friendly,
                            subtitle = "Active right now",
                            actionType = "tab_ha",
                            accentHex = "#FB7185",
                            qrUrl = "$base${cfg.haDashboardPath}",
                            qrCaption = "Inspect active sensor in Home Assistant",
                        )
                    }
                }
                weatherCard?.let(out::add)
                alertCard?.let(out::add)
                if (lightsOn > 0) {
                    out.add(
                        SmartFeedCard(
                            id = "ha_lights",
                            badge = "HOME ASSISTANT",
                            title = "$lightsOn light${if (lightsOn == 1) "" else "s"} on",
                            subtitle = "Tap to open room controls",
                            actionType = "tab_ha",
                            accentHex = "#FBBF24",
                            qrUrl = "$base${cfg.haDashboardPath}",
                            qrCaption = "Control lights on your phone",
                        ),
                    )
                }
                out
            }
        }.onFailure { FaserfLogger.d("SmartFeed", "HA briefing skipped: ${it.message}") }.getOrDefault(emptyList())
    }

    /** Optional secondary source: Hermes Hub summary when explicitly enabled. */
    suspend fun fetchHermesHubTip(cfg: FaserfRuntimeConfig, isPhone: Boolean): SmartFeedCard? = withContext(Dispatchers.IO) {
        if (!cfg.hermesHubEnabled) return@withContext null
        val base = cfg.hermesHubUrl.trimEnd('/').ifBlank { cfg.hermesUrl.trimEnd('/') }
        if (base.isBlank()) return@withContext null
        runCatching {
            val reqBuilder = Request.Builder().url("$base/api/summary?device=${if (isPhone) "phone" else "tv"}")
            if (cfg.hermesToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${cfg.hermesToken}")
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                val headline = obj.optString("headline").ifBlank { obj.optString("summary") }.trim().take(48)
                if (headline.isBlank()) return@use null
                val detail = obj.optString("subtitle").ifBlank { "Live from Hermes Hub" }.trim().take(60)
                SmartFeedCard(
                    id = "hermes_hub_live",
                    badge = "HERMES HUB",
                    title = headline,
                    subtitle = detail,
                    actionType = "tab_hermes",
                    accentHex = "#2DD4BF",
                    qrUrl = base,
                    qrCaption = "Open Hermes Hub on your phone",
                )
            }
        }.onFailure { FaserfLogger.d("SmartFeed", "Hermes Hub skipped: ${it.message}") }.getOrNull()
    }

    suspend fun fetchOmniRouteTip(cfg: FaserfRuntimeConfig, isPhone: Boolean): String? = withContext(Dispatchers.IO) {
        val base = cfg.omniRouteUrl.trimEnd('/')
        if (base.isBlank() || cfg.omniRouteApiKey.isBlank()) return@withContext null
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val device = if (isPhone) "Android smartphone" else "Android TV"
        val body = JSONObject()
            .put("model", "auto/fast")
            .put("max_tokens", 32)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", "One short 5-word smart home or media suggestion for $device at ${hour}:00. Plain text only."),
                ),
            )
            .toString()
            .toRequestBody("application/json".toMediaType())
        runCatching {
            val req = Request.Builder()
                .url("$base/chat/completions")
                .header("Authorization", "Bearer ${cfg.omniRouteApiKey}")
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val choices = JSONObject(resp.body?.string().orEmpty()).optJSONArray("choices") ?: return@use null
                choices.optJSONObject(0)?.optJSONObject("message")?.optString("content")?.trim()?.take(60)?.ifBlank { null }
            }
        }.onFailure { FaserfLogger.d("SmartFeed", "OmniRoute tip skipped: ${it.message}") }.getOrNull()
    }
}
