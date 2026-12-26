// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.flick.tv.AgyCompanionHost
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.cast.HandoffOverlayCluster
import app.flick.tv.phone.PhoneSmartHomeSheet
import app.flick.tv.weather.WeatherReading
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.motion.SharedContainerMorphHost
import de.faserf.hamqtt.HaEntityItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun PixelPhoneSmartHomeAndCompanionOverlays(
    scope: CoroutineScope,
    ecosystem: FaserfEcosystemHost?,
    cfg: FaserfRuntimeConfig,
    haEntities: List<HaEntityItem>,
    weather: WeatherReading?,
    dockRootHeightPx: Float,
    showSmartHomeSheet: Boolean,
    predictiveBackProgress: () -> Float,
    onOpenSmartHome: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissSmartHome: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    SharedContainerMorphHost(
        visible = showSmartHomeSheet,
        predictiveBackProgress = predictiveBackProgress,
        maxScrimAlpha = 0.45f,
    ) {
        PhoneSmartHomeSheet(
            cfg = cfg,
            entities = haEntities,
            onToggleEntity = { e -> scope.launch { ecosystem?.haLiveRepo?.toggle(e.entityId) } },
            onOpenThreeWay = { ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) },
            onOpenHermes = onOpenHermes,
            onOpenMediaHub = onOpenMediaHub,
            onDismiss = onDismissSmartHome,
        )
    }
    if (ecosystem != null) {
        val clearance = maxOf(
            180.dp,
            with(density) { (dockRootHeightPx + WindowInsets.navigationBars.getBottom(density)).toDp() } + 16.dp,
        )
        HandoffOverlayCluster(ecosystem.universalHandoff, { b -> ecosystem.openSurfaceById(b.appId) })
        AgyCompanionHost(
            ecosystem,
            cfg,
            false,
            false,
            weather?.condition?.label,
            clearance,
            { DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
            onOpenSmartHome,
            onOpenSettings,
            { ecosystem.configStore.update { it.copy(agyGlobalCompanionEnabled = false) } },
        ) { ecosystem.openOverlay(EcosystemOverlay.Agents()) }
    }
}
