package app.flick.tv.home

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import app.flick.tv.ambilight.AmbilightController
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.common.TuningConfigStore
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MediaHubCatalogParser
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.tv.TvNowPlayingScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * Gently pushes the active music track palette to [AmbilightController] when enabled.
 * Safe no-op whenever screen-capture Ambilight is running.
 */
@Composable
internal fun CoverAmbilightEffect(
    enabled: Boolean,
    playerUi: NativePlayerUiState,
    ambilight: AmbilightController?,
) {
    LaunchedEffect(enabled, playerUi.isPlaying, playerUi.track?.id, playerUi.palette.dominant, playerUi.palette.vibrant) {
        if (!enabled || !playerUi.isPlaying || playerUi.track == null) return@LaunchedEffect
        ambilight?.setMusicPalette(
            dominant = playerUi.palette.dominant.toArgb(),
            vibrant = playerUi.palette.vibrant.toArgb(),
        )
    }
}

/**
 * Publishes active Media Hub playback + synced lyric line into [NowPlayingDreamBus]
 * for `HermesTvDreamService` without crossing Gradle module boundaries.
 */
@Composable
internal fun DreamNowPlayingPublisherEffect(
    enabled: Boolean,
    playerUi: NativePlayerUiState,
    controller: FaserfPlaybackController,
) {
    LaunchedEffect(enabled, playerUi.track?.id, playerUi.track?.title, playerUi.track?.artist, playerUi.track?.artworkUrl, playerUi.isPlaying, playerUi.lyrics, playerUi.durationMs) {
        val track = playerUi.track
        if (!enabled || track == null || !playerUi.isPlaying) {
            NowPlayingDreamBus.clear()
            return@LaunchedEffect
        }
        while (true) {
            val posMs = controller.progressClock.currentPositionMs().coerceAtLeast(playerUi.positionMs)
            val lyric = playerUi.lyrics
                .lastOrNull { posMs >= it.startMs && (it.endMs <= it.startMs || posMs < it.endMs) }
                ?.text
                .orEmpty()
            NowPlayingDreamBus.update(
                DreamNowPlayingSnapshot(
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    lyricLine = lyric,
                    positionMs = posMs,
                    durationMs = playerUi.durationMs.coerceAtLeast(track.durationMs),
                    isPlaying = true,
                ),
            )
            delay(500L)
        }
    }
}

/**
 * Full-screen modal wrapper for `TvNowPlayingScreen` with hardware BACK handling.
 */
@Composable
internal fun GlobalNowPlayingOverlay(
    controller: FaserfPlaybackController,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        TvNowPlayingScreen(controller = controller, onBack = onDismiss)
    }
}

/**
 * Launches external video playback preferring the configured Jellyfin client package
 * with graceful `Intent.ACTION_VIEW` fallback.
 */
internal fun openExternalVideo(
    context: Context,
    configStore: EcosystemConfigStore,
    url: String,
    onMessage: (String) -> Unit,
) {
    val cfg = configStore.current
    val preferredPkg = cfg.jellyfinClientPackage.trim().ifBlank { cfg.plezyPackage.trim() }
    val uri = url.trim().takeIf { it.isNotBlank() }?.let(Uri::parse)

    if (uri != null && preferredPkg.isNotBlank()) {
        val targeted = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .setPackage(preferredPkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(targeted) }.isSuccess) return
    }
    if (uri != null) {
        val generic = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(generic) }.isSuccess) return
    }
    if (preferredPkg.isNotBlank()) {
        val launch = context.packageManager.getLeanbackLaunchIntentForPackage(preferredPkg)
            ?: context.packageManager.getLaunchIntentForPackage(preferredPkg)
        if (launch != null && runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) {
            return
        }
    }
    onMessage("No external video player available")
}

/**
 * Cohesive Hermes AI DJ & Cinema Mode callbacks wired to [FaserfPlaybackController].
 */
internal class HermesDjHandler(
    private val scope: CoroutineScope,
    private val configStore: EcosystemConfigStore,
    private val tuningStore: TuningConfigStore,
    private val controller: FaserfPlaybackController,
    private val onSelectTab: (LauncherTab) -> Unit,
    private val onMessage: (String) -> Unit,
) {
    fun playQuery(query: String) {
        val clean = query.trim()
        val cfg = configStore.current
        if (!cfg.mediaHubNativeEnabled) {
            onMessage("Native Media Hub is disabled in Settings")
            return
        }
        controller.connect()
        if (clean.isBlank()) {
            onSelectTab(LauncherTab.Music)
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) { controller.api.search(clean) }
            val tracks = if (res.ok) MediaHubCatalogParser.parseSearchTracks(res.body) else emptyList()
            val top = tracks.firstOrNull()
            if (top != null) {
                controller.playTrack(top, tracks)
                onMessage("Playing ${top.title}")
            } else {
                controller.searchCatalog(clean)
                onMessage("Searching Music for \"$clean\"")
            }
            if (cfg.mediaHubTabEnabled) onSelectTab(LauncherTab.Music)
        }
    }

    fun next() {
        controller.skipNext()
    }

    fun pause() {
        if (controller.uiState.value.isPlaying) controller.togglePlayPause()
    }

    fun resume() {
        if (!controller.uiState.value.isPlaying) controller.togglePlayPause()
    }

    fun toggleDjMix(forced: Boolean?) {
        val next = forced ?: !configStore.current.djMixEnabled
        configStore.update { it.copy(djMixEnabled = next) }
        controller.setTransitionStyle(if (next) TransitionStyle.SMART else TransitionStyle.FADE)
        onMessage("DJ AutoMix ${if (next) "enabled" else "disabled"}")
    }

    fun cinemaMode(forced: Boolean?) {
        val enable = forced ?: !tuningStore.current.ambilightEnabled
        tuningStore.update { it.copy(ambilightEnabled = enable) }
        onSelectTab(LauncherTab.MoviesTv)
        onMessage("Cinema Mode ${if (enable) "enabled" else "disabled"}")
    }
}

private val SPOTIFY_PACKAGES = listOf("com.spotify.tv.android", "com.spotify.music")

/**
 * Syncs OmniRoute AI configuration to the paired Media Hub whenever both endpoints are configured.
 * Graceful no-op on failure or while offline.
 */
@Composable
internal fun OmniRouteSyncEffect(ecoCfg: FaserfRuntimeConfig) {
    LaunchedEffect(
        ecoCfg.omniRouteUrl,
        ecoCfg.omniRouteApiKey,
        ecoCfg.omniRouteModel,
        ecoCfg.mediaHubUrl,
        ecoCfg.mediaHubToken,
    ) {
        if (ecoCfg.omniRouteUrl.isBlank() || ecoCfg.mediaHubUrl.isBlank()) return@LaunchedEffect
        runCatching { SmartMusicRecommendationEngine.syncOmniRouteToMediaHub(ecoCfg) }
    }
}

/**
 * Opens Spotify (preferring Android TV client, falling back to mobile client) for [query].
 * Tries `ACTION_MEDIA_PLAY_FROM_SEARCH`, then `spotify:search:<encoded>`, then app launch.
 */
internal fun openSpotifyQuery(context: Context, query: String) {
    val clean = query.trim()
    val pm = context.packageManager
    if (clean.isNotBlank()) {
        for (pkg in SPOTIFY_PACKAGES) {
            val searchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .setPackage(pkg)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                .putExtra(SearchManager.QUERY, clean)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(searchIntent) }.isSuccess) return
        }
        val encoded = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrDefault(clean)
        val uriIntent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$encoded"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(uriIntent) }.isSuccess) return
    }
    for (pkg in SPOTIFY_PACKAGES) {
        val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if (launch != null && runCatching {
                context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        ) {
            return
        }
    }
}
