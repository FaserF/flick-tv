package app.flick.tv.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.ambilight.AmbilightController
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.common.TuningConfigStore
import de.faserf.hermesjarvis.HermesTvDreamService
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MediaHubCatalogParser
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.tv.TvNowPlayingScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val isDreaming by HermesTvDreamService.isDreaming.collectAsStateWithLifecycle()
    LaunchedEffect(enabled, isDreaming, playerUi.track?.id, playerUi.track?.title, playerUi.track?.artist, playerUi.track?.artworkUrl, playerUi.isPlaying, playerUi.lyrics, playerUi.durationMs) {
        val track = playerUi.track
        if (!enabled || track == null) {
            NowPlayingDreamBus.markSourceStopped(de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_MUSIC)
            return@LaunchedEffect
        }
        val status = if (playerUi.isPlaying) {
            de.faserf.wallpaperstyle.MediaPlaybackStatus.PLAYING
        } else {
            de.faserf.wallpaperstyle.MediaPlaybackStatus.PAUSED
        }
        if (!isDreaming || !playerUi.isPlaying) {
            NowPlayingDreamBus.updateSource(
                de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_MUSIC,
                DreamNowPlayingSnapshot(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    artworkUrl = track.artworkUrl,
                    positionMs = controller.progressClock.currentPositionMs().coerceAtLeast(playerUi.positionMs),
                    durationMs = playerUi.durationMs.coerceAtLeast(track.durationMs),
                    isPlaying = playerUi.isPlaying,
                    source = de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_MUSIC,
                    playbackStatus = status,
                ),
            )
            return@LaunchedEffect
        }
        while (true) {
            val posMs = controller.progressClock.currentPositionMs().coerceAtLeast(playerUi.positionMs)
            val lyric = playerUi.lyrics
                .lastOrNull { posMs >= it.startMs && (it.endMs <= it.startMs || posMs < it.endMs) }
                ?.text
                .orEmpty()
            NowPlayingDreamBus.updateSource(
                de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_MUSIC,
                DreamNowPlayingSnapshot(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    artworkUrl = track.artworkUrl,
                    lyricLine = lyric,
                    positionMs = posMs,
                    durationMs = playerUi.durationMs.coerceAtLeast(track.durationMs),
                    isPlaying = true,
                    source = de.faserf.wallpaperstyle.MediaWallpaperSource.INTEGRATED_MUSIC,
                    playbackStatus = de.faserf.wallpaperstyle.MediaPlaybackStatus.PLAYING,
                ),
            )
            delay(500L)
        }
    }
}

/**
 * Full-screen unified TV Now Playing overlay: renders `TvNowPlayingScreen` for native
 * Music Hub playback, or [TvExternalMediaSheet] for Video Hub / external `MediaSession` apps.
 */
@Composable
internal fun GlobalNowPlayingOverlay(
    controller: FaserfPlaybackController,
    onDismiss: () -> Unit,
    videoHubController: de.faserf.videohub.VideoHubController? = null,
    onCastClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val media by de.faserf.hamqtt.LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val musicUi by controller.uiState.collectAsStateWithLifecycle()
    val emptyVideoFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<de.faserf.videohub.VideoHubUiState?>(null) }
    val videoUi by (videoHubController?.uiState ?: emptyVideoFlow).collectAsStateWithLifecycle()
    val resolved = resolveUnifiedMediaSource(
        hasNativeMusicTrack = musicUi.track != null,
        nativeMusicPlaying = musicUi.isPlaying,
        hasActiveVideo = videoUi?.activePlayingItem != null,
        externalMediaActive = media.isActive,
    )
    Box(Modifier.fillMaxSize()) {
        when (resolved) {
            UnifiedMediaSourceKind.NATIVE_MUSIC -> {
                BackHandler(onBack = onDismiss)
                TvNowPlayingScreen(controller = controller, onBack = onDismiss)
            }
            UnifiedMediaSourceKind.NATIVE_VIDEO -> {
                val vid = videoUi?.activePlayingItem
                TvExternalMediaSheet(
                    title = vid?.title.orEmpty(),
                    subtitle = vid?.channelName.orEmpty(),
                    sourceLabel = "Video",
                    artworkUri = vid?.thumbnailUrl.orEmpty(),
                    sysMedia = media,
                    isPlaying = true,
                    basePositionMs = 0L,
                    durationMs = 0L,
                    onOpenSourceApp = { de.faserf.hamqtt.LauncherNotificationListenerService.openActiveApp(context) },
                    onCastClick = onCastClick,
                    onDismiss = onDismiss,
                )
            }
            UnifiedMediaSourceKind.EXTERNAL_SESSION -> {
                TvExternalMediaSheet(
                    title = media.title,
                    subtitle = media.artist,
                    sourceLabel = friendlyMediaSource(media.packageName),
                    artworkUri = media.artworkUri,
                    sysMedia = media,
                    isPlaying = media.state == "playing",
                    basePositionMs = media.positionMs,
                    durationMs = media.durationMs,
                    onOpenSourceApp = { de.faserf.hamqtt.LauncherNotificationListenerService.openActiveApp(context) },
                    onCastClick = onCastClick,
                    onDismiss = onDismiss,
                )
            }
            UnifiedMediaSourceKind.NONE -> {
                BackHandler(onBack = onDismiss)
                TvNowPlayingScreen(controller = controller, onBack = onDismiss)
            }
        }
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
    val preferredPkg = cfg.jellyfinClientPackage.trim()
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
    private val controllerProvider: () -> FaserfPlaybackController,
    private val onSelectTab: (LauncherTab) -> Unit,
    private val onMessage: (String) -> Unit,
) {
    private val controller: FaserfPlaybackController get() = controllerProvider()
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
        onSelectTab(LauncherTab.Movies)
        onMessage("Cinema Mode ${if (enable) "enabled" else "disabled"}")
    }

    fun castQuery(titleAndDevice: String, ecosystem: app.flick.tv.FaserfEcosystemHost) {
        val parts = titleAndDevice.split('|', limit = 2)
        val query = parts.getOrNull(0).orEmpty().trim()
        val device = parts.getOrNull(1).orEmpty().trim()
        if (query.isBlank()) return
        ecosystem.universalHandoff.openPicker(
            de.faserf.cast.handoff.UniversalHandoffPayload(
                kind = de.faserf.cast.handoff.HandoffContentKind.MUSIC_AUDIO,
                title = query,
                subtitle = if (device.isNotBlank()) "Target: $device" else "Remote Cast",
                isPlaying = true,
            ),
        )
        onMessage(if (device.isNotBlank()) "Casting \"$query\" to $device" else "Casting \"$query\"")
    }

    fun skipSegment(context: Context, kind: String) {
        val cur = de.faserf.hamqtt.LauncherNotificationListenerService.media.value
        val jumpMs = if (kind == "intro") 85_000L else 45_000L
        de.faserf.hamqtt.LauncherNotificationListenerService.sendTransportCommand(context, "seek", (cur.positionMs + jumpMs).coerceAtLeast(0L))
        onMessage("Skipped ${kind.replaceFirstChar { it.uppercase() }}")
    }

    fun queueNext(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        controller.connect()
        scope.launch {
            val res = withContext(Dispatchers.IO) { controller.api.search(clean) }
            val top = if (res.ok) MediaHubCatalogParser.parseSearchTracks(res.body).firstOrNull() else null
            if (top != null) {
                val nextQueue = controller.uiState.value.queue.toMutableList()
                nextQueue.add(1.coerceAtMost(nextQueue.size), top)
                controller.playTrack(controller.uiState.value.track ?: top, nextQueue)
                onMessage("Queued \"${top.title}\" next")
            } else {
                controller.searchCatalog(clean)
                onMessage("Searching queue match for \"$clean\"")
            }
        }
    }
}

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
 * Routes all music/Spotify/YT Music/mood searches natively into [FaserfPlaybackController]
 * (zero external Spotify or YouTube Music app launches).
 */
internal fun routeMusicQueryNatively(
    controller: FaserfPlaybackController,
    query: String,
    onOpenMusicSurface: () -> Unit,
) {
    val clean = query.trim()
    controller.connect()
    if (clean.isNotBlank()) {
        controller.searchCatalog(clean)
    }
    onOpenMusicSurface()
}
