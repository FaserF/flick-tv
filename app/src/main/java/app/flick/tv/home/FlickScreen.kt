// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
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
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.backup.BackupPreview
import app.flick.tv.integration.BridgeConnection
import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.ProfileSessionScreen
import app.flick.tv.settings.NativeSettingsPanel
import app.flick.tv.settings.SettingsPage
import app.flick.tv.ui.components.RemotePress
import app.flick.tv.ui.components.TvMessage
import app.flick.tv.ui.components.TvSettingRow
import app.flick.tv.ui.components.navigationFeedback
import app.flick.tv.ui.theme.FlickColors
import app.flick.tv.ui.theme.TvLayout
import app.flick.tv.ui.theme.homeMetadataStyle
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

internal sealed interface HomePanel {
    data object Settings : HomePanel
    data object AllApps : HomePanel
    data object Profiles : HomePanel
    data object HomeAssistantControls : HomePanel
    data object Wallpaper : HomePanel
    data object Weather : HomePanel
    data object HomeAssistantSetup : HomePanel
    data object HomeText : HomePanel
    data class HomeEntities(val fromControls: Boolean = false) : HomePanel
    data object Integration : HomePanel
    data object Theme : HomePanel
    data object Backup : HomePanel
    data object Updates : HomePanel
    data object ManageProfiles : HomePanel
    data object ProfileStartup : HomePanel
    data object TvStandby : HomePanel
    data class EditProfile(val profile: Profile) : HomePanel
    data class Pin(val profile: Profile) : HomePanel
    data class AppOptions(val app: AppEntry, val fromAllApps: Boolean = false) : HomePanel
    data class ContinueOptions(val item: ContinueItem) : HomePanel
}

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
    val lastFocusedKeyByRow = remember { mutableStateMapOf<String, String>() }
    val tvInputs = rememberConnectedTvInputs()
    val tvInputIds = remember(tvInputs) { tvInputs.map { it.id } }
    var returnFocus by remember { mutableStateOf("") }
    var hadPanel by remember { mutableStateOf(false) }
    var initialHomeFocusPending by remember { mutableStateOf(true) }
    var initialAppsAligned by remember(profile.id, state.profileSession.generation) { mutableStateOf(false) }
    var homePlaced by remember { mutableStateOf(false) }
    var activeRowKey by remember { mutableStateOf("your_apps") }
    var focusedIndexInRow by remember { mutableIntStateOf(0) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var lastHomeShortcutAtMs by remember { mutableLongStateOf(0L) }
    var resumeToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(activeRowKey) {
        if (activeRowKey !in setOf("continue_watching", "jellyfin_recs", "seerr_trending")) onContinueFocus(null)
    }
    LaunchedEffect(homeListState) {
        snapshotFlow { homeListState.firstVisibleItemIndex == 0 && homeListState.firstVisibleItemScrollOffset < 40 }
            .distinctUntilChanged()
            .collect(onHeroMetaVisible)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) { resumeToken++; onUserActivity() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var prevWindowFocused by remember { mutableStateOf(windowFocused) }
    LaunchedEffect(windowFocused) {
        if (windowFocused && !prevWindowFocused) { resumeToken++; onUserActivity() }
        prevWindowFocused = windowFocused
    }

    val backgroundEnabled = panel == null && !panelVisibility.currentState && !panelVisibility.targetState
    val homeSemantics = if (backgroundEnabled) Modifier else Modifier.clearAndSetSemantics {}
    val homeFocus: (String, Boolean, Boolean, String?, Int) -> Modifier = { id, startB, endB, rowKey, itemIndex ->
        Modifier.focusProperties {
            canFocus = backgroundEnabled
            start = if (startB) FocusRequester.Cancel else FocusRequester.Default
            end = if (endB) FocusRequester.Cancel else FocusRequester.Default
        }.focusRequester(requesters.getOrPut(id) { FocusRequester() }).onFocusChanged {
            if (it.isFocused) {
                initialHomeFocusPending = false
                if (rowKey != null) {
                    activeRowKey = rowKey
                    focusedIndexInRow = itemIndex
                    lastFocusedKeyByRow[rowKey] = id
                }
                if (backgroundEnabled && !hadPanel) returnFocus = id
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

    SideEffect {
        val valid = computeValidHomeFocusKeys(
            displayedApps, state.continueItems, smartFeed, state.previewChannels,
            jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
        )
        retainValidHomeRequesters(requesters, valid)
    }
    val orderedRows = remember(rowOrder, hiddenRows, tvInputIds.isNotEmpty()) {
        resolveEffectiveOrderedRows(rowOrder, hiddenRows, tvInputIds.isNotEmpty())
    }
    val visibleRowKeys = remember(orderedRows, hiddenRows, child, state.settings.showContinue, smartFeed.isNotEmpty(), state.continueItems.isNotEmpty(), jellyfinRecs.isNotEmpty(), seerrTrending.isNotEmpty(), videoSubscriptions.isNotEmpty(), videoRecommended.isNotEmpty(), state.previewChannels.isNotEmpty(), tvInputIds.isNotEmpty()) {
        computeVisibleHomeRowKeys(orderedRows, hiddenRows, child, state.settings.showContinue, smartFeed.isNotEmpty(), state.continueItems.isNotEmpty(), jellyfinRecs.isNotEmpty(), seerrTrending.isNotEmpty(), videoSubscriptions.isNotEmpty(), videoRecommended.isNotEmpty(), state.previewChannels.isNotEmpty(), tvInputIds.isNotEmpty())
    }
    fun rowStartKey(rowKey: String): String? = resolveRowStartKey(
        rowKey, displayedApps, state.continueItems, smartFeed, state.previewChannels,
        jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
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
        val candidates = resolveInitialHomeFocusCandidates(returnFocus, visibleAppKeys, displayedApps, state.continueItems, smartFeed)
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
    LaunchedEffect(resumeToken, state.homeRequestVersion) {
        if ((resumeToken > 0 || state.homeRequestVersion > 0) && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel) {
            delay(180L); if (System.currentTimeMillis() - lastHomeShortcutAtMs < 600L) return@LaunchedEffect
            withFrameNanos { }; focusEntry()
        }
    }
    LaunchedEffect(initialHomeFocusPending, homePlaced, windowFocused, panel, backgroundEnabled, hadPanel, displayedApps.size, smartFeed.size, state.loading) {
        if (initialHomeFocusPending && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel) {
            if (state.loading && displayedApps.isEmpty()) return@LaunchedEffect
            val target = displayedApps.firstOrNull()?.let { "app:${it.packageName}" }
                ?: smartFeed.firstOrNull()?.let { "feed:${it.id}" }
                ?: state.continueItems.firstOrNull()?.let { "show:${it.id}" } ?: "all-apps"
            if (target.startsWith("app:")) appsScroll.scrollToItem(0)
            runCatching { requesters[target]?.requestFocus() }
        }
    }
    LaunchedEffect(displayedApps.firstOrNull()?.packageName, homePlaced, windowFocused, panel, backgroundEnabled, hadPanel) {
        val firstApp = displayedApps.firstOrNull() ?: return@LaunchedEffect
        if (!initialAppsAligned && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel) {
            initialAppsAligned = true
            if (returnFocus.isBlank() || returnFocus == "all-apps") {
                val firstKey = "app:${firstApp.packageName}"
                activeRowKey = "your_apps"; focusedIndexInRow = 0; returnFocus = firstKey
                appsScroll.scrollToItem(0)
                withFrameNanos { }
                runCatching { requesters[firstKey]?.requestFocus() }
            }
        }
    }
    LaunchedEffect(panel, windowFocused, panelVisibility.isIdle, panelVisibility.currentState, panelVisibility.targetState) {
        if (hadPanel && windowFocused && panelVisibility.isIdle && !panelVisibility.currentState && !panelVisibility.targetState && panel == null) {
            displayedApps.indexOfFirst { "app:${it.packageName}" == returnFocus }.takeIf { it >= 0 }?.let { appsScroll.scrollToItem(it) }
            state.continueItems.indexOfFirst { "show:${it.id}" == returnFocus }.takeIf { it >= 0 }?.let { continueScroll.scrollToItem(it) }
            withFrameNanos { }
            if (runCatching { requesters[returnFocus]?.requestFocus() ?: error("missing") }.isFailure) focusEntry()
            hadPanel = false; retainedPanel = null
        }
    }
    LaunchedEffect(moving, moveOrder) {
        val target = moving ?: return@LaunchedEffect
        displayedApps.indexOfFirst { it.packageName == target }.takeIf { it >= 0 }?.let {
            appsScroll.scrollToItem(it); withFrameNanos { }; runCatching { requesters["app:$target"]?.requestFocus() }
        }
    }
    LaunchedEffect(state.settings.activeProfileId, child) { closePanel(); moving = null }
    LaunchedEffect(state.backup.preview) { if (state.backup.preview == BackupPreview.Restore) openPanel(HomePanel.Backup) }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            val now = System.currentTimeMillis()
            val canFocusHero = onMoveToHeader != null
            val target = resolveHomeButtonTarget(now, lastHomeShortcutAtMs, canFocusHero)
            lastHomeShortcutAtMs = now
            if (panel is HomePanel.Pin) actions.cancelProfileSelection()
            closePanel(); moving = null; onUserActivity()
            runCatching { homeListState.scrollToItem(0) }; runCatching { appsScroll.scrollToItem(0) }
            delay(220L); withFrameNanos { }
            if (target == HomeButtonTarget.HERO_CAROUSEL && onMoveToHeader != null) {
                onMoveToHeader()
            } else {
                val firstAppKey = displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
                activeRowKey = "your_apps"; focusedIndexInRow = 0; returnFocus = firstAppKey
                runCatching { requesters[firstAppKey]?.requestFocus() }
            }
        }
    }
    LaunchedEffect(state.homeRequestVersion) {
        if (state.homeRequestVersion > 0) { if (panel is HomePanel.Pin) actions.cancelProfileSelection(); closePanel(); moving = null }
    }

    LaunchedEffect(panel) { if (panel != null) { if (panel?.isOverlay() == false) retainedPanel = panel; hadPanel = true }; panelVisibility.targetState = panel != null && panel?.isOverlay() == false }
    BackHandler {
        onUserActivity()
        if (panel != null) { closePanel(); moving = null; lastBackPressMs = 0L; return@BackHandler }
        if (moving != null) { moving = null; lastBackPressMs = 0L; return@BackHandler }
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 650L) {
            lastBackPressMs = 0L
            if (focusedIndexInRow > 0) {
                val jump = resolveHomeRowStartTarget(
                    activeRowKey, displayedApps, state.continueItems, smartFeed, state.previewChannels,
                    jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended,
                    feedScroll, appsScroll, continueScroll, jellyfinRecsScroll, seerrHomeScroll, videoSubsScroll, videoRecsScroll, channelScroll,
                    tvInputIds = tvInputIds, tvInputsScroll = tvInputsScroll,
                )
                shortcutScope.launch {
                    runCatching { jump.scrollState.animateScrollToItem(0) }
                    withFrameNanos { }; focusedIndexInRow = 0
                    jump.requesterKey?.let { key -> runCatching { requesters[key]?.requestFocus() } }
                }
            } else onStartScreensaver()
        } else lastBackPressMs = now
    }

    Box(Modifier.fillMaxSize().navigationFeedback().onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) onUserActivity()
        if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SETTINGS) {
            if (panel?.isOverlay() == true) return@onPreviewKeyEvent true
            if (event.type == KeyEventType.KeyDown && !child) openSettings()
            return@onPreviewKeyEvent true
        }
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && panel == null && moving == null && backgroundEnabled) {
            val target = resolveUpwardRowFocusTarget(activeRowKey, visibleRowKeys, lastFocusedKeyByRow, ::rowStartKey)
            if (target != null) {
                shortcutScope.launch { scrollAndFocusRowTarget(target, visibleRowKeys, headerItemsCount, homeListState, requesters, ::rowStartKey) }
                return@onPreviewKeyEvent true
            }
            if (onMoveToHeader != null) { onMoveToHeader(); return@onPreviewKeyEvent true }
            return@onPreviewKeyEvent false
        }
        val pkg = moving ?: return@onPreviewKeyEvent false
        if (panel != null || !backgroundEnabled) return@onPreviewKeyEvent false
        when {
            event.type == KeyEventType.KeyDown && event.key in listOf(Key.DirectionLeft, Key.DirectionRight) -> {
                val delta = (if (event.key == Key.DirectionLeft) -1 else 1) * (if (layoutDirection == LayoutDirection.Rtl) -1 else 1)
                moveOrder = HomePolicy.moveFavorite(moveOrder, byPackage.keys, pkg, delta); true
            }
            event.key in listOf(Key.DirectionUp, Key.DirectionDown) -> true
            event.nativeKeyEvent.keyCode in listOf(android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_BUTTON_SELECT) -> {
                val k = event.nativeKeyEvent
                if (event.type == KeyEventType.KeyDown) movePress.down(k.keyCode, k.repeatCount)
                else if (event.type == KeyEventType.KeyUp && movePress.up(k.keyCode, k.isCanceled) == RemotePress.Release.Click) {
                    actions.reorderApps(profile.id, moveOrder.filter(byPackage::containsKey)); moving = null
                }
                true
            }
            else -> false
        }
    }) {
        val rowStartPad = TvLayout.SafeHorizontal + TvLayout.HomeRowPadding
        val isScrolledDown by remember { derivedStateOf { homeListState.firstVisibleItemIndex > 0 } }
        val effectiveTopSpacerDp by animateDpAsState(
            targetValue = if (isScrolledDown) 88.dp else topSpacerDp.coerceIn(48, 340).dp,
            animationSpec = FaserfMotion.spatialStandard(),
            label = "heroTopSpacer",
        )
        val rowCtx = FlickHomeRowContext(
            state = state, actions = actions, child = child, appsEmpty = apps.isEmpty(), displayedApps = displayedApps,
            moving = moving, moveOrder = moveOrder, lastTopAction = lastTopAction, activeRowKey = activeRowKey, isIdle = isIdle,
            fontScale = fontScale, backgroundEnabled = backgroundEnabled, rowStartPad = rowStartPad, smartFeed = smartFeed,
            smartFeedRotateSeconds = smartFeedRotateSeconds, smartFeedInlineQr = smartFeedInlineQr,
            jellyfinRecs = jellyfinRecs, seerrTrending = seerrTrending, videoSubscriptions = videoSubscriptions, videoRecommended = videoRecommended,
            tvInputs = tvInputs, appsScroll = appsScroll, tvInputsScroll = tvInputsScroll, continueScroll = continueScroll, jellyfinRecsScroll = jellyfinRecsScroll, seerrHomeScroll = seerrHomeScroll, channelScroll = channelScroll,
            homeFocus = homeFocus, onActiveRowChange = { activeRowKey = it }, onOpenPanel = ::openPanel,
            onSaveMove = { actions.reorderApps(profile.id, moveOrder); moving = null },
            onSmartFeedClick = onSmartFeedClick, onSmartFeedLongPressQr = onSmartFeedLongPressQr, onSmartFeedQuickAction = onSmartFeedQuickAction,
            onContinueFocus = onContinueFocus, onJellyfinRecClick = onJellyfinRecClick, onSeerrItemClick = onSeerrItemClick,
            onVideoItemClick = onVideoItemClick, onOpenVideoHub = onOpenVideoHub,
            pluginShelves = pluginShelves, onOpenPluginLink = onOpenPluginLink, pluginQuickBar = pluginQuickBar,
        )
        LazyColumn(
            state = homeListState,
            modifier = Modifier.fillMaxSize().focusGroup().onPlaced { homePlaced = true }.then(homeSemantics),
            contentPadding = PaddingValues(top = effectiveTopSpacerDp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!homeText.isNullOrBlank()) item(key = "home-banner-text") { Text(homeText, style = messageStyle, color = FaserfDarkColors.Text, modifier = Modifier.padding(horizontal = rowStartPad)) }
            if (moving != null) item(key = "moving-hint") { Text(stringResource(R.string.tv_moving_hint), style = MaterialTheme.typography.bodySmall, color = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.padding(horizontal = rowStartPad)) }
            renderFlickHomeRows(orderedRows, rowCtx)
        }

        AnimatedVisibility(
            visibleState = panelVisibility,
            enter = slideInHorizontally(tween(200, easing = LinearOutSlowInEasing)) { if (layoutDirection == LayoutDirection.Rtl) -it else it },
            exit = slideOutHorizontally(tween(160, easing = FastOutLinearInEasing)) { if (layoutDirection == LayoutDirection.Rtl) -it else it },
            modifier = Modifier.align(Alignment.CenterEnd).onPreviewKeyEvent { panel == null || panel?.isOverlay() == true },
        ) {
            val displayed = panel?.takeUnless { it.isOverlay() } ?: retainedPanel
            if (displayed == HomePanel.Settings) NativeSettingsPanel(
                state, actions, settingsPage, onPageChange = { if (panel == displayed) settingsPage = it },
                onClose = { if (panel == displayed) closePanel() }, onWeather = { if (panel == displayed) openPanel(HomePanel.Weather) },
                onWallpaper = { if (panel == displayed) openPanel(HomePanel.Wallpaper) }, onProfiles = { if (panel == displayed) openPanel(HomePanel.ManageProfiles) },
                onUpdates = { if (panel == displayed) openPanel(HomePanel.Updates) }, onTheme = { if (panel == displayed) openPanel(HomePanel.Theme) },
                onBackup = { if (panel == displayed) openPanel(HomePanel.Backup) }, onHomeAssistant = { if (panel == displayed) openPanel(HomePanel.HomeAssistantSetup) },
            ) else HomePanels(displayed, state, actions, onClose = { if (panel == displayed) closePanel() }, onPanel = { if (panel == displayed) openPanel(it) })
        }

        panel?.takeIf { it.isOverlay() }?.let { overlay ->
            HomeOverlays(
                overlay, state, actions, allAppsScroll, isCurrent = { panel === overlay }, onClose = { if (panel === overlay) closePanel() },
                onAppOptionsBack = {
                    val menu = overlay as? HomePanel.AppOptions ?: return@HomeOverlays
                    val dest = appOptionsBackDestination(panel, menu)
                    if (dest !== panel) { if (dest == null) closePanel() else openPanel(dest) }
                },
                onPanel = { dest -> if (panel === overlay) openPanel(dest) },
                onMove = { app -> if (panel === overlay) { returnFocus = "app:${app.packageName}"; moving = app.packageName; moveOrder = favorites.filter(byPackage::containsKey); closePanel() } },
                onRemoveContinue = {
                    if (panel === overlay) (overlay as? HomePanel.ContinueOptions)?.item?.let { item ->
                        val idx = state.continueItems.indexOfFirst { it.id == item.id }
                        val neighbor = state.continueItems.getOrNull(idx + 1) ?: state.continueItems.getOrNull(idx - 1)
                        returnFocus = neighbor?.let { "show:${it.id}" } ?: displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
                        actions.removeContinue(item); closePanel()
                    }
                },
                focusedApp = focusedAllApp, onFocusedApp = { focusedAllApp = it },
            )
        }
        TvMessage(state.message, actions.dismissMessage)
    }
}

@Composable
private fun RecoveryScreen(openAndroidSettings: () -> Unit) {
    Box(Modifier.fillMaxSize().background(FlickColors.Background), contentAlignment = Alignment.Center) {
        Column(Modifier.width(440.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(stringResource(R.string.ui_setup_unreadable), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.ui_setup_locked_hint), style = MaterialTheme.typography.bodyLarge)
            TvSettingRow("Open Android app settings", icon = Icons.Default.Settings, onClick = openAndroidSettings)
        }
    }
}
