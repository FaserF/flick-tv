// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn; import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally; import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background; import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box; import androidx.compose.foundation.layout.fillMaxSize; import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment; import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester; import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType; import androidx.compose.ui.input.key.onPreviewKeyEvent; import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext; import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.apps.LauncherChannelPublisher
import app.flick.tv.cast.UniversalHandoffSheetHost
import app.flick.tv.home.FlickScreen
import app.flick.tv.home.GlobalNowPlayingOverlay
import app.flick.tv.home.GoogleTvTopTabs
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.HomeActions
import app.flick.tv.home.HomeState
import app.flick.tv.home.KeepAliveTabHost
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.NotificationCenterDrawer
import app.flick.tv.home.SUB_TAB_TOP_INSET_DP
import app.flick.tv.home.SmartFeedQrDialog
import app.flick.tv.home.UniversalWidgetsGrid
import app.flick.tv.home.friendlyMediaSource
import app.flick.tv.home.openExternalVideo
import app.flick.tv.home.rememberSmartFeedCards
import app.flick.tv.home.subTabScrimAlpha
import app.flick.tv.homeassistant.TvCameraPipAlert
import app.flick.tv.homeassistant.TvDoorbellCameraPipOverlay
import app.flick.tv.profiles.Profile
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaAlertInterpreter
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.SmartFeedCard
import de.faserf.common.TuningConfig
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.MediaDetailItem
import de.faserf.mediahub.MediaDetailOverlay
import de.faserf.mediahub.MediaHubEcosystemScreen
import de.faserf.mediahub.NowPlayingBannerState
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.mediahub.fromJellyfinRec
import de.faserf.mediahub.fromSeerrItem
import de.faserf.mediahub.tv.MusicAudioTvScreen
import de.faserf.mediahub.tv.launchMediaTarget
import de.faserf.mediahub.tv.resolvePreferredMediaTarget
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Extracted Android TV 10-foot shell coordinator hosting [GoogleTvTopTabs],
 * [KeepAliveTabHost] with active-tab-only focus binding (including Widgets),
 * [UniversalHandoffSheetHost], [TvDoorbellCameraPipOverlay], and animated drawers.
 */
@Composable
internal fun TvShellCoordinator(
    application: Application,
    state: HomeState,
    actions: HomeActions,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    activeProfile: Profile,
    selectedTab: LauncherTab,
    musicEnabled: Boolean,
    heroMetaVisible: Boolean,
    showNowPlaying: Boolean,
    showNotificationsDrawer: Boolean,
    pendingMusicAiMood: String,
    homeShortcutVersion: Int,
    djHandler: HermesDjHandler,
    onSelectTab: (LauncherTab) -> Unit,
    onShowNowPlaying: (Boolean) -> Unit,
    onShowNotificationsDrawer: (Boolean) -> Unit,
    onMusicAiMoodChange: (String) -> Unit,
    onContinueFocus: (SeerrWallpaperItem?) -> Unit,
    onHeroMetaVisible: (Boolean) -> Unit,
    onMessage: (String) -> Unit,
    onOpenHomeCamera: (String) -> Unit = {},
    cameraPipFlow: StateFlow<TvCameraPipAlert?>? = null,
    onDismissCameraPip: () -> Unit = {},
    onRunCameraPipAction: (TvCameraPipAlert) -> Unit = {},
    heroBrowse: app.flick.tv.home.HeroWallpaperController? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pkgSet = remember(state.apps) { state.apps.map { it.packageName }.toSet() }
    var qrCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var showTvInputsDialog by remember { mutableStateOf(false) }
    val connectedTvInputs = app.flick.tv.home.rememberConnectedTvInputs()
    val activityChannel = remember { Channel<Unit>(Channel.CONFLATED) }
    val markUserActivity: () -> Unit = remember(activityChannel) { { activityChannel.trySend(Unit) } }
    var isIdle by remember { mutableStateOf(false) }
    var headerFocusTrigger by remember { mutableIntStateOf(0) }
    var focusTabAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val widgetsFocusRequester = remember { FocusRequester() }
    val emptyPipFlow = remember { MutableStateFlow<TvCameraPipAlert?>(null) }
    val activeCameraPip by (cameraPipFlow ?: emptyPipFlow).collectAsStateWithLifecycle()

    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            onSelectTab(LauncherTab.ForYou)
            qrCard = null
            markUserActivity()
        }
    }
    val startScreensaver: () -> Unit = {
        val dreamIntent = Intent(Intent.ACTION_MAIN)
            .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(dreamIntent) }.onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { err -> FaserfLogger.w("TvShell", "Failed opening screensaver settings", err) }
        }
    }
    LaunchedEffect(ecoCfg.idleFadeSeconds, activityChannel) {
        isIdle = false
        val timeoutMs = ecoCfg.idleFadeSeconds * 1000L
        if (timeoutMs <= 0L) return@LaunchedEffect
        while (true) {
            val event = withTimeoutOrNull(timeoutMs) { activityChannel.receive() }
            if (event == null) {
                isIdle = true
                activityChannel.receive()
                isIdle = false
            } else {
                isIdle = false
            }
        }
    }

    val smartFeed = rememberSmartFeedCards(ecoCfg, tuning, isPhoneMode = false, installedPackages = pkgSet, playbackController = ecosystem.playbackController)
    val mediaTabSnap by ecosystem.mediaTabRepo.state.collectAsStateWithLifecycle()
    val jellyfinRecs = mediaTabSnap.jfRecs
    val seerrTrending = mediaTabSnap.seerrTrending
    val videoState by ecosystem.videoHubController.uiState.collectAsStateWithLifecycle()
    val pluginShelves by ecosystem.pluginRuntime.shelves.collectAsStateWithLifecycle()
    LaunchedEffect(activeProfile.id, ecoCfg.streamingHubEnabled, ecoCfg.messagingHubEnabled, ecoCfg.appStoreEnabled, ecoCfg.googleHomeEnabled) {
        ecosystem.pluginRuntime.isKidsProfileProvider = { activeProfile.child }
        ecosystem.pluginRuntime.refreshShelves()
    }
    var selectedMediaDetail by remember { mutableStateOf<MediaDetailItem?>(null) }
    var mediaRequestStatus by remember { mutableStateOf("") }
    val jellyfinClientPkg = remember(ecoCfg.jellyfinClientPackage) { JellyfinRecommendationEngine.resolveClientPackage(ecoCfg, isPhone = false) }
    LaunchedEffect(jellyfinRecs.size, jellyfinClientPkg) {
        if (jellyfinRecs.isNotEmpty()) LauncherChannelPublisher.syncJellyfinRecommendations(context, jellyfinRecs, jellyfinClientPkg)
    }
    LaunchedEffect(smartFeed.size) { LauncherChannelPublisher.sync(context, smartFeed) }

    val dispatchFeedAction: (SmartFeedCard, String, String) -> Unit = { card, actionType, target ->
        markUserActivity()
        when (actionType) {
            "qr_card" -> if (card.qrUrl.isNotBlank()) qrCard = card
            "ambilight_toggle" -> {
                val next = !ecosystem.tuning.current.ambilightEnabled
                ecosystem.tuning.update { it.copy(ambilightEnabled = next) }
                onMessage("Ambilight ${if (next) "enabled" else "disabled"}")
            }
            "tab_ha" -> onSelectTab(LauncherTab.HomeAssistant)
            "tab_media" -> onSelectTab(LauncherTab.MoviesTv)
            "tab_music" -> onSelectTab(LauncherTab.Music)
            "tab_hermes" -> onSelectTab(LauncherTab.Hermes)
            "media_open_player" -> onShowNowPlaying(true)
            "media_toggle_play" -> ecosystem.playbackController.togglePlayPause()
            "media_next" -> ecosystem.playbackController.skipNext()
            "qr_login" -> ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin)
            "snooze_alert" -> { HaAlertInterpreter.snooze(target); onMessage("Alert snoozed for 2 hours") }
            "settings" -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings())
            "app" -> state.apps.firstOrNull { it.packageName == target }?.let(actions.launchApp)
        }
    }

    val rowOrder = remember(ecoCfg.homeRowOrder) { ecoCfg.homeRowOrder.split(',').map { it.trim() }.filter { it.isNotBlank() } }
    val hiddenRows = remember(ecoCfg.hiddenHomeRows) { ecoCfg.hiddenHomeRows.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet() }
    val subScrimAlpha by animateFloatAsState(subTabScrimAlpha(selectedTab != LauncherTab.ForYou), tween(200), label = "subViewScrim")
    if (subScrimAlpha > 0.01f) {
        Box(Modifier.fillMaxSize().background(Color(0xFF020617).copy(alpha = subScrimAlpha)))
    }

    Box(
        modifier = app.flick.tv.home.applyHeroWallpaperGlobalKeys(Modifier.fillMaxSize(), selectedTab == LauncherTab.ForYou && (heroBrowse?.count ?: 0) > 1 && selectedMediaDetail == null) { heroBrowse?.step(it) }.onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown) markUserActivity()
            false
        },
    ) {
        heroBrowse?.TvHost(
            visible = selectedTab == LauncherTab.ForYou && heroMetaVisible && selectedMediaDetail == null,
            onUserActivity = markUserActivity,
            onMoveUp = { markUserActivity(); headerFocusTrigger++ },
            onMoveDown = { markUserActivity(); focusTabAction?.invoke() },
        ) { item -> mediaRequestStatus = ""; selectedMediaDetail = app.flick.tv.home.seerrWallpaperToMediaDetail(item) }
        KeepAliveTabHost(
            selectedTab = selectedTab,
            trimMemoryEvents = (application as FlickApplication).trimMemoryEvents,
        ) { tab, isTabActive ->
            val activeBinder: ((() -> Unit) -> Unit)? = if (isTabActive) ({ fn -> focusTabAction = fn }) else null
            if (tab == LauncherTab.ForYou) {
                FlickScreen(
                    state = if (ecoCfg.appsOnlyMode) state.copy(continueItems = emptyList(), previewChannels = emptyList()) else state,
                    actions = actions,
                    smartFeed = if (ecoCfg.appsOnlyMode) emptyList() else smartFeed,
                    rowOrder = if (ecoCfg.appsOnlyMode) listOf("your_apps") else rowOrder,
                    hiddenRows = hiddenRows,
                    topSpacerDp = ecoCfg.homeTopSpacerDp,
                    isIdle = isIdle,
                    smartFeedRotateSeconds = tuning.smartFeedRotateSeconds,
                    smartFeedInlineQr = tuning.smartFeedInlineQr,
                    onUserActivity = markUserActivity,
                    onBindFocusAction = activeBinder,
                    homeShortcutVersion = homeShortcutVersion,
                    onStartScreensaver = startScreensaver,
                    onSmartFeedClick = { card -> dispatchFeedAction(card, card.actionType, card.target) },
                    onSmartFeedLongPressQr = { card -> if (card.qrUrl.isNotBlank()) qrCard = card else dispatchFeedAction(card, card.actionType, card.target) },
                    onSmartFeedQuickAction = { card, action -> dispatchFeedAction(card, action.actionType, action.target) },
                    onContinueFocus = onContinueFocus,
                    onHeroMetaVisible = onHeroMetaVisible,
                    jellyfinRecs = jellyfinRecs,
                    onJellyfinRecClick = { rec -> mediaRequestStatus = ""; selectedMediaDetail = fromJellyfinRec(rec) },
                    seerrTrending = seerrTrending,
                    onSeerrItemClick = { item -> mediaRequestStatus = ""; selectedMediaDetail = fromSeerrItem(item) },
                    videoSubscriptions = videoState.subscriptionItems,
                    videoRecommended = videoState.recommendedItems,
                    onVideoItemClick = { vid -> scope.launch { ecosystem.videoHubController.playVideo(vid) } },
                    onOpenVideoHub = { ecosystem.openOverlay(EcosystemOverlay.Video) },
                    onOpenUnifiedSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                    onMoveToHeader = {
                        val focusedHero = heroBrowse?.canFocusTvHero == true && heroMetaVisible &&
                            runCatching { heroBrowse.focusRequester.requestFocus(); true }.getOrDefault(false)
                        if (!focusedHero) headerFocusTrigger++
                    },
                    pluginShelves = if (ecoCfg.appsOnlyMode) emptyList() else pluginShelves,
                    onOpenPluginLink = { uri -> dispatchPluginDeepLink(context, ecosystem, uri) },
                    pluginQuickBar = if (ecoCfg.appsOnlyMode) null else ({
                        PluginOverlayQuickBar(ecoCfg, activeProfile.child, 56.dp, ecosystem::openOverlay)
                    }),
                )
            } else Box(Modifier.fillMaxSize()) {
                val subTabTopInset = SUB_TAB_TOP_INSET_DP.dp
                when (tab) {
                    LauncherTab.ForYou -> Unit
                    LauncherTab.MoviesTv -> {
                        val mediaSnap by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
                        val banner = if (mediaSnap.isActive) NowPlayingBannerState(
                            isPlaying = mediaSnap.state == "playing", title = mediaSnap.title, artist = mediaSnap.artist,
                            album = mediaSnap.album, sourceLabel = friendlyMediaSource(mediaSnap.packageName),
                            artworkUri = mediaSnap.artworkUri, artworkBitmap = mediaSnap.artworkBitmap,
                            durationMs = mediaSnap.durationMs, positionMs = mediaSnap.positionMs,
                            canSkipPrev = mediaSnap.canSkipPrev, canSkipNext = mediaSnap.canSkipNext,
                            isSpotify = mediaSnap.packageName.contains("spotify", true),
                        ) else null
                        MediaHubEcosystemScreen(
                            configStore = ecosystem.configStore,
                            onPlayStream = { _, u -> openExternalVideo(context, ecosystem.configStore, u, onMessage) },
                            onBack = { onSelectTab(LauncherTab.ForYou) },
                            nowPlaying = banner,
                            onMediaTransport = { cmd -> LauncherNotificationListenerService.sendTransportCommand(context, cmd) },
                            onOpenPlayingApp = { LauncherNotificationListenerService.openActiveApp(context) },
                            onBindFocusAction = activeBinder,
                            videoPlayerMode = ecoCfg.mediaHubVideoPlayerMode,
                            onOpenExternalVideo = { _, u -> openExternalVideo(context, ecosystem.configStore, u, onMessage) },
                            controller = ecosystem.playbackController,
                            topContentInset = subTabTopInset,
                            mediaTabRepo = ecosystem.mediaTabRepo,
                        )
                    }
                    LauncherTab.Music -> MusicAudioTvScreen(
                        controller = ecosystem.playbackController,
                        onBackHome = { onSelectTab(LauncherTab.ForYou) },
                        onBindFocusAction = activeBinder,
                        onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                        configStore = ecosystem.configStore,
                        initialAiMood = pendingMusicAiMood,
                        onAiMoodConsumed = { onMusicAiMoodChange("") },
                        topContentInset = subTabTopInset,
                    )
                    LauncherTab.HomeAssistant -> app.flick.tv.home.HomeAssistantTabScreen(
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
                    LauncherTab.Hermes -> de.faserf.hermesjarvis.HermesAgentScreen(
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
                        onOpenMediaTab = { onSelectTab(LauncherTab.MoviesTv) },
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
                            if (isTabActive) focusTabAction = { runCatching { widgetsFocusRequester.requestFocus() } }
                        }
                        Box(Modifier.fillMaxSize().focusRequester(widgetsFocusRequester).focusable()) {
                            UniversalWidgetsGrid(
                                cards = smartFeed, isPhone = false,
                                onOpenHa = { onSelectTab(LauncherTab.HomeAssistant) },
                                onOpenMedia = { onSelectTab(LauncherTab.MoviesTv) },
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

        val miniPlayerFlow = remember(ecosystem.playbackController) {
            ecosystem.playbackController.uiState
                .map { ui -> Triple(ui.track != null, ui.track?.title.orEmpty(), ui.isPlaying) }
                .distinctUntilChanged()
        }
        val miniPlayer by miniPlayerFlow.collectAsStateWithLifecycle(initialValue = Triple(false, "", false))
        GoogleTvTopTabs(
            selected = selectedTab, onSelect = onSelectTab,
            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
            onOpenMediaHub = { onSelectTab(LauncherTab.MoviesTv) },
            onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
            onOpenAiAssistant = { DeviceModeHelper.launchAiAssistant(context, ecoCfg) { onSelectTab(LauncherTab.Hermes) } },
            activeProfile = activeProfile, onOpenProfiles = { onSelectTab(LauncherTab.ForYou) },
            isIdle = isIdle, isScrolled = selectedTab == LauncherTab.ForYou && !heroMetaVisible,
            showMediaTab = ecoCfg.tvMediaTabEnabled, showMusicTab = musicEnabled, showHomeTab = ecoCfg.tvHomeTabEnabled,
            showHermesTab = ecoCfg.tvHermesTabEnabled, showAgentsTab = ecoCfg.agyPluginEnabled, showWidgetsTab = ecoCfg.tvWidgetsTabEnabled,
            showMiniPlayer = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubMiniPlayerEnabled && miniPlayer.first,
            nowPlayingTitle = miniPlayer.second, nowPlayingPlaying = miniPlayer.third,
            onOpenNowPlaying = { onShowNowPlaying(true) },
            notificationCount = smartFeed.count { it.id == "ha_alert" || it.id == "ha_calendar" },
            onOpenNotifications = { onShowNotificationsDrawer(true) },
            clock24 = state.settings.clock24, showWeather = state.settings.showWeather, weather = state.weather,
            onMoveDown = {
                markUserActivity()
                val focusedHero = selectedTab == LauncherTab.ForYou && heroBrowse?.canFocusTvHero == true && heroMetaVisible &&
                    runCatching { heroBrowse.focusRequester.requestFocus(); true }.getOrDefault(false)
                if (!focusedHero) focusTabAction?.invoke()
            },
            onOpenTvInputs = { showTvInputsDialog = true },
            focusActiveTabTrigger = headerFocusTrigger,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        if (showTvInputsDialog) {
            app.flick.tv.home.TvInputsQuickDialog(
                inputs = connectedTvInputs,
                onDismiss = { showTvInputsDialog = false },
                onMessage = onMessage,
            )
        }

        qrCard?.let { activeCard ->
            SmartFeedQrDialog(
                card = activeCard,
                onOpenPrimary = {
                    qrCard = null
                    when {
                        activeCard.id == "media_now_playing" -> onShowNowPlaying(true)
                        activeCard.id.startsWith("ha_") -> onSelectTab(LauncherTab.HomeAssistant)
                        activeCard.id == "seerr_pick" || activeCard.id == "media_hub_smart" -> onSelectTab(LauncherTab.MoviesTv)
                        activeCard.id == "ai_music_pick" -> onSelectTab(LauncherTab.Music)
                        else -> onSelectTab(LauncherTab.Hermes)
                    }
                },
                onDismiss = { qrCard = null },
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
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                onDismiss = { onShowNotificationsDrawer(false) },
            )
        }

        AnimatedVisibility(visible = showNowPlaying, enter = fadeIn(FaserfMotion.fastTween()), exit = fadeOut(FaserfMotion.fastTween())) {
            GlobalNowPlayingOverlay(controller = ecosystem.playbackController, onDismiss = { onShowNowPlaying(false) })
        }

        var retainedDetail by remember { mutableStateOf<MediaDetailItem?>(selectedMediaDetail) }
        LaunchedEffect(selectedMediaDetail) { if (selectedMediaDetail != null) retainedDetail = selectedMediaDetail }
        AnimatedVisibility(
            visible = selectedMediaDetail != null,
            enter = fadeIn(FaserfMotion.fastTween()),
            exit = fadeOut(FaserfMotion.fastTween()),
        ) {
            val detail = selectedMediaDetail ?: retainedDetail ?: return@AnimatedVisibility
            MediaDetailOverlay(
                item = detail, configStore = ecosystem.configStore,
                onDismiss = { selectedMediaDetail = null; mediaRequestStatus = "" },
                onPlayPrimary = {
                    val target = resolvePreferredMediaTarget(detail.isLive, detail.streamUrl.isNotBlank(), true, ecoCfg.mediaHubVideoPlayerMode)
                    launchMediaTarget(context, target, ecosystem.configStore, detail.streamUrl, detail.title,
                        onNativePlay = {
                            ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = detail.jellyfinItemId.ifBlank { detail.id }))
                            selectedMediaDetail = null
                        },
                        onExternalPlay = { _, u -> openExternalVideo(context, ecosystem.configStore, u, onMessage) })
                },
                onPlayJellyfin = {
                    ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = detail.jellyfinItemId.ifBlank { detail.id }))
                    selectedMediaDetail = null
                },
                onPlayNative = { onSelectTab(LauncherTab.MoviesTv); selectedMediaDetail = null },
                onRequestSeerr = {
                    val sid = detail.seerrId ?: return@MediaDetailOverlay
                    val req = SeerrDiscoverItem(sid, detail.mediaType, detail.title, detail.overview, detail.posterUrl, detail.seerrStatus, detail.backdropUrl, detail.year, detail.tmdb)
                    scope.launch {
                        val ok = ecosystem.mediaTabRepo.submitSeerrRequest(req)
                        mediaRequestStatus = if (ok) "Requested on Seerr" else "Request failed"
                        if (ok) selectedMediaDetail = detail.copy(seerrStatus = 2)
                    }
                },
                requestStatusText = mediaRequestStatus,
            )
        }

        app.flick.tv.cast.HandoffOverlayCluster(ecosystem.universalHandoff, { b -> ecosystem.openSurfaceById(b.appId) }, onMessage)

        TvDoorbellCameraPipOverlay(activeCameraPip, onDismissCameraPip, onOpenHomeCamera, onRunCameraPipAction, modifier = Modifier.align(Alignment.TopEnd))
        Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 88.dp, end = 44.dp)) {
            if (selectedTab == LauncherTab.ForYou) AgyConditionalAlertPill(ecosystem, ecoCfg) { onSelectTab(LauncherTab.Agents) }
        }
        AgyCompanionHost(ecosystem, ecoCfg, isTv = true, cinemaPlaying = false, weatherCondition = state.weather?.condition?.label) {
            onSelectTab(LauncherTab.Agents)
        }
    }
}
