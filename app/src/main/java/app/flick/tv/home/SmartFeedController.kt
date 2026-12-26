package app.flick.tv.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.MusicRecItem
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.common.SmartFeedEngine
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.common.TuningConfig
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private const val FEED_CACHE_PREFS = "faserf_smart_feed_cache"
private const val KEY_HA_CARDS_JSON = "ha_cards_json_v2"
private const val KEY_AI_MUSIC_CARD_JSON = "ai_music_card_json_v1"

/**
 * Remembers the live Smart Feed list with instant warm-start from SharedPreferences
 * and refreshes HA/Hermes/OmniRoute cards every 5 minutes without UI pop-in.
 */
@Composable
internal fun rememberSmartFeedCards(
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    isPhoneMode: Boolean,
    installedPackages: Set<String>,
    playbackController: FaserfPlaybackController? = null,
): List<SmartFeedCard> {
    val context = LocalContext.current
    val playerBadgeFlow = remember(playbackController) {
        playbackController?.uiState?.let { flow ->
            kotlinx.coroutines.flow.flow {
                var lastKey: String? = null
                flow.collect { ui ->
                    val key = "${ui.track?.id}|${ui.track?.title}|${ui.track?.artist}|${ui.track?.artworkUrl}|${ui.isPlaying}|${ui.codecBadge}"
                    if (key != lastKey) {
                        lastKey = key
                        emit(ui)
                    }
                }
            }
        }
    }
    val playerUi = playerBadgeFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    var haCards by remember { mutableStateOf<List<SmartFeedCard>>(emptyList()) }
    var aiMusicCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var hermesHubCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var omniTip by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val inboxItems by de.faserf.common.notify.LauncherNotificationHub.inbox.items.collectAsStateWithLifecycle()
    val heroExcludedTitles by de.faserf.common.notify.LauncherNotificationHub.activeHeroExcludedTitles.collectAsStateWithLifecycle()

    LaunchedEffect(context) {
        val (cachedHa, cachedMusic) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            loadCachedHaCards(context) to loadCachedAiMusicCard(context)
        }
        if (haCards.isEmpty() && cachedHa.isNotEmpty()) haCards = cachedHa
        if (aiMusicCard == null && cachedMusic != null) aiMusicCard = cachedMusic
    }

    LaunchedEffect(
        lifecycleOwner,
        ecoCfg.haUrl,
        ecoCfg.haToken,
        ecoCfg.hermesHubEnabled,
        ecoCfg.hermesHubUrl,
        ecoCfg.omniRouteUrl,
        ecoCfg.omniRouteApiKey,
        ecoCfg.omniRouteModel,
        ecoCfg.mediaHubUrl,
        ecoCfg.mediaHubToken,
        ecoCfg.mediaHubNativeEnabled,
        ecoCfg.mediaHubTabEnabled,
        isPhoneMode,
    ) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(2_500L)
            while (true) {
                app.flick.tv.platform.TvIdlePowerController.awaitActive()
                app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_000L)
                val freshHa = SmartFeedEngine.fetchHaBriefingCards(ecoCfg, isPhone = isPhoneMode)
                if (freshHa != haCards && (freshHa.isNotEmpty() || !ecoCfg.haConfigured)) {
                    haCards = freshHa
                    saveCachedHaCards(context, freshHa)
                }
                val musicEnabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled
                val freshMusic = if (musicEnabled) {
                    try {
                        SmartMusicRecommendationEngine.fetchRecommendations(ecoCfg)
                            ?.let { buildAiMusicPickCard(ecoCfg, it.hero) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
                if (freshMusic != aiMusicCard && (freshMusic != null || !musicEnabled)) {
                    aiMusicCard = freshMusic
                    saveCachedAiMusicCard(context, freshMusic)
                }
                val freshHub = SmartFeedEngine.fetchHermesHubTip(ecoCfg, isPhoneMode)
                if (freshHub != hermesHubCard) hermesHubCard = freshHub
                val freshOmni = SmartFeedEngine.fetchOmniRouteTip(ecoCfg, isPhoneMode)
                if (freshOmni != omniTip) omniTip = freshOmni
                delay(5 * 60 * 1000L)
            }
        }
    }

    return remember(ecoCfg, tuning.ambilightEnabled, tuning.ambilightSegmentEntities, tuning.ambilightWholeEntities, isPhoneMode, installedPackages, haCards, aiMusicCard, hermesHubCard, omniTip, inboxItems, heroExcludedTitles, playerUi?.track?.id, playerUi?.track?.title, playerUi?.track?.artist, playerUi?.track?.artworkUrl, playerUi?.isPlaying, playerUi?.codecBadge) {
        val nowPlayingCard = buildNowPlayingFeedCard(ecoCfg, playerUi)
        val combinedExcluded = buildSet {
            addAll(heroExcludedTitles)
            playerUi?.track?.title?.trim()?.lowercase()?.takeIf(String::isNotEmpty)?.let(::add)
        }
        val unifiedInboxCards = de.faserf.common.notify.LauncherNotificationHub.toSmartFeedCards(ecoCfg, excludedTitles = combinedExcluded)
        val base = SmartFeedEngine.buildLocalFeed(
            cfg = ecoCfg,
            isPhone = isPhoneMode,
            installedPackages = installedPackages,
            ambilightConfigured = tuning.segmentEntityList().isNotEmpty() || tuning.wholeEntityList().isNotEmpty(),
            ambilightEnabled = tuning.ambilightEnabled,
        )
        val extras = buildList {
            addAll(unifiedInboxCards)
            nowPlayingCard?.let(::add)
            addAll(haCards)
            aiMusicCard?.takeIf { ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled }?.let(::add)
            hermesHubCard?.let(::add)
            if (!omniTip.isNullOrBlank()) {
                add(
                    SmartFeedCard(
                        id = "omni_tip",
                        badge = "OMNIROUTE AI",
                        title = omniTip!!,
                        subtitle = "Dynamic suggestion for right now",
                        actionType = "tab_hermes",
                        accentHex = "#A78BFA",
                        iconKey = "hermes",
                    ),
                )
            }
        }
        (extras + base).filterNot { c -> c.id != "media_now_playing" && c.title.trim().lowercase() in heroExcludedTitles }
            .distinctBy { it.id }
    }
}

private fun buildNowPlayingFeedCard(
    ecoCfg: FaserfRuntimeConfig,
    playerUi: NativePlayerUiState?,
): SmartFeedCard? {
    if (!ecoCfg.mediaHubNativeEnabled || !ecoCfg.mediaHubMiniPlayerEnabled) return null
    val track = playerUi?.track ?: return null
    val subtitle = listOf(track.artist, track.album)
        .filter { it.isNotBlank() }
        .joinToString(" • ")
        .ifBlank { playerUi.codecBadge }
    return SmartFeedCard(
        id = "media_now_playing",
        badge = if (playerUi.isPlaying) "NOW PLAYING" else "PAUSED",
        title = track.title.ifBlank { "Now Playing" },
        subtitle = subtitle,
        actionType = "media_open_player",
        accentHex = "#38BDF8",
        imageUrl = track.artworkUrl,
        iconKey = "media",
        quickActions = listOf(
            SmartFeedAction("np_toggle", if (playerUi.isPlaying) "Pause" else "Play", "media_toggle_play"),
            SmartFeedAction("np_next", "Next", "media_next"),
        ),
    )
}

private fun buildAiMusicPickCard(
    ecoCfg: FaserfRuntimeConfig,
    hero: MusicRecItem?,
): SmartFeedCard? {
    if (!ecoCfg.mediaHubNativeEnabled || !ecoCfg.mediaHubTabEnabled) return null
    val item = hero ?: return null
    val title = item.title.trim().ifBlank { return null }
    val subtitle = listOf(item.artist.trim(), item.reason.trim())
        .filter { it.isNotBlank() }
        .joinToString(" • ")
        .ifBlank { item.mood.trim().ifBlank { "Curated for right now" } }
    return SmartFeedCard(
        id = "ai_music_pick",
        badge = "AI MUSIC PICK",
        title = title,
        subtitle = subtitle,
        actionType = "tab_music",
        target = item.mood,
        accentHex = "#22D3EE",
        imageUrl = item.artworkUrl,
        iconKey = "music",
    )
}

private fun saveCachedAiMusicCard(context: Context, card: SmartFeedCard?) {
    runCatching {
        val editor = context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE).edit()
        if (card == null) editor.remove(KEY_AI_MUSIC_CARD_JSON)
        else editor.putString(KEY_AI_MUSIC_CARD_JSON, cardToJson(card).toString())
        editor.apply()
    }
}

private fun loadCachedAiMusicCard(context: Context): SmartFeedCard? = runCatching {
    val raw = context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_AI_MUSIC_CARD_JSON, null) ?: return null
    jsonToCard(JSONObject(raw))
}.getOrNull()

private fun saveCachedHaCards(context: Context, cards: List<SmartFeedCard>) {
    runCatching {
        val arr = JSONArray()
        cards.forEach { arr.put(cardToJson(it)) }
        context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HA_CARDS_JSON, arr.toString())
            .apply()
    }
}

private fun loadCachedHaCards(context: Context): List<SmartFeedCard> = runCatching {
    val raw = context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_HA_CARDS_JSON, null) ?: return emptyList()
    val arr = JSONArray(raw)
    buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(jsonToCard(o))
        }
    }
}.getOrDefault(emptyList())

private fun cardToJson(c: SmartFeedCard): JSONObject {
    val qa = JSONArray()
    c.quickActions.forEach { a ->
        qa.put(JSONObject().put("id", a.id).put("label", a.label).put("actionType", a.actionType).put("target", a.target))
    }
    return JSONObject()
        .put("id", c.id)
        .put("badge", c.badge)
        .put("title", c.title)
        .put("subtitle", c.subtitle)
        .put("actionType", c.actionType)
        .put("target", c.target)
        .put("accentHex", c.accentHex)
        .put("qrUrl", c.qrUrl)
        .put("qrCaption", c.qrCaption)
        .put("imageUrl", c.imageUrl)
        .put("iconKey", c.iconKey)
        .put("quickActions", qa)
}

private fun jsonToCard(o: JSONObject): SmartFeedCard {
    val qaArr = o.optJSONArray("quickActions") ?: JSONArray()
    val qa = buildList {
        for (j in 0 until qaArr.length()) {
            val a = qaArr.optJSONObject(j) ?: continue
            add(SmartFeedAction(a.optString("id"), a.optString("label"), a.optString("actionType"), a.optString("target")))
        }
    }
    return SmartFeedCard(
        id = o.optString("id"),
        badge = o.optString("badge"),
        title = o.optString("title"),
        subtitle = o.optString("subtitle"),
        actionType = o.optString("actionType"),
        target = o.optString("target"),
        accentHex = o.optString("accentHex", "#38BDF8"),
        qrUrl = o.optString("qrUrl"),
        qrCaption = o.optString("qrCaption"),
        imageUrl = o.optString("imageUrl"),
        iconKey = o.optString("iconKey"),
        quickActions = qa,
    )
}
