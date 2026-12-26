// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.AgyMinusOneCardHost
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.PluginOverlayQuickBar
import app.flick.tv.PluginShelvesSection
import app.flick.tv.dispatchPluginDeepLink
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.phone.PhoneMinusOneDashboard
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Extracted Minus-One dashboard page host keeping [PixelPhoneShell] cleanly under 450 lines.
 */
@Composable
internal fun PixelPhoneMinusOneHost(
    context: Context,
    scope: CoroutineScope,
    ecosystem: FaserfEcosystemHost?,
    cfg: FaserfRuntimeConfig,
    viewportMetrics: AdaptiveViewportMetrics,
    playbackController: FaserfPlaybackController?,
    haEntities: List<HaLiveEntity>,
    onOpenCinemaItem: ((String) -> Unit)?,
    onShowSmartHomeSheet: () -> Unit,
    weather: app.flick.tv.weather.WeatherReading? = null,
    onOpenHermes: (() -> Unit)? = null,
) {
    val videoFlow = remember(ecosystem) { ecosystem?.videoHubController?.uiState?.map { it.recommendedItems + it.subscriptionItems }?.distinctUntilChanged() }
    val videoItems by (videoFlow?.collectAsStateWithLifecycle(initialValue = emptyList()) ?: remember { mutableStateOf(emptyList()) })
    val jfFlow = remember(ecosystem) { ecosystem?.mediaTabRepo?.state?.map { it.jfRecs }?.distinctUntilChanged() }
    val jfRecs by (jfFlow?.collectAsStateWithLifecycle(initialValue = emptyList()) ?: remember { mutableStateOf(emptyList()) })
    val cwFlow = remember(ecosystem) { ecosystem?.unifiedContinueRepo?.entries }
    val unifiedContinue by (cwFlow?.collectAsStateWithLifecycle(initialValue = emptyList()) ?: remember { mutableStateOf(emptyList()) })

    PhoneMinusOneDashboard(
        metrics = viewportMetrics,
        playbackController = playbackController,
        haEntities = haEntities,
        videoItems = videoItems,
        jellyfinRecs = jfRecs,
        unifiedContinue = unifiedContinue,
        ecoConfig = cfg,
        weather = weather,
        onOpenHermes = onOpenHermes,
        onConfigureSection = { sec -> ecosystem?.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = sec)) },
        onHideUnavailable = {
            ecosystem?.configStore?.update { it.copy(hideUnavailableFeatures = true) }
            ecosystem?.configStore?.markLocalOverride("hide_unavailable_features")
        },
        onToggleHaEntity = { entity -> scope.launch { ecosystem?.haLiveRepo?.toggle(entity.entityId) } },
        onOpenMusic = { ecosystem?.openOverlay(EcosystemOverlay.Music) },
        onOpenVideoItem = { vid ->
            val vidId = vid.videoId.ifBlank { vid.id }
            ecosystem?.openOverlay(EcosystemOverlay.Media(initialTab = "video", initialVideoId = vidId))
        },
        onOpenJellyfinItem = { rec ->
            if (onOpenCinemaItem != null) onOpenCinemaItem(rec.id)
            else {
                val intent = CinemaPlayerIntentBuilder.playItem(context, "", rec.id, rec.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }
        },
        onRequestHandoff = { payload -> ecosystem?.universalHandoff?.openPicker(payload) },
        onOpenHomeAssistant = onShowSmartHomeSheet,
        agentsCard = ecosystem?.let { eco -> { AgyMinusOneCardHost(eco, cfg) { eco.openOverlay(EcosystemOverlay.Agents()) } } },
        pluginShelvesSlot = ecosystem?.let { eco ->
            {
                val shelves by eco.pluginRuntime.shelves.collectAsStateWithLifecycle()
                LaunchedEffect(cfg.streamingHubEnabled, cfg.messagingHubEnabled, cfg.appStoreEnabled, cfg.googleHomeEnabled) { eco.pluginRuntime.refreshShelves() }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PluginOverlayQuickBar(cfg, false, 0.dp, eco::openOverlay)
                    PluginShelvesSection(shelves, false, 0.dp, { uri -> dispatchPluginDeepLink(context, eco, uri) })
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}
