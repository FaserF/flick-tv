// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.antigravity.ui.AgentsControlCenterScreen
import de.faserf.antigravity.ui.AgyHomeAlertPill
import de.faserf.antigravity.ui.AgyMinusOneCard
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.agy.TamagotchiCompanionOverlay
import de.faserf.hamqtt.LauncherNotificationListenerService

/**
 * Keeps `TvShellCoordinator`, `PixelPhoneShell`, and `FaserfOverlayHost` compact while
 * binding media playback context (music vibe / cinema DND + sleepy mood), alert pills,
 * and the opt-in global Tamagotchi companion overlay.
 */
@Composable
internal fun AgyCompanionHost(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    cinemaPlaying: Boolean,
    weatherCondition: String? = null,
    onOpenAgents: () -> Unit,
) {
    // Early return BEFORE touching ecosystem.agyController so disabled plugin avoids Keystore/client boot.
    if (!ecoCfg.agyPluginEnabled && !ecoCfg.agyGlobalCompanionEnabled) return

    val controller = ecosystem.agyController
    val agyState by controller.state.collectAsStateWithLifecycle()
    val mediaState by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    val sysMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val musicPlaying = mediaState.isPlaying || sysMedia.state == "playing"

    LaunchedEffect(musicPlaying, cinemaPlaying, weatherCondition, ecoCfg.agyPluginEnabled, ecoCfg.agyGlobalCompanionEnabled) {
        controller.startRealtimeListeners()
        controller.updateMediaContext(
            musicPlaying = musicPlaying,
            cinemaPlaying = cinemaPlaying,
            weatherCondition = weatherCondition,
        )
    }

    if (ecoCfg.agyGlobalCompanionEnabled) {
        val lang = ecoCfg.appLanguage.takeIf { it != "system" } ?: "en"
        TamagotchiCompanionOverlay(
            soul = agyState.soul,
            isTv = isTv,
            menuOpen = agyState.companionMenuOpen,
            onToggleMenu = { controller.setCompanionMenuOpen(it) },
            onPet = { controller.petCompanion(lang) },
            onFeedCube = { controller.feedCodeCube(lang) },
            onOpenWardrobe = {
                controller.setCompanionMenuOpen(false)
                controller.setWardrobeOpen(true)
                onOpenAgents()
            },
            onOpenAgents = onOpenAgents,
            season = agyState.season,
            weather = agyState.weather,
            lang = lang,
            quipOverride = agyState.aiQuip,
        )
    }
}

@Composable
internal fun AgyConditionalAlertPill(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    onClick: () -> Unit,
) {
    if (!ecoCfg.agyPluginEnabled) return
    val agyState by ecosystem.agyController.state.collectAsStateWithLifecycle()
    AgyHomeAlertPill(
        snapshot = agyState.snapshot,
        pendingAlert = agyState.pendingAlert,
        onClick = onClick,
    )
}

@Composable
internal fun AgyMinusOneCardHost(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    onOpenAgents: () -> Unit,
) {
    if (!ecoCfg.agyPluginEnabled) return
    val agyState by ecosystem.agyController.state.collectAsStateWithLifecycle()
    AgyMinusOneCard(
        snapshot = agyState.snapshot,
        pendingAlert = agyState.pendingAlert,
        onOpenAgents = onOpenAgents,
        haConfigured = ecosystem.agyController.haConfigured(ecoCfg),
    )
}

@Composable
internal fun AgyControlCenterOverlay(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    onBack: (() -> Unit)?,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    isTabActive: Boolean = true,
) {
    val lang = ecoCfg.appLanguage.takeIf { it != "system" } ?: "en"
    AgentsControlCenterScreen(
        controller = ecosystem.agyController,
        ecoCfg = ecoCfg,
        isTv = isTv,
        lang = lang,
        onOpenHomeAssistantSetup = {
            ecosystem.pluginStoreController.selectPlugin("homeassistant")
            ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "official"))
        },
        onBack = onBack,
        onBindFocusAction = onBindFocusAction,
        isTabActive = isTabActive,
    )
}
