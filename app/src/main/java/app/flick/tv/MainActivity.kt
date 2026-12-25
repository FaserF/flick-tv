// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.flick.tv.home.CoverAmbilightEffect
import app.flick.tv.home.DreamNowPlayingPublisherEffect
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.HomePolicy
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.OmniRouteSyncEffect
import app.flick.tv.home.PixelPhoneShell
import app.flick.tv.homeassistant.HaCamera
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.profiles.Profile
import app.flick.tv.settings.NavigationSound
import app.flick.tv.themes.ThemeCodec
import app.flick.tv.themes.ThemeDefinition
import app.flick.tv.ui.components.LocalNavigationFeedback
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLocaleManager
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode
import de.faserf.common.withAppLocale
import de.faserf.designsystem.glass.AttachFrameTimeGovernor
import de.faserf.designsystem.glass.FaserfSkeletonClockProvider
import de.faserf.designsystem.glass.FrameTimeGovernor
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.glass.rememberAdaptiveGlassTier
import de.faserf.designsystem.motion.LocalMorphOriginRegistry
import de.faserf.designsystem.motion.MorphOriginRegistry
import de.faserf.designsystem.motion.SharedContainerMorphHost
import de.faserf.mediahub.phone.MusicPhoneScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var model: LauncherViewModel
    private val sounds get() = runtime.navigationSounds
    private var photoProfileId: String? = null
    private var choosingProfileWallpaper = false
    private val homeShortcutVersion = MutableStateFlow(0)
    private val runtime get() = (application as FlickApplication).runtime
    private val ecosystem get() = (application as FlickApplication).ecosystem
    private var exportingTheme: ThemeDefinition? = null

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val continuePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setContinueAccess(granted)
        if (granted) { val before = model.state.value.settings; model.updateSettings(before, before.copy(showContinue = true)) }
        else model.message(tr(R.string.msg_allow_tv_listings))
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val profile = model.state.value.settings.profiles.firstOrNull { it.id == photoProfileId }
        val wallpaper = choosingProfileWallpaper
        photoProfileId = null; choosingProfileWallpaper = false
        if (uri != null && profile != null && model.canManage()) { runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onSuccess { if (wallpaper) model.saveProfileWallpaper(profile, uri.toString()) else model.saveProfilePhoto(profile, uri.toString()) }.onFailure { model.message(tr(R.string.msg_photo_provider_fail)) } }
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && model.canManage()) model.selectWallpaperFolder(uri.toString())
    }
    private val wallpaperPicker = activityResultRegistry.register("wallpaper.photos", this, ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && model.canManage()) model.addWallpaperPhotos(uris.map(Uri::toString))
    }
    private val themePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.importTheme(uri)
    }
    private val themeWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val theme = exportingTheme; exportingTheme = null
        if (uri != null && theme != null && model.canManage()) model.exportTheme(theme, uri)
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.readBackup(uri)
    }
    private val backupWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        model.saveBackup(uri)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withAppLocale(FaserfLocaleManager.readPersistedMode(newBase)))
    }

    private fun tr(@StringRes id: Int, vararg args: Any): String {
        val ctx = withAppLocale(runCatching { ecosystem.configStore.current.appLanguage }.getOrDefault(FaserfLocaleManager.MODE_SYSTEM))
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (runCatching { DeviceModeHelper.isPhoneMode(this, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)) {
            setTheme(R.style.Theme_Flick_Phone)
        }
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        UnifiedWallpaperStore.init(this)
        model = ViewModelProvider(this)[LauncherViewModel::class.java]
        exportingTheme = savedInstanceState?.getString("exportingTheme")?.let { runCatching { ThemeCodec.read(it) }.getOrNull() }
        photoProfileId = savedInstanceState?.getString("photoProfileId")
        choosingProfileWallpaper = savedInstanceState?.getBoolean("choosingProfileWallpaper") ?: false

        setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides this@MainActivity) {
            val state by model.state.collectAsStateWithLifecycle()
            val ecoOverlay by ecosystem.overlay.collectAsStateWithLifecycle()
            val tuning by ecosystem.tuning.state.collectAsStateWithLifecycle()
            val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
            val djScope = rememberCoroutineScope()
            var selectedTab by remember { mutableStateOf(LauncherTab.ForYou) }
            val reqTab by ecosystem.requestedTab.collectAsStateWithLifecycle(); LaunchedEffect(reqTab) { reqTab?.let { selectedTab = it; ecosystem.clearRequestedTab() } }
            var showNowPlaying by remember { mutableStateOf(false) }
            var showNotificationsDrawer by remember { mutableStateOf(false) }
            var pendingMusicAiMood by remember { mutableStateOf("") }
            val musicEnabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled
            LaunchedEffect(ecoCfg.modularNav, musicEnabled, ecoCfg.tvHomeTabEnabled, ecoCfg.tvHermesTabEnabled, ecoCfg.agyPluginEnabled, ecoCfg.tvWidgetsTabEnabled) {
                val hidden = when (selectedTab) {
                    LauncherTab.ForYou -> false
                    LauncherTab.Movies -> !ecoCfg.modularNav.moviesTabEnabled
                    LauncherTab.Series -> !ecoCfg.modularNav.seriesTabEnabled
                    LauncherTab.Collections -> !ecoCfg.modularNav.collectionsTabEnabled
                    LauncherTab.Seerr -> !ecoCfg.modularNav.seerrTabEnabled
                    LauncherTab.LiveTv -> !ecoCfg.modularNav.liveTvTabEnabled
                    LauncherTab.Music -> !musicEnabled
                    LauncherTab.HomeAssistant -> !ecoCfg.tvHomeTabEnabled
                    LauncherTab.Hermes -> !ecoCfg.tvHermesTabEnabled
                    LauncherTab.Agents -> !ecoCfg.agyPluginEnabled
                    LauncherTab.Widgets -> !ecoCfg.tvWidgetsTabEnabled
                }
                if (hidden) selectedTab = LauncherTab.ForYou
            }
            val djHandler = remember(ecosystem, model, djScope) {
                HermesDjHandler(djScope, ecosystem.configStore, ecosystem.tuning, ecosystem.playbackController, { selectedTab = it }, model::message)
            }
            PlaybackSideEffects(ecosystem = ecosystem, ecoCfg = ecoCfg)
            OmniRouteSyncEffect(ecoCfg = ecoCfg)
            val actions = remember(model, sounds) {
                createMainActivityActions(this, model, runtime, MainActivityLaunchers(
                    openAndroid = ::openAndroid, openHomeCamera = ::openHomeCamera,
                    chooseProfilePhoto = ::chooseProfilePhoto, chooseProfileWallpaper = ::chooseProfileWallpaper,
                    launchFolderPicker = { folderPicker.launch(null) },
                    launchWallpaperPicker = { wallpaperPicker.launch(arrayOf("image/*")) },
                    launchNotificationPermission = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
                    launchThemePicker = { themePicker.launch(arrayOf("application/json", "text/plain")) },
                    launchThemeWriter = { theme -> exportingTheme = theme; themeWriter.launch("Flick.theme.json") },
                    launchBackupWriter = { backupWriter.launch("Flick-backup.zip") },
                    launchBackupPicker = { backupPicker.launch(arrayOf("*/*")) },
                    launchContinuePermission = { continuePermission.launch(READ_TV_LISTINGS_PERMISSION) },
                ))
            }
            val feedback = remember(model, sounds) { { sounds.play(model.state.value.settings.navigationSound) } }
            var previousSound by remember { mutableStateOf(state.settings.navigationSound) }
            LaunchedEffect(state.settings.navigationSound) {
                window.decorView.isSoundEffectsEnabled = state.settings.navigationSound != NavigationSound.Off
                if (previousSound != state.settings.navigationSound) {
                    previousSound = state.settings.navigationSound
                    sounds.play(state.settings.navigationSound, preview = true)
                }
            }
            val baseDensity = LocalDensity.current
            val scaledDensity = remember(baseDensity, tuning.uiTextScale) {
                Density(baseDensity.density, baseDensity.fontScale * tuning.uiTextScale.coerceIn(0.8f, 1.6f))
            }
            val localizedContext = remember(this, ecoCfg.appLanguage) { this.withAppLocale(ecoCfg.appLanguage) }
            val detectedGlassTier = rememberAdaptiveGlassTier()
            var activeGlassTier by remember(detectedGlassTier) { mutableStateOf(detectedGlassTier) }
            val frameGovernor = remember(detectedGlassTier) { FrameTimeGovernor(initialTier = detectedGlassTier) }
            val morphOrigins = remember { MorphOriginRegistry() }
            val overlayBackProgress = remember { mutableFloatStateOf(0f) }
            AttachFrameTimeGovernor(governor = frameGovernor, window = window) { next -> activeGlassTier = next }
            LaunchedEffect(
                ecoCfg.mediaHubUrl,
                ecoCfg.mediaHubToken,
                ecoCfg.jellyfinUrl,
                ecoCfg.jellyfinApiKey,
                ecoCfg.seerrUrl,
                ecoCfg.seerrApiKey,
            ) {
                if (ecoCfg.mediaHubUrl.isNotBlank() || ecoCfg.jellyfinUrl.isNotBlank() || ecoCfg.seerrUrl.isNotBlank()) {
                    ecosystem.syncCinemaVault()
                }
            }
            PredictiveBackHandler(enabled = ecoOverlay != EcosystemOverlay.None) { progressFlow ->
                try {
                    progressFlow.collect { ev -> overlayBackProgress.floatValue = ev.progress }
                    overlayBackProgress.floatValue = 0f
                    val standalone = ecosystem.launchedStandalone
                    ecosystem.closeOverlay(); if (standalone) finish()
                } catch (_: CancellationException) { overlayBackProgress.floatValue = 0f }
            }
            CompositionLocalProvider(
                LocalNavigationFeedback provides feedback,
                LocalDensity provides scaledDensity,
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalFaserfGlassTier provides activeGlassTier,
                LocalMorphOriginRegistry provides morphOrigins,
            ) {
                FaserfSkeletonClockProvider {
                    FlickTheme(state.settings.largeText, state.settings.appearance, ecosystem.configStore.current.dynamicColorEnabled) {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().focusProperties { canFocus = ecoOverlay == EcosystemOverlay.None }) {
                                val activeProf = HomePolicy.profile(state.settings)
                                val context = LocalContext.current
                                val isPhoneMode = remember(ecoCfg.formFactorOverride) { DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride) }
                                val unifiedWall by UnifiedWallpaperStore.state.collectAsStateWithLifecycle()
                                val heroBrowse = app.flick.tv.home.rememberHeroWallpaperController(ecoCfg, unifiedWall.sourceMode, unifiedWall.intervalSeconds) { UnifiedWallpaperStore.advanceFallback(context) }
                                var focusedContinueBackdrop by remember { mutableStateOf<SeerrWallpaperItem?>(null) }
                                var heroMetaVisible by remember { mutableStateOf(true) }
                                heroBrowse.isFocusedContinue = focusedContinueBackdrop != null
                                // Draw-phase providers updated once on mount so 120Hz drags never recompose MainActivity.
                                var phoneBackdropProvider by remember { mutableStateOf<() -> Float>({ 0f }) }
                                var phoneParallaxProvider by remember { mutableStateOf<() -> Float>({ 0f }) }
                                LaunchedEffect(isPhoneMode) { configureWindowMode(isPhoneMode) }
                                val activeSeerr = heroBrowse.activeItem
                                val dynamicBackdrop = if (!isPhoneMode) focusedContinueBackdrop ?: activeSeerr else activeSeerr
                                val bgUrl = if (unifiedWall.sourceMode == WallpaperSourceMode.Local) state.displayedWallpaperUri ?: unifiedWall.currentUrl
                                else unifiedWall.currentUrl.ifBlank { state.displayedWallpaperUri }
                                LauncherBackdropHost(
                                    dynamicBackdrop = dynamicBackdrop, staticBgUrl = bgUrl, isPhoneMode = isPhoneMode,
                                    isFocusedContinue = focusedContinueBackdrop != null && !isPhoneMode,
                                    showHeroMeta = selectedTab == LauncherTab.ForYou && heroMetaVisible,
                                    backdropProgress = { phoneBackdropProvider() },
                                    browseDirection = heroBrowse.browse.direction,
                                    dimAmount = state.wallpaperSettings.dimAmount, blurAmount = state.wallpaperSettings.blurAmount,
                                    parallaxFraction = { phoneParallaxProvider() },
                                )
                                if (isPhoneMode) {
                                    val phoneHomeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                    val haLiveSnap by ecosystem.haLiveRepo.state.collectAsStateWithLifecycle()
                                    val phoneHaControls = remember(state.homeControls, haLiveSnap.entities) {
                                        if (state.homeControls.isNotEmpty()) state.homeControls else ecosystem.liveHaControls()
                                    }
                                    PixelPhoneShell(
                                        apps = state.apps, configStore = ecosystem.configStore,
                                        playbackController = ecosystem.playbackController, homeShortcutVersion = phoneHomeShortcut,
                                        weather = state.weather, homeControls = phoneHaControls,
                                        onToggleHomeControl = { ctrl -> model.setHomePower(ctrl, ctrl.state != "on") },
                                        onOpenWallpaperPicker = { ecosystem.openOverlay(EcosystemOverlay.WallpaperAndStyle) },
                                        onOpenHomeSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = de.faserf.settingsui.SettingsSchema.SECTION_LAUNCHER)) },
                                        onBindBackdropProgressProvider = { phoneBackdropProvider = it },
                                        onBindParallaxProvider = { phoneParallaxProvider = it },
                                        onLaunchApp = actions.launchApp,
                                        onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                                        onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.Music) },
                                        onOpenCinemaItem = { itemId -> ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId)) },
                                        onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                                        onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                                        heroBrowse = heroBrowse,
                                    )
                                } else {
                                    val tvHomeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                    TvShellCoordinator(
                                        application = application, state = state, actions = actions, ecosystem = ecosystem,
                                        ecoCfg = ecoCfg, tuning = tuning, activeProfile = activeProf, selectedTab = selectedTab,
                                        musicEnabled = musicEnabled, heroMetaVisible = heroMetaVisible,
                                        showNowPlaying = showNowPlaying, showNotificationsDrawer = showNotificationsDrawer,
                                        pendingMusicAiMood = pendingMusicAiMood, homeShortcutVersion = tvHomeShortcut,
                                        djHandler = djHandler, onSelectTab = { selectedTab = it },
                                        onShowNowPlaying = { showNowPlaying = it },
                                        onShowNotificationsDrawer = { showNotificationsDrawer = it },
                                        onMusicAiMoodChange = { pendingMusicAiMood = it },
                                        onContinueFocus = { focusedContinueBackdrop = it },
                                        onHeroMetaVisible = { heroMetaVisible = it },
                                        onMessage = model::message, onOpenHomeCamera = ::openHomeCamera,
                                        cameraPipFlow = app.flick.tv.homeassistant.HaCameraPipBus.alert,
                                        onDismissCameraPip = { app.flick.tv.homeassistant.HaCameraPipBus.dismiss() },
                                        heroBrowse = heroBrowse,
                                    )
                                }
                            }
                            SharedContainerMorphHost(
                                visible = ecoOverlay != EcosystemOverlay.None,
                                originRectInRoot = morphOrigins.lastOrigin,
                                predictiveBackProgress = { overlayBackProgress.floatValue },
                                maxScrimAlpha = 0.45f,
                                onDismissComplete = { if (ecoOverlay == EcosystemOverlay.None) morphOrigins.clearLast() },
                            ) {
                                val isPhoneOverlay = remember(ecoCfg.formFactorOverride) { DeviceModeHelper.isPhoneMode(this@MainActivity, ecoCfg.formFactorOverride) }
                                val overlayContent: @Composable () -> Unit = {
                                    if (isPhoneOverlay && ecoOverlay == EcosystemOverlay.Music) {
                                        MusicPhoneScreen(
                                            controller = ecosystem.playbackController,
                                            tier = activeGlassTier,
                                            configStore = ecosystem.configStore,
                                            onBack = { ecosystem.closeOverlay() },
                                            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                                        )
                                    } else {
                                        FaserfOverlayHost(
                                            activity = this@MainActivity, ecoOverlay = ecoOverlay, ecosystem = ecosystem,
                                            ecoCfg = ecoCfg, tuning = tuning, djHandler = djHandler,
                                            openAndroid = ::openAndroid, onSelectTab = { selectedTab = it },
                                            onResetDefaultLayout = {
                                                PhoneWorkspaceStore.clearDisk(this@MainActivity)
                                                model.updateSettings(state.settings, state.settings.copy(favorites = null))
                                                model.message("Home layout reset to default")
                                            },
                                            onTriggerBackup = {
                                                model.prepareBackup()
                                                djScope.launch {
                                                    val res = EcosystemGlueHelpers.exportAndUploadPhoneBackup(this@MainActivity, ecosystem)
                                                    model.message(res.fold({ "Backup uploaded ($it)" }, { "Backup failed: ${it.message}" }))
                                                }
                                            },
                                            onTriggerRestore = {
                                                djScope.launch {
                                                    val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(this@MainActivity, ecosystem)
                                                    model.message(res.fold({ it }, { "Restore failed: ${it.message}" }))
                                                }
                                            },
                                            onMessage = model::message, updateController = runtime.updates,
                                            pendingMusicAiMood = pendingMusicAiMood, onMusicAiMoodConsumed = { pendingMusicAiMood = "" },
                                            wallpaperSettings = state.wallpaperSettings, currentWallpaperUri = state.displayedWallpaperUri,
                                            onSaveWallpaperSettings = { b, n -> model.saveWallpaperSettings(b, n) {} },
                                            onNextWallpaper = model::rotateWallpaper,
                                            onChooseWallpaperPhotos = actions.chooseWallpaperPhotos,
                                            onChooseWallpaperFolder = actions.chooseWallpaperFolder,
                                        )
                                    }
                                }
                                if (isPhoneOverlay) {
                                    val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                    Box(Modifier.fillMaxSize().background(Color(0xFF060913)).windowInsetsPadding(safeInsets).consumeWindowInsets(safeInsets)) { overlayContent() }
                                } else overlayContent()
                            }
                        }
                    }
                }
            }
        }
        ecosystem.handleIncomingIntent(intent)
            }
        }

    private fun configureWindowMode(isPhoneMode: Boolean) {
        requestedOrientation = if (isPhoneMode) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isPhoneMode) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = false; controller.isAppearanceLightNavigationBars = false
            ViewCompat.setSystemGestureExclusionRects(window.decorView, emptyList())
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(0xFF10141A.toInt()))
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                if (isPhoneMode) {
                    overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.launcher_app_open_enter, R.anim.launcher_app_open_exit)
                    overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.launcher_app_close_enter, R.anim.launcher_app_close_exit)
                } else {
                    clearOverrideActivityTransition(OVERRIDE_TRANSITION_OPEN)
                    clearOverrideActivityTransition(OVERRIDE_TRANSITION_CLOSE)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                // Phones use 0 (default LTPO 1-120Hz adaptive); TVs cap at <= 60.5Hz.
                val targetId = if (isPhoneMode) 0 else display?.supportedModes.orEmpty().filter { it.refreshRate <= 60.5f }.maxByOrNull { it.refreshRate }?.modeId ?: 0
                if (window.attributes.preferredDisplayModeId != targetId) {
                    window.attributes = window.attributes.apply { preferredDisplayModeId = targetId }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            setIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            if (ecosystem.overlay.value != null) { ecosystem.closeOverlay(); homeShortcutVersion.value += 1 }
            runtime.notifications.closeLauncherCamera(); model.requestHome(); return
        }
        setIntent(intent); ecosystem.handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        exportingTheme?.let { outState.putString("exportingTheme", ThemeCodec.write(it)) }
        photoProfileId?.let { outState.putString("photoProfileId", it) }
        outState.putBoolean("choosingProfileWallpaper", choosingProfileWallpaper)
        super.onSaveInstanceState(outState)
    }

    private var aliasSyncJob: kotlinx.coroutines.Job? = null
    private fun scheduleAliasSync() {
        aliasSyncJob?.cancel()
        aliasSyncJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            delay(250L); runCatching { AliasIconManager.sync(this@MainActivity, ecosystem.configStore.current) }
        }
    }
    override fun onStart() {
        super.onStart()
        if (::model.isInitialized) {
            model.setContinueAccess(checkSelfPermission(READ_TV_LISTINGS_PERMISSION) == PackageManager.PERMISSION_GRANTED)
            model.setActive(true); runtime.resume(); runtime.homeAssistant.resume(); runtime.bridge.resume()
            ecosystem.onForegroundChanged(true)
            lifecycleScope.launch { delay(600L); runCatching { ecosystem.startBridge() }; runCatching { runtime.updates.refresh() } }
        }
    }
    override fun onResume() { super.onResume(); scheduleAliasSync() }
    override fun onPause() { if (::model.isInitialized) runtime.notifications.closeLauncherCamera(); super.onPause() }
    override fun onStop() {
        if (::model.isInitialized) { model.setActive(false); runtime.pause(); runtime.homeAssistant.pause(); runtime.bridge.pause() }
        ecosystem.onForegroundChanged(false); scheduleAliasSync(); super.onStop()
    }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); runCatching { app.flick.tv.phone.PhoneIconCache.trim(level) } }
    override fun finish() { if (isDefaultHomeLauncher()) { ecosystem.closeOverlay(); return }; super.finish() }

    private fun isDefaultHomeLauncher(): Boolean =
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == packageName

    private fun openAndroid(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { model.message("This Android screen is unavailable") }
    }

    private fun openHomeCamera(entityId: String) {
        if (!model.canManage() || runtime.switchingProfile || !runtime.isScreenOn() || !HaCamera.isEntity(entityId)) return
        val camera = runtime.homeAssistant.configuration.value.controls.firstOrNull { it.entityId == entityId } ?: return
        if (!runtime.notifications.showCamera(camera.name, camera.entityId, activity = this)) model.message("The camera viewer could not open.")
    }

    private fun chooseProfilePhoto(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id; choosingProfileWallpaper = false
        runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
    }

    private fun chooseProfileWallpaper(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id; choosingProfileWallpaper = true
        runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
    }
}

@Composable
private fun PlaybackSideEffects(ecosystem: FaserfEcosystemHost, ecoCfg: FaserfRuntimeConfig) {
    val playerUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    CoverAmbilightEffect(ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubCoverAmbilightEnabled, playerUi, ecosystem.ambilight)
    DreamNowPlayingPublisherEffect(ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubScreensaverLyricsEnabled, playerUi, ecosystem.playbackController)
}
