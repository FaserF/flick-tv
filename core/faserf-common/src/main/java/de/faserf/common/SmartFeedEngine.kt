package de.faserf.common

import de.faserf.aitransport.DiskCoalescingAiCache
import de.faserf.aitransport.OmniRouteCascadeRole
import de.faserf.aitransport.OmniRouteChatRequest
import de.faserf.aitransport.OmniRouteClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class SmartFeedAction(
    val id: String,
    val label: String,
    val actionType: String, // "tab_ha" | "tab_media" | "tab_hermes" | "app" | "qr_login" | "qr_card" | "ambilight_toggle" | "settings"
    val target: String = "",
)

data class SmartFeedCard(
    val id: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val actionType: String,
    val target: String = "",
    val accentHex: String = "#38BDF8",
    val qrUrl: String = "",
    val qrCaption: String = "",
    val imageUrl: String = "",
    val iconKey: String = "",
    val quickActions: List<SmartFeedAction> = emptyList(),
    val liveProgressPercent: Int? = null,
    val liveEtaLabel: String = "",
    val cameraEntityId: String = "",
    val triageTier: String = "normal",
    val dwellMultiplier: Float = 1f,
    val topic: String = "",
)

/**
 * Screensaver-level dynamic Smart Feed engine.
 * Priority: Home Assistant live context -> optional Hermes Hub -> OmniRoute AI -> local context.
 * Cards attach artwork/icons, quick actions, and scannable QR payloads for interactive TV hero display.
 */
object SmartFeedEngine {
    /** Closed-loop evening preset learned from PG18 `semantic_preferences`. */
    @Volatile
    var preferredEveningPreset: String = ""

    private val http = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)
    private val omniClient = OmniRouteClient(
        httpClient = http,
        cache = DiskCoalescingAiCache(defaultTtlSeconds = 1800L, maxEntries = 24),
    )

    fun buildLocalFeed(
        cfg: FaserfRuntimeConfig,
        isPhone: Boolean,
        installedPackages: Set<String> = emptySet(),
        ambilightConfigured: Boolean = false,
        ambilightEnabled: Boolean = false,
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
            "EVENING" -> when (preferredEveningPreset) {
                "quick_anime" -> "Evening anime picks ready"
                "binge_series" -> "Continue your evening series"
                "movie_night" -> "Cinema & movie night mood"
                else -> "Cinema & relaxing mood"
            }
            else -> "Night mode — quiet ambient"
        }
        val haQr = SmartFeedQrLinkBuilder.haLightsDirectUrl(cfg, emptyList())
        list.add(
            SmartFeedCard(
                id = "context_now",
                badge = period,
                title = heroTitle,
                subtitle = if (cfg.haConfigured) "Open Home Assistant dashboard & lights" else DeviceCopy.connectPrompt(isPhone, "Home Assistant"),
                actionType = if (cfg.haConfigured) "tab_ha" else "qr_login",
                accentHex = "#38BDF8",
                qrUrl = haQr,
                qrCaption = DeviceCopy.openTarget(isPhone, "Home Assistant"),
                iconKey = "ha",
                quickActions = buildList {
                    if (cfg.haConfigured) add(SmartFeedAction("open_ha", "Lights", "tab_ha"))
                    if (ambilightConfigured) add(SmartFeedAction("ambi", if (ambilightEnabled) "Ambi Off" else "Ambi On", "ambilight_toggle"))
                },
            ),
        )

        if (ambilightConfigured && cfg.haConfigured) {
            list.add(
                SmartFeedCard(
                    id = "ambilight_ctrl",
                    badge = "AMBILIGHT",
                    title = if (ambilightEnabled) "Ambilight Sync Active" else "Ambilight Ready",
                    subtitle = if (ambilightEnabled) "Syncing screen colors to your active lights" else DeviceCopy.action(isPhone, "start screen-color light sync"),
                    actionType = "ambilight_toggle",
                    accentHex = if (ambilightEnabled) "#34D399" else "#94A3B8",
                    qrUrl = SmartFeedQrLinkBuilder.ambilightDirectUrl(cfg),
                    qrCaption = "Open Ambilight controls",
                    iconKey = "ambilight",
                    quickActions = listOf(
                        SmartFeedAction("toggle_ambi", if (ambilightEnabled) "Turn Off" else "Turn On", "ambilight_toggle"),
                        SmartFeedAction("open_lights", "Controls", "tab_ha"),
                    ),
                ),
            )
        }

        val recommendedSeerr = SeerrWallpaperEngine.peekCached().firstOrNull()
        if (recommendedSeerr != null) {
            val ratingTag = if (recommendedSeerr.rating.isNotBlank()) "★ ${recommendedSeerr.rating}" else recommendedSeerr.year
            val directMediaUrl = SmartFeedQrLinkBuilder.mediaPickDirectUrl(cfg, recommendedSeerr)
            val isInJf = recommendedSeerr.jellyfinItemId.isNotBlank() || recommendedSeerr.source.equals("jellyfin", true)
            list.add(
                SmartFeedCard(
                    id = "seerr_pick",
                    badge = "PICK FOR ${recommendedSeerr.recommendedFor.uppercase()}",
                    title = recommendedSeerr.title,
                    subtitle = listOf(ratingTag, recommendedSeerr.genres.joinToString(" · "))
                        .filter { it.isNotBlank() }
                        .joinToString("  •  ")
                        .ifBlank { if (isInJf) "Available on Jellyfin" else "Recommended via Seerr" },
                    actionType = if (directMediaUrl.isNotBlank()) "qr_card" else "tab_media",
                    accentHex = "#FBBF24",
                    qrUrl = directMediaUrl,
                    qrCaption = if (isInJf) "Open ${recommendedSeerr.title} in Jellyfin" else "Open ${recommendedSeerr.title} in Seerr",
                    imageUrl = recommendedSeerr.backdropUrl,
                    iconKey = "media",
                    quickActions = buildList {
                        add(SmartFeedAction("open_media", "Media Hub", "tab_media"))
                        if (directMediaUrl.isNotBlank()) add(SmartFeedAction("open_qr", if (isInJf) "Play QR" else "Request QR", "qr_card"))
                    },
                ),
            )
        }

        val hubUrl = SmartFeedQrLinkBuilder.mediaHubDirectUrl(cfg, period)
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
                iconKey = "media",
                quickActions = buildList {
                    add(SmartFeedAction("open_hub", "Open Hub", "tab_media"))
                    if (hubUrl.isNotBlank()) add(SmartFeedAction("hub_qr", "Remote QR", "qr_card"))
                },
            ),
        )

        val hermesQr = SmartFeedQrLinkBuilder.hermesDirectUrl(cfg)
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
                iconKey = "hermes",
            ),
        )

        val recommendedPkg = when {
            period == "EVENING" && "org.jellyfin.androidtv" in installedPackages -> "org.jellyfin.androidtv" to "Jellyfin"
            "org.smarttube.stable" in installedPackages -> "org.smarttube.stable" to "SmartTube"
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
                    iconKey = "app:${recommendedPkg.first}",
                ),
            )
        }
        return list
    }

    /** Primary live source: pull intelligent weather, active light names, alerts & MyDealz deal details from HA. */
    suspend fun fetchHaBriefingCards(cfg: FaserfRuntimeConfig, isPhone: Boolean = false): List<SmartFeedCard> = withContext(Dispatchers.IO) {
        val base = cfg.haUrl.trimEnd('/')
        if (base.isBlank() || cfg.haToken.isBlank()) return@withContext emptyList()
        val qrBase = cfg.haPublicUrl.trimEnd('/').ifBlank { base }
        try {
            val req = Request.Builder()
                .url("$base/api/states")
                .header("Authorization", "Bearer ${cfg.haToken}")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                SmartContextParser.parseHaStatesToCards(arr, qrBase, cfg.haDashboardPath, isPhone = isPhone)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            FaserfLogger.d("SmartFeed", "HA briefing skipped: ${err.message}")
            emptyList()
        }
    }

    /** Optional secondary source: Hermes Hub summary when explicitly enabled. */
    suspend fun fetchHermesHubTip(cfg: FaserfRuntimeConfig, isPhone: Boolean): SmartFeedCard? = withContext(Dispatchers.IO) {
        if (!cfg.hermesHubEnabled) return@withContext null
        val base = cfg.hermesHubUrl.trimEnd('/').ifBlank { cfg.hermesUrl.trimEnd('/') }
        if (base.isBlank()) return@withContext null
        try {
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
                    qrUrl = SmartFeedQrLinkBuilder.hermesDirectUrl(cfg),
                    qrCaption = "Open Hermes chat on your phone",
                    iconKey = "hermes",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            FaserfLogger.d("SmartFeed", "Hermes Hub skipped: ${err.message}")
            null
        }
    }

    suspend fun fetchOmniRouteTip(cfg: FaserfRuntimeConfig, isPhone: Boolean): String? = withContext(Dispatchers.IO) {
        val base = cfg.omniRouteUrl.trimEnd('/')
        if (base.isBlank() || cfg.omniRouteApiKey.isBlank()) return@withContext null
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val device = if (isPhone) "Android smartphone" else "Android TV"
        val request = OmniRouteChatRequest(
            endpointUrl = base,
            apiKey = cfg.omniRouteApiKey.trim(),
            role = OmniRouteCascadeRole.FAST,
            modelOverride = listOf("auto/fast"),
            userPrompt = "One short 5-word smart home or media suggestion for $device at ${hour}:00. Plain text only.",
            maxTokens = 32,
            sessionSource = "smart_feed",
            stripThinkTags = true,
            cacheTtlSeconds = 1800L,
        )
        try {
            omniClient.complete(request).getOrNull()?.content?.trim()?.take(60)?.ifBlank { null }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            FaserfLogger.d("SmartFeed", "OmniRoute tip skipped: ${err.message}")
            null
        }
    }
}
