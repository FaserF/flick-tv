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
import de.faserf.cinema.ui.CinemaHubScreen
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfig
import de.faserf.designsystem.components.FaserfOverlayContainer
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.pluginstore.PluginStoreAdaptiveHost
import de.faserf.pluginstore.PluginStoreTab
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

    app.flick.tv.ui.PredictiveBackScrubContainer(
        enabled = ecoOverlay != EcosystemOverlay.None,
        onBack = dismissOverlay,
    ) {
    FaserfOverlayContainer(
        applySafeInsets = !isTv,
        applyImePadding = true,
    ) {
        AnimatedContent(
            targetState = ecoOverlay,
            transitionSpec = {
                (fadeIn(FaserfMotion.fastTween()) + scaleIn(FaserfMotion.containerMorph(), initialScale = 0.94f)) togetherWith
                    (fadeOut(FaserfMotion.fastTween()) + scaleOut(FaserfMotion.predictiveBack(), targetScale = 0.96f))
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
                        val ambiStatus = remember(tuning.ambilightEnabled, tuning.ambilightProfile, ecosystem.ambilight) {
                            val st = ecosystem.ambilightStatus()
                            val ctrl = st.optString("controller", "Idle / HA Controlled")
                            "$ctrl · ${st.optInt("budget_used")}/${st.optInt("budget_daily")}"
                        }
                        UnifiedFaserfSettingsHost(
                            configStore = ecosystem.configStore,
                            tuningStore = ecosystem.tuning,
                            ambilightStatusText = ambiStatus,
                            cinemaSettings = cinemaSettings,
                            onUpdateCinemaSettings = { transform -> ecosystem.cinemaSettingsStore.update(transform) },
                            updateState = updateState,
                            castBoundPort = castBoundPort,
                            pairedCastPeers = pairedCastPeers,
                            onUnpairCastPeer = { peerId -> ecosystem.unpairCastPeer(peerId) },
                            openIntent = openAndroid,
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
                            onResetDefaultLayout = onResetDefaultLayout,
                            onTriggerBackup = onTriggerBackup,
                            onTriggerRestore = onTriggerRestore,
                            onAmbilightCalibrate = { ecosystem.triggerAmbilightCalibrate() },
                            onAmbilightRestore = { ecosystem.triggerAmbilightRestore() },
                            onOpenDocsUrl = openDocsUrl,
                            onMessage = onMessage,
                            onExit = dismissOverlay,
                        )
                    }
                }
                is EcosystemOverlay.LauncherSettings -> {
                    val ambiStatus = remember(tuning.ambilightEnabled, tuning.ambilightProfile, ecosystem.ambilight) {
                        val st = ecosystem.ambilightStatus()
                        val ctrl = st.optString("controller", "Idle / HA Controlled")
                        "$ctrl · ${st.optInt("budget_used")}/${st.optInt("budget_daily")}"
                    }
                    UnifiedFaserfSettingsHost(
                        configStore = ecosystem.configStore,
                        tuningStore = ecosystem.tuning,
                        ambilightStatusText = ambiStatus,
                        cinemaSettings = cinemaSettings,
                        onUpdateCinemaSettings = { transform -> ecosystem.cinemaSettingsStore.update(transform) },
                        updateState = updateState,
                        castBoundPort = castBoundPort,
                        pairedCastPeers = pairedCastPeers,
                        onUnpairCastPeer = { peerId -> ecosystem.unpairCastPeer(peerId) },
                        openIntent = openAndroid,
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
                        onResetDefaultLayout = onResetDefaultLayout,
                        onTriggerBackup = onTriggerBackup,
                        onTriggerRestore = onTriggerRestore,
                        onAmbilightCalibrate = { ecosystem.triggerAmbilightCalibrate() },
                        onAmbilightRestore = { ecosystem.triggerAmbilightRestore() },
                        onOpenDocsUrl = openDocsUrl,
                        onMessage = onMessage,
                        onExit = dismissOverlay,
                        initialSectionId = target.initialSectionId,
                        onOpenWallpaperAndStyle = { ecosystem.openOverlay(EcosystemOverlay.WallpaperAndStyle) },
                        onOpenPwaManager = { ecosystem.openOverlay(EcosystemOverlay.PwaManager) },
                    )
                }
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
                            onBack = dismissOverlay,
                            onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                        )
                    }
                }
                is EcosystemOverlay.Video -> {
                    if (!EcosystemGlueHelpers.isNativeVideoEnabled(ecoCfg)) {
                        LaunchedEffect(target.initialVideoId) { ecosystem.launchExternalYouTube(target.initialVideoId); dismissOverlay() }
                    } else {
                        de.faserf.videohub.ui.NativeVideoHubScreen(
                            controller = ecosystem.videoHubController,
                            configStore = ecosystem.configStore,
                            isTv = isTv,
                            onBack = dismissOverlay,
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
                is EcosystemOverlay.VirtualApp -> if (target.appId.lowercase() in setOf("agy", "agy_headless", "agents", "antigravity")) {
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
                        )
                    }
                }
                EcosystemOverlay.TvRemote -> de.faserf.launcherux.TvRemoteScreen(
                    configStore = ecosystem.configStore,
                    onSendRemote = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("remote/command", payload.toString()) },
                    onSendMedia = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("media_player/command", payload.toString()) },
                    onBack = dismissOverlay,
                )
                EcosystemOverlay.Updates -> {
                    val fleet = de.faserf.hamqtt.HaMqttBridgeService.fleetUpdaterOrNull()
                    val items by (fleet?.allItems ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
                    val checking by (fleet?.isChecking ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()
                    val morpheRun by (fleet?.morpheLastRun ?: remember { kotlinx.coroutines.flow.MutableStateFlow(null) }).collectAsState()
                    val installedApps = remember(fleet) { fleet?.installedAppSummaries().orEmpty() }
                    LaunchedEffect(updateController) {
                        if (updateController != null && updateState.phase == app.flick.tv.updates.UpdatePhase.Idle) updateController.check()
                    }
                    LaunchedEffect(fleet) { if (fleet != null && items.isEmpty()) fleet.checkAll() }
                    val sizeLabel = updateState.release?.let { android.text.format.Formatter.formatShortFileSize(context, it.size) }
                    val permNeeded = updateState.phase == app.flick.tv.updates.UpdatePhase.Ready && !context.packageManager.canRequestPackageInstalls()
                    val otaModel = app.flick.tv.updates.mapUpdateStateToOtaModel(
                        state = updateState,
                        buildLabel = "${BuildConfig.TARGET_ABI}${if (BuildConfig.FULL_FLEET) " · fullFleet" else ""}",
                        downloadSizeLabel = sizeLabel,
                        permissionNeeded = permNeeded,
                    )
                    val fleetContent: (@Composable () -> Unit)? = if (fleet != null) {
                        {
                            de.faserf.updater.ui.CentralizedUpdateScreen(
                                items = items, localDeviceId = ecoCfg.deviceId, isChecking = checking,
                                morpheConfigured = ecoCfg.morpheConfigured, morpheLastRun = morpheRun, installedApps = installedApps,
                                onBack = dismissOverlay,
                                onCheckAll = { scope.launch { fleet.checkAll() } },
                                onUpdateItem = { item -> scope.launch { fleet.runUpdate(item) } },
                                onCancelItem = { item ->
                                    updateController?.cancel()
                                    scope.launch {
                                        runCatching { fleet.haClient.callUpdateService("cancel", item.id) }
                                            .onFailure { FaserfLogger.w("OverlayHost", "Cancel update failed for ${item.id}", it) }
                                    }
                                    onMessage(context.getString(R.string.update_cancelled, item.title))
                                },
                                onSkipItem = { item -> scope.launch { fleet.haClient.callUpdateService("skip", item.id) } },
                                onUpdateAll = { pending -> scope.launch { pending.forEach { fleet.runUpdate(it) } } },
                                onTriggerMorpheRebuild = { scope.launch { fleet.triggerMorpheRebuild(); onMessage("Morphe rebuild triggered") } },
                                onAddCustomSource = { src ->
                                    fleet.addAndSyncCustomSource(src); scope.launch { fleet.checkAll() }
                                    onMessage("Added ${src.name} and synced across fleet")
                                },
                                onOpenUrl = openDocsUrl,
                            )
                        }
                    } else null
                    de.faserf.updater.ui.FaserfOtaUpdateScreen(
                        model = otaModel,
                        onBack = dismissOverlay,
                        onCheck = { updateController?.check() },
                        onDownload = { updateController?.download() },
                        onInstall = { updateController?.install(onPermissionRequired = openAndroid) },
                        onCancel = { updateController?.cancel() },
                        onRequestPermission = {
                            openAndroid(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                        },
                        onOpenReleasePage = { openDocsUrl("https://github.com/${ecoCfg.launcherRepo}/releases/latest") },
                        fleetTabContent = fleetContent,
                    )
                }
                EcosystemOverlay.PrivateDns -> de.faserf.feature.privatedns.PrivateDnsScreen(defaultCustomHostname = ecoCfg.shieldDnsDotHost)
                EcosystemOverlay.NotificationBlocker -> app.flick.tv.notifications.NotificationBlockerScreen(onBack = dismissOverlay, onMessage = onMessage)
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
                EcosystemOverlay.IntegrationsHub -> de.faserf.integrations.IntegrationsHubScreen(configStore = ecosystem.configStore)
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
    }
    }

    pendingPairing?.let { req ->
        AlertDialog(
            onDismissRequest = { ecosystem.answerCastPairing(false) },
            title = { Text(stringResource(R.string.cast_pairing_title)) },
            text = { Text(stringResource(R.string.cast_pairing_body, req.peerName, req.verificationCode)) },
            confirmButton = { Button(onClick = { ecosystem.answerCastPairing(true) }) { Text(stringResource(R.string.cast_pairing_approve)) } },
            dismissButton = { TextButton(onClick = { ecosystem.answerCastPairing(false) }) { Text(stringResource(R.string.cast_pairing_reject)) } },
        )
    }
    val pb by ecosystem.playbackController.uiState.collectAsState()
    DebugHudOverlay(
        versionName = BuildConfig.VERSION_NAME,
        isTv = isTv,
        serverUrl = ecoCfg.mediaHubUrl,
        playbackLabel = if (pb.isPlaying) "PLAY" else "IDLE",
    )
}
