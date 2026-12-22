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
    val actionType: String, // "tab_ha" | "tab_media" | "tab_hermes" | "app" | "qr_login" | "settings"
    val target: String = "",
    val accentHex: String = "#38BDF8",
)

/**
 * Dynamic context-aware Smart Feed engine combining time-of-day, device form factor,
 * Home Assistant, Media Hub (Jellyfin/Seerr), Hermes Agent, app suggestions, and optional
 * OmniRoute LLM ranking/headlines.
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
        list.add(
            SmartFeedCard(
                id = "context_now",
                badge = period,
                title = heroTitle,
                subtitle = if (cfg.haConfigured) "Open Home Assistant dashboard & lights" else "Tap to connect Home Assistant via QR",
                actionType = if (cfg.haConfigured) "tab_ha" else "qr_login",
                accentHex = "#38BDF8",
            ),
        )

        list.add(
            SmartFeedCard(
                id = "media_hub_smart",
                badge = "MEDIA HUB",
                title = if (period == "EVENING") "Continue Movies & Seerr" else "Music, IPTV & DJ Mix",
                subtitle = "Crossfade ${cfg.crossfadeSeconds}s · ${if (cfg.djMixEnabled) "DJ AutoMix On" else "Gapless Ready"}",
                actionType = "tab_media",
                accentHex = "#818CF8",
            ),
        )

        list.add(
            SmartFeedCard(
                id = "hermes_brief",
                badge = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "GEMINI AI" else "HERMES AI",
                title = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Ask Google Gemini" else "Fleet status & quick actions",
                subtitle = if (cfg.hermesConfigured) "Oracle, Dell & TV inspector ready" else "Tap to inspect device vitals",
                actionType = "tab_hermes",
                accentHex = "#2DD4BF",
            ),
        )

        val recommendedSeerr = SeerrWallpaperEngine.peekCached().firstOrNull()
        if (recommendedSeerr != null) {
            val ratingTag = if (recommendedSeerr.rating.isNotBlank()) "★ ${recommendedSeerr.rating}" else recommendedSeerr.year
            list.add(
                SmartFeedCard(
                    id = "seerr_pick",
                    badge = "PICK FOR ${recommendedSeerr.recommendedFor.uppercase()}",
                    title = recommendedSeerr.title,
                    subtitle = listOf(ratingTag, recommendedSeerr.genres.joinToString(" · ")).filter { it.isNotBlank() }.joinToString("  •  ").ifBlank { "Recommended via Seerr" },
                    actionType = "tab_media",
                    accentHex = "#FBBF24",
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
