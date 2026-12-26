// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.zIndex
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.HomeActions
import app.flick.tv.home.HomeAssistantTabScreen
import app.flick.tv.home.HomeState
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.SUB_TAB_TOP_INSET_DP
import app.flick.tv.home.TvModularMediaTabContent
import app.flick.tv.home.UniversalWidgetsGrid
import app.flick.tv.home.openExternalVideo
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaAlertInterpreter
import de.faserf.common.SmartFeedCard
import de.faserf.common.TuningConfig
import de.faserf.hermesjarvis.HermesAgentScreen
import de.faserf.mediahub.tv.MusicAudioTvScreen

/**
 * Extracted sub-tab content router for [TvShellCoordinator] covering Movies..LiveTv,
 * Music, Home Assistant, Hermes, Agents, and Widgets.
 */
@Composable
internal fun TvSubTabContent(
    tab: LauncherTab,
    isTabActive: Boolean,
    context: Context,
    state: HomeState,
    actions: HomeActions,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    smartFeed: List<SmartFeedCard>,
    pendingMusicAiMood: String,
    djHandler: HermesDjHandler,
    widgetsFocusRequester: FocusRequester,
    activeBinder: ((() -> Unit) -> Unit)?,
    startScreensaver: () -> Unit,
    onSelectTab: (LauncherTab) -> Unit,
    onMusicAiMoodChange: (String) -> Unit,
    onBindWidgetsFocus: (() -> Unit) -> Unit,
    onMessage: (String) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        val subTabTopInset = SUB_TAB_TOP_INSET_DP.dp
        val tabFid = app.flick.tv.home.featureIdForLauncherTab(tab)
        val tabAvail = tabFid?.let { de.faserf.common.FeatureAvailabilityResolver.forFeature(ecoCfg, it) }
        val showInlineBanner = tabAvail != null && !tabAvail.available && tab != LauncherTab.HomeAssistant
        if (showInlineBanner) {
            app.flick.tv.ui.components.FeatureAvailabilityNoticeBanner(
                availability = tabAvail!!,
                isGerman = (androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: java.util.Locale.ENGLISH).language.equals("de", ignoreCase = true),
                isTv = true,
                onConfigure = { sec -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = sec)) },
                onHideUnavailable = {
                    ecosystem.configStore.update { it.copy(hideUnavailableFeatures = true) }
                    ecosystem.configStore.markLocalOverride("hide_unavailable_features")
                },
                modifier = Modifier.zIndex(2f).padding(start = 44.dp, end = 44.dp, top = subTabTopInset + 4.dp),
            )
        }
        when (tab) {
            LauncherTab.ForYou -> Unit
            LauncherTab.Movies,
            LauncherTab.Series,
            LauncherTab.Collections,
            LauncherTab.Seerr,
            LauncherTab.LiveTv,
            -> TvModularMediaTabContent(
                tab = tab,
                context = context,
                ecosystem = ecosystem,
                topContentInset = subTabTopInset,
                onBindFocusAction = activeBinder,
                onOpenExternalStream = { _, u -> openExternalVideo(context, ecosystem.configStore, u, onMessage) },
            )
            LauncherTab.Music -> MusicAudioTvScreen(
                controller = ecosystem.playbackController,
                onBackHome = { onSelectTab(LauncherTab.ForYou) },
                onBindFocusAction = activeBinder,
                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                configStore = ecosystem.configStore,
                initialAiMood = pendingMusicAiMood,
                onAiMoodConsumed = { onMusicAiMoodChange("") },
                topContentInset = 0.dp,
            )
            LauncherTab.HomeAssistant -> HomeAssistantTabScreen(
                configStore = ecosystem.configStore,
                controls = state.homeControls,
                onToggleControl = { ctrl -> actions.setHomePower(ctrl, ctrl.state != "on") },
                onOpenDashboard = startScreensaver,
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                ambilightEnabled = tuning.ambilightEnabled,
                onToggleAmbilight = {
                    val next = !ecosystem.tuning.current.ambilightEnabled
                    ecosystem.tuning.update { it.copy(ambilightEnabled = next) }
                    onMessage("Ambilight ${if (next) "enabled" else "disabled"}")
                },
                tuningStore = ecosystem.tuning,
                onBindFocusAction = activeBinder,
                onBackHome = { onSelectTab(LauncherTab.ForYou) },
                topContentInset = subTabTopInset,
                haLiveRepo = ecosystem.haLiveRepo,
            )
            LauncherTab.Hermes -> HermesAgentScreen(
                configStore = ecosystem.configStore,
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                onBack = { onSelectTab(LauncherTab.ForYou) },
                ambilightEnabled = tuning.ambilightEnabled,
                onToggleAmbilight = {
                    val next = !ecosystem.tuning.current.ambilightEnabled
                    ecosystem.tuning.update { it.copy(ambilightEnabled = next) }
                    onMessage("Ambilight ${if (next) "enabled" else "disabled"}")
                },
                installedApps = state.apps.map { it.name to it.packageName },
                continueItems = state.continueItems.map { it.title to it.intentUri },
                onLaunchApp = { pkg -> state.apps.firstOrNull { it.packageName == pkg }?.let(actions.launchApp) },
                onOpenContinueUri = { uri -> state.continueItems.firstOrNull { it.intentUri == uri }?.let(actions.openContinue) },
                onOpenHaTab = { onSelectTab(LauncherTab.HomeAssistant) },
                onOpenMediaTab = { onSelectTab(LauncherTab.Movies) },
                onBindFocusAction = activeBinder,
                onMediaPlayQuery = djHandler::playQuery,
                onMediaNext = djHandler::next,
                onMediaPause = djHandler::pause,
                onMediaResume = djHandler::resume,
                onToggleDjMix = djHandler::toggleDjMix,
                onCinemaMode = djHandler::cinemaMode,
                onMediaAiPlaylist = { mood -> onMusicAiMoodChange(mood); onSelectTab(LauncherTab.Music) },
                onOpenMusicTab = { onSelectTab(LauncherTab.Music) },
                topContentInset = subTabTopInset,
            )
            LauncherTab.Agents -> AgyControlCenterOverlay(
                ecosystem = ecosystem,
                ecoCfg = ecoCfg,
                isTv = true,
                onBack = { onSelectTab(LauncherTab.ForYou) },
                onBindFocusAction = activeBinder,
                isTabActive = isTabActive,
            )
            LauncherTab.Widgets -> {
                LaunchedEffect(isTabActive) {
                    if (isTabActive) onBindWidgetsFocus { runCatching { widgetsFocusRequester.requestFocus() } }
                }
                Box(Modifier.fillMaxSize().focusRequester(widgetsFocusRequester).focusable()) {
                    UniversalWidgetsGrid(
                        cards = smartFeed,
                        isPhone = false,
                        onOpenHa = { onSelectTab(LauncherTab.HomeAssistant) },
                        onOpenMedia = { onSelectTab(LauncherTab.Movies) },
                        onOpenRemote = { ecosystem.openOverlay(EcosystemOverlay.TvRemote) },
                        onSnoozeAlert = { eid -> HaAlertInterpreter.snooze(eid); onMessage("Alert snoozed for 2 hours") },
                        onOpenHermes = { onSelectTab(LauncherTab.Hermes) },
                        onToggleMedia = { ecosystem.playbackController.togglePlayPause() },
                        onNextMedia = { ecosystem.playbackController.skipNext() },
                        topContentInset = subTabTopInset,
                    )
                }
            }
        }
    }
}
