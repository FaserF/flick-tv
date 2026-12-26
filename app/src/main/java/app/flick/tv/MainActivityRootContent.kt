// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.CoverAmbilightEffect
import app.flick.tv.home.DreamNowPlayingPublisherEffect
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.HomePolicy
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.OmniRouteSyncEffect
import app.flick.tv.home.PixelPhoneShell
import app.flick.tv.home.rememberHeroWallpaperController
import app.flick.tv.homeassistant.HaCameraPipBus
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.settings.NavigationSound
import app.flick.tv.ui.components.LocalNavigationFeedback
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.DeviceModeHelper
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
import de.faserf.designsystem.motion.FaserfSharedTransitionHost
import de.faserf.designsystem.motion.LocalFaserfSpatialDepthMode
import de.faserf.designsystem.motion.LocalMorphOriginRegistry
import de.faserf.designsystem.motion.MorphOriginRegistry
import de.faserf.designsystem.motion.SharedContainerMorphHost
import de.faserf.tokens.SpatialDepthMode
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.settingsui.SettingsSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun MainActivityRootContent(
    activity: ComponentActivity,
    model: LauncherViewModel,
    runtime: FlickRuntime,
    ecosystem: FaserfEcosystemHost,
    homeShortcutVersion: StateFlow<Int>,
    searchShortcutVersion: StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0),
    launchers: MainActivityLaunchers,
    openAndroid: (Intent) -> Unit,
    openHomeCamera: (String) -> Unit,
    configureWindowMode: (Boolean) -> Unit,
) {
    val sounds = runtime.navigationSounds
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides activity) {
        val state by model.state.collectAsStateWithLifecycle()
        val ecoOverlay by ecosystem.overlay.collectAsStateWithLifecycle()
        val tuning by ecosystem.tuning.state.collectAsStateWithLifecycle()
        val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
        val djScope = rememberCoroutineScope()
        var selectedTab by remember { mutableStateOf(LauncherTab.ForYou) }
        val reqTab by ecosystem.requestedTab.collectAsStateWithLifecycle()
        LaunchedEffect(reqTab) { reqTab?.let { selectedTab = it; ecosystem.clearRequestedTab() } }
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
        val isTvIdle by app.flick.tv.platform.TvIdlePowerController.isIdle.collectAsStateWithLifecycle()
        LaunchedEffect(isTvIdle) { runtime.wallpapers.setIdle(isTvIdle) }
        val playbackReady by ecosystem.isPlaybackInitialized.collectAsStateWithLifecycle()
        val activeEnvelope = if (playbackReady) app.flick.tv.media.rememberActiveNowPlayingEnvelope(ecosystem) else de.faserf.designsystem.media.NowPlayingEnvelope.Empty
        val djHandler = remember(ecosystem, model, djScope) {
            HermesDjHandler(djScope, ecosystem.configStore, ecosystem.tuning, { ecosystem.playbackController }, { selectedTab = it }, model::message)
        }
        if (playbackReady) {
            PlaybackSideEffects(ecosystem = ecosystem, ecoCfg = ecoCfg, envelope = activeEnvelope)
        }
        OmniRouteSyncEffect(ecoCfg = ecoCfg)
        val isPlayingForLifecycleFlow = remember(ecosystem, playbackReady) {
            if (playbackReady) ecosystem.playbackController.uiState.map { it.isPlaying }.distinctUntilChanged()
            else kotlinx.coroutines.flow.flowOf(false)
        }
        val isPlayingMediaOnTv by isPlayingForLifecycleFlow.collectAsStateWithLifecycle(initialValue = false)
        app.flick.tv.updates.LauncherStartupLifecycleEffect(
            activity = activity,
            ecosystem = ecosystem,
            ecoCfg = ecoCfg,
            ecoOverlay = ecoOverlay,
            updateController = runtime.updates,
            isPlayingMediaOnTv = isPlayingMediaOnTv,
        )
        val actions = remember(model, sounds) { createMainActivityActions(activity, model, runtime, launchers) }
        val feedback = remember(model, sounds) { { sounds.play(model.state.value.settings.navigationSound) } }
        var previousSound by remember { mutableStateOf(state.settings.navigationSound) }
        LaunchedEffect(state.settings.navigationSound) {
            activity.window.decorView.isSoundEffectsEnabled = state.settings.navigationSound != NavigationSound.Off
            if (previousSound != state.settings.navigationSound) {
                previousSound = state.settings.navigationSound
                sounds.play(state.settings.navigationSound, preview = true)
            }
        }
        val baseDensity = LocalDensity.current
        val eyeCareTarget by ecosystem.eyeCare.targetState.collectAsStateWithLifecycle()
        val localizedContext = remember(activity, ecoCfg.appLanguage) { activity.withAppLocale(ecoCfg.appLanguage) }
        val isPhoneDevice = remember(activity, ecoCfg.formFactorOverride) {
            DeviceModeHelper.isPhoneMode(activity, ecoCfg.formFactorOverride)
        }
        // Apply TV viewing-distance text scaling only on TV; Phone keeps native 1.0x M3 Expressive scale.
        val baseTextScale = if (isPhoneDevice) 1.0f else tuning.uiTextScale
        val effectiveTextScale = (baseTextScale * eyeCareTarget.readingScaleMultiplier).coerceIn(0.8f, 1.75f)
        val scaledDensity = remember(baseDensity, effectiveTextScale) {
            Density(baseDensity.density, baseDensity.fontScale * effectiveTextScale)
        }
        val detectedGlassTier = if (isPhoneDevice) {
            rememberAdaptiveGlassTier()
        } else {
            remember(activity, ecoCfg.oledBlackoutEnabled) {
                de.faserf.designsystem.tv.detectTvGraphicsTier(activity, isOledMode = ecoCfg.oledBlackoutEnabled).toGlassTier()
            }
        }
        var activeGlassTier by remember(detectedGlassTier) { mutableStateOf(detectedGlassTier) }
        val frameGovernor = remember(detectedGlassTier) { FrameTimeGovernor(initialTier = detectedGlassTier) }
        val morphOrigins = remember { MorphOriginRegistry() }
        val overlayBackProgress = remember { mutableFloatStateOf(0f) }
        // On TV, only accept monotonic downgrades (higher ordinal = lighter tier) so root tree never ping-pongs.
        AttachFrameTimeGovernor(governor = frameGovernor, window = activity.window) { next ->
            if (isPhoneDevice || next.ordinal > activeGlassTier.ordinal) {
                activeGlassTier = next
            }
        }
        LaunchedEffect(
            ecoCfg.mediaHubUrl, ecoCfg.mediaHubToken, ecoCfg.jellyfinUrl,
            ecoCfg.jellyfinApiKey, ecoCfg.seerrUrl, ecoCfg.seerrApiKey,
        ) {
            if (ecoCfg.mediaHubUrl.isNotBlank() || ecoCfg.jellyfinUrl.isNotBlank() || ecoCfg.seerrUrl.isNotBlank()) {
                ecosystem.syncCinemaVault()
            }
        }
        LaunchedEffect(ecoOverlay, selectedTab) {
            val locus = when (ecoOverlay) {
                is EcosystemOverlay.Media, EcosystemOverlay.Music, is EcosystemOverlay.Cinema -> "locus:media"
                EcosystemOverlay.TvRemote -> "locus:tv_remote"
                is EcosystemOverlay.PcRemote -> "locus:pc_remote"
                EcosystemOverlay.HermesAgent, is EcosystemOverlay.Agents -> "locus:hermes"
                is EcosystemOverlay.AiNotificationHub -> "locus:ai_digest"
                is EcosystemOverlay.GoogleHome -> "locus:smarthome"
                EcosystemOverlay.None -> when (selectedTab) {
                    LauncherTab.HomeAssistant -> "locus:smarthome"
                    LauncherTab.Hermes -> "locus:hermes"
                    LauncherTab.Music, LauncherTab.Movies, LauncherTab.Series, LauncherTab.LiveTv -> "locus:media"
                    else -> "locus:home"
                }
                else -> "locus:overlay"
            }
            LauncherAppFunctionsBridge.setLocusContext(activity, locus)
            Android18PlatformCompat.requestHighRefreshSpringBurst(activity.window?.decorView)
        }
        PredictiveBackHandler(enabled = ecoOverlay != EcosystemOverlay.None) { progressFlow ->
            try {
                progressFlow.collect { ev -> overlayBackProgress.floatValue = ev.progress }
                overlayBackProgress.floatValue = 0f
                val standalone = ecosystem.launchedStandalone
                ecosystem.closeOverlay()
                if (standalone) activity.finish()
            } catch (_: CancellationException) {
                overlayBackProgress.floatValue = 0f
            }
        }
        LaunchedEffect(ecoCfg.launcherSoundscapesEnabled, ecoCfg.launcherSoundscapeProfile, ecoCfg.launcherSoundscapeVolumePct) {
            app.flick.tv.ui.components.LauncherSoundscapeHost.syncFromConfig(activity, ecoCfg)
        }
        CompositionLocalProvider(
            LocalNavigationFeedback provides feedback,
            app.flick.tv.ui.components.LocalLauncherSoundSurface provides de.faserf.settingsui.sound.LauncherSoundSurface.LAUNCHER_HOME,
            LocalDensity provides scaledDensity,
            LocalContext provides localizedContext,
            LocalConfiguration provides localizedContext.resources.configuration,
            LocalFaserfGlassTier provides activeGlassTier,
            LocalFaserfSpatialDepthMode provides SpatialDepthMode.fromWire(ecoCfg.spatialDepthMode),
            LocalMorphOriginRegistry provides morphOrigins,
        ) {
            FaserfSkeletonClockProvider {
                FlickTheme(state.settings.largeText, state.settings.appearance, ecosystem.configStore.current.dynamicColorEnabled) {
                    val rootHost: @Composable (@Composable () -> Unit) -> Unit = { inner ->
                        if (isPhoneDevice) FaserfSharedTransitionHost(modifier = Modifier.fillMaxSize()) { inner() }
                        else inner()
                    }
                    rootHost {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().focusProperties { canFocus = ecoOverlay == EcosystemOverlay.None }) {
                            val activeProf = HomePolicy.profile(state.settings)
                            val context = LocalContext.current
                            val isPhoneMode = remember(ecoCfg.formFactorOverride) { DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride) }
                            val unifiedWall by UnifiedWallpaperStore.state.collectAsStateWithLifecycle()
                            val mediaTabSnapForHero by ecosystem.mediaTabRepo.state.collectAsStateWithLifecycle()
                            val heroBrowse = rememberHeroWallpaperController(
                                ecoCfg = ecoCfg,
                                sourceMode = unifiedWall.sourceMode,
                                intervalSeconds = unifiedWall.intervalSeconds,
                                onFallbackAdvance = { UnifiedWallpaperStore.advanceFallback(context) },
                                currentFallbackUrl = unifiedWall.currentUrl,
                                currentFallbackTitle = unifiedWall.currentTitle,
                                currentFallbackCredit = unifiedWall.currentCredit,
                                jellyfinRecs = mediaTabSnapForHero.jfRecs,
                                isIdle = !isPhoneMode && isTvIdle,
                            )
                            val backdropFocus = remember { TvBackdropFocusState() }
                            // Draw-phase providers updated once on mount so 120Hz drags never recompose MainActivity.
                            var phoneBackdropProvider by remember { mutableStateOf<() -> Float>({ 0f }) }
                            var phoneParallaxProvider by remember { mutableStateOf<() -> Float>({ 0f }) }
                            LaunchedEffect(isPhoneMode) { configureWindowMode(isPhoneMode) }
                            val bgUrl = if (unifiedWall.sourceMode == WallpaperSourceMode.Local) state.displayedWallpaperUri ?: unifiedWall.currentUrl
                            else unifiedWall.currentUrl.ifBlank { state.displayedWallpaperUri }
                            TvBackdropSlot(
                                backdropFocus = backdropFocus,
                                heroBrowse = heroBrowse,
                                bgUrl = bgUrl,
                                isPhoneMode = isPhoneMode,
                                showHeroMetaForTab = selectedTab == LauncherTab.ForYou,
                                backdropProgress = { phoneBackdropProvider() },
                                dimAmount = state.wallpaperSettings.dimAmount,
                                blurAmount = state.wallpaperSettings.blurAmount,
                                parallaxFraction = { phoneParallaxProvider() },
                                activeNowPlayingArtworkUrl = activeEnvelope.artworkUrl.takeIf { activeEnvelope.isActive && activeEnvelope.isPlaying },
                            )
                            if (isPhoneMode) {
                                val phoneHomeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                val haLiveSnap by ecosystem.haLiveRepo.state.collectAsStateWithLifecycle()
                                val phoneHaControls = remember(state.homeControls, haLiveSnap.entities) {
                                    val liveDevices = ecosystem.liveHaControls().filter {
                                        it.id.substringBefore('.') in de.faserf.ecosystem.ha.HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS
                                    }
                                    liveDevices.ifEmpty { state.homeControls }
                                }
                                PixelPhoneShell(
                                    apps = state.apps, configStore = ecosystem.configStore,
                                    playbackController = ecosystem.playbackController, homeShortcutVersion = phoneHomeShortcut,
                                    weather = state.weather, homeControls = phoneHaControls,
                                    onToggleHomeControl = { ctrl ->
                                        val inLive = ecosystem.haLiveRepo.state.value.entities.any { it.entityId == ctrl.id }
                                        if (inLive) {
                                            djScope.launch { ecosystem.haLiveRepo.toggle(ctrl.id) }
                                        } else {
                                            model.setHomePower(ctrl, ctrl.state != "on")
                                        }
                                    },
                                    onOpenWallpaperPicker = { ecosystem.openOverlay(EcosystemOverlay.WallpaperAndStyle) },
                                    onOpenHomeSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = SettingsSchema.SECTION_LAUNCHER)) },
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
                                val tvSearchShortcut by searchShortcutVersion.collectAsStateWithLifecycle()
                                TvShellCoordinator(
                                    application = activity.application, state = state, actions = actions, ecosystem = ecosystem,
                                    ecoCfg = ecoCfg, tuning = tuning, activeProfile = activeProf, selectedTab = selectedTab,
                                    musicEnabled = musicEnabled, heroMetaVisible = backdropFocus.heroMetaVisible,
                                    showNowPlaying = showNowPlaying, showNotificationsDrawer = showNotificationsDrawer,
                                    pendingMusicAiMood = pendingMusicAiMood, homeShortcutVersion = tvHomeShortcut,
                                    searchShortcutVersion = tvSearchShortcut,
                                    djHandler = djHandler, onSelectTab = { selectedTab = it },
                                    onShowNowPlaying = { showNowPlaying = it },
                                    onShowNotificationsDrawer = { showNotificationsDrawer = it },
                                    onMusicAiMoodChange = { pendingMusicAiMood = it },
                                    onContinueFocus = {
                                        backdropFocus.focusedContinue = it
                                        heroBrowse.isFocusedContinue = it != null
                                    },
                                    onHeroMetaVisible = { backdropFocus.heroMetaVisible = it },
                                    onMessage = model::message, onOpenHomeCamera = openHomeCamera,
                                    cameraPipFlow = HaCameraPipBus.alert,
                                    onDismissCameraPip = { HaCameraPipBus.dismiss() },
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
                            val isPhoneOverlay = remember(ecoCfg.formFactorOverride) { DeviceModeHelper.isPhoneMode(activity, ecoCfg.formFactorOverride) }
                            val overlayContent: @Composable () -> Unit = {
                                FaserfOverlayHost(
                                    activity = activity, ecoOverlay = ecoOverlay, ecosystem = ecosystem,
                                    ecoCfg = ecoCfg, tuning = tuning, djHandler = djHandler,
                                    openAndroid = openAndroid, onSelectTab = { selectedTab = it },
                                    allApps = state.apps, previewChannels = state.previewChannels,
                                    onResetDefaultLayout = {
                                        PhoneWorkspaceStore.clearDisk(activity)
                                        model.updateSettings(state.settings, state.settings.copy(favorites = null))
                                        model.message("Home layout reset to default")
                                    },
                                    onTriggerBackup = {
                                        model.prepareBackup()
                                        djScope.launch {
                                            val res = EcosystemGlueHelpers.exportAndUploadPhoneBackup(activity, ecosystem)
                                            model.message(res.fold({ "Backup uploaded ($it)" }, { "Backup failed: ${it.message}" }))
                                        }
                                    },
                                    onTriggerRestore = {
                                        djScope.launch {
                                            val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(activity, ecosystem)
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
                            Box(Modifier.fillMaxSize().background(Color(0xFF060913))) { overlayContent() }
                        }
                        FaserfHoistedPipAndRemoteCluster(!isPhoneDevice, ecoOverlay, ecosystem)
                        if (!isPhoneDevice) {
                            TvInWindowFilterAndIdleDimOverlay(
                                eyeCareArgbFlow = ecosystem.eyeCare.inWindowOverlayArgb,
                                isIdle = isTvIdle && ecoOverlay == EcosystemOverlay.None && !isPlayingMediaOnTv,
                            )
                        }
                    }
                    }
                }
            }
        }
    }
}

/**
 * Single-pass draw-phase overlay for Android TV:
 * 1. Renders EyeCare warm-tint / extra-dim inside the launcher window (detaches
 *    separate `WindowManager` overlay so SurfaceFlinger uses HWC direct scanout).
 * 2. Renders gentle Pre-Screensaver Smart Idle dim (34% black, 900ms fade-in,
 *    150ms instant wake on D-Pad input, 0 GPU frames once settled).
 */
@androidx.compose.runtime.Stable
private class TvBackdropFocusState {
    var focusedContinue by mutableStateOf<SeerrWallpaperItem?>(null)
    var heroMetaVisible by mutableStateOf(true)
}

@Composable
private fun TvBackdropSlot(
    backdropFocus: TvBackdropFocusState,
    heroBrowse: app.flick.tv.home.HeroWallpaperController,
    bgUrl: String?,
    isPhoneMode: Boolean,
    showHeroMetaForTab: Boolean,
    backdropProgress: () -> Float,
    dimAmount: Float,
    blurAmount: Float,
    parallaxFraction: () -> Float,
    activeNowPlayingArtworkUrl: String? = null,
) {
    val focusedContinue = backdropFocus.focusedContinue
    val activeSeerr = heroBrowse.activeItem
    val dynamicBackdrop = if (!isPhoneMode) focusedContinue ?: activeSeerr else activeSeerr
    val prefetchUrls = remember(heroBrowse.items, heroBrowse.browse.index) {
        val list = heroBrowse.items
        if (list.size <= 1) emptyList()
        else {
            val idx = heroBrowse.browse.index.coerceIn(0, list.lastIndex)
            listOf(
                list[(idx + 1) % list.size].backdropUrl,
                list[(idx - 1 + list.size) % list.size].backdropUrl,
            ).filter { it.isNotBlank() }.distinct()
        }
    }
    LauncherBackdropHost(
        dynamicBackdrop = dynamicBackdrop,
        staticBgUrl = bgUrl,
        isPhoneMode = isPhoneMode,
        isFocusedContinue = focusedContinue != null && !isPhoneMode,
        showHeroMeta = showHeroMetaForTab && (backdropFocus.heroMetaVisible || heroBrowse.isHeroHighlighted),
        backdropProgress = backdropProgress,
        browseDirection = heroBrowse.browse.direction,
        dimAmount = dimAmount,
        blurAmount = blurAmount,
        parallaxFraction = parallaxFraction,
        prefetchUrls = prefetchUrls,
        suppressHeroMetaOverlay = !isPhoneMode,
        activeNowPlayingArtworkUrl = activeNowPlayingArtworkUrl,
    )
}

@Composable
private fun TvInWindowFilterAndIdleDimOverlay(
    eyeCareArgbFlow: StateFlow<Int>,
    isIdle: Boolean,
) {
    val eyeCareArgb by eyeCareArgbFlow.collectAsStateWithLifecycle()
    val idleDimAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isIdle) 0.34f else 0f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = if (isIdle) 1200 else 150),
        label = "tvSmartIdleDim",
    )
    if (eyeCareArgb == 0 && idleDimAlpha <= 0.002f) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                if (eyeCareArgb != 0) {
                    drawRect(Color(eyeCareArgb))
                }
                if (idleDimAlpha > 0.002f) {
                    drawRect(Color.Black.copy(alpha = idleDimAlpha))
                }
            },
    )
}

@Composable
private fun PlaybackSideEffects(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    envelope: de.faserf.designsystem.media.NowPlayingEnvelope,
) {
    val playerUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    app.flick.tv.ambilight.UnifiedCoverAmbilightEffect(
        enabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubCoverAmbilightEnabled,
        envelope = envelope,
        musicUi = playerUi,
        ambilight = ecosystem.ambilight,
    )
    DreamNowPlayingPublisherEffect(ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubScreensaverLyricsEnabled, playerUi, ecosystem.playbackController)
}
