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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.flick.tv.AgyCompanionHost
import app.flick.tv.AgyConditionalAlertPill
import app.flick.tv.AgyMinusOneCardHost
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.apps.AppEntry
import app.flick.tv.cast.UniversalHandoffSheetHost
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.phone.PhoneAtAGlanceHeader
import app.flick.tv.phone.PhoneBackTarget
import app.flick.tv.phone.PhoneBottomDockAndQsb
import app.flick.tv.phone.PhoneDoubleTapAction
import app.flick.tv.phone.PhoneDrawerMotion
import app.flick.tv.phone.PhoneHaptics
import app.flick.tv.phone.PhoneHomeEditBar
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneMinusOneDashboard
import app.flick.tv.phone.PhoneMonetTheme
import app.flick.tv.phone.PhoneOpenFolderTarget
import app.flick.tv.phone.PhonePopupTarget
import app.flick.tv.phone.PhoneShellOverlays
import app.flick.tv.phone.PhoneShortcuts
import app.flick.tv.phone.PhoneSwipeDownAction
import app.flick.tv.phone.PhoneSystemActions
import app.flick.tv.phone.PhoneUniversalSearchDrawer
import app.flick.tv.phone.PhoneWorkspaceGrid
import app.flick.tv.phone.PhoneWorkspaceOps
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.phone.oneHandPullDownTrigger
import app.flick.tv.phone.phoneHomeGestures
import app.flick.tv.phone.rememberPhoneWidgetBinder
import app.flick.tv.phone.resolvePhoneBackTarget
import app.flick.tv.weather.WeatherReading
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.adaptive.rememberAdaptiveViewportMetrics
import de.faserf.designsystem.components.MorphingPlayerSheetHost
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.phone.ImmersivePlayerOverlay
import de.faserf.pixelai.AppPredictionBridge
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction
import de.faserf.pixelai.PredictedApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Clean Pixel 17 Pro+ Smartphone Launcher Shell with adaptive DPI grids,
 * one-handed reachability pull-down, landscape side-dock rail, and origin-Rect morphing.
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
    onBackdropProgressChange: (Float) -> Unit = {},
    onLaunchApp: (AppEntry) -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val cfg by configStore.state.collectAsState()
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val phoneCfg by prefsStore.state.collectAsState()
    val workspaceStore = remember(context) { PhoneWorkspaceStore.get(context) }
    val workspace by workspaceStore.state.collectAsState()
    val badges by LauncherNotificationListenerService.badges.collectAsState()
    val glassTier = remember(context) { FaserfGlassTier.detect(context) }
    val ecosystem = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem }
    val viewportMetrics = rememberAdaptiveViewportMetrics(
        isTvHardware = DeviceModeHelper.isTvHardware(context),
        formFactorOverride = cfg.formFactorOverride,
    )
    val effectiveCols = if (phoneCfg.autoDpiGrid) viewportMetrics.recommendedColumns else phoneCfg.gridColumns
    val effectiveRows = if (phoneCfg.autoDpiGrid) viewportMetrics.recommendedRows else phoneCfg.gridRows
    val effectivePhoneCfg = remember(phoneCfg, effectiveCols, effectiveRows) {
        phoneCfg.copy(gridColumns = effectiveCols, gridRows = effectiveRows)
    }
    LaunchedEffect(apps, effectiveCols, effectiveRows) { workspaceStore.ensureMigrated(apps, cfg, effectiveCols, effectiveRows) }

    val appsByPkg = remember(apps) { apps.associateBy { it.packageName } }
    val aiLabel = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Gemini" else "Hermes"
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }.coerceAtLeast(600f)

    val predBridge = remember(context) { AppPredictionBridge(context) }
    var predictedRaw by remember { mutableStateOf<List<PredictedApp>>(emptyList()) }
    DisposableEffect(predBridge) { onDispose { predBridge.release() } }
    LaunchedEffect(apps.size) { predBridge.fetchSuggestions("hotseat", 8, emptySet()) { predictedRaw = it } }
    val predictedApps = remember(predictedRaw, appsByPkg, apps) {
        val fromPred = predictedRaw.mapNotNull { appsByPkg[it.packageName] }
        if (fromPred.size >= 4) fromPred else (fromPred + PixelPhoneDefaults.resolveSuggested(apps, emptyList())).distinctBy { it.packageName }
    }

    val totalPagerPages = workspace.pageCount + 1
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { totalPagerPages })
    val (widgetHost, placeWidget) = rememberPhoneWidgetBinder(
        context = context,
        workspaceStore = workspaceStore,
        gridColumns = effectiveCols,
        gridRows = effectiveRows,
        currentPageIndex = { (pagerState.currentPage - 1).coerceAtLeast(0) },
    )
    val drawerMotion = remember(scope) { PhoneDrawerMotion(scope) { screenHeightPx } }
    var searchQuery by remember { mutableStateOf("") }
    var focusSearchTrigger by remember { mutableIntStateOf(0) }
    var playerExpanded by remember { mutableStateOf(false) }
    var popupTarget by remember { mutableStateOf<PhonePopupTarget?>(null) }
    var openFolder by remember { mutableStateOf<PhoneOpenFolderTarget?>(null) }
    var editMode by remember { mutableStateOf(false) }
    var resizingWidgetId by remember { mutableStateOf<String?>(null) }
    var draggingTile by remember { mutableStateOf(false) }
    var showWidgetPicker by remember { mutableStateOf(false) }
    var widgetFilterPkg by remember { mutableStateOf<String?>(null) }
    var showPhoneSettings by remember { mutableStateOf(false) }
    var showLockOptIn by remember { mutableStateOf(false) }
    var oneHandPulledDown by remember { mutableStateOf(false) }
    var backProgress by remember { mutableFloatStateOf(0f) }

    val drawerOpen by remember { derivedStateOf { drawerMotion.currentFraction() > 0.08f } }
    val backdropProg by remember { derivedStateOf { maxOf(drawerMotion.currentFraction(), if (editMode || openFolder != null) 0.55f else 0f) } }
    val editScaleAnim by animateFloatAsState(if (editMode) 0.88f else 1f, FaserfMotion.spatialSnappy(), label = "phone_edit_scale")
    val reachOffsetPx by animateFloatAsState(
        targetValue = if (phoneCfg.oneHandReachability && oneHandPulledDown) screenHeightPx * 0.36f else 0f,
        animationSpec = FaserfMotion.spatialStandard(),
        label = "phone_reachability_offset",
    )
    LaunchedEffect(backdropProg) { onBackdropProgressChange(backdropProg) }
    LaunchedEffect(phoneCfg.oneHandReachability) { if (!phoneCfg.oneHandReachability) oneHandPulledDown = false }

    val launchWithReveal: (AppEntry, Rect?) -> Unit = { entry, rect ->
        oneHandPulledDown = false
        if (entry.packageName.startsWith("virtual.")) onLaunchApp(entry)
        else if (!PhoneSystemActions.launchPackageWithReveal(context, view, rect, entry.packageName)) onLaunchApp(entry)
    }
    val openInstantSearch: () -> Unit = {
        oneHandPulledDown = false
        searchQuery = ""; drawerMotion.open(); focusSearchTrigger++
    }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            popupTarget = null; openFolder = null; showWidgetPicker = false
            showPhoneSettings = false; showLockOptIn = false; editMode = false
            resizingWidgetId = null; playerExpanded = false; oneHandPulledDown = false; searchQuery = ""
            keyboard?.hide(); focusManager.clearFocus(); drawerMotion.close()
            if (pagerState.currentPage != 1) pagerState.animateScrollToPage(1)
        }
    }

    val backTarget = resolvePhoneBackTarget(
        hasPopup = popupTarget != null,
        hasFolder = openFolder != null,
        hasSheet = showWidgetPicker || showPhoneSettings || showLockOptIn || playerExpanded,
        isDrawerOpen = drawerOpen,
        isEditOrResize = editMode || resizingWidgetId != null,
        currentPage = pagerState.currentPage,
        homePage = 1,
    )
    PredictiveBackHandler(enabled = oneHandPulledDown || backTarget != PhoneBackTarget.NONE) { progressFlow ->
        try {
            progressFlow.collect { ev -> backProgress = ev.progress }
            backProgress = 0f
            if (oneHandPulledDown) {
                oneHandPulledDown = false
                return@PredictiveBackHandler
            }
            when (backTarget) {
                PhoneBackTarget.POPUP -> popupTarget = null
                PhoneBackTarget.FOLDER -> openFolder = null
                PhoneBackTarget.SHEET -> { showWidgetPicker = false; showPhoneSettings = false; showLockOptIn = false; playerExpanded = false }
                PhoneBackTarget.DRAWER_OR_SEARCH -> { searchQuery = ""; keyboard?.hide(); focusManager.clearFocus(); drawerMotion.close() }
                PhoneBackTarget.EDIT_OR_RESIZE -> { editMode = false; resizingWidgetId = null }
                PhoneBackTarget.NON_HOME_PAGE -> scope.launch { pagerState.animateScrollToPage(1) }
                PhoneBackTarget.NONE -> Unit
            }
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    val edgePx = with(density) { 28.dp.toPx() }
    val bottomPx = maxOf(WindowInsets.navigationBars.getBottom(density).toFloat() + with(density) { 28.dp.toPx() }, with(density) { 54.dp.toPx() })
    val homeGesturesActive = !drawerOpen && popupTarget == null && openFolder == null && !draggingTile && !editMode && !showWidgetPicker && !showPhoneSettings

    val dockBlock: @Composable (Boolean) -> Unit = { isRail ->
        PhoneBottomDockAndQsb(
            dockSlots = workspace.dock,
            appsByPkg = appsByPkg,
            predictedApps = predictedApps,
            badges = badges,
            config = phoneCfg,
            aiLabel = aiLabel,
            verticalRail = isRail,
            onLaunchApp = launchWithReveal,
            onLongPressApp = { entry, rect -> oneHandPulledDown = false; popupTarget = PhonePopupTarget(entry, rect) },
            onOpenFolder = { folder, rect ->
                oneHandPulledDown = false
                openFolder = PhoneOpenFolderTarget.Dock(folder, workspace.dock.indexOf(folder).coerceAtLeast(0), rect)
            },
            onLaunchShortcut = { sc, rect -> oneHandPulledDown = false; PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
            onOpenInstantSearch = openInstantSearch,
            onOpenVoice = { oneHandPulledDown = false; GeminiAppBridge.launch(context, GeminiLaunchAction.VOICE) },
            onOpenQrOrLens = { oneHandPulledDown = false; onOpenQrLogin() },
            onOpenAi = { oneHandPulledDown = false; DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
            onLongPressAi = { oneHandPulledDown = false; GeminiAppBridge.launch(context, GeminiLaunchAction.LIVE) },
            modifier = if (isRail) Modifier else Modifier.oneHandPullDownTrigger(phoneCfg.oneHandReachability) { oneHandPulledDown = !oneHandPulledDown },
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
                        enabled = homeGesturesActive,
                        scope = scope,
                        edgeExclusionPx = edgePx,
                        bottomExclusionPx = bottomPx,
                        motion = drawerMotion,
                        onSwipeDown = {
                            when (phoneCfg.swipeDownAction) {
                                PhoneSwipeDownAction.NOTIFICATIONS -> PhoneSystemActions.expandNotificationsShade(context)
                                PhoneSwipeDownAction.QUICK_SETTINGS -> PhoneSystemActions.expandQuickSettingsShade(context)
                                PhoneSwipeDownAction.UNIVERSAL_SEARCH -> openInstantSearch()
                                PhoneSwipeDownAction.SMART_HOME -> ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay)
                            }
                        },
                        onTwoFingerSwipeDown = { PhoneSystemActions.expandQuickSettingsShade(context) },
                        onSwipeUpAndHoldRecents = { PhoneHaptics.gestureSnap(view); if (!PhoneSystemActions.openRecents()) showLockOptIn = true },
                        onPinchIn = { PhoneHaptics.gestureSnap(view); editMode = true },
                        onDrawerDragStart = { if (phoneCfg.drawerAutoKeyboard) focusSearchTrigger++ },
                    ),
                ) {
                    if (oneHandPulledDown) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight(0.36f).clickable { oneHandPulledDown = false })
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = drawerMotion.currentFraction()
                                val editBack = if (backTarget == PhoneBackTarget.EDIT_OR_RESIZE) backProgress * 0.06f else 0f
                                val pageBack = if (backTarget == PhoneBackTarget.NON_HOME_PAGE) backProgress * 0.04f else 0f
                                val s = (1f - p * 0.06f) * editScaleAnim * (1f - editBack - pageBack)
                                scaleX = s; scaleY = s; alpha = (1f - p * 0.85f).coerceIn(0f, 1f)
                                translationY = reachOffsetPx
                            }
                            .statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
                            .padding(horizontal = if (phoneCfg.compactMargins) 6.dp else 14.dp, vertical = if (viewportMetrics.isLandscape) 6.dp else 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                            PhoneAtAGlanceHeader(
                                weather = weather,
                                haConfigured = cfg.haConfigured,
                                aiLabel = aiLabel,
                                playbackController = playbackController,
                                onExpandPlayer = { oneHandPulledDown = false; playerExpanded = true },
                                onOpenAtAGlance = { oneHandPulledDown = false; ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) },
                                extraPill = ecosystem?.let { eco -> { AgyConditionalAlertPill(eco, cfg) { eco.openOverlay(EcosystemOverlay.Agents()) } } },
                            )
                            Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                HorizontalPager(state = pagerState, userScrollEnabled = !draggingTile, modifier = Modifier.fillMaxWidth().weight(1f)) { pageIdx ->
                                    if (pageIdx == 0) {
                                        val haSnap = ecosystem?.haLiveRepo?.state?.collectAsState()?.value
                                        val videoSnap = ecosystem?.videoHubController?.uiState?.collectAsState()?.value
                                        val mediaSnap = ecosystem?.mediaTabRepo?.state?.collectAsState()?.value
                                        PhoneMinusOneDashboard(
                                            metrics = viewportMetrics,
                                            playbackController = playbackController,
                                            haEntities = haSnap?.entities.orEmpty(),
                                            videoItems = videoSnap?.recommendedItems.orEmpty() + videoSnap?.subscriptionItems.orEmpty(),
                                            jellyfinRecs = mediaSnap?.jfRecs.orEmpty(),
                                            onToggleHaEntity = { entity -> scope.launch { ecosystem?.haLiveRepo?.toggle(entity.entityId) } },
                                            onOpenMusic = { ecosystem?.openOverlay(EcosystemOverlay.Music) },
                                            onOpenVideoItem = { vid -> scope.launch { ecosystem?.videoHubController?.playVideo(vid) } },
                                            onOpenJellyfinItem = { rec ->
                                                val intent = de.faserf.cinema.player.CinemaPlayerIntentBuilder.playItem(context, "", rec.id, rec.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                runCatching { context.startActivity(intent) }
                                            },
                                            onRequestHandoff = { payload -> ecosystem?.universalHandoff?.openPicker(payload) },
                                            onOpenHomeAssistant = { ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) },
                                            agentsCard = ecosystem?.let { eco -> { AgyMinusOneCardHost(eco, cfg) { eco.openOverlay(EcosystemOverlay.Agents()) } } },
                                        )
                                    } else {
                                        PhoneWorkspaceGrid(
                                            pageIndex = pageIdx - 1,
                                            items = workspace.items,
                                            appsByPkg = appsByPkg,
                                            badges = badges,
                                            config = effectivePhoneCfg,
                                            widgetHost = widgetHost,
                                            resizingWidgetId = resizingWidgetId,
                                            onSetResizingWidget = { resizingWidgetId = it },
                                            onResizeWidget = { id, sx, sy -> workspaceStore.update { PhoneWorkspaceOps.resizeWidgetClamped(it, id, sx, sy, effectiveCols, effectiveRows) } },
                                            onRemoveItem = { id -> workspaceStore.update { PhoneWorkspaceOps.removeItem(it, id) } },
                                            onMoveOrMerge = { id, p, x, y -> workspaceStore.update { PhoneWorkspaceOps.moveItemOrMergeFolder(it, id, p, x, y, effectiveCols, effectiveRows) } },
                                            onLaunchApp = launchWithReveal,
                                            onLaunchShortcut = { sc, rect -> oneHandPulledDown = false; PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
                                            onLongPressApp = { entry, _, rect -> oneHandPulledDown = false; popupTarget = PhonePopupTarget(entry, rect) },
                                            onOpenFolder = { folder, rect -> oneHandPulledDown = false; openFolder = PhoneOpenFolderTarget.Grid(folder, rect) },
                                            onEmptyLongPress = { editMode = true },
                                            onEmptyDoubleTap = {
                                                if (oneHandPulledDown) oneHandPulledDown = false else when (phoneCfg.doubleTapAction) {
                                                    PhoneDoubleTapAction.LOCK_SCREEN -> if (!PhoneSystemActions.tryLockScreen()) showLockOptIn = true
                                                    PhoneDoubleTapAction.HERMES_AI -> DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes)
                                                    PhoneDoubleTapAction.HA_QUICK_CONTROL -> ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay)
                                                    PhoneDoubleTapAction.NONE -> Unit
                                                }
                                            },
                                            onDragStateChanged = { draggingTile = it },
                                        )
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
                                    repeat(totalPagerPages) { idx ->
                                        Box(Modifier.padding(horizontal = 4.dp).size(if (pagerState.currentPage == idx) 7.dp else 5.dp).clip(CircleShape).background(if (pagerState.currentPage == idx) Color.White else Color(0x66FFFFFF)))
                                    }
                                }
                            }
                            if (editMode) {
                                PhoneHomeEditBar(
                                    onWallpapers = { editMode = false; onOpenWallpaperPicker?.invoke() ?: onOpenSettings() },
                                    onWidgets = { editMode = false; widgetFilterPkg = null; showWidgetPicker = true },
                                    onHomeSettings = { editMode = false; showPhoneSettings = true },
                                    onAddPage = { workspaceStore.update { it.copy(pageCount = it.pageCount + 1) } },
                                    onDone = { editMode = false },
                                )
                            } else if (!viewportMetrics.useSideDockRail) {
                                dockBlock(false)
                            }
                        }
                        if (!editMode && viewportMetrics.useSideDockRail) dockBlock(true)
                    }

                    PhoneUniversalSearchDrawer(
                        apps = apps, suggestedApps = predictedApps, homeControls = homeControls, badges = badges, config = phoneCfg,
                        motion = drawerMotion, searchQuery = searchQuery, focusSearchTrigger = focusSearchTrigger,
                        onSearchChange = { searchQuery = it },
                        onLaunchApp = { entry, rect -> searchQuery = ""; drawerMotion.close(); launchWithReveal(entry, rect) },
                        onLongPressApp = { entry, rect -> popupTarget = PhonePopupTarget(entry, rect) },
                        onToggleHaControl = onToggleHomeControl,
                        onAskAi = { _ -> searchQuery = ""; drawerMotion.close(); DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                        onClose = { searchQuery = ""; drawerMotion.close() },
                        modifier = Modifier.graphicsLayer {
                            val p = drawerMotion.currentFraction()
                            val backScale = if (backTarget == PhoneBackTarget.DRAWER_OR_SEARCH) 1f - backProgress * 0.08f else 1f
                            translationY = (1f - p) * screenHeightPx + (if (backTarget == PhoneBackTarget.DRAWER_OR_SEARCH) backProgress * 90f else 0f)
                            scaleX = backScale; scaleY = backScale; alpha = (p * 1.45f).coerceIn(0f, 1f)
                        },
                    )
                    PhoneShellOverlays(
                        context = context, view = view, apps = apps, appsByPkg = appsByPkg, badges = badges,
                        phoneCfg = effectivePhoneCfg, workspace = workspace, currentWorkspacePage = (pagerState.currentPage - 1).coerceAtLeast(0),
                        popupTarget = popupTarget, openFolder = openFolder, showWidgetPicker = showWidgetPicker,
                        widgetFilterPkg = widgetFilterPkg, showPhoneSettings = showPhoneSettings, showLockOptIn = showLockOptIn,
                        prefsStore = prefsStore, workspaceStore = workspaceStore,
                        onSetPopup = { popupTarget = it }, onSetFolder = { openFolder = it },
                        onOpenWidgetsForApp = { widgetFilterPkg = it; showWidgetPicker = true },
                        onDismissWidgetPicker = { showWidgetPicker = false }, onPickWidget = placeWidget,
                        onDismissSettings = { showPhoneSettings = false }, onOpenFullSettings = onOpenSettings,
                        onOpenUpdates = { ecosystem?.openOverlay(EcosystemOverlay.Updates) },
                        onDismissLockOptIn = { showLockOptIn = false }, onLaunchWithReveal = launchWithReveal,
                        folderColumns = viewportMetrics.folderColumns, backTarget = backTarget, predictiveBackProgress = { backProgress },
                    )
                    if (ecosystem != null) {
                        UniversalHandoffSheetHost(coordinator = ecosystem.universalHandoff)
                        AgyCompanionHost(
                            ecosystem = ecosystem,
                            ecoCfg = cfg,
                            isTv = false,
                            cinemaPlaying = false,
                            weatherCondition = weather?.condition?.label,
                            onOpenAgents = { ecosystem.openOverlay(EcosystemOverlay.Agents()) },
                        )
                    }
                }
            },
            sheet = { if (playbackController != null) ImmersivePlayerOverlay(controller = playbackController, tier = glassTier, onCollapse = { playerExpanded = false }) },
        )
    }
}
