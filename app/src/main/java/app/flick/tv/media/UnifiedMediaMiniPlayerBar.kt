// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.TvRemoteSessionCoordinator
import coil.compose.AsyncImage
import de.faserf.designsystem.media.FaserfOmnipresentMiniPlayer
import de.faserf.designsystem.media.MiniPlayerPresentation
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.resolveNowPlayingEnvelope
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.SystemMediaState
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.videohub.VideoHubUiState

/**
 * Pure builder translating Music Hub, Video Hub, Cinema IPC, and System MediaSession snapshots
 * into a single canonical [NowPlayingEnvelope].
 */
internal fun buildUnifiedNowPlayingEnvelope(
    musicUi: NativePlayerUiState?,
    videoUi: VideoHubUiState?,
    cinema: CinemaPlaybackSnapshot,
    systemMedia: SystemMediaState,
): NowPlayingEnvelope {
    val musicEnv = musicUi?.track?.let { track ->
        NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = track.title,
            subtitle = listOf(track.artist, "Music").filter { it.isNotBlank() }.joinToString(" · "),
            artworkUrl = track.artworkUrl,
            isPlaying = musicUi.isPlaying,
            positionMs = musicUi.positionMs.coerceAtLeast(0L),
            durationMs = musicUi.durationMs.coerceAtLeast(track.durationMs).coerceAtLeast(0L),
            mediaId = track.id,
            canSwitchAudioVideo = true,
        )
    }
    val videoEnv = videoUi?.activePlayingItem?.let { vid ->
        val snap = videoUi.nowPlayingSnapshot
        val resolvedPlaying = snap?.isPlaying ?: (videoUi.activePlayback != null && !videoUi.isPlayerMinimized)
        val resolvedPos = (snap?.positionMs ?: videoUi.activePositionMs).coerceAtLeast(0L)
        val resolvedDur = (snap?.durationMs ?: vid.durationMs).coerceAtLeast(0L)
        NowPlayingEnvelope(
            source = NowPlayingSource.VIDEO,
            title = vid.title.ifBlank { snap?.title.orEmpty() },
            subtitle = listOf(vid.channelName.ifBlank { snap?.channelName.orEmpty() }, "Video")
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            artworkUrl = vid.thumbnailUrl.ifBlank { snap?.artworkUrl.orEmpty() },
            isPlaying = resolvedPlaying,
            positionMs = resolvedPos,
            durationMs = resolvedDur,
            mediaId = vid.videoId.ifBlank { vid.id },
            streamUrl = vid.watchUrl,
            canSwitchAudioVideo = true,
        )
    } ?: videoUi?.nowPlayingSnapshot?.takeIf { it.title.isNotBlank() }?.let { snap ->
        NowPlayingEnvelope(
            source = NowPlayingSource.VIDEO,
            title = snap.title,
            subtitle = listOf(snap.channelName, "Video").filter { it.isNotBlank() }.joinToString(" · "),
            artworkUrl = snap.artworkUrl,
            isPlaying = snap.isPlaying,
            positionMs = snap.positionMs.coerceAtLeast(0L),
            durationMs = snap.durationMs.coerceAtLeast(0L),
            packageName = snap.packageName,
            canSwitchAudioVideo = false,
        )
    }
    val cinemaEnv = cinema.toEnvelope()
    val systemEnv = if (systemMedia.isActive) {
        NowPlayingEnvelope(
            source = NowPlayingSource.SYSTEM_MEDIA,
            title = systemMedia.title.ifBlank { "Now Playing" },
            subtitle = listOf(systemMedia.artist, systemMedia.album)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "Media" },
            artworkUrl = systemMedia.artworkUri,
            isPlaying = systemMedia.state == "playing",
            positionMs = systemMedia.positionMs.coerceAtLeast(0L),
            durationMs = systemMedia.durationMs.coerceAtLeast(0L),
            packageName = systemMedia.packageName,
            canSwitchAudioVideo = false,
        )
    } else null

    return resolveNowPlayingEnvelope(
        music = musicEnv,
        video = videoEnv,
        cinema = cinemaEnv,
        systemMedia = systemEnv,
    )
}

@Composable
internal fun rememberActiveNowPlayingEnvelope(
    ecosystem: FaserfEcosystemHost,
): NowPlayingEnvelope {
    val context = LocalContext.current
    DisposableEffect(context) {
        val receiver = CinemaPlaybackBroadcastReceiver.register(context)
        onDispose { CinemaPlaybackBroadcastReceiver.unregister(context, receiver) }
    }
    val musicUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    val videoUi by ecosystem.videoHubController.uiState.collectAsStateWithLifecycle()
    val cinema by CinemaPlaybackBroadcastReceiver.state.collectAsStateWithLifecycle()
    val systemMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()

    return remember(musicUi, videoUi, cinema, systemMedia) {
        buildUnifiedNowPlayingEnvelope(musicUi, videoUi, cinema, systemMedia)
    }
}

/**
 * Omnipresent Now Playing Mini-Player mounted inside `FaserfMediaShell.miniPlayerSlot`,
 * `FaserfOverlayHost` overlays, TV Top Bar, and Phone Dock Island.
 */
@Composable
fun UnifiedMediaMiniPlayerBar(
    ecosystem: FaserfEcosystemHost,
    onSwitchToVideo: (() -> Unit)? = null,
    presentation: MiniPlayerPresentation = MiniPlayerPresentation.OVERLAY_BAR,
    onOpenQuickRemote: (() -> Unit)? = { TvRemoteSessionCoordinator.toggleFloatingRemote() },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val envelope = rememberActiveNowPlayingEnvelope(ecosystem)
    if (!envelope.isActive) return

    val artworkSlot: (@Composable () -> Unit)? = if (envelope.artworkUrl.isNotBlank()) {
        {
            AsyncImage(
                model = envelope.artworkUrl,
                contentDescription = envelope.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else null

    FaserfOmnipresentMiniPlayer(
        envelope = envelope,
        presentation = presentation,
        onOpenPlayer = {
            when (envelope.source) {
                NowPlayingSource.MUSIC -> ecosystem.openOverlay(EcosystemOverlay.Music)
                NowPlayingSource.VIDEO -> onSwitchToVideo?.invoke()
                    ?: ecosystem.openVideoOrBridge(envelope.mediaId.ifBlank { null })
                NowPlayingSource.CINEMA -> ecosystem.openOverlay(
                    EcosystemOverlay.Cinema(initialItemId = envelope.mediaId.ifBlank { null }),
                )
                NowPlayingSource.SYSTEM_MEDIA, NowPlayingSource.NONE -> {
                    if (!LauncherNotificationListenerService.openActiveApp(context)) {
                        ecosystem.openOverlay(EcosystemOverlay.Music)
                    }
                }
            }
        },
        onTogglePlayPause = {
            when (envelope.source) {
                NowPlayingSource.MUSIC -> ecosystem.playbackController.togglePlayPause()
                else -> LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
            }
        },
        onSkipNext = {
            when (envelope.source) {
                NowPlayingSource.MUSIC -> ecosystem.playbackController.skipNext()
                else -> LauncherNotificationListenerService.sendTransportCommand(context, "next")
            }
        },
        onSwitchAudioVideo = {
            when (envelope.source) {
                NowPlayingSource.VIDEO -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(
                    ecosystem = ecosystem,
                    videoId = envelope.mediaId,
                    title = envelope.title,
                    streamUrl = envelope.streamUrl,
                )
                NowPlayingSource.MUSIC -> onSwitchToVideo?.invoke()
                    ?: ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"))
                else -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"))
            }
        },
        onOpenQuickRemote = onOpenQuickRemote,
        artworkSlot = artworkSlot,
        modifier = modifier.padding(vertical = if (presentation == MiniPlayerPresentation.OVERLAY_BAR) 4.dp else 0.dp),
    )
}
