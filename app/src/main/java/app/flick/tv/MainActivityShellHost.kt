package app.flick.tv

import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.apps.LauncherChannelPublisher
import app.flick.tv.home.AppsTabScreen
import app.flick.tv.home.FlickScreen
import app.flick.tv.home.GoogleTvTopTabs
import app.flick.tv.home.HomeActions
import app.flick.tv.home.HomeAssistantTabScreen
import app.flick.tv.home.HomePolicy
import app.flick.tv.home.HomeState
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.PixelPhoneShell
import app.flick.tv.home.QrSsoLoginDialog
import app.flick.tv.home.SeerrWallpaperBackdrop
import app.flick.tv.home.SetupWizardDialog
import app.flick.tv.home.SmartFeedQrDialog
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.DeviceModeHelper
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.SmartFeedCard
import de.faserf.common.SmartFeedEngine
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.hermesjarvis.HermesAgentScreen
import de.faserf.launcherux.LauncherSettingsHub
import de.faserf.launcherux.LauncherThreeWayPrompt
import de.faserf.launcherux.TvRemoteScreen
import de.faserf.mediahub.MediaHubEcosystemScreen
import de.faserf.mediahub.tv.MusicAudioTvScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun MainActivityShellHost(
    activity: MainActivity,
    state: HomeState,
    ecoOverlay: EcosystemOverlay,
    selectedTab: LauncherTab,
    onSelectTab: (LauncherTab) -> Unit,
    actions: HomeActions,
    homeShortcutVersion: StateFlow<Int>,
    onOpenAndroid: (Intent) -> Unit,
) {
    val ecosystem = activity.ecosystem
    val model = activity.model
    when (ecoOverlay) {
        EcosystemOverlay.LauncherThreeWay -> LauncherThreeWayPrompt(
            onSystemSettings = { ecosystem.closeOverlay(); onOpenAndroid(Intent(Settings.ACTION_SETTINGS)) },
            onHermesAgent = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.Hermes) },
            onLauncherSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
            onDismiss = { ecosystem.closeOverlay() },
        )
        EcosystemOverlay.HermesAgent -> HermesAgentScreen(
            configStore = ecosystem.configStore,
            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
            onBack = { ecosystem.closeOverlay() },
        )
        EcosystemOverlay.MediaHub -> MediaHubEcosystemScreen(
            configStore = ecosystem.configStore,
            onPlayStream = { _, url -> if (url.isNotBlank()) onOpenAndroid(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setType("video/*")) },
            onBack = { ecosystem.closeOverlay() },
        )
        EcosystemOverlay.LauncherSettings -> LauncherSettingsHub(
            configStore = ecosystem.configStore,
            onOpenCoreSettings = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.ForYou) },
            onOpenAndroidSettings = { onOpenAndroid(Intent(Settings.ACTION_SETTINGS)) },
            onOpenHermes = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.Hermes) },
            onOpenMediaHub = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.MusicAudio) },
            onOpenScreensaverSettings = { onOpenAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
            onResetDefaultLayout = {
                model.updateSettings(state.settings, state.settings.copy(favorites = null))
                model.message("Home layout reset to default 13 apps")
            },
            onRestoreLauncherTile = { ecosystem.configStore.update { it.copy(launcherTileHidden = false) } },
            onTriggerBackup = { model.prepareBackup(); model.message("Backup queued for Media Hub sync") },
            onTriggerRestore = { model.message("Checking latest Media Hub backup...") },
            onBack = { ecosystem.closeOverlay() },
        )
        EcosystemOverlay.QrSsoLogin -> QrSsoLoginDialog(ecosystem.configStore, { model.message("Signed in as $it") }, { ecosystem.closeOverlay() })
        EcosystemOverlay.SetupWizard -> SetupWizardDialog(ecosystem.configStore, { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) }, { model.message("Checking latest Media Hub backup...") }, { ecosystem.closeOverlay() })
        EcosystemOverlay.TvRemote -> TvRemoteScreen(
            configStore = ecosystem.configStore,
            onSendRemote = { HaMqttBridgeService.publishToPairedTv("remote/command", it.toString()) },
            onSendMedia = { HaMqttBridgeService.publishToPairedTv("media_player/command", it.toString()) },
            onBack = { ecosystem.closeOverlay() },
        )
        EcosystemOverlay.None -> MainWorkspaceShell(activity, state, selectedTab, onSelectTab, actions, homeShortcutVersion, onOpenAndroid)
    }
}

@Composable
private fun MainWorkspaceShell(
    activity: MainActivity,
    state: HomeState,
    selectedTab: LauncherTab,
    onSelectTab: (LauncherTab) -> Unit,
    actions: HomeActions,
    homeShortcutVersion: StateFlow<Int>,
    onOpenAndroid: (Intent) -> Unit,
) {
    val ecosystem = activity.ecosystem
    val model = activity.model
    val context = LocalContext.current
    val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
    val isPhoneMode = remember(ecoCfg.formFactorOverride) { DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride) }
    val unifiedWall by UnifiedWallpaperStore.state.collectAsStateWithLifecycle()
    var seerrItems by remember { mutableStateOf(SeerrWallpaperEngine.peekCached()) }
    var seerrIdx by remember { mutableStateOf(0) }

    LaunchedEffect(ecoCfg.mediaHubIconEnabled, ecoCfg.hermesIconEnabled) { AliasIconManager.sync(context, ecoCfg) }
    LaunchedEffect(unifiedWall.sourceMode, ecoCfg.seerrConnected, ecoCfg.seerrUserOverride) {
        if (unifiedWall.sourceMode == WallpaperSourceMode.Seerr && ecoCfg.seerrConnected) {
            seerrItems = SeerrWallpaperEngine.fetchRecommendations(ecoCfg)
        }
    }
    LaunchedEffect(unifiedWall.intervalSeconds, unifiedWall.sourceMode, seerrItems.size) {
        while (true) {
            delay(unifiedWall.intervalSeconds.coerceIn(15, 900) * 1000L)
            if (unifiedWall.sourceMode == WallpaperSourceMode.Seerr && seerrItems.isNotEmpty()) seerrIdx = (seerrIdx + 1) % seerrItems.size
            else UnifiedWallpaperStore.advanceFallback(context)
        }
    }
    LaunchedEffect(isPhoneMode) {
        activity.requestedOrientation = if (isPhoneMode) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (isPhoneMode) {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        } else controller.hide(WindowInsetsCompat.Type.systemBars())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val modes = activity.display?.supportedModes.orEmpty()
                val target = if (isPhoneMode) modes.maxByOrNull { it.refreshRate } else modes.filter { it.refreshRate <= 60.5f }.maxByOrNull { it.refreshRate }
                if (target != null && activity.window.attributes.preferredDisplayModeId != target.modeId) {
                    activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = target.modeId }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        val activeSeerr = if (unifiedWall.sourceMode == WallpaperSourceMode.Seerr && ecoCfg.seerrConnected && seerrItems.isNotEmpty()) seerrItems[seerrIdx % seerrItems.size] else null
        if (activeSeerr != null) {
            SeerrWallpaperBackdrop(item = activeSeerr, isPhone = isPhoneMode)
        } else {
            val bgUrl = if (unifiedWall.sourceMode == WallpaperSourceMode.Local) state.displayedWallpaperUri ?: unifiedWall.currentUrl else unifiedWall.currentUrl.ifBlank { state.displayedWallpaperUri }
            val bgReq = remember(bgUrl, context) {
                ImageRequest.Builder(context).data(bgUrl).size(1280, 720).crossfade(false).allowHardware(true).allowRgb565(true)
                    .memoryCachePolicy(CachePolicy.ENABLED).diskCachePolicy(CachePolicy.ENABLED).build()
            }
            AsyncImage(model = bgReq, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(M3ExpressiveTokens.ScrimTop, M3ExpressiveTokens.ScrimMid, M3ExpressiveTokens.ScrimBottom))))
        }

        if (isPhoneMode) {
            PixelPhoneShell(
                apps = state.apps,
                configStore = ecosystem.configStore,
                playbackController = ecosystem.playback,
                onLaunchApp = actions.launchApp,
                onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.MediaHub) },
                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
            )
            return@Box
        }

        val activeProf = HomePolicy.profile(state.settings)
        val pinnedSet = remember(state.settings, state.apps) { HomePolicy.homeAppPackages(state.settings, state.apps).toSet() }
        val pkgSet = remember(state.apps) { state.apps.map { it.packageName }.toSet() }
        var haCards by remember { mutableStateOf<List<SmartFeedCard>>(emptyList()) }
        var hermesHubCard by remember { mutableStateOf<SmartFeedCard?>(null) }
        var qrCard by remember { mutableStateOf<SmartFeedCard?>(null) }
        var lastActivityMs by remember { mutableStateOf(System.currentTimeMillis()) }
        var isIdle by remember { mutableStateOf(false) }
        var focusTabAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        val homeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
        LaunchedEffect(homeShortcut) { if (homeShortcut > 0) { onSelectTab(LauncherTab.ForYou); qrCard = null; lastActivityMs = System.currentTimeMillis() } }
        LaunchedEffect(ecoCfg.idleFadeSeconds, lastActivityMs) { isIdle = false; if (ecoCfg.idleFadeSeconds > 0) { delay(ecoCfg.idleFadeSeconds * 1000L); isIdle = true } }
        LaunchedEffect(ecoCfg.haUrl, ecoCfg.haToken, ecoCfg.hermesHubEnabled, ecoCfg.hermesHubUrl) {
            haCards = SmartFeedEngine.fetchHaBriefingCards(ecoCfg)
            hermesHubCard = SmartFeedEngine.fetchHermesHubTip(ecoCfg, isPhoneMode)
        }
        val smartFeed = remember(ecoCfg, isPhoneMode, pkgSet, haCards, hermesHubCard) {
            haCards + listOfNotNull(hermesHubCard) + SmartFeedEngine.buildLocalFeed(ecoCfg, isPhoneMode, pkgSet)
        }
        LaunchedEffect(smartFeed.size) { LauncherChannelPublisher.sync(context, smartFeed) }

        Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) lastActivityMs = System.currentTimeMillis(); false }) {
            when (selectedTab) {
                LauncherTab.ForYou -> FlickScreen(
                    state = if (ecoCfg.appsOnlyMode) state.copy(continueItems = emptyList(), previewChannels = emptyList()) else state,
                    actions = actions,
                    smartFeed = if (ecoCfg.appsOnlyMode) emptyList() else smartFeed,
                    topSpacerDp = ecoCfg.homeTopSpacerDp,
                    isIdle = isIdle,
                    onUserActivity = { lastActivityMs = System.currentTimeMillis() },
                    onBindFocusAction = { focusTabAction = it },
                    homeShortcutVersion = homeShortcut,
                    onStartScreensaver = {
                        val dream = Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(dream) }.onFailure { onOpenAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) }
                    },
                    onSmartFeedClick = { card ->
                        if (card.actionType == "qr_card" && card.qrUrl.isNotBlank()) qrCard = card
                        else when (card.actionType) {
                            "tab_ha" -> onSelectTab(LauncherTab.HomeAssistant)
                            "tab_media" -> onSelectTab(LauncherTab.MoviesTv)
                            "tab_music" -> onSelectTab(LauncherTab.MusicAudio)
                            "tab_hermes" -> onSelectTab(LauncherTab.Hermes)
                            "qr_login" -> ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin)
                            "settings" -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings)
                            "app" -> state.apps.firstOrNull { it.packageName == card.target }?.let(actions.launchApp)
                        }
                    },
                )
                LauncherTab.MoviesTv -> MediaHubEcosystemScreen(
                    configStore = ecosystem.configStore,
                    onPlayStream = { _, url -> if (url.isNotBlank()) onOpenAndroid(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setType("video/*")) },
                    onBack = { onSelectTab(LauncherTab.ForYou) },
                    onBindFocusAction = { focusTabAction = it },
                )
                LauncherTab.MusicAudio -> MusicAudioTvScreen(
                    controller = ecosystem.playback,
                    onBackHome = { onSelectTab(LauncherTab.ForYou) },
                    onBindFocusAction = { focusTabAction = it },
                )
                LauncherTab.HomeAssistant -> HomeAssistantTabScreen(
                    configStore = ecosystem.configStore, controls = state.homeControls,
                    onToggleControl = { model.setHomePower(it, it.state != "on") },
                    onOpenDashboard = {
                        val u = ecosystem.configStore.current.haUrl.trimEnd('/')
                        if (u.isNotBlank()) onOpenAndroid(Intent(Intent.ACTION_VIEW, Uri.parse("$u${ecosystem.configStore.current.haDashboardPath}")))
                        else model.message("Configure Home Assistant URL in Settings first")
                    },
                    onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                    onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                    onBindFocusAction = { focusTabAction = it },
                    onBackHome = { onSelectTab(LauncherTab.ForYou) },
                )
                LauncherTab.Hermes -> HermesAgentScreen(ecosystem.configStore, { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) }, { onSelectTab(LauncherTab.ForYou) }, { focusTabAction = it })
                LauncherTab.Apps -> AppsTabScreen(
                    apps = state.apps, pinnedPackages = pinnedSet, onLaunch = actions.launchApp,
                    onTogglePin = { entry, isPinned ->
                        val cur = state.settings.favorites ?: pinnedSet.toList()
                        val next = if (isPinned) cur - entry.packageName else (HomePolicy.addFavorite(cur, entry.packageName) ?: cur)
                        model.updateSettings(state.settings, state.settings.copy(favorites = next))
                    },
                    onBindFocusAction = { focusTabAction = it },
                )
            }
        }
        GoogleTvTopTabs(
            selected = selectedTab, onSelect = onSelectTab,
            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
            onOpenMediaHub = { onSelectTab(LauncherTab.MusicAudio) },
            onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
            onOpenAiAssistant = { DeviceModeHelper.launchAiAssistant(context, ecoCfg) { onSelectTab(LauncherTab.Hermes) } },
            activeProfile = activeProf, onOpenProfiles = { onSelectTab(LauncherTab.ForYou) },
            isIdle = isIdle, onMoveDown = { lastActivityMs = System.currentTimeMillis(); focusTabAction?.invoke() },
            modifier = Modifier.align(Alignment.TopCenter),
        )
        qrCard?.let { c ->
            SmartFeedQrDialog(c, { qrCard = null; onSelectTab(if (c.id.startsWith("ha_")) LauncherTab.HomeAssistant else LauncherTab.MoviesTv) }, { qrCard = null })
        }
    }
}
