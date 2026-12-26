// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
            app.flick.tv.media.UnifiedMediaMiniPlayerBar(ecosystem = ecosystem)
        }
    }
    if (isTv && dockedVideoPip != null && dockedVideoPip.visible && ecoOverlay !is EcosystemOverlay.Video) {
        TvInAppPipHost(
            state = dockedVideoPip,
            onExpand = {
                onDismissPip()
                ecosystem.openOverlay(EcosystemOverlay.Video(initialVideoId = dockedVideoId))
            },
            onTogglePlayPause = { onUpdatePip(dockedVideoPip.copy(isPlaying = !dockedVideoPip.isPlaying)) },
            onCycleCorner = { onUpdatePip(dockedVideoPip.copy(corner = dockedVideoPip.corner.next())) },
            onDismiss = onDismissPip,
            tvTier = tvTier,
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (dockedVideoPip.isPlaying) "PLAYING" else "PAUSED")
            }
        }
    }
}
