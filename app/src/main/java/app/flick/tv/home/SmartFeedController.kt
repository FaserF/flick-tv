package app.flick.tv.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.common.SmartFeedEngine
import de.faserf.common.TuningConfig
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private const val FEED_CACHE_PREFS = "faserf_smart_feed_cache"
private const val KEY_HA_CARDS_JSON = "ha_cards_json_v2"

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
    val playerUi = if (playbackController != null) {
        playbackController.uiState.collectAsState().value
    } else {
        null
    }
    var haCards by remember { mutableStateOf(loadCachedHaCards(context)) }
    var hermesHubCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var omniTip by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(
        ecoCfg.haUrl,
        ecoCfg.haToken,
        ecoCfg.hermesHubEnabled,
        ecoCfg.hermesHubUrl,
        ecoCfg.omniRouteUrl,
        isPhoneMode,
    ) {
        while (true) {
            val freshHa = SmartFeedEngine.fetchHaBriefingCards(ecoCfg, isPhone = isPhoneMode)
            if (freshHa != haCards && (freshHa.isNotEmpty() || !ecoCfg.haConfigured)) {
                haCards = freshHa
                saveCachedHaCards(context, freshHa)
            }
            val freshHub = SmartFeedEngine.fetchHermesHubTip(ecoCfg, isPhoneMode)
            if (freshHub != hermesHubCard) hermesHubCard = freshHub
            val freshOmni = SmartFeedEngine.fetchOmniRouteTip(ecoCfg, isPhoneMode)
            if (freshOmni != omniTip) omniTip = freshOmni
            delay(5 * 60 * 1000L)
        }
    }

    return remember(ecoCfg, tuning.ambilightEnabled, tuning.ambilightSegmentEntities, tuning.ambilightWholeEntities, isPhoneMode, installedPackages, haCards, hermesHubCard, omniTip, playerUi?.track?.id, playerUi?.track?.title, playerUi?.track?.artist, playerUi?.track?.artworkUrl, playerUi?.isPlaying, playerUi?.codecBadge) {
        val nowPlayingCard = buildNowPlayingFeedCard(ecoCfg, playerUi)
        val base = SmartFeedEngine.buildLocalFeed(
            cfg = ecoCfg,
            isPhone = isPhoneMode,
            installedPackages = installedPackages,
            ambilightConfigured = tuning.segmentEntityList().isNotEmpty() || tuning.wholeEntityList().isNotEmpty(),
            ambilightEnabled = tuning.ambilightEnabled,
        )
        val extras = buildList {
            nowPlayingCard?.let(::add)
            addAll(haCards)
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
        extras + base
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

private fun saveCachedHaCards(context: Context, cards: List<SmartFeedCard>) {
    runCatching {
        val arr = JSONArray()
        cards.forEach { c ->
            val qa = JSONArray()
            c.quickActions.forEach { a ->
                qa.put(JSONObject().put("id", a.id).put("label", a.label).put("actionType", a.actionType).put("target", a.target))
            }
            arr.put(
                JSONObject()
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
                    .put("quickActions", qa),
            )
        }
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
            val qaArr = o.optJSONArray("quickActions") ?: JSONArray()
            val qa = buildList {
                for (j in 0 until qaArr.length()) {
                    val a = qaArr.optJSONObject(j) ?: continue
                    add(SmartFeedAction(a.optString("id"), a.optString("label"), a.optString("actionType"), a.optString("target")))
                }
            }
            add(
                SmartFeedCard(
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
                ),
            )
        }
    }
}.getOrDefault(emptyList())
