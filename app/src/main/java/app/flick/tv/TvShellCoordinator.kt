// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.apps.LauncherChannelPublisher
import app.flick.tv.home.FlickScreen
import app.flick.tv.home.GoogleTvTopTabs
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.HomeActions
import app.flick.tv.home.HomeState
import app.flick.tv.home.KeepAliveTabHost
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.rememberSmartFeedCards
import app.flick.tv.home.subTabScrimAlpha
import app.flick.tv.homeassistant.TvCameraPipAlert
import app.flick.tv.profiles.Profile
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaAlertInterpreter
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.SmartFeedCard
import de.faserf.common.TuningConfig
import de.faserf.common.pinMediaTabsToTvHome
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.TvPipController
import de.faserf.designsystem.tv.TvPipCorner
import de.faserf.designsystem.tv.TvPipMode
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.mediahub.MediaDetailItem
import de.faserf.mediahub.fromJellyfinRec
import de.faserf.mediahub.fromSeerrItem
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
    searchShortcutVersion: Int = 0,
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
    val tvTier = rememberTvGraphicsCapabilityTier()
    val tvPipMode = remember(context) { TvPipController.detectMode(context) }
    var cameraPipCorner by remember { mutableStateOf(TvPipCorner.TOP_RIGHT) }
    val scope = rememberCoroutineScope()
    val pkgSet = remember(state.apps) { state.apps.map { it.packageName }.toSet() }
    var qrCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var configurePromptTarget by remember { mutableStateOf<de.faserf.common.FeatureAvailability?>(null) }
    var showTvInputsDialog by remember { mutableStateOf(false) }
    val connectedTvInputs = app.flick.tv.home.rememberConnectedTvInputs()
    val activityChannel = remember { Channel<Unit>(Channel.CONFLATED) }
    val markUserActivity: () -> Unit = remember(activityChannel) {
        {
            app.flick.tv.platform.TvLowRamInteractionGuard.markUserInteraction()
            activityChannel.trySend(Unit)
        }
    }
    var selectedMediaDetail by remember { mutableStateOf<MediaDetailItem?>(null) }
    var mediaRequestStatus by remember { mutableStateOf("") }
    var isSoftIdle by remember { mutableStateOf(false) }
    var isDeepIdle by remember { mutableStateOf(false) }
    var showGoogleTvSearch by remember { mutableStateOf(false) }
    val modalBlockingHome = isTvHomeFocusBlocked(showGoogleTvSearch, showNowPlaying, showNotificationsDrawer, showTvInputsDialog, qrCard != null, selectedMediaDetail != null)
    LaunchedEffect(searchShortcutVersion) { if (searchShortcutVersion > 0) { markUserActivity(); showGoogleTvSearch = true } }
    LaunchedEffect(showGoogleTvSearch) { if (!showGoogleTvSearch && !modalBlockingHome) focusTabAction?.invoke() }
    LaunchedEffect(isDeepIdle) { app.flick.tv.platform.TvIdlePowerController.setIdle(isDeepIdle) }
    var headerFocusTrigger by remember { mutableIntStateOf(0) }
    var focusTabAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val widgetsFocusRequester = remember { FocusRequester() }
    val emptyPipFlow = remember { MutableStateFlow<TvCameraPipAlert?>(null) }; val activeCameraPip by (cameraPipFlow ?: emptyPipFlow).collectAsStateWithLifecycle(); var cameraPipPlaying by remember(activeCameraPip?.id) { mutableStateOf(true) }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            showGoogleTvSearch = false; showTvInputsDialog = false; qrCard = null; selectedMediaDetail = null; mediaRequestStatus = ""
            onShowNotificationsDrawer(false); onShowNowPlaying(false); onSelectTab(LauncherTab.ForYou); markUserActivity()
        }
    }
    val startScreensaver: () -> Unit = { launchTvScreensaverOrSettings(context) }
    LaunchedEffect(ecoCfg.idleFadeSeconds, activityChannel) {
        isSoftIdle = false
        isDeepIdle = false
        val thresholds = app.flick.tv.platform.TvIdlePowerController.resolveThresholds(ecoCfg.idleFadeSeconds)
        val softMs = thresholds.softChromeFadeSec * 1000L
        val remainingDeepMs = ((thresholds.deepPowerDimSec - thresholds.softChromeFadeSec).coerceAtLeast(0)) * 1000L
        while (true) {
            val softEvent = withTimeoutOrNull(softMs) { activityChannel.receive() }
            if (softEvent == null) {
                isSoftIdle = true
                if (remainingDeepMs > 0L) {
                    val deepEvent = withTimeoutOrNull(remainingDeepMs) { activityChannel.receive() }
                    if (deepEvent == null) {
                        isDeepIdle = true
                        activityChannel.receive()
                    }
                } else {
                    isDeepIdle = true
                    activityChannel.receive()
                }
                isSoftIdle = false
                isDeepIdle = false
            } else {
                isSoftIdle = false
                isDeepIdle = false
            }
        }
    }

    val playbackReady by ecosystem.isPlaybackInitialized.collectAsStateWithLifecycle()
    val smartFeed = rememberSmartFeedCards(
        ecoCfg,
        tuning,
        isPhoneMode = false,
        installedPackages = pkgSet,
        playbackController = if (playbackReady) ecosystem.playbackController else null,
    )
    val mediaTabSnap by ecosystem.mediaTabRepo.state.collectAsStateWithLifecycle()
    val jellyfinRecs = mediaTabSnap.jfRecs
    val seerrTrending = mediaTabSnap.seerrTrending
    var videoState by remember { mutableStateOf(de.faserf.videohub.VideoHubUiState()) }
    var unifiedContinue by remember { mutableStateOf<List<de.faserf.cinema.state.UnifiedContinueEntry>>(emptyList()) }
    val rowOrder = remember(ecoCfg.homeRowOrder) { ecoCfg.homeRowOrder.split(',').map { it.trim() }.filter { it.isNotBlank() } }
    val hiddenRows = remember(ecoCfg.hiddenHomeRows) { ecoCfg.hiddenHomeRows.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet() }
    val previewMeta = remember(state.previewChannels) { state.previewChannels.map { Triple(it.id, it.displayName, it.packageName) } }
    val effectiveChannels = remember(ecoCfg.appsOnlyMode, ecoCfg.tvHomeChannelsJson, rowOrder, hiddenRows, previewMeta) {
        if (ecoCfg.appsOnlyMode) {
            listOf(de.faserf.common.TvHomeChannelConfig("your_apps", de.faserf.common.TvChannelKind.BUILTIN))
        } else {
            de.faserf.common.TvHomeChannelsCodec.resolveEffectiveChannels(
                savedJson = ecoCfg.tvHomeChannelsJson,
                legacyRowOrder = rowOrder,
                legacyHiddenRows = hiddenRows,
                previewChannels = previewMeta,
            )
        }
    }
    LaunchedEffect(ecosystem, effectiveChannels) {
        val wantsVideoRows = effectiveChannels.any { it.visible && (it.id == "video_subscriptions" || it.id == "video_recommended") }
        if (!wantsVideoRows) return@LaunchedEffect
        kotlinx.coroutines.delay(2_200L)
        app.flick.tv.platform.TvIdlePowerController.awaitActive()
        app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_000L)
        ecosystem.videoHubController.uiState.collect { videoState = it }
    }
    LaunchedEffect(ecosystem) {
        kotlinx.coroutines.delay(900L)
        app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 1_500L)
        ecosystem.unifiedContinueRepo.entries.collect { unifiedContinue = it }
    }
    val musicTracksFlow = remember(ecosystem, playbackReady) {
        if (playbackReady) {
            ecosystem.playbackController.uiState
                .map { ui -> (ui.queue + ui.libraryTracks).distinctBy { "${it.source}:${it.id}" } }
                .distinctUntilChanged()
        } else {
            kotlinx.coroutines.flow.flowOf(emptyList())
        }
    }
    val recentMusicTracks by musicTracksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val mergedContinue = remember(unifiedContinue, videoState.historyItems, recentMusicTracks, state.continueItems, context.packageName) {
        app.flick.tv.home.UnifiedContinueMerger.mergeForTv(
            cinemaEntries = unifiedContinue,
            videoHistory = videoState.historyItems,
            recentTracks = recentMusicTracks,
            tvWatchNext = state.continueItems,
            ownPackage = context.packageName,
        )
    }
    val tvHomeActions = remember(actions, context, ecosystem) {
        actions.copy(
            openContinue = { item ->
                val uri = runCatching { android.net.Uri.parse(item.intentUri) }.getOrNull()
                val handled = uri != null && EcosystemDeepLinkRouter.dispatch(context, uri, ecosystem, standalone = false)
                if (!handled) actions.openContinue(item)
            },
        )
    }
    val pluginShelvesFlow = remember { MutableStateFlow<List<de.faserf.plugin.PluginShelf>>(emptyList()) }
    val pluginShelves by pluginShelvesFlow.collectAsStateWithLifecycle()
    LaunchedEffect(activeProfile.id, ecoCfg.streamingHubEnabled, ecoCfg.messagingHubEnabled, ecoCfg.appStoreEnabled, ecoCfg.googleHomeEnabled) {
        val anyPluginEnabled = ecoCfg.streamingHubEnabled || ecoCfg.messagingHubEnabled || ecoCfg.appStoreEnabled || ecoCfg.googleHomeEnabled
        if (!anyPluginEnabled) return@LaunchedEffect
        kotlinx.coroutines.delay(2_200L)
        app.flick.tv.platform.TvIdlePowerController.awaitActive()
        app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_000L)
        ecosystem.pluginRuntime.isKidsProfileProvider = {
            ecosystem.isPluginActive("kids-profiles") && activeProfile.child
        }
        ecosystem.pluginRuntime.refreshShelves()
        ecosystem.pluginRuntime.shelves.collect { pluginShelvesFlow.value = it }
    }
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
                if (next) ecosystem.ensureAmbilight()
                onMessage("Ambilight ${if (next) "enabled" else "disabled"}")
            }
            "tab_ha" -> onSelectTab(LauncherTab.HomeAssistant)
            "tab_media" -> onSelectTab(LauncherTab.Movies)
            "tab_music" -> onSelectTab(LauncherTab.Music)
            "tab_hermes" -> onSelectTab(LauncherTab.Hermes)
            "media_open_player" -> onShowNowPlaying(true)
            "media_toggle_play" -> ecosystem.playbackController.togglePlayPause()
            "media_next" -> ecosystem.playbackController.skipNext()
            "qr_login" -> ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin)
            "snooze_alert" -> { HaAlertInterpreter.snooze(target); onMessage("Alert snoozed for 2 hours") }
            "open_notification_hub" -> ecosystem.openOverlay(EcosystemOverlay.AiNotificationHub(target.ifBlank { null }))
            "dismiss_notice" -> {
                de.faserf.common.notify.LauncherNotificationHub.dismiss(target)
                onMessage("Notification dismissed")
            }
            "dismiss_all_notices" -> {
                de.faserf.common.notify.LauncherNotificationHub.dismissAll()
                onMessage("All notifications dismissed")
            }
            "snooze_topic" -> {
                de.faserf.common.notify.LauncherNotificationHub.snoozeTopic(target)
                onMessage("Topic snoozed for 2 hours")
            }
            "settings" -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings())
            "app" -> state.apps.firstOrNull { it.packageName == target }?.let(actions.launchApp)
        }
    }

    val persistChannels: (List<de.faserf.common.TvHomeChannelConfig>) -> Unit = { next ->
        ecosystem.configStore.update { cur ->
            cur.copy(
                tvHomeChannelsJson = de.faserf.common.TvHomeChannelsCodec.encode(next),
                homeRowOrder = de.faserf.common.TvHomeChannelsCodec.toLegacyRowOrder(next),
                hiddenHomeRows = de.faserf.common.TvHomeChannelsCodec.toLegacyHiddenRows(next),
            )
        }
    }
    var nowPlayingBarVisible by remember { mutableStateOf(false) }
    var homePanelOpen by remember { mutableStateOf(false) }
    val subScrimAlpha by animateFloatAsState(subTabScrimAlpha(selectedTab != LauncherTab.ForYou), tween(200), label = "subViewScrim")
    if (subScrimAlpha > 0.01f) {
        Box(Modifier.fillMaxSize().background(M3ExpressiveTokens.SurfaceBase.copy(alpha = subScrimAlpha)))
    }

    app.flick.tv.ui.components.ProvideTvRemotePressCoordinator {
    CompositionLocalProvider(LocalFaserfTvGraphicsTier provides tvTier) {
    ProvideFaserfTvPivotScroll(anchorFraction = if (selectedTab == LauncherTab.ForYou) 0.28f else 0.35f) {
    Box(
        modifier = app.flick.tv.home.applyHeroWallpaperGlobalKeys(Modifier.fillMaxSize(), selectedTab == LauncherTab.ForYou && (heroBrowse?.count ?: 0) > 1 && selectedMediaDetail == null) { heroBrowse?.step(it) }.onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown) {
                markUserActivity()
                if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SEARCH && ev.nativeKeyEvent.repeatCount == 0 && !showGoogleTvSearch) {
                    showGoogleTvSearch = true
                    return@onPreviewKeyEvent true
                }
            }
            false
        },
    ) {
        KeepAliveTabHost(
            selectedTab = selectedTab,
            trimMemoryEvents = (application as FlickApplication).trimMemoryEvents,
            modifier = Modifier.focusProperties { canFocus = !modalBlockingHome },
        ) { tab, isTabActive ->
            val activeBinder: ((() -> Unit) -> Unit)? = if (isTabActive) ({ fn -> focusTabAction = fn }) else null
            if (tab == LauncherTab.ForYou) {
                val effectiveTvState = remember(state, ecoCfg.appsOnlyMode, mergedContinue, tuning.uiCompact) {
                    (if (ecoCfg.appsOnlyMode) state.copy(continueItems = emptyList(), previewChannels = emptyList()) else state.copy(continueItems = mergedContinue)).let { base ->
                        if (tuning.uiCompact && !base.settings.compactTiles) base.copy(settings = base.settings.copy(compactTiles = true)) else base
                    }
                }
                FlickScreen(
                    state = effectiveTvState,
                    actions = tvHomeActions,
                    smartFeed = if (ecoCfg.appsOnlyMode) emptyList() else smartFeed,
                    rowOrder = if (ecoCfg.appsOnlyMode) listOf("your_apps") else rowOrder,
                    hiddenRows = hiddenRows,
                    topSpacerDp = ecoCfg.homeTopSpacerDp,
                    isIdle = isDeepIdle,
                    tvInputs = connectedTvInputs,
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
                    onOpenVideoHub = { ecosystem.openVideoOrBridge() },
                    onOpenUnifiedSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                    onMoveToHeader = { headerFocusTrigger++ },
                    onPanelOpenChanged = { homePanelOpen = it },
                    channels = effectiveChannels,
                    heroBrowse = heroBrowse,
                    onOpenHeroDetail = { item ->
                        if (item.source.equals("ambient", ignoreCase = true)) {
                            heroBrowse?.step(1)
                        } else {
                            mediaRequestStatus = ""
                            selectedMediaDetail = app.flick.tv.home.seerrWallpaperToMediaDetail(item)
                        }
                    },
                    nowPlayingBarVisible = nowPlayingBarVisible,
                    onMoveChannel = { chId, delta ->
                        persistChannels(de.faserf.common.TvHomeChannelsCodec.moveChannel(effectiveChannels, chId, delta))
                    },
                    onHideChannel = { chId ->
                        persistChannels(de.faserf.common.TvHomeChannelsCodec.setChannelVisible(effectiveChannels, chId, false))
                        onMessage("Channel hidden — restore via Customize Channels")
                    },
                    onOpenChannelManager = { chId -> ecosystem.openOverlay(EcosystemOverlay.HomeChannelsManager(chId)) },
                    pluginShelves = if (ecoCfg.appsOnlyMode) emptyList() else pluginShelves,
                    onOpenPluginLink = { uri -> dispatchPluginDeepLink(context, ecosystem, uri) },
                    pluginQuickBar = if (ecoCfg.appsOnlyMode) null else ({
                        PluginOverlayQuickBar(ecoCfg, activeProfile.child, 56.dp, ecosystem::openOverlay)
                    }),
                )
            } else TvSubTabContent(
                tab = tab,
                isTabActive = isTabActive,
                context = context,
                state = state,
                actions = actions,
                ecosystem = ecosystem,
                ecoCfg = ecoCfg,
                tuning = tuning,
                smartFeed = smartFeed,
                pendingMusicAiMood = pendingMusicAiMood,
                djHandler = djHandler,
                widgetsFocusRequester = widgetsFocusRequester,
                activeBinder = activeBinder,
                startScreensaver = startScreensaver,
                onSelectTab = onSelectTab,
                onMusicAiMoodChange = onMusicAiMoodChange,
                onBindWidgetsFocus = { focusTabAction = it },
                onMessage = onMessage,
            )
        }

        val miniPlayerFlow = remember(ecosystem, playbackReady) {
            if (playbackReady) {
                ecosystem.playbackController.uiState
                    .map { ui -> Triple(ui.track != null, ui.track?.title.orEmpty(), ui.isPlaying) }
                    .distinctUntilChanged()
            } else {
                kotlinx.coroutines.flow.flowOf(Triple(false, "", false))
            }
        }
        val miniPlayer by miniPlayerFlow.collectAsStateWithLifecycle(initialValue = Triple(false, "", false))
        val navigateLauncherTab: (LauncherTab) -> Unit = { target ->
            when (target) {
                LauncherTab.Movies -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "cinema"))
                LauncherTab.Series -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "cinema"))
                LauncherTab.Collections -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "cinema"))
                LauncherTab.Seerr -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "discover"))
                LauncherTab.LiveTv -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "live_offline"))
                LauncherTab.Music -> ecosystem.openOverlay(EcosystemOverlay.Music)
                else -> onSelectTab(target)
            }
        }
        val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: java.util.Locale.ENGLISH; val isDe = remember(currentLocale) { currentLocale.language.equals("de", ignoreCase = true) }
        val hideUnavail = ecoCfg.hideUnavailableFeatures
        val tabAvailHints = remember(ecoCfg, isDe) { app.flick.tv.home.unavailableTabHintsFor(ecoCfg, isDe) }
        val tabAvailOk: (String) -> Boolean = { fid -> !hideUnavail || de.faserf.common.FeatureAvailabilityResolver.forFeature(ecoCfg, fid).available }
        val pActive: (String) -> Boolean = ecosystem::isPluginActive
        if (!(selectedTab == LauncherTab.ForYou && homePanelOpen)) {
            GoogleTvTopTabs(
                selected = selectedTab, onSelect = navigateLauncherTab,
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "for_you")) },
                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                onOpenAiAssistant = { DeviceModeHelper.launchAiAssistant(context, ecoCfg) { onSelectTab(LauncherTab.Hermes) } },
                activeProfile = activeProfile, onOpenProfiles = { onSelectTab(LauncherTab.ForYou) },
                isIdle = isSoftIdle, isScrolled = selectedTab == LauncherTab.ForYou && !heroMetaVisible,
                showMoviesTab = ecoCfg.modularNav.moviesTabEnabled && tabAvailOk("tab_media") && pActive("jellyfin"), showSeriesTab = ecoCfg.modularNav.seriesTabEnabled && tabAvailOk("tab_media") && pActive("jellyfin"),
                showCollectionsTab = ecoCfg.modularNav.collectionsTabEnabled && tabAvailOk("tab_media") && pActive("jellyfin"), showSeerrTab = ecoCfg.modularNav.seerrTabEnabled && tabAvailOk("streaming") && pActive("seerr"), showLiveTvTab = ecoCfg.modularNav.liveTvTabEnabled && tabAvailOk("tab_media") && pActive("jellyfin"),
                showMusicTab = musicEnabled && tabAvailOk("music") && pActive("media-hub"), showHomeTab = ecoCfg.tvHomeTabEnabled && tabAvailOk("tab_home") && pActive("homeassistant"),
                showHermesTab = ecoCfg.tvHermesTabEnabled && tabAvailOk("tab_hermes") && pActive("hermes-ai"), showAgentsTab = ecoCfg.agyPluginEnabled && tabAvailOk("tab_agents") && pActive("antigravity"), showWidgetsTab = ecoCfg.tvWidgetsTabEnabled,
                unavailableTabHints = tabAvailHints,
                onUnavailableTabClick = { t -> app.flick.tv.home.featureIdForLauncherTab(t)?.let { fid -> configurePromptTarget = de.faserf.common.FeatureAvailabilityResolver.forFeature(ecoCfg, fid) } },
                showMiniPlayer = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubMiniPlayerEnabled,
                nowPlayingTitle = miniPlayer.second, nowPlayingPlaying = miniPlayer.third,
                onOpenNowPlaying = { onShowNowPlaying(true) },
                notificationCount = smartFeed.count { it.id == "ha_alert" || it.id == "ha_calendar" || it.id.startsWith("hub_") },
                onOpenNotifications = { onShowNotificationsDrawer(true) },
                clock24 = state.settings.clock24, showWeather = state.settings.showWeather, weather = state.weather,
                onMoveDown = { markUserActivity(); focusTabAction?.invoke() },
                onOpenTvInputs = if (connectedTvInputs.isNotEmpty()) ({ showTvInputsDialog = true }) else null,
                onOpenSearch = { markUserActivity(); showGoogleTvSearch = true },
                playbackController = if (playbackReady) ecosystem.playbackController else null, videoHubController = if (playbackReady) ecosystem.videoHubController else null,
                smartGroupingEnabled = !ecoCfg.pinMediaTabsToTvHome, onNowPlayingVisibleChanged = { nowPlayingBarVisible = it },
                focusActiveTabTrigger = headerFocusTrigger, modifier = Modifier.align(Alignment.TopCenter).focusProperties { canFocus = !modalBlockingHome },
            )
        }
        TvShellOverlays(
            context, scope, ecosystem, ecoCfg, smartFeed, connectedTvInputs,
            showTvInputsDialog, qrCard, showNotificationsDrawer, showNowPlaying,
            selectedMediaDetail, mediaRequestStatus, { showTvInputsDialog = false },
            { qrCard = null }, { onShowNotificationsDrawer(false) }, onShowNowPlaying,
            onSelectTab, { selectedMediaDetail = it }, { mediaRequestStatus = it }, onMessage,
            videoHubController = if (playbackReady) ecosystem.videoHubController else null,
        )
        app.flick.tv.search.TvGoogleSearchOverlayHost(showGoogleTvSearch, ecosystem, ecoCfg, state.apps, actions.launchApp) {
            showGoogleTvSearch = false; markUserActivity()
        }
        app.flick.tv.cast.HandoffOverlayCluster(ecosystem.universalHandoff, { b -> ecosystem.openSurfaceById(b.appId) }, onMessage)
        TvShellCameraPipAndPrompt(
            activeCameraPip, tvPipMode, cameraPipCorner, cameraPipPlaying, tvTier, configurePromptTarget,
            onOpenHomeCamera, { cameraPipPlaying = !cameraPipPlaying }, { cameraPipCorner = cameraPipCorner.next() },
            onDismissCameraPip, onRunCameraPipAction, { sec -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = sec)) },
            { ecosystem.configStore.update { it.copy(hideUnavailableFeatures = true) }; ecosystem.configStore.markLocalOverride("hide_unavailable_features") },
            { configurePromptTarget = null }, Modifier.align(Alignment.TopEnd),
        )
        Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 88.dp, end = 44.dp)) {
            if (selectedTab == LauncherTab.ForYou) AgyConditionalAlertPill(ecosystem, ecoCfg) { onSelectTab(LauncherTab.Agents) }
        }
        AgyCompanionHost(ecosystem, ecoCfg, true, false, state.weather?.condition?.label, 24.dp, { DeviceModeHelper.launchAiAssistant(context, ecoCfg) { onSelectTab(LauncherTab.Hermes) } }, null, { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) }, { ecosystem.configStore.update { it.copy(agyGlobalCompanionEnabled = false) } }) { onSelectTab(LauncherTab.Agents) }
    }
    }
    }
    }
}

internal fun isTvHomeFocusBlocked(searchOpen: Boolean, nowPlayingOpen: Boolean, notificationsOpen: Boolean, inputsOpen: Boolean, qrOpen: Boolean, detailOpen: Boolean): Boolean =
    searchOpen || nowPlayingOpen || notificationsOpen || inputsOpen || qrOpen || detailOpen
