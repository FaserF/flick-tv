// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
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
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.phone.PhoneAtAGlanceHeader
import app.flick.tv.phone.PhoneBackTarget
import app.flick.tv.phone.PhoneBottomDockAndQsb
import app.flick.tv.phone.PhoneDoubleTapAction
import app.flick.tv.phone.PhoneDrawerMotion
import app.flick.tv.phone.PhoneGridItem
import app.flick.tv.phone.PhoneHaptics
import app.flick.tv.phone.PhoneHomeEditBar
import app.flick.tv.phone.PhoneLauncherPrefsStore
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
import app.flick.tv.phone.phoneHomeGestures
import app.flick.tv.phone.resolvePhoneBackTarget
import app.flick.tv.weather.WeatherReading
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaAlertInterpreter
import de.faserf.common.SmartFeedEngine
import de.faserf.designsystem.components.MorphingPlayerSheetHost
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.phone.ImmersivePlayerOverlay
import de.faserf.pixelai.AppPredictionBridge
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction
import de.faserf.pixelai.PredictedApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val PHONE_WIDGET_HOST_ID = 0xFA5E

/**
 * Clean Pixel 17 Pro+ Smartphone Launcher Shell:
 * - Zero duplicate bars (single Morphing At-a-Glance, 2D Workspace Grid, 5-slot Hybrid Hotseat, 1 QSB)
 * - 120Hz zero-recomposition App Drawer driven in `graphicsLayer` with edge-safe Predictive Back
 * - Native `LauncherApps` anchored shortcut popups, live notification badges, folders & AppWidgets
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

    LaunchedEffect(apps, phoneCfg.gridColumns, phoneCfg.gridRows) {
        workspaceStore.ensureMigrated(apps, cfg, phoneCfg.gridColumns, phoneCfg.gridRows)
    }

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

    val widgetHost = remember(context) { AppWidgetHost(context, PHONE_WIDGET_HOST_ID) }
    DisposableEffect(widgetHost) {
        runCatching { widgetHost.startListening() }
        onDispose { runCatching { widgetHost.stopListening() } }
    }
    var pendingBindWidget by remember { mutableStateOf<Triple<Int, AppWidgetProviderInfo, Pair<Int, Int>>?>(null) }
    val bindLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val pending = pendingBindWidget ?: return@rememberLauncherForActivityResult
        pendingBindWidget = null
        if (res.resultCode == Activity.RESULT_OK) {
            val (wid, info, spans) = pending
            val (p, x, y) = PhoneWorkspaceOps.findFirstFreeSlot(workspaceStore.current, spans.first, spans.second, phoneCfg.gridColumns, phoneCfg.gridRows)
            val tile = PhoneGridItem.WidgetTile("w_$wid", wid, info.provider.flattenToShortString(), p, x, y, spans.first, spans.second)
            workspaceStore.update { it.copy(pageCount = maxOf(it.pageCount, p + 1), items = it.items + tile) }
        } else {
            runCatching { widgetHost.deleteAppWidgetId(pending.first) }
        }
    }

    val totalPagerPages = workspace.pageCount + 1
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { totalPagerPages })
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
    var backProgress by remember { mutableFloatStateOf(0f) }

    val drawerOpen by remember { derivedStateOf { drawerMotion.progress.value > 0.08f } }
    val backdropProg by remember { derivedStateOf { maxOf(drawerMotion.progress.value, if (editMode || openFolder != null) 0.55f else 0f) } }
    LaunchedEffect(backdropProg) { onBackdropProgressChange(backdropProg) }

    val launchWithReveal: (AppEntry, Rect?) -> Unit = { entry, rect ->
        if (entry.packageName.startsWith("virtual.")) onLaunchApp(entry)
        else if (!PhoneSystemActions.launchPackageWithReveal(context, view, rect, entry.packageName)) onLaunchApp(entry)
    }
    val openInstantSearch: () -> Unit = {
        searchQuery = ""
        drawerMotion.open()
        focusSearchTrigger++
    }

    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            popupTarget = null; openFolder = null; showWidgetPicker = false
            showPhoneSettings = false; showLockOptIn = false; editMode = false
            resizingWidgetId = null; playerExpanded = false; searchQuery = ""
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
    PredictiveBackHandler(enabled = backTarget != PhoneBackTarget.NONE) { progressFlow ->
        try {
            progressFlow.collect { ev -> backProgress = ev.progress }
            backProgress = 0f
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

    val placeWidget: (AppWidgetProviderInfo, Int, Int) -> Unit = { info, sx, sy ->
        val wid = widgetHost.allocateAppWidgetId()
        val bound = runCatching { AppWidgetManager.getInstance(context).bindAppWidgetIdIfAllowed(wid, info.provider) }.getOrDefault(false)
        if (bound) {
            val (p, x, y) = PhoneWorkspaceOps.findFirstFreeSlot(workspaceStore.current, sx, sy, phoneCfg.gridColumns, phoneCfg.gridRows, (pagerState.currentPage - 1).coerceAtLeast(0))
            val tile = PhoneGridItem.WidgetTile("w_$wid", wid, info.provider.flattenToShortString(), p, x, y, sx, sy)
            workspaceStore.update { it.copy(pageCount = maxOf(it.pageCount, p + 1), items = it.items + tile) }
        } else {
            pendingBindWidget = Triple(wid, info, sx to sy)
            bindLauncher.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            })
        }
    }

    val edgePx = with(density) { 28.dp.toPx() }
    val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val bottomPx = maxOf(navBottomPx + with(density) { 28.dp.toPx() }, with(density) { 54.dp.toPx() })
    val homeGesturesActive = !drawerOpen && popupTarget == null && openFolder == null && !draggingTile && !editMode && !showWidgetPicker && !showPhoneSettings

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
                                PhoneSwipeDownAction.SMART_HOME -> (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay)
                            }
                        },
                        onTwoFingerSwipeDown = { PhoneSystemActions.expandQuickSettingsShade(context) },
                        onSwipeUpAndHoldRecents = {
                            PhoneHaptics.gestureSnap(view)
                            if (!PhoneSystemActions.openRecents()) showLockOptIn = true
                        },
                        onPinchIn = { PhoneHaptics.gestureSnap(view); editMode = true },
                        onDrawerDragStart = { if (phoneCfg.drawerAutoKeyboard) focusSearchTrigger++ },
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = drawerMotion.progress.value
                                val editScale = if (editMode) 0.88f else 1f
                                val s = (1f - p * 0.06f) * editScale * (1f - if (backTarget == PhoneBackTarget.NON_HOME_PAGE) backProgress * 0.04f else 0f)
                                scaleX = s; scaleY = s; alpha = (1f - p * 0.85f).coerceIn(0f, 1f)
                            }
                            .statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        PhoneAtAGlanceHeader(
                            weather = weather,
                            haConfigured = cfg.haConfigured,
                            aiLabel = aiLabel,
                            playbackController = playbackController,
                            onExpandPlayer = { playerExpanded = true },
                            onOpenAtAGlance = { (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) },
                        )

                        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            HorizontalPager(state = pagerState, userScrollEnabled = !draggingTile, modifier = Modifier.fillMaxWidth().weight(1f)) { pageIdx ->
                                if (pageIdx == 0) {
                                    val cards = remember(apps, cfg) {
                                        SmartFeedEngine.buildLocalFeed(cfg, isPhone = true, installedPackages = apps.map { it.packageName }.toSet())
                                    }
                                    PixelPhoneWidgetsPage(
                                        cards = cards,
                                        onOpenHa = { (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay) },
                                        onOpenMedia = onOpenMediaHub,
                                        onOpenRemote = { (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(EcosystemOverlay.TvRemote) },
                                        onSnoozeAlert = { eid -> HaAlertInterpreter.snooze(eid) },
                                    )
                                } else {
                                    PhoneWorkspaceGrid(
                                        pageIndex = pageIdx - 1,
                                        items = workspace.items,
                                        appsByPkg = appsByPkg,
                                        badges = badges,
                                        config = phoneCfg,
                                        widgetHost = widgetHost,
                                        resizingWidgetId = resizingWidgetId,
                                        onSetResizingWidget = { resizingWidgetId = it },
                                        onResizeWidget = { id, sx, sy -> workspaceStore.update { PhoneWorkspaceOps.resizeWidgetClamped(it, id, sx, sy, phoneCfg.gridColumns, phoneCfg.gridRows) } },
                                        onRemoveItem = { id -> workspaceStore.update { PhoneWorkspaceOps.removeItem(it, id) } },
                                        onMoveOrMerge = { id, p, x, y -> workspaceStore.update { PhoneWorkspaceOps.moveItemOrMergeFolder(it, id, p, x, y, phoneCfg.gridColumns, phoneCfg.gridRows) } },
                                        onLaunchApp = launchWithReveal,
                                        onLaunchShortcut = { sc, rect -> PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
                                        onLongPressApp = { entry, _, rect -> popupTarget = PhonePopupTarget(entry, rect) },
                                        onOpenFolder = { folder, _ -> openFolder = PhoneOpenFolderTarget.Grid(folder) },
                                        onEmptyLongPress = { editMode = true },
                                        onEmptyDoubleTap = {
                                            when (phoneCfg.doubleTapAction) {
                                                PhoneDoubleTapAction.LOCK_SCREEN -> if (!PhoneSystemActions.tryLockScreen()) showLockOptIn = true
                                                PhoneDoubleTapAction.HERMES_AI -> DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes)
                                                PhoneDoubleTapAction.HA_QUICK_CONTROL -> (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay)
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
                        } else {
                            PhoneBottomDockAndQsb(
                                dockSlots = workspace.dock,
                                appsByPkg = appsByPkg,
                                predictedApps = predictedApps,
                                badges = badges,
                                config = phoneCfg,
                                aiLabel = aiLabel,
                                onLaunchApp = launchWithReveal,
                                onLongPressApp = { entry, rect -> popupTarget = PhonePopupTarget(entry, rect) },
                                onOpenFolder = { folder, _ -> openFolder = PhoneOpenFolderTarget.Dock(folder, workspace.dock.indexOf(folder).coerceAtLeast(0)) },
                                onLaunchShortcut = { sc, rect -> PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
                                onOpenInstantSearch = openInstantSearch,
                                onOpenVoice = { GeminiAppBridge.launch(context, GeminiLaunchAction.VOICE) },
                                onOpenQrOrLens = onOpenQrLogin,
                                onOpenAi = { DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                                onLongPressAi = { GeminiAppBridge.launch(context, GeminiLaunchAction.LIVE) },
                            )
                        }
                    }

                    PhoneUniversalSearchDrawer(
                        apps = apps,
                        suggestedApps = predictedApps,
                        homeControls = homeControls,
                        badges = badges,
                        config = phoneCfg,
                        motion = drawerMotion,
                        searchQuery = searchQuery,
                        focusSearchTrigger = focusSearchTrigger,
                        onSearchChange = { searchQuery = it },
                        onLaunchApp = { entry, rect -> searchQuery = ""; drawerMotion.close(); launchWithReveal(entry, rect) },
                        onLongPressApp = { entry, rect -> popupTarget = PhonePopupTarget(entry, rect) },
                        onToggleHaControl = onToggleHomeControl,
                        onAskAi = { _ -> searchQuery = ""; drawerMotion.close(); DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                        onClose = { searchQuery = ""; drawerMotion.close() },
                        modifier = Modifier.graphicsLayer {
                            val p = drawerMotion.progress.value
                            val backScale = if (backTarget == PhoneBackTarget.DRAWER_OR_SEARCH) 1f - backProgress * 0.08f else 1f
                            translationY = (1f - p) * screenHeightPx + (if (backTarget == PhoneBackTarget.DRAWER_OR_SEARCH) backProgress * 90f else 0f)
                            scaleX = backScale; scaleY = backScale
                            alpha = (p * 1.45f).coerceIn(0f, 1f)
                        },
                    )

                    PhoneShellOverlays(
                        context = context,
                        view = view,
                        apps = apps,
                        appsByPkg = appsByPkg,
                        badges = badges,
                        phoneCfg = phoneCfg,
                        workspace = workspace,
                        currentWorkspacePage = (pagerState.currentPage - 1).coerceAtLeast(0),
                        popupTarget = popupTarget,
                        openFolder = openFolder,
                        showWidgetPicker = showWidgetPicker,
                        widgetFilterPkg = widgetFilterPkg,
                        showPhoneSettings = showPhoneSettings,
                        showLockOptIn = showLockOptIn,
                        prefsStore = prefsStore,
                        workspaceStore = workspaceStore,
                        onSetPopup = { popupTarget = it },
                        onSetFolder = { openFolder = it },
                        onOpenWidgetsForApp = { widgetFilterPkg = it; showWidgetPicker = true },
                        onDismissWidgetPicker = { showWidgetPicker = false },
                        onPickWidget = placeWidget,
                        onDismissSettings = { showPhoneSettings = false },
                        onOpenFullSettings = onOpenSettings,
                        onOpenUpdates = { (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(EcosystemOverlay.Updates) },
                        onDismissLockOptIn = { showLockOptIn = false },
                        onLaunchWithReveal = launchWithReveal,
                    )
                }
            },
            sheet = {
                if (playbackController != null) {
                    ImmersivePlayerOverlay(controller = playbackController, tier = glassTier, onCollapse = { playerExpanded = false })
                }
            },
        )
    }
}
