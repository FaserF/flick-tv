// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.tv.TvGraphicsCapabilityTier
import de.faserf.designsystem.tv.TvInAppPipHost
import de.faserf.designsystem.tv.TvInAppPipState

@Composable
internal fun FaserfOverlayMiniPlayerAndPip(
    isTv: Boolean,
    ecoCfg: FaserfRuntimeConfig,
    ecoOverlay: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
    tvTier: TvGraphicsCapabilityTier,
    dockedVideoPip: TvInAppPipState?,
    dockedVideoId: String?,
    onUpdatePip: (TvInAppPipState?) -> Unit,
    onDismissPip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showFloatingMiniPlayer = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubMiniPlayerEnabled &&
        ecoOverlay != EcosystemOverlay.None &&
        ecoOverlay != EcosystemOverlay.Music &&
        ecoOverlay !is EcosystemOverlay.Media &&
        ecoOverlay !is EcosystemOverlay.Cinema &&
        ecoOverlay !is EcosystemOverlay.Video
    if (showFloatingMiniPlayer) {
        Box(modifier = modifier) {
            app.flick.tv.media.UnifiedMediaMiniPlayerBar(
                ecosystem = ecosystem,
                onOpenQuickRemote = { TvRemoteSessionCoordinator.toggleFloatingRemote() },
            )
        }
    }
    if (isTv && dockedVideoPip != null && dockedVideoPip.visible && ecoOverlay !is EcosystemOverlay.Video) {
        val activePlayer by TvRemoteSessionCoordinator.activePipPlayer.collectAsStateWithLifecycle()
        FaserfHoistedTvPipHost(
            dockedVideoPip = dockedVideoPip,
            dockedVideoId = dockedVideoId,
            activePlayer = activePlayer,
            tvTier = tvTier,
            onExpand = {
                onDismissPip()
                ecosystem.openOverlay(EcosystemOverlay.Video(initialVideoId = dockedVideoId))
            },
            onUpdatePip = onUpdatePip,
            onDismissPip = onDismissPip,
        )
    }
}

/**
 * Hoisted TV In-App PiP dock mounted above overlay unmount so playback survives dismissing
 * the Video overlay. Renders a live `TextureView` bound to [activePlayer] when available.
 */
@Composable
internal fun FaserfHoistedTvPipHost(
    dockedVideoPip: TvInAppPipState,
    dockedVideoId: String?,
    activePlayer: Player?,
    tvTier: TvGraphicsCapabilityTier,
    onExpand: () -> Unit,
    onUpdatePip: (TvInAppPipState?) -> Unit,
    onDismissPip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvInAppPipHost(
        state = dockedVideoPip,
        onExpand = onExpand,
        onTogglePlayPause = {
            val nextPlaying = !dockedVideoPip.isPlaying
            activePlayer?.let { if (nextPlaying) it.play() else it.pause() }
            onUpdatePip(dockedVideoPip.copy(isPlaying = nextPlaying))
        },
        onCycleCorner = { onUpdatePip(dockedVideoPip.copy(corner = dockedVideoPip.corner.next())) },
        onDismiss = {
            activePlayer?.pause()
            onDismissPip()
        },
        tvTier = tvTier,
        modifier = modifier,
    ) {
        if (activePlayer != null) {
            PipVideoTextureSurface(player = activePlayer)
        } else {
            val cs = MaterialTheme.colorScheme
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(cs.surfaceContainerLowest),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (dockedVideoPip.isPlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = dockedVideoPip.title.ifBlank { dockedVideoId.orEmpty().ifBlank { "PiP" } },
                        color = cs.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Hoisted process-wide PiP dock and translucent quick-remote cluster rendered above overlay
 * unmount inside [MainActivityRootContent].
 */
@Composable
internal fun FaserfHoistedPipAndRemoteCluster(
    isTv: Boolean,
    ecoOverlay: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
) {
    val dockedPip by TvRemoteSessionCoordinator.dockedVideoPip.collectAsStateWithLifecycle()
    val dockedPipId by TvRemoteSessionCoordinator.dockedVideoId.collectAsStateWithLifecycle()
    val activePipPlayer by TvRemoteSessionCoordinator.activePipPlayer.collectAsStateWithLifecycle()
    val floatingRemoteOpen by TvRemoteSessionCoordinator.floatingRemoteVisible.collectAsStateWithLifecycle()
    if (isTv && dockedPip != null && dockedPip!!.visible && ecoOverlay !is EcosystemOverlay.Video) {
        FaserfHoistedTvPipHost(
            dockedVideoPip = dockedPip!!,
            dockedVideoId = dockedPipId,
            activePlayer = activePipPlayer,
            tvTier = de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier(),
            onExpand = {
                TvRemoteSessionCoordinator.dismissDockedPip()
                ecosystem.openOverlay(EcosystemOverlay.Video(initialVideoId = dockedPipId))
            },
            onUpdatePip = TvRemoteSessionCoordinator::updateDockedPip,
            onDismissPip = TvRemoteSessionCoordinator::dismissDockedPip,
        )
    }
    FaserfFloatingRemoteOverlay(
        visible = floatingRemoteOpen,
        isTv = isTv,
        onDismiss = TvRemoteSessionCoordinator::closeFloatingRemote,
        onOpenFullTvRemote = { ecosystem.openOverlay(EcosystemOverlay.TvRemote) },
        onOpenPcRemote = { ecosystem.openOverlay(EcosystemOverlay.PcRemote()) },
    )
}

@Composable
private fun PipVideoTextureSurface(player: Player) {
    var boundView: TextureView? = null
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                boundView = tv
                player.setVideoTextureView(tv)
            }
        },
        update = { tv ->
            if (boundView !== tv) {
                boundView = tv
                player.setVideoTextureView(tv)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
    DisposableEffect(player) {
        onDispose {
            boundView?.let { player.clearVideoTextureView(it) }
        }
    }
}
