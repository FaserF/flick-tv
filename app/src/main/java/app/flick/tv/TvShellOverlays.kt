// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.flick.tv.home.GlobalNowPlayingOverlay
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.NotificationCenterDrawer
import app.flick.tv.home.SmartFeedQrDialog
import app.flick.tv.home.TvInputItem
import app.flick.tv.home.TvInputsQuickDialog
import app.flick.tv.home.launchNativeCinemaItem
import app.flick.tv.home.openExternalVideo
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaAlertInterpreter
import de.faserf.common.SmartFeedCard
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.mediahub.MediaDetailItem
import de.faserf.mediahub.MediaDetailOverlay
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.mediahub.tv.launchMediaTarget
import de.faserf.mediahub.tv.resolvePreferredMediaTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Extracted TV shell overlay stack (Inputs dialog, QR dialog, Notifications drawer,
 * Global Now Playing, and Media Detail overlay) keeping `TvShellCoordinator.kt` under 450 lines.
 */
@Composable
internal fun TvShellOverlays(
    context: Context,
    scope: CoroutineScope,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    smartFeed: List<SmartFeedCard>,
    connectedTvInputs: List<TvInputItem>,
    showTvInputsDialog: Boolean,
    qrCard: SmartFeedCard?,
    showNotificationsDrawer: Boolean,
    showNowPlaying: Boolean,
    selectedMediaDetail: MediaDetailItem?,
    mediaRequestStatus: String,
    onDismissTvInputs: () -> Unit,
    onDismissQrCard: () -> Unit,
    onDismissNotifications: () -> Unit,
    onShowNowPlaying: (Boolean) -> Unit,
    onSelectTab: (LauncherTab) -> Unit,
    onUpdateMediaDetail: (MediaDetailItem?) -> Unit,
    onUpdateRequestStatus: (String) -> Unit,
    onMessage: (String) -> Unit,
    videoHubController: de.faserf.videohub.VideoHubController? = null,
    onCastClick: (() -> Unit)? = null,
) {
    if (showTvInputsDialog) {
        TvInputsQuickDialog(inputs = connectedTvInputs, onDismiss = onDismissTvInputs, onMessage = onMessage)
    }

    qrCard?.let { activeCard ->
        SmartFeedQrDialog(
            card = activeCard,
            onOpenPrimary = {
                onDismissQrCard()
                when {
                    activeCard.id == "media_now_playing" -> onShowNowPlaying(true)
                    activeCard.id.startsWith("ha_") -> onSelectTab(LauncherTab.HomeAssistant)
                    activeCard.id == "seerr_pick" || activeCard.id == "media_hub_smart" -> onSelectTab(LauncherTab.Seerr)
                    activeCard.id == "ai_music_pick" -> onSelectTab(LauncherTab.Music)
                    else -> onSelectTab(LauncherTab.Hermes)
                }
            },
            onDismiss = onDismissQrCard,
        )
    }

    AnimatedVisibility(
        visible = showNotificationsDrawer,
        enter = fadeIn(FaserfMotion.fastTween()) + slideInHorizontally(FaserfMotion.spatialStandard()) { it / 2 },
        exit = fadeOut(FaserfMotion.fastTween()) + slideOutHorizontally(FaserfMotion.predictiveBack()) { it / 2 },
    ) {
        NotificationCenterDrawer(
            smartFeed = smartFeed,
            onOpenHa = { onSelectTab(LauncherTab.HomeAssistant) },
            onSnoozeAlert = { eid -> HaAlertInterpreter.snooze(eid); onMessage("Alert snoozed for 2 hours") },
            onOpenCamera = { title, eid ->
                (context.applicationContext as? FlickApplication)?.runtime?.notifications?.showCamera(title, eid)
            },
            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
            onDismiss = onDismissNotifications,
        )
    }

    AnimatedVisibility(
        visible = showNowPlaying,
        enter = fadeIn(androidx.compose.animation.core.tween(220, easing = FaserfMotion.EaseEmphasized)) + androidx.compose.animation.scaleIn(FaserfMotion.spatialStandard(), initialScale = 0.95f),
        exit = fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(160), targetScale = 0.97f),
    ) {
        GlobalNowPlayingOverlay(
            controller = ecosystem.playbackController,
            onDismiss = { onShowNowPlaying(false) },
            videoHubController = videoHubController,
            onCastClick = onCastClick,
        )
    }

    var retainedDetail by remember { mutableStateOf<MediaDetailItem?>(selectedMediaDetail) }
    LaunchedEffect(selectedMediaDetail) { if (selectedMediaDetail != null) retainedDetail = selectedMediaDetail }
    AnimatedVisibility(
        visible = selectedMediaDetail != null,
        enter = fadeIn(androidx.compose.animation.core.tween(220, easing = FaserfMotion.EaseEmphasized)) + androidx.compose.animation.scaleIn(FaserfMotion.spatialStandard(), initialScale = 0.95f),
        exit = fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(160), targetScale = 0.97f),
    ) {
        val detail = selectedMediaDetail ?: retainedDetail ?: return@AnimatedVisibility
        MediaDetailOverlay(
            item = detail,
            configStore = ecosystem.configStore,
            onDismiss = { onUpdateMediaDetail(null); onUpdateRequestStatus("") },
            onPlayPrimary = {
                val targetId = detail.jellyfinItemId.ifBlank { detail.id }
                if (detail.isAvailableInJellyfin && targetId.isNotBlank()) {
                    launchNativeCinemaItem(context, ecosystem, itemId = targetId, title = detail.title)
                    onUpdateMediaDetail(null)
                } else if (detail.seerrId != null) {
                    onSelectTab(LauncherTab.Seerr); onUpdateMediaDetail(null)
                } else {
                    val target = resolvePreferredMediaTarget(detail.isLive, detail.streamUrl.isNotBlank(), true, ecoCfg.mediaHubVideoPlayerMode)
                    launchMediaTarget(
                        context, target, ecosystem.configStore, detail.streamUrl, detail.title,
                        onNativePlay = { ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = targetId)); onUpdateMediaDetail(null) },
                        onExternalPlay = { _, u -> openExternalVideo(context, ecosystem.configStore, u, onMessage) },
                    )
                }
            },
            onPlayJellyfin = {
                ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = detail.jellyfinItemId.ifBlank { detail.id }))
                onUpdateMediaDetail(null)
            },
            onPlayNative = { onSelectTab(LauncherTab.Movies); onUpdateMediaDetail(null) },
            onRequestSeerr = {
                val sid = detail.seerrId ?: return@MediaDetailOverlay
                val req = SeerrDiscoverItem(sid, detail.mediaType, detail.title, detail.overview, detail.posterUrl, detail.seerrStatus, detail.backdropUrl, detail.year, detail.tmdb)
                scope.launch {
                    val ok = ecosystem.mediaTabRepo.submitSeerrRequest(req)
                    onUpdateRequestStatus(if (ok) "Requested on Seerr" else "Request failed")
                    if (ok) onUpdateMediaDetail(detail.copy(seerrStatus = 2))
                }
            },
            requestStatusText = mediaRequestStatus,
        )
    }
}
