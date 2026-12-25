// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.flick.tv.home.LauncherTab
import app.flick.tv.phone.PhoneSmartHomeSheet
import app.flick.tv.settings.UnifiedFaserfSettingsHost
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfig
import de.faserf.designsystem.components.FaserfOverlayContainer
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.TvInAppPipHost
import de.faserf.designsystem.tv.TvInAppPipState
import de.faserf.designsystem.tv.TvPipController
import de.faserf.designsystem.tv.TvPipCorner
import de.faserf.designsystem.tv.TvPipMode
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.pluginstore.PluginStoreAdaptiveHost
import de.faserf.pluginstore.PluginStoreTab
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Extracted overlay router keeping `MainActivity.kt` compact and routing all Settings,
 * Core-6 Virtual Apps, Store & Plugins, Updates, Integrations, and Cast pairing prompts
 * with spring container transitions and continuous Predictive Back scrubbing.
 */
@Composable
internal fun FaserfOverlayHost(
    activity: Activity,
    ecoOverlay: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    djHandler: app.flick.tv.home.HermesDjHandler,
    openAndroid: (Intent) -> Unit,
    onSelectTab: (LauncherTab) -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onMessage: (String) -> Unit,
    updateController: app.flick.tv.updates.UpdateController? = null,
    onOpenUpdatesFromSheet: (() -> Unit)? = null,
    pendingMusicAiMood: String = "",
    onMusicAiMoodConsumed: () -> Unit = {},
    wallpaperSettings: app.flick.tv.wallpaper.WallpaperSettings = app.flick.tv.wallpaper.WallpaperSettings(),
    currentWallpaperUri: String? = null,
    onSaveWallpaperSettings: (app.flick.tv.wallpaper.WallpaperSettings, app.flick.tv.wallpaper.WallpaperSettings) -> Unit = { _, _ -> },
    onNextWallpaper: () -> Unit = {},
    onChooseWallpaperPhotos: () -> Unit = {},
    onChooseWallpaperFolder: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cinemaSettings by ecosystem.cinemaSettingsStore.settings.collectAsState()
    val updateState by (updateController?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(app.flick.tv.updates.UpdateState()) }).collectAsState()
    val castBoundPort by ecosystem.castBoundPort.collectAsState()
    val pairedCastPeers by ecosystem.pairedCastPeers.collectAsState()
    val pendingPairing by ecosystem.pendingCastPairing.collectAsState()
    val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    val glassTier = LocalFaserfGlassTier.current
    val tvTier = rememberTvGraphicsCapabilityTier()
    val tvPipMode = remember(context) { TvPipController.detectMode(context) }
    var dockedVideoPip by remember { mutableStateOf<TvInAppPipState?>(null) }
    var dockedVideoId by remember { mutableStateOf<String?>(null) }

    val dismissOverlay: () -> Unit = {
        val standalone = ecosystem.launchedStandalone
        ecosystem.closeOverlay()
        if (standalone) activity.finish()
    }
    val openDocsUrl: (String) -> Unit = { url ->
        if (url.startsWith("faserf-app://", ignoreCase = true)) {
            EcosystemDeepLinkRouter.dispatch(context, Uri.parse(url), ecosystem, standalone = false)
        } else {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { FaserfLogger.w("OverlayHost", "Failed opening docs URL $url", it) }
        }
    }

    val renderSettingsHost: @Composable (String?, String?) -> Unit = { initialSectionId, initialEntryId ->
        val ambiStatus = remember(tuning.ambilightEnabled, tuning.ambilightProfile, ecosystem.ambilight) {
            val st = ecosystem.ambilightStatus()
            val ctrl = st.optString("controller", "Idle / HA Controlled")
            "$ctrl · ${st.optInt("budget_used")}/${st.optInt("budget_daily")}"
        }
        UnifiedFaserfSettingsHost(
            configStore = ecosystem.configStore, tuningStore = ecosystem.tuning, ambilightStatusText = ambiStatus,
            cinemaSettings = cinemaSettings, onUpdateCinemaSettings = { ecosystem.cinemaSettingsStore.update(it) },
            updateState = updateState, castBoundPort = castBoundPort, pairedCastPeers = pairedCastPeers,
            onUnpairCastPeer = { ecosystem.unpairCastPeer(it) }, openIntent = openAndroid,
            onOpenCoreSettings = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.ForYou) },
            onOpenRemote = { ecosystem.openOverlay(EcosystemOverlay.TvRemote) },
            onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.Music) },
            onOpenCinema = { ecosystem.openOverlay(EcosystemOverlay.Cinema()) },
            onOpenVideo = { ecosystem.openVideoOrBridge() },
            onOpenStore = { ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins()) },
            onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
            onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
            onOpenUpdates = { ecosystem.openOverlay(EcosystemOverlay.Updates) },
            onOpenScreensaverSettings = { openAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
            onResetDefaultLayout = onResetDefaultLayout, onTriggerBackup = onTriggerBackup, onTriggerRestore = onTriggerRestore,
            onAmbilightCalibrate = { ecosystem.triggerAmbilightCalibrate() }, onAmbilightRestore = { ecosystem.triggerAmbilightRestore() },
            onOpenDocsUrl = openDocsUrl, onMessage = onMessage, onExit = dismissOverlay,
            initialSectionId = initialSectionId,
            initialEntryId = initialEntryId,
            soundscapeEngine = app.flick.tv.ui.components.LauncherSoundscapeHost.engine(context),
            onOpenWallpaperAndStyle = { ecosystem.openOverlay(EcosystemOverlay.WallpaperAndStyle) },
            onOpenPwaManager = { ecosystem.openOverlay(EcosystemOverlay.PwaManager) },
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalFaserfTvGraphicsTier provides tvTier) {
    ProvideFaserfTvPivotScroll(anchorFraction = 0.35f) {
    androidx.activity.compose.BackHandler(enabled = ecoOverlay != EcosystemOverlay.None, onBack = dismissOverlay)
    FaserfOverlayContainer(
        applySafeInsets = !isTv,
        applyImePadding = true,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(app.flick.tv.ui.components.LocalLauncherSoundSurface provides app.flick.tv.ui.components.LauncherSoundscapeHost.surfaceForOverlay(ecoOverlay)) {
        androidx.compose.foundation.layout.Box(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = ecoOverlay,
            transitionSpec = {
                if (initialState == EcosystemOverlay.None || targetState == EcosystemOverlay.None) {
                    androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                } else {
                    (fadeIn(androidx.compose.animation.core.tween(220, easing = FaserfMotion.EaseEmphasized)) + scaleIn(FaserfMotion.spatialStandard(), initialScale = 0.96f)) togetherWith
                        fadeOut(androidx.compose.animation.core.tween(160))
                }
            },
            label = "faserf_overlay_route_transition",
        ) { target ->
            when (target) {
                EcosystemOverlay.LauncherThreeWay -> {
                    if (!isTv && !BuildConfig.TV_ONLY) {
                        val haSnap by ecosystem.haLiveRepo.state.collectAsState()
                        PhoneSmartHomeSheet(
                            cfg = ecoCfg,
                            entities = haSnap.entities,
                            onToggleEntity = { entity -> scope.launch { ecosystem.haLiveRepo.toggle(entity.entityId) } },
                            onOpenFullHa = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                            onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                            onOpenMedia = { ecosystem.openOverlay(EcosystemOverlay.Music) },
                            onDismiss = dismissOverlay,
                        )
                    } else {
                        renderSettingsHost(null, null)
                    }
                }
                is EcosystemOverlay.LauncherSettings -> renderSettingsHost(target.initialSectionId, target.initialEntryId)
                EcosystemOverlay.WallpaperAndStyle -> {
                    app.flick.tv.style.WallpaperAndStyleScreen(
                        isTv = isTv,
                        configStore = ecosystem.configStore,
                        wallpaperSettings = wallpaperSettings,
                        currentWallpaperUri = currentWallpaperUri,
                        onSaveWallpaperSettings = onSaveWallpaperSettings,
                        onNextWallpaper = onNextWallpaper,
                        onChoosePhotos = onChooseWallpaperPhotos,
                        onChooseFolder = onChooseWallpaperFolder,
                        onOpenHomeSettings = {
                            ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = de.faserf.settingsui.SettingsSchema.SECTION_LAUNCHER))
                        },
                        onMessage = onMessage,
                        onBack = dismissOverlay,
                    )
                }
                is EcosystemOverlay.Media, is EcosystemOverlay.Cinema, EcosystemOverlay.MediaHub -> {
                    val initTab = when (target) {
                        is EcosystemOverlay.Media -> target.initialTab
                        is EcosystemOverlay.Cinema -> "cinema"
                        else -> "discover"
                    }
                    val itemId = (target as? EcosystemOverlay.Media)?.initialItemId ?: (target as? EcosystemOverlay.Cinema)?.initialItemId
                    val srvId = (target as? EcosystemOverlay.Media)?.serverId ?: (target as? EcosystemOverlay.Cinema)?.serverId
                    app.flick.tv.media.UnifiedMediaVirtualAppScreen(
                        ecosystem = ecosystem, isTv = isTv, initialTab = initTab, initialItemId = itemId,
                        initialServerId = srvId, initialVideoId = (target as? EcosystemOverlay.Media)?.initialVideoId,
                        onBack = dismissOverlay, onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                    )
                }
                EcosystemOverlay.Music -> {
                    if (isTv || BuildConfig.TV_ONLY) {
                        de.faserf.mediahub.tv.MusicAudioTvScreen(
                            controller = ecosystem.playbackController,
                            onBackHome = dismissOverlay,
                            onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                            configStore = ecosystem.configStore,
                            initialAiMood = pendingMusicAiMood,
                            onAiMoodConsumed = onMusicAiMoodConsumed,
                        )
                    } else {
                        de.faserf.mediahub.phone.MusicPhoneScreen(
                            controller = ecosystem.playbackController,
                            tier = glassTier,
                            configStore = ecosystem.configStore,
                            isTv = isTv,
                            onBack = dismissOverlay,
                            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                        )
                    }
                }
                is EcosystemOverlay.Shorts -> de.faserf.shortshub.ui.ShortsVirtualAppScreen(
                    ecosystem.shortsHubController, isTv, target.initialUrlOrId, target.initialProvider, target.initialTab, dismissOverlay,
                    onOpenInMedia = { vid -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video", initialVideoId = vid)) },
                    onOpenInMusic = { vid, title, url -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(ecosystem, vid, title, url) },
                )
                is EcosystemOverlay.Video -> {
                    if (!EcosystemGlueHelpers.isNativeVideoEnabled(ecoCfg)) {
                        LaunchedEffect(target.initialVideoId) { ecosystem.launchExternalYouTube(target.initialVideoId); dismissOverlay() }
                    } else {
                        de.faserf.videohub.ui.NativeVideoHubScreen(
                            controller = ecosystem.videoHubController,
                            configStore = ecosystem.configStore,
                            isTv = isTv,
                            onBack = {
                                if (isTv && tvPipMode == TvPipMode.IN_APP_CORNER_DOCK && !target.initialVideoId.isNullOrBlank()) {
                                    dockedVideoId = target.initialVideoId
                                    dockedVideoPip = TvInAppPipState(visible = true, corner = TvPipCorner.BOTTOM_RIGHT, isPlaying = true, title = "Video Hub", subtitle = "In-App PiP")
                                }
                                dismissOverlay()
                            },
                            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = "section_video_bridge")) },
                            onPlayAudioOnly = { vid, title, url -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(ecosystem, vid, title, url) },
                            initialVideoId = target.initialVideoId,
                            finishOnEnded = target.finishOnEnded,
                            onVideoEnded = if (target.finishOnEnded) dismissOverlay else null,
                        )
                    }
                }
                is EcosystemOverlay.Agents -> AgyControlCenterOverlay(
                    ecosystem = ecosystem,
                    ecoCfg = ecoCfg,
                    isTv = isTv,
                    onBack = dismissOverlay,
                )
                is EcosystemOverlay.StoreAndPlugins -> {
                    LaunchedEffect(target.initialTab) {
                        target.initialTab?.takeIf { it.isNotBlank() }?.let { rawTab ->
                            ecosystem.pluginStoreController.selectTab(PluginStoreTab.fromId(rawTab))
                        }
                    }
                    PluginStoreAdaptiveHost(
                        controller = ecosystem.pluginStoreController,
                        isTv = isTv,
                        tvOnly = BuildConfig.TV_ONLY,
                        onBackHome = dismissOverlay,
                        onSyncNow = { scope.launch { ecosystem.pluginStoreController.syncWithMediaHub() } },
                        onExportedJson = { slug, jsonPayload ->
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("$slug-config.json", jsonPayload))
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_SUBJECT, "$slug-config.json")
                                putExtra(Intent.EXTRA_TEXT, jsonPayload)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(Intent.createChooser(share, "$slug-config.json").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                .onFailure { FaserfLogger.w("OverlayHost", "Share sheet failed for plugin JSON", it) }
                            onMessage(context.getString(R.string.store_export_copied, slug))
                        },
                        appsTabContent = {
                            de.faserf.appstore.AppStoreScreen(
                                plugin = ecosystem.pluginRuntime.appStorePlugin,
                                initialAppId = target.initialAppId,
                                onAcceptGplayTos = {
                                    val m = ecosystem.pluginRuntime.appStorePlugin.manifest
                                    val opts = ecosystem.pluginStoreController.configStore.load(m).options.toMutableMap()
                                    opts["gplayapi_tos_accepted"] = true
                                    opts["enable_gplayapi"] = true
                                    ecosystem.pluginStoreController.savePluginConfig(m.slug, opts)
                                    onMessage(context.getString(R.string.store_gplay_tos_accepted))
                                },
                            )
                        },
                    )
                }
                EcosystemOverlay.StreamingHub, is EcosystemOverlay.MessagingHub, is EcosystemOverlay.GoogleHome ->
                    PluginOverlayScreenRouter(
                        target = target,
                        ecosystem = ecosystem,
                        ecoCfg = ecoCfg,
                        isTv = isTv,
                        onBack = dismissOverlay,
                        onMessage = onMessage,
                    )
                EcosystemOverlay.HermesAgent -> de.faserf.hermesjarvis.suite.HermesSuperAppScreen(
                    configStore = ecosystem.configStore,
                    onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                    isFullFleet = BuildConfig.FULL_FLEET,
                    onOpenCoreSurface = { id -> ecosystem.openSurfaceById(id, standalone = false) },
                    onExitHost = dismissOverlay,
                    sharedDomainClient = ecosystem.hermesDomainClient,
                )
                is EcosystemOverlay.VirtualApp -> if (target.appId.lowercase() in setOf("agy", "agy_headless", "coding_fleet", "agents", "antigravity")) {
                    AgyControlCenterOverlay(ecosystem = ecosystem, ecoCfg = ecoCfg, isTv = isTv, onBack = dismissOverlay)
                } else {
                    de.faserf.hermesjarvis.suite.HermesSuperAppScreen(
                        configStore = ecosystem.configStore,
                        onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                        initialVirtualAppId = target.appId,
                        isFullFleet = BuildConfig.FULL_FLEET,
                        onOpenCoreSurface = { id -> ecosystem.openSurfaceById(id, standalone = false) },
                        onExitHost = dismissOverlay,
                        sharedDomainClient = ecosystem.hermesDomainClient,
                    )
                }
                EcosystemOverlay.QrSsoLogin -> app.flick.tv.home.QrSsoLoginDialog(
                    configStore = ecosystem.configStore,
                    onAuthenticated = { user -> onMessage("Signed in as $user") },
                    onDismiss = dismissOverlay,
                )
                EcosystemOverlay.SetupWizard -> {
                    val showQrState = remember { mutableStateOf(false) }
                    val wizardStep by ecosystem.setupWizardStep.collectAsState()
                    if (showQrState.value) {
                        app.flick.tv.home.QrSsoLoginDialog(
                            configStore = ecosystem.configStore,
                            onAuthenticated = { user -> onMessage("Signed in as $user"); showQrState.value = false },
                            onDismiss = { showQrState.value = false },
                        )
                    } else {
                        app.flick.tv.home.SetupWizardDialog(
                            configStore = ecosystem.configStore,
                            onOpenQrLogin = { showQrState.value = true },
                            onRestoreBackup = {
                                scope.launch {
                                    val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(context, ecosystem)
                                    onMessage(res.fold({ it }, { "Restore failed: ${it.message}" }))
                                }
                            },
                            onFinish = dismissOverlay,
                            onSkipSession = {
                                ecosystem.skipSetupForSession()
                                dismissOverlay()
                            },
                            initialStep = wizardStep,
                            onStepChanged = { next -> ecosystem.setSetupWizardStep(next) },
                        )
                    }
                }
                EcosystemOverlay.TvRemote -> de.faserf.launcherux.TvRemoteScreen(
                    configStore = ecosystem.configStore,
                    onSendRemote = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("remote/command", payload.toString()) },
                    onSendMedia = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("media_player/command", payload.toString()) },
                    onBack = dismissOverlay,
                )
                EcosystemOverlay.Updates -> app.flick.tv.updates.UpdatesOverlayContent(
                    ecoCfg = ecoCfg,
                    updateController = updateController,
                    updateState = updateState,
                    scope = scope,
                    dismissOverlay = dismissOverlay,
                    openAndroid = openAndroid,
                    openDocsUrl = openDocsUrl,
                    onMessage = onMessage,
                )
                is EcosystemOverlay.AppUpdated -> app.flick.tv.updates.AppUpdatedOverlayContent(
                    previousVersion = target.previousVersion,
                    ecoCfg = ecoCfg,
                    updateController = updateController,
                    scope = scope,
                    onMoreDetails = {
                        app.flick.tv.updates.UpdatesDeepLinkState.set("device", "1")
                        ecosystem.openOverlay(EcosystemOverlay.Updates)
                    },
                    onDismiss = dismissOverlay,
                )
                EcosystemOverlay.UpdateAvailable -> app.flick.tv.updates.UpdateAvailableOverlayContent(
                    ecoCfg = ecoCfg,
                    updateController = updateController,
                    updateState = updateState,
                    openAndroid = openAndroid,
                    onMoreDetails = {
                        app.flick.tv.updates.UpdatesDeepLinkState.set("device", "1")
                        ecosystem.openOverlay(EcosystemOverlay.Updates)
                    },
                    onOpenFleetUpdates = {
                        app.flick.tv.updates.UpdatesDeepLinkState.set("fleet", "0")
                        ecosystem.openOverlay(EcosystemOverlay.Updates)
                    },
                    onDismiss = dismissOverlay,
                )
                EcosystemOverlay.PrivateDns -> de.faserf.feature.privatedns.PrivateDnsScreen(defaultCustomHostname = ecoCfg.shieldDnsDotHost)
                EcosystemOverlay.NotificationBlocker -> app.flick.tv.notifications.NotificationBlockerScreen(
                    onBack = dismissOverlay,
                    onOpenAiHub = { ecosystem.openOverlay(EcosystemOverlay.AiNotificationHub()) },
                    onMessage = onMessage,
                )
                is EcosystemOverlay.AiNotificationHub -> app.flick.tv.notifications.AiNotificationHubScreen(
                    onBack = dismissOverlay,
                    onOpenBlocker = { ecosystem.openOverlay(EcosystemOverlay.NotificationBlocker) },
                    onMessage = onMessage,
                    initialClusterKey = target.initialClusterKey,
                )
                EcosystemOverlay.RoutineStudio -> app.flick.tv.automation.RoutineStudioScreen(onClose = dismissOverlay)
                EcosystemOverlay.IssueReporter -> app.flick.tv.diagnostics.IssueReporterSettingsScreen(onBack = dismissOverlay, onMessage = onMessage)
                EcosystemOverlay.PwaManager -> de.faserf.pwaengine.PwaManagerScreen(
                    onClose = dismissOverlay,
                    onLaunchPwa = { pwa -> PwaLauncherBridge.tryLaunch(context, "${PwaLauncherBridge.PKG_PREFIX}${pwa.id}") },
                )
                is EcosystemOverlay.HaHybridApp -> app.flick.tv.phone.HaHybridAppScreen(
                    appId = target.appId,
                    onClose = dismissOverlay,
                )
                EcosystemOverlay.HaAppBuilder -> app.flick.tv.settings.HaAppBuilderSheet(
                    onClose = dismissOverlay,
                    onOpenApp = { id -> ecosystem.openOverlay(EcosystemOverlay.HaHybridApp(id)) },
                )
                EcosystemOverlay.IntegrationsHub -> de.faserf.integrations.IntegrationsHubScreen(
                    configStore = ecosystem.configStore,
                    onOpenVirtualAndroid = { ecosystem.openOverlay(EcosystemOverlay.VirtualAndroid()) },
                )
                is EcosystemOverlay.VirtualAndroid -> de.faserf.integrations.virtualandroid.VirtualAndroidScreen(
                    configStore = ecosystem.configStore,
                    initialPackage = target.initialPackage,
                    initialTab = target.initialTab,
                    onOpenMailHub = { ecosystem.openOverlay(EcosystemOverlay.HaHybridApp("mail_hub")) },
                    onClose = dismissOverlay,
                )
                EcosystemOverlay.Tailscale -> de.faserf.integrations.tailscale.TailscaleScreen(apiBaseUrl = ecoCfg.tailscaleApiUrl, apiKey = ecoCfg.tailscaleApiKey)
                EcosystemOverlay.DbfDepartures -> {
                    val firstStation = ecoCfg.dbfFavoriteStations.split(",").map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
                    de.faserf.integrations.dbf.DbfDeparturesScreen(
                        baseUrl = ecoCfg.dbfBaseUrl,
                        station = firstStation,
                        favoriteStations = ecoCfg.dbfFavoriteStations,
                        defaultWalkMinutes = ecoCfg.dbfWalkTimeMinutes,
                        autoLocationEnabled = ecoCfg.dbfAutoLocationEnabled,
                    )
                }
                EcosystemOverlay.None -> Unit
            }
        }
        val showFloatingMiniPlayer = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubMiniPlayerEnabled &&
            ecoOverlay != EcosystemOverlay.None &&
            ecoOverlay != EcosystemOverlay.Music &&
            ecoOverlay !is EcosystemOverlay.Media &&
            ecoOverlay !is EcosystemOverlay.Cinema &&
            ecoOverlay !is EcosystemOverlay.Video
        if (showFloatingMiniPlayer) {
            androidx.compose.foundation.layout.Box(
                modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
            ) {
                app.flick.tv.media.UnifiedMediaMiniPlayerBar(ecosystem = ecosystem)
            }
        }
        val activeDockedVideo = dockedVideoPip
        if (isTv && activeDockedVideo != null && activeDockedVideo.visible && ecoOverlay !is EcosystemOverlay.Video) {
            TvInAppPipHost(
                state = activeDockedVideo,
                onExpand = { val id = dockedVideoId; dockedVideoPip = null; ecosystem.openOverlay(EcosystemOverlay.Video(initialVideoId = id)) },
                onTogglePlayPause = { dockedVideoPip = activeDockedVideo.copy(isPlaying = !activeDockedVideo.isPlaying) },
                onCycleCorner = { dockedVideoPip = activeDockedVideo.copy(corner = activeDockedVideo.corner.next()) },
                onDismiss = { dockedVideoPip = null; dockedVideoId = null },
                tvTier = tvTier,
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) { Text(if (activeDockedVideo.isPlaying) "PLAYING" else "PAUSED") }
            }
        } } } } } }

    pendingPairing?.let { req ->
        AlertDialog(
            onDismissRequest = { ecosystem.answerCastPairing(false) },
            title = { Text(stringResource(R.string.cast_pairing_title)) },
            text = { Text(stringResource(R.string.cast_pairing_body, req.peerName, req.verificationCode)) },
            confirmButton = { Button(onClick = { ecosystem.answerCastPairing(true) }) { Text(stringResource(R.string.cast_pairing_approve)) } },
            dismissButton = { TextButton(onClick = { ecosystem.answerCastPairing(false) }) { Text(stringResource(R.string.cast_pairing_reject)) } },
        )
    }
    val isPlayingHudFlow = remember(ecosystem.playbackController) {
        ecosystem.playbackController.uiState.map { it.isPlaying }.distinctUntilChanged()
    }
    val isPlayingHud by isPlayingHudFlow.collectAsState(initial = false)
    DebugHudOverlay(
        versionName = BuildConfig.VERSION_NAME,
        isTv = isTv,
        serverUrl = ecoCfg.mediaHubUrl,
        playbackLabel = if (isPlayingHud) "PLAY" else "IDLE",
    )
}
