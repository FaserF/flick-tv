package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import de.faserf.common.UnifiedWallpaperStore
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import app.flick.tv.ui.theme.FlickColors
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import androidx.tv.material3.MaterialTheme
import app.flick.tv.settings.SettingsPage
import app.flick.tv.ui.theme.TvLayout
import app.flick.tv.ui.components.TvSettingRow
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.ProfileAvatar
import app.flick.tv.profiles.ProfileSessionScreen
import app.flick.tv.settings.NativeSettingsPanel
import app.flick.tv.ui.components.TvAction
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.components.TvMessage
import app.flick.tv.ui.components.RemotePress
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.components.navigationFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.flick.tv.ui.icons.FlickIcons
import app.flick.tv.ui.theme.homeMetadataStyle
import app.flick.tv.wallpaper.WallpaperBackground
import app.flick.tv.wallpaper.WallpaperPhoto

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

@Composable
fun FlickScreen(
    state: HomeState,
    actions: HomeActions,
    smartFeed: List<de.faserf.common.SmartFeedCard> = emptyList(),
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
    onSmartFeedClick: (de.faserf.common.SmartFeedCard) -> Unit = {},
    onSmartFeedLongPressQr: (de.faserf.common.SmartFeedCard) -> Unit = {},
    onSmartFeedQuickAction: (de.faserf.common.SmartFeedCard, de.faserf.common.SmartFeedAction) -> Unit = { c, _ -> onSmartFeedClick(c) },
    onContinueFocus: (de.faserf.common.SeerrWallpaperItem?) -> Unit = {},
    onHeroMetaVisible: (Boolean) -> Unit = {},
    jellyfinRecs: List<de.faserf.common.JellyfinRecItem> = emptyList(),
    onJellyfinRecClick: (de.faserf.common.JellyfinRecItem) -> Unit = {},
    seerrTrending: List<de.faserf.mediahub.SeerrDiscoverItem> = emptyList(),
    onSeerrItemClick: (de.faserf.mediahub.SeerrDiscoverItem) -> Unit = {},
    onOpenUnifiedSettings: (() -> Unit)? = null,
) {
    if (state.recoveryRequired) {
        RecoveryScreen(actions.openRecoverySettings)
        return
    }
    if (state.profileSession.authorizedProfileId == null || state.profileSession.authorizedProfileId != state.settings.activeProfileId) {
        ProfileSessionScreen(state, actions)
        return
    }
    val profile = HomePolicy.profile(state.settings)
    val child = profile.child
    val showNextWallpaper = state.settings.showWallpaper && profile.wallpaperUri == null
    val apps = remember(state.settings, state.apps) {
        HomePolicy.visibleApps(state.settings, state.apps)
    }
    val byPackage = remember(apps) { apps.associateBy { it.packageName } }
    val favorites = remember(state.settings, state.apps) {
        HomePolicy.homeAppPackages(state.settings, state.apps)
    }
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
    val continueScroll = rememberLazyListState()
    val jellyfinRecsScroll = rememberLazyListState()
    val seerrHomeScroll = rememberLazyListState()
    val channelScroll = rememberLazyListState()
    val homeListState = rememberLazyListState()
    val shortcutScope = rememberCoroutineScope()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var returnFocus by remember { mutableStateOf("") }
    var hadPanel by remember { mutableStateOf(false) }
    var initialHomeFocusPending by remember { mutableStateOf(true) }
    var homePlaced by remember { mutableStateOf(false) }
    var activeRowKey by remember { mutableStateOf("your_apps") }
    LaunchedEffect(activeRowKey) {
        if (activeRowKey != "continue_watching" && activeRowKey != "jellyfin_recs" && activeRowKey != "seerr_trending") onContinueFocus(null)
    }
    LaunchedEffect(homeListState.firstVisibleItemIndex, homeListState.firstVisibleItemScrollOffset) {
        onHeroMetaVisible(homeListState.firstVisibleItemIndex == 0 && homeListState.firstVisibleItemScrollOffset < 40)
    }
    var focusedIndexInRow by remember { mutableIntStateOf(0) }
    var lastBackPressMs by remember { mutableStateOf(0L) }
    var lastHomeShortcutAtMs by remember { mutableStateOf(0L) }
    var resumeToken by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeToken++
                onUserActivity()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var prevWindowFocused by remember { mutableStateOf(windowFocused) }
    LaunchedEffect(windowFocused) {
        if (windowFocused && !prevWindowFocused) {
            resumeToken++
            onUserActivity()
        }
        prevWindowFocused = windowFocused
    }
    // Home receives focus only after its panels and overlays have closed.
    val backgroundEnabled = panel == null && !panelVisibility.currentState && !panelVisibility.targetState
    val homeSemantics = if (backgroundEnabled) Modifier else Modifier.clearAndSetSemantics {}
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    fun homeFocus(
        id: String,
        startBoundary: Boolean = false,
        endBoundary: Boolean = false,
        rowKey: String? = null,
        itemIndex: Int = 0,
    ): Modifier = Modifier
        .focusProperties {
            canFocus = backgroundEnabled
            start = if (startBoundary) FocusRequester.Cancel else FocusRequester.Default
            end = if (endBoundary) FocusRequester.Cancel else FocusRequester.Default
        }
        .focusRequester(requesters.getOrPut(id) { FocusRequester() })
        .onFocusChanged {
            if (it.isFocused) {
                initialHomeFocusPending = false
                if (rowKey != null) {
                    activeRowKey = rowKey
                    focusedIndexInRow = itemIndex
                }
                if (backgroundEnabled && !hadPanel) returnFocus = id
            }
        }
    var moving by remember(profile.id, state.profileSession.generation) { mutableStateOf<String?>(null) }
    var moveOrder by remember(profile.id, state.profileSession.generation) { mutableStateOf<List<String>>(emptyList()) }
    val movePress = remember(profile.id, state.profileSession.generation) { RemotePress() }
    val appOrder = if (moving != null) moveOrder else favorites
    val displayedApps = remember(appOrder, byPackage) { appOrder.mapNotNull(byPackage::get) }
    val lastTopAction = when {
        showNextWallpaper -> "wallpaper"
        !child && state.settings.showSettings -> "settings"
        !child && state.settings.showHomeAssistant && state.haConfiguration.configured -> "home-assistant"
        else -> "profile"
    }
    LaunchedEffect(moving, windowFocused, byPackage.keys) {
        movePress.cancel()
        if (moving != null && moving !in byPackage) moving = null
    }
    DisposableEffect(movePress) { onDispose { movePress.cancel() } }
    SideEffect {
        val valid = displayedApps.map { "app:" + it.packageName }.toSet() +
            state.continueItems.map { "show:" + it.id } +
            smartFeed.map { "feed:" + it.id } +
            state.previewChannels.flatMap { ch -> ch.items.map { "channel:${ch.id}:${it.id}" } } +
            setOf("home-assistant", "settings", "wallpaper", "all-apps")
        requesters.keys.retainAll(valid)
    }
    fun openPanel(destination: HomePanel) {
        moving = null
        movePress.cancel()
        if (destination is HomePanel.Pin) actions.clearProfileError()
        hadPanel = true
        panel = destination
    }
    fun openSettings() {
        val unified = onOpenUnifiedSettings
        if (unified != null) {
            unified()
            return
        }
        settingsPage = SettingsPage.Root
        openPanel(HomePanel.Settings)
        panelVisibility.targetState = true
    }
    fun closePanel() {
        panelVisibility.targetState = false
        panel = null
    }
    fun focusEntry(): Boolean {
        val visibleAppKeys = appsScroll.layoutInfo.visibleItemsInfo.mapNotNull { info ->
            displayedApps.getOrNull(info.index)?.let { "app:" + it.packageName }
        }
        val candidates = buildList {
            if (returnFocus.isNotBlank()) add(returnFocus)
            addAll(visibleAppKeys)
            add("all-apps")
            addAll(displayedApps.map { "app:" + it.packageName })
            addAll(state.continueItems.take(5).map { "show:" + it.id })
            if (smartFeed.isNotEmpty()) add("feed:hero")
        }.distinct()
        for (key in candidates) {
            val req = requesters[key] ?: continue
            if (runCatching { req.requestFocus() }.isSuccess) return true
        }
        return false
    }
    LaunchedEffect(onBindFocusAction, displayedApps.size, smartFeed.size, state.continueItems.size) {
        onBindFocusAction?.invoke { focusEntry() }
    }
    LaunchedEffect(resumeToken, state.homeRequestVersion) {
        if ((resumeToken > 0 || state.homeRequestVersion > 0) && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel) {
            kotlinx.coroutines.delay(180L)
            if (System.currentTimeMillis() - lastHomeShortcutAtMs < 600L) return@LaunchedEffect
            withFrameNanos { }
            focusEntry()
        }
    }
    LaunchedEffect(initialHomeFocusPending, homePlaced, windowFocused, panel, backgroundEnabled, hadPanel, displayedApps.size, smartFeed.size) {
        if (initialHomeFocusPending && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel) {
            val target = displayedApps.firstOrNull()?.let { "app:" + it.packageName }
                ?: smartFeed.firstOrNull()?.let { "feed:" + it.id }
                ?: state.continueItems.firstOrNull()?.let { "show:" + it.id }
                ?: "all-apps"
            runCatching { requesters[target]?.requestFocus() }
        }
    }
    val fontScale = if (state.settings.largeText) 1.12f else 1f
    val messageStyle = homeMetadataStyle(fontScale)
    val homeText = if (panel == null && state.bridge.homeTextEnabled && state.bridge.paired &&
        state.bridge.connection == app.flick.tv.integration.BridgeConnection.Connected) {
        state.homeText.visibleFor(profile.id, child, state.profileSession.generation)?.text
    } else null

    LaunchedEffect(panel) {
        if (panel != null) {
            if (panel?.isOverlay() == false) retainedPanel = panel
            hadPanel = true
        }
        panelVisibility.targetState = panel != null && panel?.isOverlay() == false
    }
    LaunchedEffect(panel, windowFocused, panelVisibility.isIdle, panelVisibility.currentState, panelVisibility.targetState) {
        if (hadPanel && windowFocused && panelVisibility.isIdle && !panelVisibility.currentState && !panelVisibility.targetState && panel == null) {
            val appIndex = displayedApps.indexOfFirst { "app:" + it.packageName == returnFocus }
            val continueIndex = state.continueItems.indexOfFirst { "show:" + it.id == returnFocus }
            if (appIndex >= 0) appsScroll.scrollToItem(appIndex)
            if (continueIndex >= 0) continueScroll.scrollToItem(continueIndex)
            withFrameNanos { }
            val restored = runCatching {
                val requester = requesters[returnFocus] ?: return@runCatching false
                requester.requestFocus()
                true
            }.getOrDefault(false)
            if (!restored) {
                val fallback = displayedApps.firstOrNull()?.let { "app:" + it.packageName }
                    ?: smartFeed.firstOrNull()?.let { "feed:" + it.id }
                    ?: "all-apps"
                runCatching { requesters[fallback]?.requestFocus() }
            }
            hadPanel = false
            retainedPanel = null
        }
    }
    LaunchedEffect(moving, moveOrder) {
        val target = moving ?: return@LaunchedEffect
        val index = displayedApps.indexOfFirst { it.packageName == target }
        if (index >= 0) {
            appsScroll.scrollToItem(index)
            withFrameNanos { }
            runCatching { requesters["app:" + target]?.requestFocus() }
        }
    }
    LaunchedEffect(state.settings.activeProfileId, child) {
        closePanel()
        moving = null
    }
    LaunchedEffect(state.backup.preview) {
        if (state.backup.preview == app.flick.tv.backup.BackupPreview.Restore) openPanel(HomePanel.Backup)
    }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            lastHomeShortcutAtMs = System.currentTimeMillis()
            if (panel is HomePanel.Pin) actions.cancelProfileSelection()
            closePanel()
            moving = null
            onUserActivity()
            runCatching { homeListState.scrollToItem(0) }
            runCatching { appsScroll.scrollToItem(0) }
            kotlinx.coroutines.delay(220L)
            withFrameNanos { }
            val firstAppKey = displayedApps.firstOrNull()?.let { "app:" + it.packageName } ?: "all-apps"
            activeRowKey = "your_apps"
            focusedIndexInRow = 0
            returnFocus = firstAppKey
            runCatching { requesters[firstAppKey]?.requestFocus() }
        }
    }
    LaunchedEffect(state.homeRequestVersion) {
        if (state.homeRequestVersion > 0) {
            if (panel is HomePanel.Pin) actions.cancelProfileSelection()
            closePanel()
            moving = null
        }
    }
    // Single Back closes panels/moves; double Back jumps to row start, or starts screensaver at row start.
    BackHandler {
        onUserActivity()
        if (panel != null) {
            closePanel()
            moving = null
            lastBackPressMs = 0L
            return@BackHandler
        }
        if (moving != null) {
            moving = null
            lastBackPressMs = 0L
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 650L) {
            lastBackPressMs = 0L
            if (focusedIndexInRow > 0) {
                val targetKey = when (activeRowKey) {
                    "smart_feed" -> "feed:hero".takeIf { smartFeed.isNotEmpty() }
                    "your_apps" -> displayedApps.firstOrNull()?.let { "app:" + it.packageName }
                    "continue_watching" -> state.continueItems.firstOrNull()?.let { "show:" + it.id }
                    "channels" -> state.previewChannels.firstOrNull()?.let { ch ->
                        ch.items.firstOrNull()?.let { "channel:${ch.id}:${it.id}" }
                    }
                    else -> displayedApps.firstOrNull()?.let { "app:" + it.packageName }
                }
                val rowScroll = when (activeRowKey) {
                    "smart_feed" -> feedScroll
                    "your_apps" -> appsScroll
                    "continue_watching" -> continueScroll
                    "channels" -> channelScroll
                    else -> appsScroll
                }
                shortcutScope.launch {
                    runCatching { rowScroll.animateScrollToItem(0) }
                    withFrameNanos { }
                    focusedIndexInRow = 0
                    if (targetKey != null) runCatching { requesters[targetKey]?.requestFocus() }
                }
            } else {
                onStartScreensaver()
            }
        } else {
            lastBackPressMs = now
        }
    }

    Box(Modifier.fillMaxSize().navigationFeedback()
        .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown) onUserActivity()
            if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SETTINGS) {
                if (panel?.isOverlay() == true) return@onPreviewKeyEvent true
                if (event.type == KeyEventType.KeyDown && !child) openSettings()
                return@onPreviewKeyEvent true
            }
            val packageName = moving ?: return@onPreviewKeyEvent false
            if (panel != null || !backgroundEnabled) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown && event.key in listOf(Key.DirectionLeft, Key.DirectionRight)) {
                val visualDelta = if (event.key == Key.DirectionLeft) -1 else 1
                val orderDelta = if (layoutDirection == LayoutDirection.Rtl) -visualDelta else visualDelta
                moveOrder = HomePolicy.moveFavorite(moveOrder, byPackage.keys, packageName,
                    orderDelta)
                true
            } else if (event.key in listOf(Key.DirectionUp, Key.DirectionDown)) {
                true
            } else if (event.nativeKeyEvent.keyCode in listOf(
                    android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A,
                    android.view.KeyEvent.KEYCODE_BUTTON_SELECT)) {
                val key = event.nativeKeyEvent
                when (event.type) {
                    KeyEventType.KeyDown -> movePress.down(key.keyCode, key.repeatCount)
                    KeyEventType.KeyUp -> if (movePress.up(key.keyCode, key.isCanceled) == RemotePress.Release.Click) {
                        actions.reorderApps(profile.id, moveOrder.filter(byPackage::containsKey))
                        moving = null
                    }
                }
                true
            } else false
        }) {
        key(profile.id) {
            // Live rotating 4K wallpaper is rendered edge-to-edge behind all tabs in MainActivity.
        }
        val orderedRows = remember(rowOrder, hiddenRows) {
            rowOrder.filter { it !in hiddenRows }.distinct().ifEmpty { listOf("your_apps") }
        }
        val rowStartPad = TvLayout.SafeHorizontal + TvLayout.HomeRowPadding
        LazyColumn(
            state = homeListState,
            modifier = Modifier.fillMaxSize()
                .onPlaced { homePlaced = true }
                .then(homeSemantics),
            contentPadding = PaddingValues(top = topSpacerDp.coerceIn(48, 340).dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!homeText.isNullOrBlank()) {
                item(key = "home-banner-text") {
                    Text(
                        homeText,
                        style = messageStyle,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier.padding(horizontal = rowStartPad),
                    )
                }
            }
            if (moving != null) {
                item(key = "moving-hint") {
                    Text(
                        "Use Left or Right to move. OK saves. Back cancels.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier.padding(horizontal = rowStartPad),
                    )
                }
            }
            orderedRows.forEach { rowKey ->
                val isRowActive = activeRowKey == rowKey
                val rowStyle = resolveRowVisualStyle(
                    isActive = isRowActive,
                    isIdle = isIdle,
                    compactTiles = state.settings.compactTiles,
                    fontScale = fontScale,
                )
                val headerWeight = if (isRowActive && !isIdle) FontWeight.SemiBold else FontWeight.Medium
                when (rowKey) {
                    "smart_feed" -> if (!child && smartFeed.isNotEmpty()) {
                        item(key = "smart-feed") {
                            val feedTargetAlpha = when {
                                activeRowKey == "your_apps" -> 0.06f
                                activeRowKey == "smart_feed" && !isIdle -> 1f
                                isIdle -> 0.25f
                                else -> 0.65f
                            }
                            val al by animateFloatAsState(feedTargetAlpha, tween(220), label = "feedAlpha")
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .graphicsLayer { alpha = al }
                                    .onFocusChanged { if (it.hasFocus) activeRowKey = "smart_feed" },
                            ) {
                                Text(
                                    "Smart feed",
                                    fontSize = (15 * fontScale).sp,
                                    color = Color.White.copy(alpha = .90f),
                                    modifier = Modifier.padding(horizontal = rowStartPad),
                                )
                                SmartFeedHeroRow(
                                    cards = smartFeed,
                                    rotateSeconds = smartFeedRotateSeconds,
                                    inlineQrEnabled = smartFeedInlineQr,
                                    enabled = backgroundEnabled,
                                    rowFocused = isRowActive && !isIdle,
                                    bodyModifier = { _ ->
                                        homeFocus("feed:hero", startBoundary = true, rowKey = "smart_feed", itemIndex = 0)
                                    },
                                    onPrimaryClick = onSmartFeedClick,
                                    onLongPressQr = onSmartFeedLongPressQr,
                                    onQuickAction = onSmartFeedQuickAction,
                                )
                            }
                        }
                    }
                    "your_apps" -> item(key = "apps-dock") {
                        val anim = rememberAnimatedRowVisuals(rowKey, rowStyle)
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .graphicsLayer { alpha = anim.alpha }
                                .padding(vertical = anim.rowVPad)
                                .onFocusChanged { if (it.hasFocus) activeRowKey = "your_apps" },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = rowStartPad, end = TvLayout.SafeHorizontal),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Your apps",
                                    fontSize = anim.headerSizeSp.sp,
                                    fontWeight = headerWeight,
                                    color = Color.White.copy(alpha = anim.headerAlpha),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (!child && state.settings.showHomeAssistant && state.haConfiguration.configured) TvAction(
                                        label = "Home Assistant", icon = FlickIcons.HomeAssistant,
                                        enabled = backgroundEnabled,
                                        modifier = homeFocus("home-assistant", endBoundary = lastTopAction == "home-assistant"),
                                        onClick = { openPanel(HomePanel.HomeAssistantControls) },
                                    )
                                }
                            }
                            LazyRow(
                                state = appsScroll,
                                modifier = Modifier.fillMaxWidth().horizontalFadingEdges(appsScroll, startFade = 56.dp, endFade = 40.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(start = rowStartPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
                            ) {
                                itemsIndexed(displayedApps, key = { _, app -> app.packageName }) { index, app ->
                                    AppCard(
                                        app,
                                        enabled = backgroundEnabled,
                                        tileWidth = anim.appWidth,
                                        focusedScale = rowStyle.cardFocusedScale,
                                        showFocusedLabel = isRowActive && !isIdle,
                                        modifier = homeFocus(
                                            "app:" + app.packageName,
                                            startBoundary = index == 0,
                                            endBoundary = child && index == displayedApps.lastIndex,
                                            rowKey = "your_apps",
                                            itemIndex = index,
                                        ),
                                        compact = state.settings.compactTiles,
                                        moving = moving == app.packageName,
                                        onClick = {
                                            if (moving != null) {
                                                actions.reorderApps(profile.id, moveOrder)
                                                moving = null
                                            } else actions.launchApp(app)
                                        },
                                        onLongClick = { openPanel(HomePanel.AppOptions(app)) },
                                    )
                                }
                                if (!child) item(key = "all-apps") {
                                    TvFocusSurface(
                                        onClick = { openPanel(HomePanel.AllApps) },
                                        enabled = backgroundEnabled,
                                        focusedScale = rowStyle.cardFocusedScale,
                                        focusedBorderColor = Color.White,
                                        focusedBorderWidth = 2.5.dp,
                                        focusedGlowColor = Color(0x6638BDF8),
                                        focusedGlowElevation = 14.dp,
                                        modifier = homeFocus("all-apps", startBoundary = displayedApps.isEmpty(), endBoundary = true)
                                            .width(anim.appWidth).aspectRatio(16f / 9f),
                                    ) {
                                        Column(
                                            Modifier.align(Alignment.Center),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(Icons.Default.Apps, "All apps", Modifier.size(28.dp))
                                            Text(stringResource(R.string.ui_all_apps), fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                            if (state.loading && apps.isEmpty()) Text(stringResource(R.string.ui_loading_apps), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = rowStartPad))
                            if (!state.loading && child && displayedApps.isEmpty()) Text(stringResource(R.string.ui_no_allowed_apps), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = rowStartPad))
                        }
                    }
                    "continue_watching" -> if (!child && state.settings.showContinue && state.continueItems.isNotEmpty()) {
                        item(key = "continue-watching") {
                            val anim = rememberAnimatedRowVisuals(rowKey, rowStyle)
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .graphicsLayer { alpha = anim.alpha }
                                    .padding(vertical = anim.rowVPad)
                                    .onFocusChanged { if (it.hasFocus) activeRowKey = "continue_watching" },
                            ) {
                                Text(
                                    "Continue watching",
                                    fontSize = anim.headerSizeSp.sp,
                                    fontWeight = headerWeight,
                                    color = Color.White.copy(alpha = anim.headerAlpha),
                                    modifier = Modifier.padding(horizontal = rowStartPad),
                                )
                                LazyRow(
                                    state = continueScroll,
                                    modifier = Modifier.fillMaxWidth().horizontalFadingEdges(continueScroll, startFade = 56.dp, endFade = 40.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    contentPadding = PaddingValues(start = rowStartPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
                                ) {
                                    itemsIndexed(state.continueItems, key = { _, item -> item.id }) { index, item ->
                                        ContinueCard(
                                            item,
                                            enabled = backgroundEnabled,
                                            cardWidth = anim.mediaWidth,
                                            focusedScale = rowStyle.cardFocusedScale,
                                            modifier = homeFocus(
                                                "show:" + item.id,
                                                startBoundary = index == 0,
                                                endBoundary = index == state.continueItems.lastIndex,
                                                rowKey = "continue_watching",
                                                itemIndex = index,
                                            ),
                                            onFocused = { backdrop -> onContinueFocus(backdrop) },
                                            onClick = { actions.openContinue(item) },
                                            onLongClick = { openPanel(HomePanel.ContinueOptions(item)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    "jellyfin_recs" -> if (!child && jellyfinRecs.isNotEmpty()) {
                        item(key = "jellyfin-recs") {
                            val anim = rememberAnimatedRowVisuals(rowKey, rowStyle)
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .graphicsLayer { alpha = anim.alpha }
                                    .padding(vertical = anim.rowVPad)
                                    .onFocusChanged { if (it.hasFocus) activeRowKey = "jellyfin_recs" },
                            ) {
                                Text(
                                    "For You · Jellyfin",
                                    fontSize = anim.headerSizeSp.sp,
                                    fontWeight = headerWeight,
                                    color = Color.White.copy(alpha = anim.headerAlpha),
                                    modifier = Modifier.padding(horizontal = rowStartPad),
                                )
                                JellyfinRecsRow(
                                    items = jellyfinRecs,
                                    scrollState = jellyfinRecsScroll,
                                    startPad = rowStartPad,
                                    enabled = backgroundEnabled,
                                    cardWidth = anim.mediaWidth,
                                    focusedScale = rowStyle.cardFocusedScale,
                                    itemModifier = { index, rec ->
                                        homeFocus(
                                            "jfrec:" + rec.id,
                                            startBoundary = index == 0,
                                            endBoundary = index == jellyfinRecs.lastIndex,
                                            rowKey = "jellyfin_recs",
                                            itemIndex = index,
                                        )
                                    },
                                    onFocused = { backdrop -> onContinueFocus(backdrop) },
                                    onClick = onJellyfinRecClick,
                                )
                            }
                        }
                        if (seerrTrending.isNotEmpty()) {
                            item(key = "seerr-trending") {
                                val seerrActive = activeRowKey == "seerr_trending"
                                val seerrStyle = resolveRowVisualStyle(
                                    isActive = seerrActive,
                                    isIdle = isIdle,
                                    compactTiles = state.settings.compactTiles,
                                )
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .graphicsLayer { alpha = seerrStyle.alpha }
                                        .padding(vertical = seerrStyle.verticalPaddingDp.dp)
                                        .onFocusChanged { if (it.hasFocus) activeRowKey = "seerr_trending" },
                                ) {
                                    Text(
                                        "Trending · Seerr",
                                        fontSize = seerrStyle.headerSizeSp.sp,
                                        fontWeight = if (seerrActive) FontWeight.SemiBold else FontWeight.Medium,
                                        color = Color.White.copy(alpha = seerrStyle.headerAlpha),
                                        modifier = Modifier.padding(horizontal = rowStartPad),
                                    )
                                    SeerrHomeRow(
                                        items = seerrTrending,
                                        scrollState = seerrHomeScroll,
                                        startPad = rowStartPad,
                                        enabled = backgroundEnabled,
                                        cardWidth = seerrStyle.mediaCardWidthDp.dp,
                                        focusedScale = seerrStyle.cardFocusedScale,
                                        itemModifier = { index, s ->
                                            homeFocus(
                                                "seerr:${s.mediaType}:${s.id}",
                                                startBoundary = index == 0,
                                                endBoundary = index == seerrTrending.lastIndex,
                                                rowKey = "seerr_trending",
                                                itemIndex = index,
                                            )
                                        },
                                        onFocused = { backdrop -> onContinueFocus(backdrop) },
                                        onClick = onSeerrItemClick,
                                    )
                                }
                            }
                        }
                    }
                    "channels" -> if (!child && state.settings.showContinue && state.previewChannels.isNotEmpty()) {
                        item(key = "primary-channel") {
                            val anim = rememberAnimatedRowVisuals(rowKey, rowStyle)
                            val channel = state.previewChannels.first()
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .graphicsLayer { alpha = anim.alpha }
                                    .padding(vertical = anim.rowVPad)
                                    .onFocusChanged { if (it.hasFocus) activeRowKey = "channels" },
                            ) {
                                Text(
                                    channel.displayName,
                                    fontSize = anim.headerSizeSp.sp,
                                    fontWeight = headerWeight,
                                    color = Color.White.copy(alpha = anim.headerAlpha),
                                    modifier = Modifier.padding(horizontal = rowStartPad),
                                )
                                LazyRow(
                                    state = channelScroll,
                                    modifier = Modifier.fillMaxWidth().horizontalFadingEdges(channelScroll, startFade = 56.dp, endFade = 40.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    contentPadding = PaddingValues(start = rowStartPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
                                ) {
                                    itemsIndexed(channel.items, key = { _, item -> "${channel.id}_${item.id}" }) { index, item ->
                                        ContinueCard(
                                            item,
                                            enabled = backgroundEnabled,
                                            cardWidth = anim.mediaWidth,
                                            focusedScale = rowStyle.cardFocusedScale,
                                            modifier = homeFocus(
                                                "channel:${channel.id}:${item.id}",
                                                startBoundary = index == 0,
                                                endBoundary = index == channel.items.lastIndex,
                                                rowKey = "channels",
                                                itemIndex = index,
                                            ),
                                            onClick = { actions.openContinue(item) },
                                            onLongClick = { openPanel(HomePanel.ContinueOptions(item)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }


        AnimatedVisibility(visibleState = panelVisibility, enter = slideInHorizontally(tween(200, easing = LinearOutSlowInEasing)) {
            if (layoutDirection == LayoutDirection.Rtl) -it else it
        }, exit = slideOutHorizontally(tween(160, easing = FastOutLinearInEasing)) {
            if (layoutDirection == LayoutDirection.Rtl) -it else it
        }, modifier = Modifier.align(Alignment.CenterEnd)
                .onPreviewKeyEvent { panel == null || panel?.isOverlay() == true }) {
            val displayed = panel?.takeUnless { it.isOverlay() } ?: retainedPanel
            if (displayed == HomePanel.Settings) NativeSettingsPanel(state, actions, page = settingsPage,
                onPageChange = { if (panel == displayed) settingsPage = it }, onClose = { if (panel == displayed) closePanel() },
                onWeather = { if (panel == displayed) openPanel(HomePanel.Weather) },
                onWallpaper = { if (panel == displayed) openPanel(HomePanel.Wallpaper) },
                onProfiles = { if (panel == displayed) openPanel(HomePanel.ManageProfiles) },
                onUpdates = { if (panel == displayed) openPanel(HomePanel.Updates) },
                onTheme = { if (panel == displayed) openPanel(HomePanel.Theme) },
                onBackup = { if (panel == displayed) openPanel(HomePanel.Backup) },
                onHomeAssistant = { if (panel == displayed) openPanel(HomePanel.HomeAssistantSetup) })
            else HomePanels(displayed, state, actions, onClose = { if (panel == displayed) closePanel() },
                onPanel = { if (panel == displayed) openPanel(it) })
        }
        panel?.takeIf { it.isOverlay() }?.let { overlay ->
            HomeOverlays(overlay, state, actions, allAppsScroll,
                isCurrent = { panel === overlay }, onClose = { if (panel === overlay) closePanel() },
                onAppOptionsBack = {
                    val menu = overlay as? HomePanel.AppOptions
                    if (menu != null) {
                        val destination = appOptionsBackDestination(panel, menu)
                        if (destination !== panel) {
                            if (destination == null) closePanel() else openPanel(destination)
                        }
                    }
                },
                onPanel = { destination ->
                    if (panel === overlay) openPanel(destination)
                },
                onMove = move@{ app ->
                    if (panel !== overlay) return@move
                    returnFocus = "app:" + app.packageName
                    moving = app.packageName
                    moveOrder = favorites.filter(byPackage::containsKey)
                    closePanel()
                },
                onRemoveContinue = remove@{
                    if (panel !== overlay) return@remove
                    val item = (overlay as? HomePanel.ContinueOptions)?.item
                    if (item != null) {
                        val index = state.continueItems.indexOfFirst { it.id == item.id }
                        val neighbor = state.continueItems.getOrNull(index + 1) ?: state.continueItems.getOrNull(index - 1)
                        returnFocus = neighbor?.let { "show:" + it.id } ?: displayedApps.firstOrNull()?.let { "app:" + it.packageName } ?: "all-apps"
                        actions.removeContinue(item)
                        closePanel()
                    }
                }, focusedApp = focusedAllApp, onFocusedApp = { focusedAllApp = it })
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

private data class AnimatedRowVisuals(
    val alpha: Float,
    val headerSizeSp: Float,
    val headerAlpha: Float,
    val appWidth: Dp,
    val mediaWidth: Dp,
    val rowVPad: Dp,
)

@Composable
private fun rememberAnimatedRowVisuals(rowKey: String, rowStyle: RowVisualStyle): AnimatedRowVisuals {
    val rowAlpha by animateFloatAsState(rowStyle.alpha, tween(220, easing = FastOutSlowInEasing), label = "rowAlpha_$rowKey")
    val headerSizeSp by animateFloatAsState(rowStyle.headerSizeSp, tween(220, easing = FastOutSlowInEasing), label = "rowHeadSize_$rowKey")
    val headerAlpha by animateFloatAsState(rowStyle.headerAlpha, tween(220, easing = FastOutSlowInEasing), label = "rowHeadAlpha_$rowKey")
    val appWidth by animateDpAsState(rowStyle.appTileWidthDp.dp, tween(220, easing = FastOutSlowInEasing), label = "appWidth_$rowKey")
    val mediaWidth by animateDpAsState(rowStyle.mediaCardWidthDp.dp, tween(220, easing = FastOutSlowInEasing), label = "mediaWidth_$rowKey")
    val rowVPad by animateDpAsState(rowStyle.verticalPaddingDp.dp, tween(220, easing = FastOutSlowInEasing), label = "rowVPad_$rowKey")
    return AnimatedRowVisuals(
        alpha = rowAlpha,
        headerSizeSp = headerSizeSp,
        headerAlpha = headerAlpha,
        appWidth = appWidth,
        mediaWidth = mediaWidth,
        rowVPad = rowVPad,
    )
}
