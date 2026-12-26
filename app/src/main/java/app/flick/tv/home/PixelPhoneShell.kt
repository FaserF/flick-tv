// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Intent
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.AgyCompanionHost; import app.flick.tv.AgyConditionalAlertPill; import app.flick.tv.AgyMinusOneCardHost
import app.flick.tv.EcosystemOverlay; import app.flick.tv.FlickApplication; import app.flick.tv.R; import app.flick.tv.apps.AppEntry
import app.flick.tv.cast.UniversalHandoffSheetHost; import app.flick.tv.homeassistant.HaControl
import app.flick.tv.phone.*
import app.flick.tv.weather.WeatherReading
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.components.MorphingPlayerSheetHost
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.motion.faserfGyroParallax
import de.faserf.designsystem.motion.rememberParallaxSensorState
import de.faserf.designsystem.motion.faserfSharedCardBounds
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.launcherux.VirtualApps
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.phone.ImmersiveMiniPlayer
import de.faserf.mediahub.phone.ImmersivePlayerOverlay
import de.faserf.pixelai.AppPredictionBridge
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction
import de.faserf.pixelai.PredictedApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Flagship Pixel 17 Pro+ Smartphone Launcher Shell:
 * - Zero-jank 120Hz state slicing (`collectAsStateWithLifecycle` + `snapshotFlow`)
 * - Floating Liquid-Glass `ImmersiveMiniPlayer` above Hotseat & QSB
 * - Drag-to-Dock support + visible editable dock during `editMode`
 * - Touch-native `PhoneSmartHomeSheet` Control Center
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixelPhoneShell(
    apps: List<AppEntry>,
    configStore: EcosystemConfigStore,
    playbackController: FaserfPlaybackController? = null,
    homeShortcutVersion: Int = 0,
    weather: WeatherReading? = null,
    homeControls: List<HaControl> = emptyList(),
    onToggleHomeControl: (HaControl) -> Unit = {},
    onOpenWallpaperPicker: (() -> Unit)? = null,
    onOpenHomeSettings: (() -> Unit)? = null,
    onBindBackdropProgressProvider: (() -> Float) -> Unit = {},
    onBindParallaxProvider: (() -> Float) -> Unit = {},
    onLaunchApp: (AppEntry) -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenCinemaItem: ((String) -> Unit)? = null,
    heroBrowse: HeroWallpaperController? = null,
) {
    val context = LocalContext.current; val view = LocalView.current; val density = LocalDensity.current
    val configuration = LocalConfiguration.current; val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current; val focusManager = LocalFocusManager.current
    val cfg by configStore.state.collectAsStateWithLifecycle()
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val phoneCfg by prefsStore.state.collectAsStateWithLifecycle()
    val workspaceStore = remember(context) { PhoneWorkspaceStore.get(context) }
    val workspace by workspaceStore.state.collectAsStateWithLifecycle()
    val badges by LauncherNotificationListenerService.badges.collectAsStateWithLifecycle()
    val glassTier = remember(context) { FaserfGlassTier.detect(context) }
    val ecosystem = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem }
    val emptyTuning = remember { kotlinx.coroutines.flow.MutableStateFlow(de.faserf.common.TuningConfig()) }
    val tuning by (ecosystem?.tuning?.state ?: emptyTuning).collectAsStateWithLifecycle()
    val hubSettingsLabel = stringResource(R.string.vapp_hub_settings_short)
    val displayApps = remember(apps, hubSettingsLabel) {
        apps.map { if (it.packageName == VirtualApps.LAUNCHER_PKG) it.copy(name = hubSettingsLabel) else it }
    }
    val viewportMetrics = rememberPhonePostureViewport(
        isTvHardware = DeviceModeHelper.isTvHardware(context), formFactorOverride = cfg.formFactorOverride,
    )
    val isBubble = viewportMetrics.isFloatingBubbleViewport
    val effectiveCols = if (phoneCfg.autoDpiGrid) viewportMetrics.recommendedColumns else phoneCfg.gridColumns
    val effectiveRows = if (phoneCfg.autoDpiGrid) viewportMetrics.recommendedRows else phoneCfg.gridRows
    val effectiveCompact = phoneCfg.compactMargins || tuning.uiCompact
    val effectivePhoneCfg = remember(phoneCfg, effectiveCols, effectiveRows, effectiveCompact) {
        phoneCfg.copy(gridColumns = effectiveCols, gridRows = effectiveRows, compactMargins = effectiveCompact)
    }
    LaunchedEffect(displayApps, effectiveCols, effectiveRows, phoneCfg.dockSlots, workspace.items.isEmpty()) {
        workspaceStore.syncGridLayout(displayApps, cfg, effectiveCols, effectiveRows, phoneCfg.dockSlots)
    }
    LaunchedEffect(displayApps.size) { if (displayApps.isNotEmpty()) PhoneAppSearchIndexer.indexApps(context, displayApps) }
    val appsByPkg = remember(displayApps) { buildPersonalPreferredMap(displayApps) }
    val appsByRef = remember(displayApps) { buildProfileEntryMap(displayApps) }
    val aiLabel = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Gemini" else "Hermes"
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }.coerceAtLeast(600f)
    val predBridge = remember(context) { AppPredictionBridge(context) }
    var predictedRaw by remember { mutableStateOf<List<PredictedApp>>(emptyList()) }
    var usageSuggested by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    DisposableEffect(predBridge) { onDispose { predBridge.release() } }
    LaunchedEffect(displayApps.size) {
        predBridge.fetchSuggestions("hotseat", 8, emptySet()) { predictedRaw = it }
        usageSuggested = PhoneUsageScorer.rankSuggested(context, displayApps, limit = 8)
    }
    val predictedApps = remember(predictedRaw, usageSuggested, appsByPkg, displayApps, badges, phoneCfg.pixelOnDeviceAiEnabled, cfg.haConfigured) {
        val ctx = if (phoneCfg.pixelOnDeviceAiEnabled) ContextualAppPredictor.rankApps(displayApps, predictedRaw.map { it.packageName }, badges, ContextualAppPredictor.readSignals(context, cfg.haConfigured), ContextualAppPredictor.loadHistory(context), phoneCfg.excludedPackages, 8) else emptyList()
        val merged = (ctx + predictedRaw.mapNotNull { appsByPkg[it.packageName] } + usageSuggested).distinctBy { it.packageName }
        if (merged.size >= 6) merged else (merged + PixelPhoneDefaults.resolveSuggested(displayApps, emptyList())).distinctBy { it.packageName } }
    val hasMinusOne = !cfg.appsOnlyMode
    val minusOneOffset = if (hasMinusOne) 1 else 0
    val homePagerIndex = (workspace.defaultHomePage + minusOneOffset).coerceIn(minusOneOffset, workspace.pageCount + minusOneOffset - 1)
    val totalPagerPages = workspace.pageCount + minusOneOffset
    val pagerState = rememberPagerState(initialPage = homePagerIndex, pageCount = { totalPagerPages })
    val (widgetHost, placeWidget) = rememberPhoneWidgetBinder(
        context = context, workspaceStore = workspaceStore, gridColumns = effectiveCols,
        gridRows = effectiveRows, currentPageIndex = { (pagerState.currentPage - minusOneOffset).coerceAtLeast(0) },
    )
    val drawerMotion = remember(scope) { PhoneDrawerMotion(scope) { screenHeightPx } }
    var searchQuery by remember { mutableStateOf("") }; var focusSearchTrigger by remember { mutableIntStateOf(0) }
    var playerExpanded by remember { mutableStateOf(false) }; var popupTarget by remember { mutableStateOf<PhonePopupTarget?>(null) }
    var openFolder by remember { mutableStateOf<PhoneOpenFolderTarget?>(null) }; var editMode by remember { mutableStateOf(false) }
    val showTwoPane = hasMinusOne && viewportMetrics.supportsTwoPaneDetail && pagerState.currentPage >= minusOneOffset && !editMode
    var resizingWidgetId by remember { mutableStateOf<String?>(null) }; var draggingTile by remember { mutableStateOf(false) }
    var showWidgetPicker by remember { mutableStateOf(false) }; var showSmartHomeSheet by remember { mutableStateOf(false) }; var showHomeMenu by remember { mutableStateOf(false) }
    var widgetFilterPkg by remember { mutableStateOf<String?>(null) }
    var showLockOptIn by remember { mutableStateOf(false) }; var oneHandPulledDown by remember { mutableStateOf(false) }
    var moveToPageTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var pendingScrollPagerPage by remember { mutableStateOf<Int?>(null) }
    var backProgress by remember { mutableFloatStateOf(0f) }; var dockRootRect by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(editMode) { if (!editMode) workspaceStore.update { PhoneWorkspaceOps.pruneEmptyTrailingPages(it) } }
    LaunchedEffect(totalPagerPages, pendingScrollPagerPage) {
        val target = pendingScrollPagerPage
        if (target != null && target in 0 until totalPagerPages) {
            pendingScrollPagerPage = null
            pagerState.animateScrollToPage(target)
        } else if (pagerState.currentPage >= totalPagerPages) {
            pagerState.scrollToPage((totalPagerPages - 1).coerceAtLeast(1))
        }
    }
    val reducedMotion = remember(context) { isReducedMotionEnabled(context) }
    val isInteracting by remember(drawerMotion, pagerState) {
        derivedStateOf { drawerMotion.isDragging || drawerMotion.currentFraction() > 0.02f || pagerState.isScrollInProgress }
    }
    val parallaxState = rememberParallaxSensorState(enabled = !reducedMotion && cfg.spatialDepthMode != "off" && !isInteracting && !editMode)
    val homeReturn = rememberHomeReturnSpring(reducedMotion = reducedMotion)
    val drawerSettledOpen = drawerMotion.isSettledOpen
    LaunchedEffect(drawerMotion) {
        snapshotFlow { drawerMotion.currentFraction() }.distinctUntilChanged()
            .collect { frac -> if (shouldClearSearchFocusOnClose(frac)) { focusManager.clearFocus(); keyboard?.hide() } }
    }
    val editScaleAnim by animateFloatAsState(if (editMode) 0.90f else 1f, FaserfMotion.spatialSnappy(), label = "phone_edit_scale")
    val reachOffsetPx by animateFloatAsState(if (phoneCfg.oneHandReachability && oneHandPulledDown) screenHeightPx * 0.36f else 0f, FaserfMotion.spatialStandard(), label = "phone_reachability_offset")
    val backdropLambda = remember(drawerMotion) { { maxOf(drawerMotion.currentFraction(), if (editMode || openFolder != null) 0.55f else 0f) } }
    LaunchedEffect(backdropLambda) { onBindBackdropProgressProvider(backdropLambda) }
    BindPhonePagerParallax(pagerState, totalPagerPages, onBindParallaxProvider)
    LaunchedEffect(displayApps, phoneCfg.iconShape, phoneCfg.themedIcons) {
        if (displayApps.isNotEmpty()) {
            PhoneIconCache.prewarmAll(context, displayApps, phoneCfg.iconShape, phoneCfg.themedIcons)
        }
    }
    HomeWallpaperZoomEffect(context, view, drawerMotion); app.flick.tv.phone.ObservePhoneLifecycleForRecents(drawerMotion)
    LaunchedEffect(phoneCfg.oneHandReachability) { if (!phoneCfg.oneHandReachability) oneHandPulledDown = false }
    val haEmptyFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<List<de.faserf.ecosystem.ha.HaLiveEntity>>(emptyList()) }
    val haEntities by (ecosystem?.haLiveRepo?.state?.map { it.entities }?.distinctUntilChanged() ?: haEmptyFlow)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val launchWithReveal: (AppEntry, Rect?) -> Unit = { entry, rect ->
        oneHandPulledDown = false
        if (entry.packageName.startsWith("virtual.")) onLaunchApp(entry)
        else if (!PhoneSystemActions.launchPackageWithReveal(context, view, rect, entry.packageName, entry.userSerial, entry.componentName)) onLaunchApp(entry)
    }
    val openInstantSearch: () -> Unit = { oneHandPulledDown = false; searchQuery = ""; drawerMotion.open(); focusSearchTrigger++ }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            popupTarget = null; openFolder = null; showWidgetPicker = false; showSmartHomeSheet = false
            showLockOptIn = false; editMode = false
            resizingWidgetId = null; playerExpanded = false; oneHandPulledDown = false; searchQuery = ""
            keyboard?.hide(); focusManager.clearFocus(); drawerMotion.close()
            if (pagerState.currentPage != homePagerIndex) pagerState.animateScrollToPage(homePagerIndex)
        }
    }
    val backTarget = resolvePhoneBackTarget(
        hasPopup = popupTarget != null, hasFolder = openFolder != null,
        hasSheet = showWidgetPicker || showLockOptIn || showSmartHomeSheet || showHomeMenu || playerExpanded || moveToPageTarget != null,
        isDrawerOpen = drawerSettledOpen, isEditOrResize = editMode || resizingWidgetId != null,
        currentPage = pagerState.currentPage, homePage = homePagerIndex,
    )
    val handleBack: () -> Unit = {
        if (oneHandPulledDown) oneHandPulledDown = false
        else when (backTarget) {
            PhoneBackTarget.POPUP -> popupTarget = null
            PhoneBackTarget.FOLDER -> openFolder = null
            PhoneBackTarget.SHEET -> { showWidgetPicker = false; showLockOptIn = false; showSmartHomeSheet = false; showHomeMenu = false; playerExpanded = false; moveToPageTarget = null }
            PhoneBackTarget.DRAWER_OR_SEARCH -> { searchQuery = ""; keyboard?.hide(); focusManager.clearFocus(); drawerMotion.close() }
            PhoneBackTarget.EDIT_OR_RESIZE -> { editMode = false; resizingWidgetId = null }
            PhoneBackTarget.NON_HOME_PAGE -> scope.launch { pagerState.animateScrollToPage(homePagerIndex, animationSpec = FaserfMotion.spatialStandard()) }
            PhoneBackTarget.NONE -> Unit
        }
    }
    PredictiveBackHandler(enabled = oneHandPulledDown || backTarget != PhoneBackTarget.NONE) { progressFlow ->
        try {
            var crossed = false
            progressFlow.collect { ev -> backProgress = ev.progress; if (!crossed && ev.progress > 0.35f) { crossed = true; PhoneHaptics.segmentTick(view); Android18PlatformCompat.requestHighRefreshSpringBurst(view) } }
            backProgress = 0f; handleBack()
        } catch (_: CancellationException) { backProgress = 0f }
    }
    val edgePx = with(density) { 20.dp.toPx() }
    // Keep only the system navigation gesture pill excluded so swiping up from Dock/QSB opens the Drawer.
    val bottomPx = maxOf(WindowInsets.navigationBars.getBottom(density).toFloat() + with(density) { 10.dp.toPx() }, with(density) { 28.dp.toPx() })
    val canStartHomeGesture = { !drawerMotion.isSettledOpen && !pagerState.isScrollInProgress && popupTarget == null && openFolder == null && !draggingTile && !editMode && !showWidgetPicker && !showSmartHomeSheet }
    val dockBlock: @Composable (Boolean) -> Unit = { isRail ->
        PhoneBottomDockAndQsb(
            dockSlots = workspace.dock, appsByPkg = appsByPkg, predictedApps = predictedApps, badges = badges,
            config = phoneCfg, aiLabel = aiLabel, verticalRail = isRail, editMode = editMode,
            reducedMotion = reducedMotion,
            onDockBoundsChanged = { dockRootRect = it }, appsByRef = appsByRef,
            onLaunchApp = launchWithReveal,
            onLongPressApp = { entry, rect -> oneHandPulledDown = false; popupTarget = PhonePopupTarget(entry, rect) },
            onOpenFolder = { folder, rect ->
                oneHandPulledDown = false
                openFolder = PhoneOpenFolderTarget.Dock(folder, workspace.dock.indexOf(folder).coerceAtLeast(0), rect)
            },
            onLaunchShortcut = { sc, rect -> oneHandPulledDown = false; PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
            onOpenInstantSearch = openInstantSearch,
            onOpenVoice = { oneHandPulledDown = false; GeminiAppBridge.launch(context, GeminiLaunchAction.VOICE) },
            onOpenQrOrLens = {
                oneHandPulledDown = false
                if (!GeminiAppBridge.launch(context, GeminiLaunchAction.CAMERA_LENS)) onOpenQrLogin()
            },
            onOpenAi = { oneHandPulledDown = false; DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
            onLongPressAi = { oneHandPulledDown = false; GeminiAppBridge.launch(context, GeminiLaunchAction.LIVE) },
            modifier = if (isRail) Modifier else Modifier
                .oneHandPullDownTrigger(phoneCfg.oneHandReachability, phoneCfg.gestureSensitivity) { oneHandPulledDown = !oneHandPulledDown }
                .bottomPillQuickSwitch(enabled = !editMode && !draggingTile, sensitivity = phoneCfg.gestureSensitivity) { fwd -> triggerDockQuickSwitch(context, view, dockRootRect, fwd) },
        )
    }

    PhoneMonetTheme(useDynamicColor = cfg.dynamicColorEnabled) {
        MorphingPlayerSheetHost(
            expanded = playerExpanded && playbackController != null,
            onExpandedChange = { playerExpanded = it },
            modifier = modifier.clipToBounds(),
            backdrop = {
                Box(
                    modifier = Modifier.fillMaxSize().phoneHomeGestures(
                        canStartGesture = canStartHomeGesture, scope = scope, edgeExclusionPx = edgePx, bottomExclusionPx = bottomPx, motion = drawerMotion,
                        onSwipeDown = {
                            when (phoneCfg.swipeDownAction) {
                                PhoneSwipeDownAction.NOTIFICATIONS -> PhoneSystemActions.expandNotificationsShade(context)
                                PhoneSwipeDownAction.QUICK_SETTINGS -> PhoneSystemActions.expandQuickSettingsShade(context)
                                PhoneSwipeDownAction.UNIVERSAL_SEARCH -> openInstantSearch()
                                PhoneSwipeDownAction.SMART_HOME -> showSmartHomeSheet = true
                            }
                        },
                        onTwoFingerSwipeDown = { PhoneSystemActions.expandQuickSettingsShade(context) },
                        onSwipeUpAndHoldRecents = { PhoneHaptics.gestureSnap(view); PhoneSystemActions.openRecents() },
                        onPinchIn = { PhoneHaptics.gestureSnap(view); Android18PlatformCompat.requestHighRefreshSpringBurst(view); editMode = true },
                        onDrawerDragStart = { Android18PlatformCompat.requestHighRefreshSpringBurst(view) },
                        canTriggerRecentsHold = { PhoneSystemActions.isAccessibilityEnabled() },
                        sensitivity = phoneCfg.gestureSensitivity,
                        allowSwipeDown = { pagerState.currentPage >= minusOneOffset && !pagerState.isScrollInProgress },
                    ),
                ) {
                    val minusOneProgressProvider: () -> Float = remember(pagerState, hasMinusOne) { { if (!hasMinusOne) 0f else (1f - (pagerState.currentPage + pagerState.currentPageOffsetFraction)).coerceIn(0f, 1f) } }
                    val minusOneScrimColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLowest
                    val showHomeChrome by remember(pagerState) { derivedStateOf { minusOneProgressProvider() < 0.99f } }
                    Box(Modifier.fillMaxSize().graphicsLayer { val p = minusOneProgressProvider(); alpha = if (p > 0.005f) p * 0.94f else 0f }.background(minusOneScrimColor))
                    if (oneHandPulledDown) Box(Modifier.fillMaxWidth().fillMaxHeight(0.36f).clickable { oneHandPulledDown = false })
                    val homeHPad = if (effectiveCompact || isBubble) 6.dp else 14.dp
                    val homeVPad = if (viewportMetrics.isLandscape || isBubble) 6.dp else 12.dp
                    Row(
                        modifier = Modifier.fillMaxSize().pixelHomeLayer(
                            motion = drawerMotion, screenHeightPx = screenHeightPx,
                            scaleProvider = {
                                val editBack = if (backTarget == PhoneBackTarget.EDIT_OR_RESIZE) backProgress * 0.06f else 0f
                                val pageBack = if (backTarget == PhoneBackTarget.NON_HOME_PAGE) backProgress * 0.04f else 0f
                                homeReturn.scale.value * editScaleAnim * (1f - editBack - pageBack)
                            },
                            reachOffsetPx = { reachOffsetPx }, alphaProvider = { homeReturn.alpha.value },
                        ).statusBarsPadding().displayCutoutPadding().navigationBarsPadding(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val showHomeChromeLocal = showHomeChrome
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            HorizontalPager(
                                state = pagerState,
                                userScrollEnabled = !draggingTile,
                                flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(
                                    state = pagerState,
                                    snapAnimationSpec = FaserfMotion.spatialStandard(),
                                ),
                                modifier = Modifier.fillMaxSize(),
                            ) { pageIdx ->
                                if (hasMinusOne && pageIdx == 0) {
                                    PixelPhoneMinusOneHost(
                                        context = context, scope = scope, ecosystem = ecosystem, cfg = cfg, viewportMetrics = viewportMetrics,
                                        playbackController = playbackController, haEntities = haEntities, onOpenCinemaItem = onOpenCinemaItem,
                                        onShowSmartHomeSheet = { showSmartHomeSheet = true }, weather = weather, onOpenHermes = onOpenHermes,
                                    )
                                } else {
                                    val wsPage = pageIdx - minusOneOffset
                                    Column(
                                        modifier = Modifier.fillMaxSize().faserfGyroParallax(parallaxState, depthScale = 0.85f).padding(horizontal = homeHPad, vertical = homeVPad),
                                        verticalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        val phoneHeader: @Composable () -> Unit = {
                                            PhoneAtAGlanceHeader(
                                                weather = weather, haConfigured = cfg.haConfigured, aiLabel = aiLabel,
                                                playbackController = playbackController, haEntities = haEntities,
                                                onExpandPlayer = { oneHandPulledDown = false; playerExpanded = true },
                                                onOpenAtAGlance = { oneHandPulledDown = false; showSmartHomeSheet = true },
                                                onOpenHermes = onOpenHermes,
                                                onOpenDiscover = { scope.launch { pagerState.animateScrollToPage(0) } },
                                                onOpenSetup = { oneHandPulledDown = false; onOpenQrLogin() },
                                                clockStyle = phoneCfg.clockStyle,
                                            )
                                        }
                                        if (heroBrowse != null) heroBrowse.PhoneHeader(!drawerSettledOpen && !editMode, phoneHeader) else phoneHeader()
                                        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp)) {
                                            PhoneWorkspaceGrid(
                                                pageIndex = wsPage, items = workspace.items, appsByPkg = appsByPkg, appsByRef = appsByRef, badges = badges,
                                                config = effectivePhoneCfg, widgetHost = widgetHost, resizingWidgetId = resizingWidgetId, viewportMetrics = viewportMetrics,
                                                onSetResizingWidget = { resizingWidgetId = it },
                                                onResizeWidget = { id, sx, sy -> workspaceStore.update { PhoneWorkspaceOps.resizeWidgetClamped(it, id, sx, sy, effectiveCols, effectiveRows) } },
                                                onRemoveItem = { id -> workspaceStore.update { PhoneWorkspaceOps.removeItem(it, id, pruneTrailing = !editMode) } },
                                                onMoveOrMerge = { id, p, x, y -> workspaceStore.update { PhoneWorkspaceOps.moveItemOrMergeFolder(it, id, p, x, y, effectiveCols, effectiveRows) } },
                                                onRequestPageShift = { delta, itemId ->
                                                    val targetWsPage = (wsPage + delta).coerceAtLeast(0)
                                                    workspaceStore.update { PhoneWorkspaceOps.moveItemToPage(it, itemId, targetWsPage, effectiveCols, effectiveRows, pruneTrailing = !editMode) }
                                                    pendingScrollPagerPage = targetWsPage + minusOneOffset
                                                },
                                                onDropToDock = { itemId, localDrop ->
                                                    val dockRect = dockRootRect ?: return@PhoneWorkspaceGrid false
                                                    val gridBottomThreshold = screenHeightPx - dockRect.height - 64f
                                                    if (localDrop.y >= gridBottomThreshold) {
                                                        val slotW = (dockRect.width / phoneCfg.dockSlots.coerceIn(4, 7)).coerceAtLeast(1f)
                                                        val slotIdx = (localDrop.x / slotW).toInt().coerceIn(0, phoneCfg.dockSlots - 1)
                                                        workspaceStore.update { PhoneWorkspaceOps.moveItemToDockSlot(it, itemId, slotIdx, maxDockSlots = phoneCfg.dockSlots) }
                                                        PhoneHaptics.confirm(view)
                                                        true
                                                    } else false
                                                },
                                                onLaunchApp = launchWithReveal,
                                                onLaunchShortcut = { sc, rect -> oneHandPulledDown = false; PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
                                                onLongPressApp = { entry, _, rect -> oneHandPulledDown = false; popupTarget = PhonePopupTarget(entry, rect) },
                                                onOpenFolder = { folder, rect -> oneHandPulledDown = false; openFolder = PhoneOpenFolderTarget.Grid(folder, rect) },
                                                onEmptyLongPress = { showHomeMenu = true },
                                                onEmptyDoubleTap = {
                                                    if (oneHandPulledDown) oneHandPulledDown = false else when (phoneCfg.doubleTapAction) {
                                                        PhoneDoubleTapAction.LOCK_SCREEN -> if (!PhoneSystemActions.tryLockScreen()) showLockOptIn = true
                                                        PhoneDoubleTapAction.HERMES_AI -> DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes)
                                                        PhoneDoubleTapAction.HA_QUICK_CONTROL -> showSmartHomeSheet = true
                                                        PhoneDoubleTapAction.NONE -> Unit
                                                    }
                                                },
                                                onDragStateChanged = { draggingTile = it },
                                            )
                                        }
                                        if (!isBubble) PhonePageIndicatorRow(
                                            pageCount = workspace.pageCount, defaultHomePage = workspace.defaultHomePage,
                                            currentPagerPage = pagerState.currentPage,
                                            onSelectPagerPage = { idx -> PhoneHaptics.tick(view); scope.launch { pagerState.animateScrollToPage(idx) } },
                                        )
                                        if (showHomeChromeLocal && !isBubble) {
                                            PhoneHomeFooterCluster(
                                                editMode = editMode, playbackController = playbackController, glassTier = glassTier,
                                                workspace = workspace, currentWorkspacePage = (pagerState.currentPage - minusOneOffset).coerceAtLeast(0),
                                                effectiveCols = effectiveCols, effectiveRows = effectiveRows, useSideDockRail = viewportMetrics.useSideDockRail,
                                                minusOneProgressProvider = minusOneProgressProvider,
                                                onExpandPlayer = { oneHandPulledDown = false; playerExpanded = true },
                                                onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx + minusOneOffset, animationSpec = FaserfMotion.spatialStandard()) } },
                                                onAddPage = { val n = workspace.pageCount; workspaceStore.update { PhoneWorkspaceOps.addPage(it) }; pendingScrollPagerPage = n + minusOneOffset },
                                                onMovePage = { from, to -> workspaceStore.update { PhoneWorkspaceOps.movePage(it, from, to) }; pendingScrollPagerPage = to + minusOneOffset },
                                                onSetDefaultHome = { idx -> workspaceStore.update { PhoneWorkspaceOps.setDefaultHomePage(it, idx) } },
                                                onDeletePage = { idx, move -> workspaceStore.update { PhoneWorkspaceOps.removePage(it, idx, effectiveCols, effectiveRows, move) } },
                                                onCompactPage = { val p = (pagerState.currentPage - minusOneOffset).coerceAtLeast(0); workspaceStore.update { PhoneWorkspaceOps.compactPage(it, p, effectiveCols, effectiveRows) } },
                                                onWallpapers = { editMode = false; onOpenWallpaperPicker?.invoke() ?: onOpenSettings() },
                                                onWidgets = { editMode = false; widgetFilterPkg = null; showWidgetPicker = true },
                                                onHomeSettings = { editMode = false; onOpenHomeSettings?.invoke() ?: onOpenSettings() },
                                                onDone = { editMode = false }, dockBlock = dockBlock,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (showTwoPane) {
                            Box(Modifier.weight(0.75f).fillMaxHeight()) {
                                PixelPhoneMinusOneHost(context, scope, ecosystem, cfg, viewportMetrics, playbackController, haEntities, onOpenCinemaItem, { showSmartHomeSheet = true }, weather, onOpenHermes)
                            }
                        }
                        if (viewportMetrics.useSideDockRail && !isBubble) dockBlock(true)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pixelDrawerScrim(drawerMotion)
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = phoneCfg.drawerOpacity)),
                    )
                    PhoneUniversalSearchDrawer(
                        apps = displayApps, suggestedApps = predictedApps, homeControls = homeControls, badges = badges, config = phoneCfg,
                        motion = drawerMotion, searchQuery = searchQuery, focusSearchTrigger = focusSearchTrigger,
                        reducedMotion = reducedMotion,
                        onSearchChange = { searchQuery = it },
                        onLaunchApp = { entry, rect -> searchQuery = ""; drawerMotion.close(); launchWithReveal(entry, rect) },
                        onLongPressApp = { entry, rect -> popupTarget = PhonePopupTarget(entry, rect) },
                        onToggleHaControl = onToggleHomeControl,
                        onAskAi = { _ -> searchQuery = ""; drawerMotion.close(); DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                        onClose = { searchQuery = ""; drawerMotion.close() },
                        pluginSearchProvider = ecosystem?.let { eco -> { q -> eco.pluginRuntime.searchAll(q) } },
                        onOpenPluginHit = ecosystem?.let { eco -> { hit -> searchQuery = ""; drawerMotion.close(); hit.deepLink?.takeIf { it.isNotBlank() }?.let { app.flick.tv.dispatchPluginDeepLink(context, eco, it) } } },
                        ecoCfg = cfg,
                        onOpenCinemaItem = onOpenCinemaItem,
                        onOpenMusicHub = onOpenMediaHub,
                        onDragAppToHome = { entry -> drawerMotion.close(); workspaceStore.update { s -> PhoneWorkspaceOps.addAppToHome(s, entry.packageName, effectiveCols, effectiveRows, (pagerState.currentPage - 1).coerceAtLeast(0), entry.userSerial) }; android.widget.Toast.makeText(context, "${entry.name} added to Home", android.widget.Toast.LENGTH_SHORT).show() },
                        modifier = Modifier.pixelDrawerSheet(drawerMotion, screenHeightPx, { backTarget == PhoneBackTarget.DRAWER_OR_SEARCH }, { backProgress }),
                    )
                    PhoneShellOverlays(
                        context = context, view = view, apps = displayApps, appsByPkg = appsByPkg, badges = badges, phoneCfg = effectivePhoneCfg,
                        workspace = workspace, currentWorkspacePage = (pagerState.currentPage - minusOneOffset).coerceAtLeast(0), popupTarget = popupTarget,
                        openFolder = openFolder, showWidgetPicker = showWidgetPicker, widgetFilterPkg = widgetFilterPkg, showLockOptIn = showLockOptIn,
                        prefsStore = prefsStore, workspaceStore = workspaceStore, onSetPopup = { popupTarget = it }, onSetFolder = { openFolder = it },
                        onOpenWidgetsForApp = { widgetFilterPkg = it; showWidgetPicker = true }, onDismissWidgetPicker = { showWidgetPicker = false },
                        onPickWidget = placeWidget, onOpenFullSettings = onOpenSettings, onDismissLockOptIn = { showLockOptIn = false },
                        onLaunchWithReveal = launchWithReveal, folderColumns = viewportMetrics.folderColumns, backTarget = backTarget, predictiveBackProgress = { backProgress },
                        appsByRef = appsByRef, onRequestMoveToPage = { id, page -> moveToPageTarget = id to page },
                    )
                    if (showHomeMenu) app.flick.tv.phone.PhoneHomeLongPressMenu(remember(heroBrowse) { app.flick.tv.wallpaper.BuiltInWallpapers.items.take(5).map { it.drawable } }, 0, { _ -> onOpenWallpaperPicker?.invoke() }, { onOpenWallpaperPicker?.invoke() ?: onOpenSettings() }, { widgetFilterPkg = null; showWidgetPicker = true }, { scope.launch { drawerMotion.open() } }, { onOpenHomeSettings?.invoke() ?: onOpenSettings() }, { showHomeMenu = false })
                    moveToPageTarget?.let { (itemId, curPage) ->
                        PhoneMoveToPageDialog(
                            pageCount = workspace.pageCount, currentItemPage = curPage, defaultHomePage = workspace.defaultHomePage,
                            onSelectPage = { p -> workspaceStore.update { PhoneWorkspaceOps.moveItemToPage(it, itemId, p, effectiveCols, effectiveRows) }; pendingScrollPagerPage = p + 1 },
                            onDismiss = { moveToPageTarget = null },
                        )
                    }
                    de.faserf.designsystem.motion.SharedContainerMorphHost(
                        visible = showSmartHomeSheet,
                        predictiveBackProgress = { if (backTarget == PhoneBackTarget.SHEET) backProgress else 0f },
                        maxScrimAlpha = 0.45f,
                    ) {
                        PhoneSmartHomeSheet(cfg, haEntities, { e -> scope.launch { ecosystem?.haLiveRepo?.toggle(e.entityId) } }, { ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) }, onOpenHermes, onOpenMediaHub, { showSmartHomeSheet = false })
                    }
                    if (ecosystem != null) {
                        val navBarDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
                        val dockMeasuredDp = with(density) { (dockRootRect?.height ?: 0f).toDp() }
                        val buddyBottomClearance = maxOf(180.dp, dockMeasuredDp + navBarDp + 16.dp)
                        app.flick.tv.cast.HandoffOverlayCluster(ecosystem.universalHandoff, { b -> ecosystem.openSurfaceById(b.appId) })
                        AgyCompanionHost(
                            ecosystem = ecosystem,
                            ecoCfg = cfg,
                            isTv = false,
                            cinemaPlaying = false,
                            weatherCondition = weather?.condition?.label,
                            bottomClearanceDp = buddyBottomClearance,
                            onOpenAi = { DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                            onOpenSmartHome = { showSmartHomeSheet = true },
                            onOpenSettings = onOpenSettings,
                            onDisableCompanion = { ecosystem.configStore.update { it.copy(agyGlobalCompanionEnabled = false) } },
                            onOpenAgents = { ecosystem.openOverlay(EcosystemOverlay.Agents()) },
                        )
                    }
                }
            },
            sheet = { if (playbackController != null) ImmersivePlayerOverlay(playbackController, glassTier, onCollapse = { playerExpanded = false }) },
        )
    }
}
