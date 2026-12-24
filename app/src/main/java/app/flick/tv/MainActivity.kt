package app.flick.tv

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import de.faserf.common.FaserfLocaleManager
import de.faserf.common.withAppLocale
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import de.faserf.common.UnifiedWallpaperStore
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.flick.tv.home.FlickScreen
import app.flick.tv.home.HomeActions
import app.flick.tv.homeassistant.HaCamera
import app.flick.tv.profiles.Profile
import app.flick.tv.themes.ThemeCodec
import app.flick.tv.themes.ThemeDefinition
import app.flick.tv.settings.ProjectLinks
import app.flick.tv.ui.theme.FlickTheme
import app.flick.tv.ui.components.LocalNavigationFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var model: LauncherViewModel
    private val sounds get() = runtime.navigationSounds
    private var photoProfileId: String? = null
    private var choosingProfileWallpaper = false
    private val homeShortcutVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val runtime get() = (application as FlickApplication).runtime
    private val ecosystem get() = (application as FlickApplication).ecosystem
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val continuePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setContinueAccess(granted)
        if (granted) {
            val before = model.state.value.settings
            model.updateSettings(before, before.copy(showContinue = true))
        }
        if (!granted) model.message(tr(R.string.msg_allow_tv_listings))
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val profile = model.state.value.settings.profiles.firstOrNull { it.id == photoProfileId }
        val wallpaper = choosingProfileWallpaper
        photoProfileId = null
        choosingProfileWallpaper = false
        if (uri != null && profile != null && model.canManage()) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess {
                    if (wallpaper) model.saveProfileWallpaper(profile, uri.toString())
                    else model.saveProfilePhoto(profile, uri.toString())
                }
                .onFailure { model.message(tr(R.string.msg_photo_provider_fail)) }
        }
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && model.canManage()) model.selectWallpaperFolder(uri.toString())
    }
    private val wallpaperPicker = activityResultRegistry.register("wallpaper.photos", this, ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && model.canManage()) model.addWallpaperPhotos(uris.map(Uri::toString))
    }
    private var exportingTheme: ThemeDefinition? = null
    private val themePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.importTheme(uri)
    }
    private val themeWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val theme = exportingTheme
        exportingTheme = null
        if (uri != null && theme != null && model.canManage()) model.exportTheme(theme, uri)
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.readBackup(uri)
    }
    private val backupWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        model.saveBackup(uri)
    }

    override fun attachBaseContext(newBase: Context) {
        val mode = FaserfLocaleManager.readPersistedMode(newBase)
        super.attachBaseContext(newBase.withAppLocale(mode))
    }

    private fun tr(@StringRes id: Int, vararg args: Any): String {
        val ctx = withAppLocale(runCatching { ecosystem.configStore.current.appLanguage }.getOrDefault(FaserfLocaleManager.MODE_SYSTEM))
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        UnifiedWallpaperStore.init(this)
        model = ViewModelProvider(this)[LauncherViewModel::class.java]
        exportingTheme = savedInstanceState?.getString("exportingTheme")?.let { runCatching { ThemeCodec.read(it) }.getOrNull() }
        photoProfileId = savedInstanceState?.getString("photoProfileId")
        choosingProfileWallpaper = savedInstanceState?.getBoolean("choosingProfileWallpaper") ?: false
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val ecoOverlay by ecosystem.overlay.collectAsStateWithLifecycle()
            val tuning by ecosystem.tuning.state.collectAsStateWithLifecycle()
            val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
            val djScope = androidx.compose.runtime.rememberCoroutineScope()
            var selectedTab by remember { mutableStateOf(app.flick.tv.home.LauncherTab.ForYou) }
            var showNowPlaying by remember { mutableStateOf(false) }
            var pendingMusicAiMood by remember { mutableStateOf("") }
            val musicEnabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled
            LaunchedEffect(musicEnabled) {
                if (!musicEnabled && selectedTab == app.flick.tv.home.LauncherTab.Music) {
                    selectedTab = app.flick.tv.home.LauncherTab.ForYou
                }
            }
            val djHandler = remember(ecosystem, model, djScope) {
                app.flick.tv.home.HermesDjHandler(
                    scope = djScope,
                    configStore = ecosystem.configStore,
                    tuningStore = ecosystem.tuning,
                    controller = ecosystem.playbackController,
                    onSelectTab = { tab -> selectedTab = tab },
                    onMessage = model::message,
                )
            }
            PlaybackSideEffects(ecosystem = ecosystem, ecoCfg = ecoCfg)
            app.flick.tv.home.OmniRouteSyncEffect(ecoCfg = ecoCfg)
            val actions = remember(model, sounds) { createActions() }
            val feedback = remember(model, sounds) { { sounds.play(model.state.value.settings.navigationSound) } }
            var previousSound by remember { mutableStateOf(state.settings.navigationSound) }
            LaunchedEffect(state.settings.navigationSound) {
                window.decorView.isSoundEffectsEnabled = state.settings.navigationSound != app.flick.tv.settings.NavigationSound.Off
                if (previousSound != state.settings.navigationSound) {
                    previousSound = state.settings.navigationSound
                    sounds.play(state.settings.navigationSound, preview = true)
                }
            }
            val baseDensity = androidx.compose.ui.platform.LocalDensity.current
            val scaledDensity = remember(baseDensity, tuning.uiTextScale) {
                androidx.compose.ui.unit.Density(
                    density = baseDensity.density,
                    fontScale = baseDensity.fontScale * tuning.uiTextScale.coerceIn(0.8f, 1.6f),
                )
            }
            val localizedContext = remember(this, ecoCfg.appLanguage) {
                this.withAppLocale(ecoCfg.appLanguage)
            }
            CompositionLocalProvider(
                LocalNavigationFeedback provides feedback,
                androidx.compose.ui.platform.LocalDensity provides scaledDensity,
                androidx.compose.ui.platform.LocalContext provides localizedContext,
                androidx.compose.ui.platform.LocalConfiguration provides localizedContext.resources.configuration,
                de.faserf.designsystem.glass.LocalFaserfGlassTier provides de.faserf.designsystem.glass.rememberAdaptiveGlassTier(),
            ) {
                de.faserf.designsystem.glass.FaserfSkeletonClockProvider {
                FlickTheme(
                    largeText = state.settings.largeText,
                    appearance = state.settings.appearance,
                    useDynamicColor = ecosystem.configStore.current.dynamicColorEnabled,
                ) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        // Keep the launcher shell mounted underneath overlays so closing Settings/Remote/Hermes is 0 ms.
                        androidx.compose.foundation.layout.Box(
                            androidx.compose.ui.Modifier
                                .fillMaxSize()
                                .focusProperties { canFocus = ecoOverlay == EcosystemOverlay.None },
                        ) {
                            val activeProf = app.flick.tv.home.HomePolicy.profile(state.settings)
                            val pinnedSet = remember(state.settings, state.apps) {
                                app.flick.tv.home.HomePolicy.homeAppPackages(state.settings, state.apps).toSet()
                            }
                            val context = androidx.compose.ui.platform.LocalContext.current
                            val isPhoneMode = remember(ecoCfg.formFactorOverride) {
                                de.faserf.common.DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
                            }
                            val unifiedWall by de.faserf.common.UnifiedWallpaperStore.state.collectAsStateWithLifecycle()
                            var seerrItems by remember { mutableStateOf(de.faserf.common.SeerrWallpaperEngine.peekCached()) }
                            var seerrIdx by remember { mutableStateOf(0) }
                            var focusedContinueBackdrop by remember { mutableStateOf<de.faserf.common.SeerrWallpaperItem?>(null) }
                            var heroMetaVisible by remember { mutableStateOf(true) }
                            var showNotificationsDrawer by remember { mutableStateOf(false) }
                            LaunchedEffect(unifiedWall.sourceMode, ecoCfg.seerrConnected, ecoCfg.seerrUserOverride) {
                                if (unifiedWall.sourceMode == de.faserf.common.WallpaperSourceMode.Seerr && ecoCfg.seerrConnected) {
                                    seerrItems = de.faserf.common.SeerrWallpaperEngine.fetchRecommendations(ecoCfg)
                                }
                            }
                            LaunchedEffect(unifiedWall.intervalSeconds, unifiedWall.sourceMode, seerrItems.size) {
                                while (true) {
                                    val waitSec = if (unifiedWall.sourceMode == de.faserf.common.WallpaperSourceMode.Seerr) {
                                        unifiedWall.intervalSeconds.coerceIn(15, 900)
                                    } else unifiedWall.intervalSeconds.coerceIn(15, 900)
                                    kotlinx.coroutines.delay(waitSec * 1000L)
                                    if (unifiedWall.sourceMode == de.faserf.common.WallpaperSourceMode.Seerr && seerrItems.isNotEmpty()) {
                                        seerrIdx = (seerrIdx + 1) % seerrItems.size
                                    } else {
                                        de.faserf.common.UnifiedWallpaperStore.advanceFallback(context)
                                    }
                                }
                            }
                            LaunchedEffect(isPhoneMode) {
                                requestedOrientation = if (isPhoneMode) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                val controller = WindowCompat.getInsetsController(window, window.decorView)
                                if (isPhoneMode) {
                                    // Never use sticky-immersive transient bars on phone: QuickStep needs uncontested bottom-edge swipes for Recents.
                                    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                                    controller.show(WindowInsetsCompat.Type.systemBars())
                                    controller.isAppearanceLightStatusBars = false
                                    controller.isAppearanceLightNavigationBars = false
                                    androidx.core.view.ViewCompat.setSystemGestureExclusionRects(window.decorView, emptyList())
                                } else {
                                    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                                    controller.hide(WindowInsetsCompat.Type.systemBars())
                                }
                                // Enable 120+ Hz high refresh rate on phones; keep TV at stable 60 Hz.
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    runCatching {
                                        val disp = display
                                        val modes = disp?.supportedModes.orEmpty()
                                        val target = if (isPhoneMode) {
                                            modes.maxByOrNull { it.refreshRate }
                                        } else {
                                            modes.filter { it.refreshRate <= 60.5f }.maxByOrNull { it.refreshRate }
                                        }
                                        if (target != null) {
                                            val attrs = window.attributes
                                            if (attrs.preferredDisplayModeId != target.modeId) {
                                                attrs.preferredDisplayModeId = target.modeId
                                                window.attributes = attrs
                                            }
                                            de.faserf.common.FaserfLogger.i("Display", "Selected ${target.refreshRate}Hz (phone=$isPhoneMode)")
                                        }
                                    }
                                }
                            }
                            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                                var phoneBackdropProgress by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
                                // Hardware-accelerated 720p backdrop: Dynamic Focused Continue Watching OR Seerr OR Unified Pool
                                val activeSeerr = if (unifiedWall.sourceMode == de.faserf.common.WallpaperSourceMode.Seerr && ecoCfg.seerrConnected && seerrItems.isNotEmpty()) {
                                    seerrItems[seerrIdx % seerrItems.size]
                                } else null
                                val dynamicBackdrop = if (!isPhoneMode) focusedContinueBackdrop ?: activeSeerr else activeSeerr
                                androidx.compose.foundation.layout.Box(
                                    androidx.compose.ui.Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            if (isPhoneMode && phoneBackdropProgress > 0.001f) {
                                                val s = 1f + 0.07f * phoneBackdropProgress
                                                scaleX = s
                                                scaleY = s
                                            }
                                        },
                                ) {
                                if (dynamicBackdrop != null) {
                                    app.flick.tv.home.SeerrWallpaperBackdrop(
                                        item = dynamicBackdrop,
                                        isPhone = isPhoneMode,
                                        isFocusedContinue = focusedContinueBackdrop != null && !isPhoneMode,
                                        showHeroMeta = selectedTab == app.flick.tv.home.LauncherTab.ForYou && heroMetaVisible,
                                    )
                                } else {
                                    val bgUrl = if (unifiedWall.sourceMode == de.faserf.common.WallpaperSourceMode.Local) {
                                        state.displayedWallpaperUri ?: unifiedWall.currentUrl
                                    } else {
                                        unifiedWall.currentUrl.ifBlank { state.displayedWallpaperUri }
                                    }
                                    val bgReq = remember(bgUrl, context) {
                                        coil.request.ImageRequest.Builder(context)
                                            .data(bgUrl)
                                            .size(1280, 720)
                                            .crossfade(false)
                                            .allowHardware(true)
                                            .allowRgb565(true)
                                            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                            .build()
                                    }
                                    coil.compose.AsyncImage(
                                        model = bgReq,
                                        contentDescription = null,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                    )
                                    androidx.compose.foundation.layout.Box(
                                        androidx.compose.ui.Modifier.fillMaxSize().background(
                                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                                listOf(
                                                    de.faserf.common.M3ExpressiveTokens.ScrimTop,
                                                    de.faserf.common.M3ExpressiveTokens.ScrimMid,
                                                    de.faserf.common.M3ExpressiveTokens.ScrimBottom,
                                                ),
                                            ),
                                        ),
                                    )
                                }
                                if (isPhoneMode && phoneBackdropProgress > 0.001f) {
                                    androidx.compose.foundation.layout.Box(
                                        androidx.compose.ui.Modifier
                                            .fillMaxSize()
                                            .background(androidx.compose.ui.graphics.Color(0xFF020617).copy(alpha = (phoneBackdropProgress * 0.45f).coerceIn(0f, 0.45f))),
                                    )
                                }
                                }
                                if (isPhoneMode) {
                                    val phoneHomeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                    app.flick.tv.home.PixelPhoneShell(
                                        apps = state.apps,
                                        configStore = ecosystem.configStore,
                                        playbackController = ecosystem.playbackController,
                                        homeShortcutVersion = phoneHomeShortcut,
                                        weather = state.weather,
                                        homeControls = state.homeControls,
                                        onToggleHomeControl = { ctrl -> model.setHomePower(ctrl, ctrl.state != "on") },
                                        onBackdropProgressChange = { phoneBackdropProgress = it },
                                        onLaunchApp = actions.launchApp,
                                        onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                                        onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.MediaHub) },
                                        onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                                        onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                    )
                                } else {
                                    val pkgSet = remember(state.apps) { state.apps.map { it.packageName }.toSet() }
                                    var qrCard by remember { mutableStateOf<de.faserf.common.SmartFeedCard?>(null) }
                                    var lastActivityMs by remember { mutableStateOf(System.currentTimeMillis()) }
                                    var isIdle by remember { mutableStateOf(false) }
                                    var focusTabAction by remember { mutableStateOf<(() -> Unit)?>(null) }
                                    val homeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                    LaunchedEffect(homeShortcut) {
                                        if (homeShortcut > 0) {
                                            selectedTab = app.flick.tv.home.LauncherTab.ForYou
                                            qrCard = null
                                            lastActivityMs = System.currentTimeMillis()
                                        }
                                    }
                                    val startScreensaver: () -> Unit = {
                                        val dreamIntent = Intent(Intent.ACTION_MAIN)
                                            .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        runCatching { startActivity(dreamIntent) }
                                            .onFailure { runCatching { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                                    }
                                    LaunchedEffect(ecoCfg.idleFadeSeconds, lastActivityMs) {
                                        isIdle = false
                                        if (ecoCfg.idleFadeSeconds > 0) {
                                            kotlinx.coroutines.delay(ecoCfg.idleFadeSeconds * 1000L)
                                            isIdle = true
                                        }
                                    }
                                    val smartFeed = app.flick.tv.home.rememberSmartFeedCards(
                                        ecoCfg = ecoCfg,
                                        tuning = tuning,
                                        isPhoneMode = isPhoneMode,
                                        installedPackages = pkgSet,
                                        playbackController = ecosystem.playbackController,
                                    )
                                    val mediaTabSnap by ecosystem.mediaTabRepo.state.collectAsStateWithLifecycle()
                                    val jellyfinRecs = mediaTabSnap.jfRecs
                                    val seerrTrending = mediaTabSnap.seerrTrending
                                    var selectedMediaDetail by remember { mutableStateOf<de.faserf.mediahub.MediaDetailItem?>(null) }
                                    var mediaRequestStatus by remember { mutableStateOf("") }
                                    val jellyfinClientPkg = remember(ecoCfg.jellyfinClientPackage, isPhoneMode) {
                                        de.faserf.common.JellyfinRecommendationEngine.resolveClientPackage(ecoCfg, isPhoneMode)
                                    }
                                    LaunchedEffect(jellyfinRecs.size, jellyfinClientPkg) {
                                        if (jellyfinRecs.isNotEmpty()) {
                                            app.flick.tv.apps.LauncherChannelPublisher.syncJellyfinRecommendations(
                                                context = context,
                                                items = jellyfinRecs,
                                                clientPackage = jellyfinClientPkg,
                                            )
                                        }
                                    }
                                    val launchJellyfinClient: (de.faserf.common.JellyfinRecItem) -> Unit = { _ ->
                                        val intent = packageManager.getLeanbackLaunchIntentForPackage(jellyfinClientPkg)
                                            ?: packageManager.getLaunchIntentForPackage(jellyfinClientPkg)
                                        if (intent != null) {
                                            runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                        } else {
                                            model.message("Client '$jellyfinClientPkg' not installed")
                                        }
                                    }
                                    val dispatchFeedAction: (de.faserf.common.SmartFeedCard, String, String) -> Unit = { card, actionType, target ->
                                        lastActivityMs = System.currentTimeMillis()
                                        when (actionType) {
                                            "qr_card" -> if (card.qrUrl.isNotBlank()) qrCard = card
                                            "ambilight_toggle" -> {
                                                val next = !ecosystem.tuning.current.ambilightEnabled
                                                ecosystem.tuning.update { it.copy(ambilightEnabled = next) }
                                                model.message("Ambilight ${if (next) "enabled" else "disabled"}")
                                            }
                                            "tab_ha" -> selectedTab = app.flick.tv.home.LauncherTab.HomeAssistant
                                            "tab_media" -> selectedTab = app.flick.tv.home.LauncherTab.MoviesTv
                                            "tab_music" -> selectedTab = app.flick.tv.home.LauncherTab.Music
                                            "tab_hermes" -> selectedTab = app.flick.tv.home.LauncherTab.Hermes
                                            "media_open_player" -> showNowPlaying = true
                                            "media_toggle_play" -> ecosystem.playbackController.togglePlayPause()
                                            "media_next" -> ecosystem.playbackController.skipNext()
                                            "qr_login" -> ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin)
                                            "snooze_alert" -> {
                                                de.faserf.common.HaAlertInterpreter.snooze(target)
                                                model.message("Alert snoozed for 2 hours")
                                            }
                                            "settings" -> ecosystem.openOverlay(EcosystemOverlay.LauncherSettings)
                                            "app" -> state.apps.firstOrNull { it.packageName == target }?.let(actions.launchApp)
                                        }
                                    }
                                    LaunchedEffect(smartFeed.size) {
                                        if (!isPhoneMode) app.flick.tv.apps.LauncherChannelPublisher.sync(context, smartFeed)
                                    }
                                    val rowOrder = remember(ecoCfg.homeRowOrder) {
                                        ecoCfg.homeRowOrder.split(',').map { it.trim() }.filter { it.isNotBlank() }
                                    }
                                    val hiddenRows = remember(ecoCfg.hiddenHomeRows) {
                                        ecoCfg.hiddenHomeRows.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
                                    }
                                    val subScrimAlpha by androidx.compose.animation.core.animateFloatAsState(
                                        targetValue = app.flick.tv.home.subTabScrimAlpha(
                                            selectedTab != app.flick.tv.home.LauncherTab.ForYou,
                                        ),
                                        animationSpec = androidx.compose.animation.core.tween(200),
                                        label = "subViewScrim",
                                    )
                                    if (subScrimAlpha > 0.01f) {
                                        androidx.compose.foundation.layout.Box(
                                            androidx.compose.ui.Modifier
                                                .fillMaxSize()
                                                .background(androidx.compose.ui.graphics.Color(0xFF020617).copy(alpha = subScrimAlpha)),
                                        )
                                    }
                                    val headerFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
                                    androidx.compose.foundation.layout.Box(
                                        androidx.compose.ui.Modifier.fillMaxSize().onPreviewKeyEvent { ev ->
                                            if (ev.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                                                lastActivityMs = System.currentTimeMillis()
                                            }
                                            false
                                        },
                                    ) {
                                        app.flick.tv.home.KeepAliveTabHost(
                                            selectedTab = selectedTab,
                                            trimMemoryEvents = (application as FlickApplication).trimMemoryEvents,
                                        ) { tab, isTabActive ->
                                        if (tab == app.flick.tv.home.LauncherTab.ForYou) {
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
                                                onUserActivity = { lastActivityMs = System.currentTimeMillis() },
                                                onBindFocusAction = if (isTabActive) ({ fn -> focusTabAction = fn }) else null,
                                                homeShortcutVersion = homeShortcut,
                                                onStartScreensaver = startScreensaver,
                                                onSmartFeedClick = { card -> dispatchFeedAction(card, card.actionType, card.target) },
                                                onSmartFeedLongPressQr = { card -> if (card.qrUrl.isNotBlank()) qrCard = card else dispatchFeedAction(card, card.actionType, card.target) },
                                                onSmartFeedQuickAction = { card, action -> dispatchFeedAction(card, action.actionType, action.target) },
                                                onContinueFocus = { backdrop -> focusedContinueBackdrop = backdrop },
                                                onHeroMetaVisible = { vis -> heroMetaVisible = vis },
                                                jellyfinRecs = jellyfinRecs,
                                                onJellyfinRecClick = { rec ->
                                                    mediaRequestStatus = ""
                                                    selectedMediaDetail = de.faserf.mediahub.fromJellyfinRec(rec)
                                                },
                                                seerrTrending = seerrTrending,
                                                onSeerrItemClick = { item ->
                                                    mediaRequestStatus = ""
                                                    selectedMediaDetail = de.faserf.mediahub.fromSeerrItem(item)
                                                },
                                                onOpenUnifiedSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                                onMoveUpToHeader = { runCatching { headerFocusRequester.requestFocus() } },
                                            )
                                        } else androidx.compose.foundation.layout.Box(
                                            androidx.compose.ui.Modifier.fillMaxSize(),
                                        ) {
                                        val subTabTopInset = app.flick.tv.home.SUB_TAB_TOP_INSET_DP.dp
                                        when (tab) {
                                            app.flick.tv.home.LauncherTab.ForYou -> Unit
                                            app.flick.tv.home.LauncherTab.MoviesTv -> {
                                                val mediaSnap by de.faserf.hamqtt.LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
                                                val banner = if (mediaSnap.isActive) {
                                                    de.faserf.mediahub.NowPlayingBannerState(
                                                        isPlaying = mediaSnap.state == "playing",
                                                        title = mediaSnap.title,
                                                        artist = mediaSnap.artist,
                                                        album = mediaSnap.album,
                                                        sourceLabel = app.flick.tv.home.friendlyMediaSource(mediaSnap.packageName),
                                                        artworkUri = mediaSnap.artworkUri,
                                                        artworkBitmap = mediaSnap.artworkBitmap,
                                                        durationMs = mediaSnap.durationMs,
                                                        positionMs = mediaSnap.positionMs,
                                                        canSkipPrev = mediaSnap.canSkipPrev,
                                                        canSkipNext = mediaSnap.canSkipNext,
                                                        isSpotify = mediaSnap.packageName.contains("spotify", true),
                                                    )
                                                } else null
                                                de.faserf.mediahub.MediaHubEcosystemScreen(
                                                    configStore = ecosystem.configStore,
                                                    onPlayStream = { _, streamUrl ->
                                                        app.flick.tv.home.openExternalVideo(context, ecosystem.configStore, streamUrl, model::message)
                                                    },
                                                    onBack = { selectedTab = app.flick.tv.home.LauncherTab.ForYou },
                                                    nowPlaying = banner,
                                                    onMediaTransport = { cmd -> de.faserf.hamqtt.LauncherNotificationListenerService.sendTransportCommand(context, cmd) },
                                                    onOpenPlayingApp = { de.faserf.hamqtt.LauncherNotificationListenerService.openActiveApp(context) },
                                                    onBindFocusAction = if (isTabActive) ({ fn -> focusTabAction = fn }) else null,
                                                    videoPlayerMode = ecoCfg.mediaHubVideoPlayerMode,
                                                    onOpenExternalVideo = { _, streamUrl ->
                                                        app.flick.tv.home.openExternalVideo(context, ecosystem.configStore, streamUrl, model::message)
                                                    },
                                                    controller = ecosystem.playbackController,
                                                    topContentInset = subTabTopInset,
                                                    mediaTabRepo = ecosystem.mediaTabRepo,
                                                )
                                            }
                                            app.flick.tv.home.LauncherTab.Music -> de.faserf.mediahub.tv.MusicAudioTvScreen(
                                                controller = ecosystem.playbackController,
                                                onBackHome = { selectedTab = app.flick.tv.home.LauncherTab.ForYou },
                                                onBindFocusAction = if (isTabActive) ({ fn -> focusTabAction = fn }) else null,
                                                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                                                configStore = ecosystem.configStore,
                                                initialAiMood = pendingMusicAiMood,
                                                onAiMoodConsumed = { pendingMusicAiMood = "" },
                                                topContentInset = subTabTopInset,
                                            )
                                            app.flick.tv.home.LauncherTab.HomeAssistant -> app.flick.tv.home.HomeAssistantTabScreen(
                                                configStore = ecosystem.configStore,
                                                controls = state.homeControls,
                                                onToggleControl = { ctrl -> model.setHomePower(ctrl, ctrl.state != "on") },
                                                onOpenDashboard = startScreensaver,
                                                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                                                ambilightEnabled = tuning.ambilightEnabled,
                                                onToggleAmbilight = {
                                                    val next = !ecosystem.tuning.current.ambilightEnabled
                                                    ecosystem.tuning.update { it.copy(ambilightEnabled = next) }
                                                    model.message("Ambilight ${if (next) "enabled" else "disabled"}")
                                                },
                                                tuningStore = ecosystem.tuning,
                                                onBindFocusAction = if (isTabActive) ({ fn -> focusTabAction = fn }) else null,
                                                onBackHome = { selectedTab = app.flick.tv.home.LauncherTab.ForYou },
                                                topContentInset = subTabTopInset,
                                                haLiveRepo = ecosystem.haLiveRepo,
                                            )
                                            app.flick.tv.home.LauncherTab.Hermes -> de.faserf.hermesjarvis.HermesAgentScreen(
                                                configStore = ecosystem.configStore,
                                                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                                onBack = { selectedTab = app.flick.tv.home.LauncherTab.ForYou },
                                                ambilightEnabled = tuning.ambilightEnabled,
                                                onToggleAmbilight = {
                                                    val next = !ecosystem.tuning.current.ambilightEnabled
                                                    ecosystem.tuning.update { it.copy(ambilightEnabled = next) }
                                                    model.message("Ambilight ${if (next) "enabled" else "disabled"}")
                                                },
                                                installedApps = state.apps.map { it.name to it.packageName },
                                                continueItems = state.continueItems.map { it.title to it.intentUri },
                                                onLaunchApp = { pkg ->
                                                    state.apps.firstOrNull { it.packageName == pkg }?.let(actions.launchApp)
                                                },
                                                onOpenContinueUri = { uri ->
                                                    state.continueItems.firstOrNull { it.intentUri == uri }?.let(actions.openContinue)
                                                },
                                                onOpenHaTab = { selectedTab = app.flick.tv.home.LauncherTab.HomeAssistant },
                                                onOpenMediaTab = { selectedTab = app.flick.tv.home.LauncherTab.MoviesTv },
                                                onBindFocusAction = { fn -> focusTabAction = fn },
                                                onMediaPlayQuery = djHandler::playQuery,
                                                onMediaNext = djHandler::next,
                                                onMediaPause = djHandler::pause,
                                                onMediaResume = djHandler::resume,
                                                onToggleDjMix = djHandler::toggleDjMix,
                                                onCinemaMode = djHandler::cinemaMode,
                                                onMediaAiPlaylist = { mood ->
                                                    pendingMusicAiMood = mood
                                                    selectedTab = app.flick.tv.home.LauncherTab.Music
                                                },
                                                onOpenMusicTab = { selectedTab = app.flick.tv.home.LauncherTab.Music },
                                                topContentInset = subTabTopInset,
                                            )
                                            app.flick.tv.home.LauncherTab.Widgets -> app.flick.tv.home.UniversalWidgetsGrid(
                                                cards = smartFeed,
                                                isPhone = false,
                                                onOpenHa = { selectedTab = app.flick.tv.home.LauncherTab.HomeAssistant },
                                                onOpenMedia = { selectedTab = app.flick.tv.home.LauncherTab.MoviesTv },
                                                onOpenRemote = { ecosystem.openOverlay(EcosystemOverlay.TvRemote) },
                                                onSnoozeAlert = { eid ->
                                                    de.faserf.common.HaAlertInterpreter.snooze(eid)
                                                    model.message("Alert snoozed for 2 hours")
                                                },
                                                onOpenHermes = { selectedTab = app.flick.tv.home.LauncherTab.Hermes },
                                                onToggleMedia = { ecosystem.playbackController.togglePlayPause() },
                                                onNextMedia = { ecosystem.playbackController.skipNext() },
                                                topContentInset = subTabTopInset,
                                            )
                                        }
                                        }
                                        }
                                    }
                                    val miniPlayerFlow = remember(ecosystem.playbackController) {
                                        kotlinx.coroutines.flow.flow {
                                            var last: Triple<Boolean, String, Boolean>? = null
                                            ecosystem.playbackController.uiState.collect { ui ->
                                                val next = Triple(ui.track != null, ui.track?.title.orEmpty(), ui.isPlaying)
                                                if (next != last) {
                                                    last = next
                                                    emit(next)
                                                }
                                            }
                                        }
                                    }
                                    val miniPlayer by miniPlayerFlow.collectAsStateWithLifecycle(initialValue = Triple(false, "", false))
                                    app.flick.tv.home.GoogleTvTopTabs(
                                        selected = selectedTab,
                                        onSelect = { selectedTab = it },
                                        onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                        onOpenMediaHub = { selectedTab = app.flick.tv.home.LauncherTab.MoviesTv },
                                        onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                                        onOpenAiAssistant = {
                                            de.faserf.common.DeviceModeHelper.launchAiAssistant(context, ecoCfg) {
                                                selectedTab = app.flick.tv.home.LauncherTab.Hermes
                                            }
                                        },
                                        activeProfile = activeProf,
                                        onOpenProfiles = { selectedTab = app.flick.tv.home.LauncherTab.ForYou },
                                        isIdle = isIdle,
                                        isScrolled = selectedTab == app.flick.tv.home.LauncherTab.ForYou && !heroMetaVisible,
                                        showMusicTab = musicEnabled,
                                        showWidgetsTab = ecoCfg.tvWidgetsTabEnabled,
                                        showMiniPlayer = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubMiniPlayerEnabled && miniPlayer.first,
                                        nowPlayingTitle = miniPlayer.second,
                                        nowPlayingPlaying = miniPlayer.third,
                                        onOpenNowPlaying = { showNowPlaying = true },
                                        notificationCount = smartFeed.count { it.id == "ha_alert" || it.id == "ha_calendar" },
                                        onOpenNotifications = { showNotificationsDrawer = true },
                                        clock24 = state.settings.clock24,
                                        showWeather = state.settings.showWeather,
                                        weather = state.weather,
                                        onMoveDown = { lastActivityMs = System.currentTimeMillis(); focusTabAction?.invoke() },
                                        headerFocusRequester = headerFocusRequester,
                                        modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                                    )
                                    qrCard?.let { activeCard ->
                                        app.flick.tv.home.SmartFeedQrDialog(
                                            card = activeCard,
                                            onOpenPrimary = {
                                                qrCard = null
                                                when {
                                                    activeCard.id == "media_now_playing" -> showNowPlaying = true
                                                    activeCard.id.startsWith("ha_") -> selectedTab = app.flick.tv.home.LauncherTab.HomeAssistant
                                                    activeCard.id == "seerr_pick" || activeCard.id == "media_hub_smart" -> selectedTab = app.flick.tv.home.LauncherTab.MoviesTv
                                                    activeCard.id == "ai_music_pick" -> selectedTab = app.flick.tv.home.LauncherTab.Music
                                                    else -> selectedTab = app.flick.tv.home.LauncherTab.Hermes
                                                }
                                            },
                                            onDismiss = { qrCard = null },
                                        )
                                    }
                                    if (showNotificationsDrawer) {
                                        app.flick.tv.home.NotificationCenterDrawer(
                                            smartFeed = smartFeed,
                                            onOpenHa = { selectedTab = app.flick.tv.home.LauncherTab.HomeAssistant },
                                            onSnoozeAlert = { eid ->
                                                de.faserf.common.HaAlertInterpreter.snooze(eid)
                                                model.message("Alert snoozed for 2 hours")
                                            },
                                            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                            onDismiss = { showNotificationsDrawer = false },
                                        )
                                    }
                                    if (showNowPlaying) {
                                        app.flick.tv.home.GlobalNowPlayingOverlay(
                                            controller = ecosystem.playbackController,
                                            onDismiss = { showNowPlaying = false },
                                        )
                                    }
                                    selectedMediaDetail?.let { detail ->
                                        de.faserf.mediahub.MediaDetailOverlay(
                                            item = detail,
                                            configStore = ecosystem.configStore,
                                            onDismiss = {
                                                selectedMediaDetail = null
                                                mediaRequestStatus = ""
                                            },
                                            onPlayPrimary = {
                                                val target = de.faserf.mediahub.tv.resolvePreferredMediaTarget(
                                                    isLive = detail.isLive,
                                                    hasStreamUrl = detail.streamUrl.isNotBlank(),
                                                    hasNativeController = true,
                                                    videoPlayerMode = ecoCfg.mediaHubVideoPlayerMode,
                                                )
                                                de.faserf.mediahub.tv.launchMediaTarget(
                                                    context = context,
                                                    target = target,
                                                    configStore = ecosystem.configStore,
                                                    streamUrl = detail.streamUrl,
                                                    title = detail.title,
                                                    onNativePlay = { ecosystem.openOverlay(EcosystemOverlay.Cinema); selectedMediaDetail = null },
                                                    onExternalPlay = { _, u -> app.flick.tv.home.openExternalVideo(context, ecosystem.configStore, u, model::message) },
                                                )
                                            },
                                            onPlayJellyfin = {
                                                ecosystem.openOverlay(EcosystemOverlay.Cinema)
                                                selectedMediaDetail = null
                                            },
                                            onPlayNative = {
                                                selectedTab = app.flick.tv.home.LauncherTab.MoviesTv
                                                selectedMediaDetail = null
                                            },
                                            onRequestSeerr = {
                                                val sid = detail.seerrId ?: return@MediaDetailOverlay
                                                val req = de.faserf.mediahub.SeerrDiscoverItem(
                                                    id = sid,
                                                    mediaType = detail.mediaType,
                                                    title = detail.title,
                                                    overview = detail.overview,
                                                    posterUrl = detail.posterUrl,
                                                    status = detail.seerrStatus,
                                                    backdropUrl = detail.backdropUrl,
                                                    year = detail.year,
                                                    rating = detail.tmdb,
                                                )
                                                djScope.launch {
                                                    val ok = ecosystem.mediaTabRepo.submitSeerrRequest(req)
                                                    mediaRequestStatus = if (ok) "Requested on Seerr" else "Request failed"
                                                    if (ok) {
                                                        selectedMediaDetail = detail.copy(seerrStatus = 2)
                                                    }
                                                }
                                            },
                                            requestStatusText = mediaRequestStatus,
                                        )
                                    }
                                }
                            }
                        }
                        androidx.activity.compose.BackHandler(enabled = ecoOverlay != EcosystemOverlay.None) {
                            ecosystem.closeOverlay()
                        }
                        if (ecoOverlay != EcosystemOverlay.None) {
                            val isPhoneOverlay = remember(ecoCfg.formFactorOverride) {
                                de.faserf.common.DeviceModeHelper.isPhoneMode(this@MainActivity, ecoCfg.formFactorOverride)
                            }
                            val overlayContent: @Composable () -> Unit = {
                                if (isPhoneOverlay && (ecoOverlay == EcosystemOverlay.MediaHub || ecoOverlay == EcosystemOverlay.Music)) {
                                    de.faserf.mediahub.phone.MusicPhoneScreen(
                                        controller = ecosystem.playbackController,
                                        configStore = ecosystem.configStore,
                                        onBack = { ecosystem.closeOverlay() },
                                        onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                                    )
                                } else {
                                    FaserfOverlayHost(
                                        activity = this@MainActivity,
                                        ecoOverlay = ecoOverlay,
                                        ecosystem = ecosystem,
                                        ecoCfg = ecoCfg,
                                        tuning = tuning,
                                        djHandler = djHandler,
                                        openAndroid = { openAndroid(it) },
                                        onSelectTab = { selectedTab = it },
                                        onResetDefaultLayout = {
                                            app.flick.tv.phone.PhoneWorkspaceStore.clearDisk(this@MainActivity)
                                            model.updateSettings(state.settings, state.settings.copy(favorites = null))
                                            model.message("Home layout reset to default")
                                        },
                                        onTriggerBackup = { model.prepareBackup(); model.message("Backup queued for Media Hub sync") },
                                        onTriggerRestore = { model.message("Checking latest Media Hub backup...") },
                                        onMessage = model::message,
                                        updateController = runtime.updates,
                                        pendingMusicAiMood = pendingMusicAiMood,
                                        onMusicAiMoodConsumed = { pendingMusicAiMood = "" },
                                    )
                                }
                            }
                            if (isPhoneOverlay) {
                                val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                androidx.compose.foundation.layout.Box(
                                    androidx.compose.ui.Modifier
                                        .fillMaxSize()
                                        .background(androidx.compose.ui.graphics.Color(0xFF060913))
                                        .windowInsetsPadding(safeInsets)
                                        .consumeWindowInsets(safeInsets),
                                ) {
                                    overlayContent()
                                }
                            } else {
                                overlayContent()
                            }
                        }
                    }
                }
                }
                }
            }
        ecosystem.handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val isHomeIntent = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)
        if (isHomeIntent) {
            setIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            ecosystem.closeOverlay()
            runtime.notifications.closeLauncherCamera()
            homeShortcutVersion.value += 1
            model.requestHome()
            return
        }
        setIntent(intent)
        ecosystem.handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        exportingTheme?.let { outState.putString("exportingTheme", ThemeCodec.write(it)) }
        photoProfileId?.let { outState.putString("photoProfileId", it) }
        outState.putBoolean("choosingProfileWallpaper", choosingProfileWallpaper)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        if (::model.isInitialized) {
            model.setContinueAccess(checkSelfPermission(READ_TV_LISTINGS) == PackageManager.PERMISSION_GRANTED)
            model.setActive(true)
            runtime.resume()
            lifecycleScope.launch {
                kotlinx.coroutines.delay(600L)
                runtime.updates.refresh()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ecosystem.prewarmer.onForegroundChanged(true)
    }

    override fun onPause() {
        ecosystem.prewarmer.onForegroundChanged(false)
        if (::model.isInitialized) {
            runtime.notifications.closeLauncherCamera()
        }
        super.onPause()
    }

    override fun onStop() {
        if (::model.isInitialized) {
            model.setActive(false)
            runtime.pause()
        }
        super.onStop()
    }

    private fun isDefaultHomeLauncher(): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == packageName
    }

    override fun finish() {
        if (isDefaultHomeLauncher()) {
            ecosystem.closeOverlay()
            return
        }
        super.finish()
    }

    private fun openAndroid(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { model.message("This Android screen is unavailable") }
    }

    private fun openHomeCamera(entityId: String) {
        if (!model.canManage() || runtime.switchingProfile || !runtime.isScreenOn() || !HaCamera.isEntity(entityId)) return
        val camera = runtime.homeAssistant.configuration.value.controls.firstOrNull { it.entityId == entityId } ?: return
        if (!runtime.notifications.showCamera(camera.name, camera.entityId, activity = this)) {
            model.message("The camera viewer could not open.")
        }
    }

    private fun createActions() = HomeActions(
        launchApp = model::launchApp,
        openContinue = model::openContinue,
        updateSettings = model::updateSettings,
        appInfo = { app ->
            if (model.canManage()) openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
        },
        uninstallApp = { app ->
            if (model.canUninstall(app)) openAndroid(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
        },
        removeContinue = model::removeContinue,
        openProjectLink = { url ->
            if (model.canManage() && ProjectLinks.allowed(url))
                openAndroid(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        },
        chooseProfile = model::chooseProfile,
        cancelProfileSelection = model::cancelProfileSelection,
        chooseProfilePhoto = ::chooseProfilePhoto,
        removeProfilePhoto = { model.saveProfilePhoto(it, null) },
        chooseProfileWallpaper = ::chooseProfileWallpaper,
        removeProfileWallpaper = { model.saveProfileWallpaper(it, null) },
        setProfileWallpaper = model::saveProfileWallpaper,
        searchPlaces = model::searchPlaces,
        rotateWallpaper = model::rotateWallpaper,
        saveWallpaperSettings = model::saveWallpaperSettings,
        chooseWallpaperFolder = {
            if (model.canManage()) runCatching { folderPicker.launch(null) }
                .onFailure { model.message("No folder picker is installed") }
        },
        chooseWallpaperPhotos = {
            if (model.canManage()) runCatching { wallpaperPicker.launch(arrayOf("image/*")) }
                .onFailure { model.message("No photo picker is installed on this TV") }
        },
        setHomePower = model::setHomePower,
        runHomeScene = model::runHomeScene,
        openHomeCamera = ::openHomeCamera,
        configureHomeAssistant = model::configureHomeAssistant,
        discoverDisplayPlayers = model::discoverDisplayPlayers,
        saveDisplayPowerEntity = model::saveDisplayPowerEntity,
        discoverHomeEntities = model::discoverHomeEntities,
        retryHomeAssistant = model::retryHomeAssistant,
        pairHomeAssistant = {
            if (model.canManage()) {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                model.pairHomeAssistant()
            }
        },
        setIntegrationEnabled = model::setIntegrationEnabled,
        setHomeTextEnabled = model::setHomeTextEnabled,
        forgetIntegration = model::forgetIntegration,
        setNotificationsEnabled = model::setNotificationsEnabled,
        setLauncherManagement = model::setLauncherManagement,
        requestOverlayPermission = { if (model.canManage()) openAndroid(runtime.notifications.overlayPermissionIntent()) },
        clearProfileError = model::clearProfileError,
        setHomeControl = model::setHomeControl,
        openAndroidSettings = { if (model.canManage()) openAndroid(Intent(Settings.ACTION_SETTINGS)) },
        openScreensaverSettings = { if (model.canManage()) openAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
        importTheme = {
            if (model.canManage()) runCatching { themePicker.launch(arrayOf("application/json", "text/plain")) }
                .onFailure { model.message("No file picker is installed") }
        },
        exportTheme = { theme ->
            if (model.canManage()) {
                exportingTheme = theme
                runCatching { themeWriter.launch("Flick.theme.json") }
                    .onFailure { exportingTheme = null; model.message("No file picker is installed") }
            }
        },
        selectTheme = model::selectTheme,
        removeTheme = model::removeTheme,
        prepareBackup = model::prepareBackup,
        saveBackup = {
            if (model.canManage()) runCatching { backupWriter.launch("Flick-backup.zip") }
                .onFailure { model.message("No file picker is installed") }
        },
        chooseBackup = {
            if (model.canManage()) runCatching { backupPicker.launch(arrayOf("*/*")) }
                .onFailure { model.message("No file picker is installed") }
        },
        restoreBackup = model::restoreBackup,
        discardBackup = model::discardBackup,
        dismissMessage = model::dismissMessage,
        saveProfile = model::saveProfile,
        setProfileApp = model::setProfileApp,
        reorderApps = model::reorderApps,
        deleteProfile = model::deleteProfile,
        showMessage = model::message,
        openRecoverySettings = {
            if (model.state.value.recoveryRequired) openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        },
        requestContinueAccess = {
            if (model.canManage()) runCatching { continuePermission.launch(READ_TV_LISTINGS) }
                .onFailure { model.message("TV listing access is unavailable on this device") }
        },
        checkUpdates = model::checkUpdates,
        downloadUpdate = model::downloadUpdate,
        cancelUpdate = model::cancelUpdate,
        installUpdate = { if (model.canManage()) runtime.updates.install(onPermissionRequired = ::openAndroid) },
    )

    private fun chooseProfilePhoto(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id
        choosingProfileWallpaper = false
        runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
    }

    private fun chooseProfileWallpaper(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id
        choosingProfileWallpaper = true
        runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
    }

    private companion object { const val READ_TV_LISTINGS = "android.permission.READ_TV_LISTINGS" }
}

/** Isolated leaf composable collecting playback ticks without recomposing `MainActivity` or Home. */
@androidx.compose.runtime.Composable
private fun PlaybackSideEffects(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: de.faserf.common.FaserfRuntimeConfig,
) {
    val playerUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    app.flick.tv.home.CoverAmbilightEffect(
        enabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubCoverAmbilightEnabled,
        playerUi = playerUi,
        ambilight = ecosystem.ambilight,
    )
    app.flick.tv.home.DreamNowPlayingPublisherEffect(
        enabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubScreensaverLyricsEnabled,
        playerUi = playerUi,
        controller = ecosystem.playbackController,
    )
}
