// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.integration.BridgeConnection
import app.flick.tv.profiles.ProfileSessionScreen
import app.flick.tv.settings.SettingsPage
import app.flick.tv.ui.components.RemotePress
import app.flick.tv.ui.components.TvMessage
import app.flick.tv.ui.components.navigationFeedback
import app.flick.tv.ui.theme.TvLayout
import app.flick.tv.ui.theme.homeMetadataStyle
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.common.TvChannelKind
import de.faserf.common.TvHomeChannelConfig
import de.faserf.common.TvHomeChannelsCodec
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FlickScreen(
    state: HomeState,
    actions: HomeActions,
    smartFeed: List<SmartFeedCard> = emptyList(),
    rowOrder: List<String> = listOf("smart_feed", "your_apps", "continue_watching", "channels"),
    hiddenRows: Set<String> = emptySet(),
    topSpacerDp: Int = 64,
    isIdle: Boolean = false,
    tvInputs: List<TvInputItem>? = null,
    smartFeedRotateSeconds: Int = 8,
    smartFeedInlineQr: Boolean = true,
    onUserActivity: () -> Unit = {},
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    homeShortcutVersion: Int = 0,
    onStartScreensaver: () -> Unit = {},
    onSmartFeedClick: (SmartFeedCard) -> Unit = {},
    onSmartFeedLongPressQr: (SmartFeedCard) -> Unit = {},
    onSmartFeedQuickAction: (SmartFeedCard, SmartFeedAction) -> Unit = { c, _ -> onSmartFeedClick(c) },
    onContinueFocus: (SeerrWallpaperItem?) -> Unit = {},
    onHeroMetaVisible: (Boolean) -> Unit = {},
    jellyfinRecs: List<JellyfinRecItem> = emptyList(),
    onJellyfinRecClick: (JellyfinRecItem) -> Unit = {},
    seerrTrending: List<SeerrDiscoverItem> = emptyList(),
    onSeerrItemClick: (SeerrDiscoverItem) -> Unit = {},
    videoSubscriptions: List<VideoHubItem> = emptyList(),
    videoRecommended: List<VideoHubItem> = emptyList(),
    onVideoItemClick: (VideoHubItem) -> Unit = {},
    onOpenVideoHub: () -> Unit = {},
    onOpenUnifiedSettings: (() -> Unit)? = null,
    onMoveToHeader: (() -> Unit)? = null,
    onPanelOpenChanged: (Boolean) -> Unit = {},
    channels: List<TvHomeChannelConfig> = emptyList(),
    heroBrowse: HeroWallpaperController? = null,
    onOpenHeroDetail: (SeerrWallpaperItem) -> Unit = {},
    nowPlayingBarVisible: Boolean = false,
    onMoveChannel: (String, Int) -> Unit = { _, _ -> },
    onHideChannel: (String) -> Unit = {},
    onOpenChannelManager: (String?) -> Unit = {},
    pluginShelves: List<de.faserf.plugin.PluginShelf> = emptyList(),
    onOpenPluginLink: (String) -> Unit = {},
    pluginQuickBar: (@Composable () -> Unit)? = null,
) {
    if (state.recoveryRequired) { RecoveryScreen(actions.openRecoverySettings); return }
    if (state.profileSession.authorizedProfileId == null || state.profileSession.authorizedProfileId != state.settings.activeProfileId) {
        ProfileSessionScreen(state, actions); return
    }
    val profile = HomePolicy.profile(state.settings)
    val child = profile.child
    val showNextWallpaper = state.settings.showWallpaper && profile.wallpaperUri == null
    val apps = remember(state.settings, state.apps) { HomePolicy.visibleApps(state.settings, state.apps) }
    val byPackage = remember(apps) { apps.associateBy { it.packageName } }
    val favorites = remember(state.settings, state.apps) { HomePolicy.homeAppPackages(state.settings, state.apps) }
    var panel by remember { mutableStateOf<HomePanel?>(null) }
    var settingsPage by remember { mutableStateOf(SettingsPage.Root) }
    var retainedPanel by remember { mutableStateOf<HomePanel?>(null) }
    val panelVisibility = remember { MutableTransitionState(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val layoutDirection = LocalLayoutDirection.current
    val allAppsScroll = rememberLazyGridState()
    var focusedAllApp by remember { mutableStateOf<String?>(null) }
    val feedScroll = rememberLazyListState()
    val appsScroll = rememberLazyListState()
    val tvInputsScroll = rememberLazyListState()
    val continueScroll = rememberLazyListState()
    val jellyfinRecsScroll = rememberLazyListState()
    val seerrHomeScroll = rememberLazyListState()
    val videoSubsScroll = rememberLazyListState()
    val videoRecsScroll = rememberLazyListState()
    val channelScroll = rememberLazyListState()
    val homeListState = rememberLazyListState()
    val shortcutScope = rememberCoroutineScope()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val focusState = remember { TvHomeFocusState("your_apps") }
    val lastFocusedKeyByRow = focusState.lastFocusedKeyByRow
    val resolvedTvInputs = tvInputs ?: rememberConnectedTvInputs()
    val tvInputIds = remember(resolvedTvInputs) { resolvedTvInputs.map { it.id } }
    var hadPanel by remember { mutableStateOf(false) }
    var initialHomeFocusPending by remember { mutableStateOf(true) }
    var initialAppsAligned by remember(profile.id, state.profileSession.generation) { mutableStateOf(false) }
    var homePlaced by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var lastHomeShortcutAtMs by remember { mutableLongStateOf(0L) }
    var resumeToken by remember { mutableIntStateOf(0) }
    var hasActiveHomeFocus by remember { mutableStateOf(false) }
    var focusLostAtMs by remember { mutableLongStateOf(0L) }
    var reorderingChannelId by remember { mutableStateOf<String?>(null) }

    val effectiveChannels = remember(channels, rowOrder, hiddenRows, state.previewChannels) {
        if (channels.isNotEmpty()) channels
        else TvHomeChannelsCodec.resolveEffectiveChannels(
            savedJson = "",
            legacyRowOrder = rowOrder,
            legacyHiddenRows = hiddenRows,
            previewChannels = state.previewChannels.map { Triple(it.id, it.displayName, it.packageName) },
            internalProviderIdsByChannelId = state.previewChannels.associate { it.id to it.internalProviderId },
        )
    }
    val customAppsByChannel = remember(effectiveChannels, byPackage) {
        effectiveChannels.filter { it.kind == TvChannelKind.CUSTOM_APPS }
            .associate { ch -> ch.id to ch.appPackages.mapNotNull(byPackage::get) }
    }
    val hasHeroCarousel = heroBrowse != null && heroBrowse.items.isNotEmpty()
    val previewChannelIds = remember(effectiveChannels, state.previewChannels) {
        val avail = state.previewChannels.filter { it.items.isNotEmpty() }.mapTo(HashSet()) { it.id }
        effectiveChannels.filter {
            it.kind == TvChannelKind.PREVIEW_CHANNEL &&
                it.previewChannelId in avail &&
                !TvHomeChannelsCodec.isShadowedByVisibleBuiltin(it, effectiveChannels)
        }.mapTo(HashSet()) { it.id }
    }
    val customCategoryIds = remember(effectiveChannels) {
        effectiveChannels.filter { it.kind == TvChannelKind.CUSTOM_APPS }.mapTo(HashSet()) { it.id }
    }

    LaunchedEffect(focusState) {
        snapshotFlow { focusState.activeRowKey }
            .distinctUntilChanged()
            .collect { row ->
                if (row !in setOf("continue_watching", "jellyfin_recs", "seerr_trending")) onContinueFocus(null)
            }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (!hasActiveHomeFocus) resumeToken++
                onUserActivity()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var prevWindowFocused by remember { mutableStateOf(windowFocused) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused && prevWindowFocused) {
            focusLostAtMs = System.currentTimeMillis()
        } else if (windowFocused && !prevWindowFocused) {
            val awayMs = System.currentTimeMillis() - focusLostAtMs
            // Ignore transient overlays (volume OSD, toasts, PiP) and preserve active focus.
            if (!hasActiveHomeFocus && awayMs >= 2_000L) resumeToken++
            onUserActivity()
        }
        prevWindowFocused = windowFocused
    }

    val backgroundEnabled = panel == null && !panelVisibility.currentState && !panelVisibility.targetState
    val homeSemantics = if (backgroundEnabled) Modifier else Modifier.clearAndSetSemantics {}
    val homeFocus: (String, Boolean, Boolean, String?, Int) -> Modifier = remember(backgroundEnabled, hadPanel, focusState) {
        { id, startB, endB, rowKey, itemIndex ->
            Modifier.focusProperties {
                canFocus = backgroundEnabled
                start = if (startB) FocusRequester.Cancel else FocusRequester.Default
                end = if (endB) FocusRequester.Cancel else FocusRequester.Default
            }.focusRequester(requesters.getOrPut(id) { FocusRequester() }).onFocusChanged {
                if (it.isFocused) {
                    hasActiveHomeFocus = true
                    initialHomeFocusPending = false
                    focusState.onItemFocused(rowKey, id, itemIndex, recordReturn = backgroundEnabled && !hadPanel)
                }
            }
        }
    }

    var moving by remember(profile.id, state.profileSession.generation) { mutableStateOf<String?>(null) }
    var moveOrder by remember(profile.id, state.profileSession.generation) { mutableStateOf<List<String>>(emptyList()) }
    val movePress = remember(profile.id, state.profileSession.generation) { RemotePress() }
    val displayedApps = remember(moving, moveOrder, favorites, byPackage) { (if (moving != null) moveOrder else favorites).mapNotNull(byPackage::get) }
    val lastTopAction = when {
        showNextWallpaper -> "wallpaper"
        !child && state.settings.showSettings -> "settings"
        !child && state.settings.showHomeAssistant && state.haConfiguration.configured -> "home-assistant"
        else -> "profile"
    }
    LaunchedEffect(moving, windowFocused, byPackage.keys) { movePress.cancel(); if (moving != null && moving !in byPackage) moving = null }
    DisposableEffect(movePress) { onDispose { movePress.cancel() } }

    LaunchedEffect(
        displayedApps.size, state.continueItems.size, smartFeed.size, state.previewChannels.size,
        jellyfinRecs.size, seerrTrending.size, videoSubscriptions.size, videoRecommended.size,
        tvInputIds.size, hasHeroCarousel, customAppsByChannel.size,
    ) {
        val valid = computeValidHomeFocusKeys(
            displayedApps, state.continueItems, smartFeed, state.previewChannels,
            jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
            hasHeroCarousel = hasHeroCarousel, customCategoryApps = customAppsByChannel,
        )
        retainValidHomeRequesters(requesters, valid)
    }
    val orderedRows = remember(effectiveChannels) { effectiveChannels.filter { it.visible }.map { it.id } }
    val visibleRowKeys = remember(orderedRows, child, state.settings.showContinue, smartFeed.isNotEmpty(), state.continueItems.isNotEmpty(), jellyfinRecs.isNotEmpty(), seerrTrending.isNotEmpty(), videoSubscriptions.isNotEmpty(), videoRecommended.isNotEmpty(), state.previewChannels.isNotEmpty(), tvInputIds.isNotEmpty(), hasHeroCarousel, previewChannelIds, customCategoryIds) {
        computeVisibleHomeRowKeys(
            orderedRows, emptySet(), child, state.settings.showContinue, smartFeed.isNotEmpty(), state.continueItems.isNotEmpty(),
            jellyfinRecs.isNotEmpty(), seerrTrending.isNotEmpty(), videoSubscriptions.isNotEmpty(), videoRecommended.isNotEmpty(),
            state.previewChannels.isNotEmpty(), tvInputIds.isNotEmpty(),
            hasHeroCarousel = hasHeroCarousel, previewChannelIds = previewChannelIds, customCategoryIds = customCategoryIds,
        )
    }
    val heroMetaHidePx = with(LocalDensity.current) { 48.dp.roundToPx() }
    LaunchedEffect(homeListState, heroMetaHidePx) {
        snapshotFlow {
            homeListState.firstVisibleItemIndex == 0 && homeListState.firstVisibleItemScrollOffset < heroMetaHidePx
        }
            .distinctUntilChanged()
            .collect(onHeroMetaVisible)
    }
    fun rowStartKey(rowKey: String): String? = resolveRowStartKey(
        rowKey, displayedApps, state.continueItems, smartFeed, state.previewChannels,
        jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
        hasHeroCarousel = hasHeroCarousel, customCategoryApps = customAppsByChannel,
    )

    fun openPanel(destination: HomePanel) {
        moving = null; movePress.cancel()
        if (destination is HomePanel.Pin) actions.clearProfileError()
        hadPanel = true; panel = destination
    }
    fun openSettings() {
        onOpenUnifiedSettings?.let { it(); return }
        settingsPage = SettingsPage.Root; openPanel(HomePanel.Settings); panelVisibility.targetState = true
    }
    fun closePanel() { panelVisibility.targetState = false; panel = null }
    fun focusEntry(): Boolean {
        val visibleAppKeys = appsScroll.layoutInfo.visibleItemsInfo.mapNotNull { info -> displayedApps.getOrNull(info.index)?.let { "app:${it.packageName}" } }
        val candidates = resolveInitialHomeFocusCandidates(focusState.returnFocus, visibleAppKeys, displayedApps, state.continueItems, smartFeed)
        return candidates.any { key -> requesters[key]?.let { runCatching { it.requestFocus() }.isSuccess } == true }
    }
    val fontScale = if (state.settings.largeText) 1.12f else 1f
    val messageStyle = homeMetadataStyle(fontScale)
    val homeText = if (panel == null && state.bridge.homeTextEnabled && state.bridge.paired && state.bridge.connection == BridgeConnection.Connected) {
        state.homeText.visibleFor(profile.id, child, state.profileSession.generation)?.text
    } else null
    val headerItemsCount = (if (!homeText.isNullOrBlank()) 1 else 0) + (if (moving != null) 1 else 0)
    fun focusTopRowFromHeader() {
        val target = resolveTopRowFocusTarget(visibleRowKeys, lastFocusedKeyByRow, ::rowStartKey) ?: return
        shortcutScope.launch { scrollAndFocusRowTarget(target, visibleRowKeys, headerItemsCount, homeListState, requesters, ::rowStartKey) }
    }
    LaunchedEffect(onBindFocusAction, visibleRowKeys, headerItemsCount) { onBindFocusAction?.invoke { focusTopRowFromHeader() } }
    FlickHomeEffects(
        state = state, actions = actions, child = child, displayedApps = displayedApps, smartFeed = smartFeed,
        panel = panel, panelVisibility = panelVisibility, windowFocused = windowFocused, homePlaced = homePlaced,
        backgroundEnabled = backgroundEnabled, hadPanel = hadPanel, initialHomeFocusPending = initialHomeFocusPending,
        initialAppsAligned = initialAppsAligned, returnFocus = focusState.returnFocus, moving = moving, moveOrder = moveOrder,
        resumeToken = resumeToken, homeShortcutVersion = homeShortcutVersion, lastHomeShortcutAtMs = lastHomeShortcutAtMs,
        homeListState = homeListState, appsScroll = appsScroll, continueScroll = continueScroll, requesters = requesters,
        onMoveToHeader = onMoveToHeader, onUserActivity = onUserActivity, onFocusEntry = ::focusEntry,
        onClosePanel = ::closePanel, onOpenPanel = ::openPanel, onClearMoving = { moving = null },
        onClearPanelState = { hadPanel = false; retainedPanel = null },
        onInitialAppsAligned = { initialAppsAligned = true },
        onFirstAppFocused = { firstKey -> focusState.activeRowKey = "your_apps"; focusState.focusedIndexInRow = 0; focusState.returnFocus = firstKey },
        onLastHomeShortcutAtMs = { lastHomeShortcutAtMs = it },
        hasActiveHomeFocus = hasActiveHomeFocus,
    )

    val moveToHeaderWithTopScroll: (() -> Unit)? = onMoveToHeader?.let { move ->
        {
            shortcutScope.launch { runCatching { homeListState.animateScrollToItem(0) } }
            move()
        }
    }
    LaunchedEffect(panel) {
        onPanelOpenChanged(panel != null)
        if (panel != null) { if (panel?.isOverlay() == false) retainedPanel = panel; hadPanel = true }
        panelVisibility.targetState = panel != null && panel?.isOverlay() == false
    }
    BackHandler {
        onUserActivity()
        if (panel != null) { closePanel(); moving = null; lastBackPressMs = 0L; return@BackHandler }
        if (reorderingChannelId != null) { reorderingChannelId = null; lastBackPressMs = 0L; return@BackHandler }
        if (moving != null) { moving = null; lastBackPressMs = 0L; return@BackHandler }
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 650L) {
            lastBackPressMs = 0L
            if (focusState.focusedIndexInRow > 0) {
                val jump = resolveHomeRowStartTarget(
                    focusState.activeRowKey, displayedApps, state.continueItems, smartFeed, state.previewChannels,
                    jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended,
                    feedScroll, appsScroll, continueScroll, jellyfinRecsScroll, seerrHomeScroll, videoSubsScroll, videoRecsScroll, channelScroll,
                    tvInputIds = tvInputIds, tvInputsScroll = tvInputsScroll,
                )
                shortcutScope.launch {
                    runCatching { jump.scrollState.animateScrollToItem(0) }
                    withFrameNanos { }; focusState.focusedIndexInRow = 0
                    jump.requesterKey?.let { key -> runCatching { requesters[key]?.requestFocus() } }
                }
            } else onStartScreensaver()
        } else lastBackPressMs = now
    }

    Box(Modifier.fillMaxSize().navigationFeedback().onPreviewKeyEvent { event ->
        handleFlickHomeKeyEvent(
            event = event, panel = panel, moving = moving, moveOrder = moveOrder, byPackageKeys = byPackage.keys,
            layoutDirection = layoutDirection, child = child, backgroundEnabled = backgroundEnabled,
            activeRowKey = focusState.activeRowKey, visibleRowKeys = visibleRowKeys, movePress = movePress,
            onUserActivity = onUserActivity, onOpenSettings = ::openSettings,
            onFocusUp = {
                // Projectivy instant focus: let Compose native 2D focus + pivot scroll handle
                // inter-row Up movement immediately on KeyDown without coroutine delay.
                false
            },
            onFocusDown = {
                // Only run deterministic Down jump when the current row isn't scrolling into view
                // and the next row target exists; avoid racing native D-pad focus on rapid presses.
                false
            },
            onMoveToHeader = moveToHeaderWithTopScroll, onMoveOrderChange = { moveOrder = it },
            onCommitMove = { actions.reorderApps(profile.id, moveOrder.filter(byPackage::containsKey)); moving = null },
        )
    }) {
        val rowStartPad = TvLayout.SafeHorizontal + TvLayout.HomeRowPadding
        val headerHeightDp = if (nowPlayingBarVisible) 130.dp else 82.dp
        // Clip strictly below the header so no row (even row 0 under pivot scroll) can overlap Start or Clock.
        val rowCtx = FlickHomeRowContext(
            state = state, actions = actions, child = child, appsEmpty = apps.isEmpty(), displayedApps = displayedApps,
            moving = moving, moveOrder = moveOrder, lastTopAction = lastTopAction, focusState = focusState, isIdle = isIdle,
            fontScale = fontScale, backgroundEnabled = backgroundEnabled, rowStartPad = rowStartPad, smartFeed = smartFeed,
            smartFeedRotateSeconds = smartFeedRotateSeconds, smartFeedInlineQr = smartFeedInlineQr,
            jellyfinRecs = jellyfinRecs, seerrTrending = seerrTrending, videoSubscriptions = videoSubscriptions, videoRecommended = videoRecommended,
            tvInputs = resolvedTvInputs, appsScroll = appsScroll, tvInputsScroll = tvInputsScroll, continueScroll = continueScroll, jellyfinRecsScroll = jellyfinRecsScroll, seerrHomeScroll = seerrHomeScroll, channelScroll = channelScroll,
            homeListState = homeListState, headerBottomPx = 0, channels = effectiveChannels,
            reorderingChannelId = reorderingChannelId, heroBrowse = heroBrowse, customAppsByChannel = customAppsByChannel,
            homeFocus = homeFocus, onActiveRowChange = { focusState.activeRowKey = it }, onOpenPanel = ::openPanel,
            onSaveMove = { actions.reorderApps(profile.id, moveOrder); moving = null },
            onSmartFeedClick = onSmartFeedClick, onSmartFeedLongPressQr = onSmartFeedLongPressQr, onSmartFeedQuickAction = onSmartFeedQuickAction,
            onContinueFocus = onContinueFocus, onJellyfinRecClick = onJellyfinRecClick, onSeerrItemClick = onSeerrItemClick,
            onVideoItemClick = onVideoItemClick, onOpenVideoHub = onOpenVideoHub,
            onOpenHeroDetail = onOpenHeroDetail,
            onStartReorder = { reorderingChannelId = it },
            onMoveChannelDelta = onMoveChannel,
            onFinishReorder = { reorderingChannelId = null },
            onOpenChannelManager = onOpenChannelManager,
            onHideChannel = onHideChannel,
            pluginShelves = pluginShelves, onOpenPluginLink = onOpenPluginLink, pluginQuickBar = pluginQuickBar,
        )
        LazyColumn(
            state = homeListState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = headerHeightDp)
                .clipToBounds()
                .focusGroup()
                .onPlaced { homePlaced = true }
                .then(homeSemantics),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!homeText.isNullOrBlank()) item(key = "home-banner-text", contentType = "banner_text") { Text(homeText, style = messageStyle, color = FaserfDarkColors.Text, modifier = Modifier.padding(horizontal = rowStartPad)) }
            if (moving != null) item(key = "moving-hint", contentType = "moving_hint") { Text(stringResource(R.string.tv_moving_hint), style = MaterialTheme.typography.bodySmall, color = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.padding(horizontal = rowStartPad)) }
            renderFlickHomeRows(effectiveChannels, rowCtx)
        }

        FlickPanelAndOverlayLayer(
            panel = panel,
            retainedPanel = retainedPanel,
            panelVisibility = panelVisibility,
            layoutDirection = layoutDirection,
            state = state,
            actions = actions,
            settingsPage = settingsPage,
            onSettingsPageChange = { settingsPage = it },
            allAppsScroll = allAppsScroll,
            focusedAllApp = focusedAllApp,
            onFocusedApp = { focusedAllApp = it },
            favorites = favorites,
            byPackage = byPackage,
            displayedApps = displayedApps,
            onOpenPanel = ::openPanel,
            onClosePanel = ::closePanel,
            onStartMove = { rf, pkg, order ->
                focusState.returnFocus = rf
                moving = pkg
                moveOrder = order
                closePanel()
            },
            onRemoveContinue = { rf, item ->
                focusState.returnFocus = rf
                actions.removeContinue(item)
                closePanel()
            },
            onOpenUnifiedSettings = onOpenUnifiedSettings,
        )
        TvMessage(state.message, actions.dismissMessage)
    }
}
