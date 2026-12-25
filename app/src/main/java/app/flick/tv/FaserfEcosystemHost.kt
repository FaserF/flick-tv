// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import app.flick.tv.cast.GoogleCastNsdBridge
import app.flick.tv.cast.NsdCastDiscovery
import app.flick.tv.cast.UniversalHandoffCoordinator
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.homeassistant.toHaControl
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.JsonFileCastPairedPeerStore
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.transport.CastClientSessionInfo
import de.faserf.cast.transport.CastPairingRequest
import de.faserf.cast.transport.CastReceiverHandler
import de.faserf.cast.transport.CastReceiverServer
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfigStore
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesOfflineCache
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.launcherux.RemoteBackupSyncClient
import de.faserf.launcherux.VirtualApps
import de.faserf.mediahub.MediaTabRepository
import de.faserf.pluginstore.AndroidPluginSecretVault
import de.faserf.pluginstore.BundledOfficialPluginsLoader
import de.faserf.pluginstore.PluginStoreController
import de.faserf.videohub.VideoHubController
import de.faserf.virtualapps.VirtualAppRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Thin glue host isolating all Smart Home Launcher multi-module extensions from upstream `:app`.
 * Hosts centralized `CastReceiverServer` + `NsdCastDiscovery` alongside `TvCompanionServer`.
 */
class FaserfEcosystemHost(private val context: Context) {
    val configStore = EcosystemConfigStore.get(context)
    val tuning = TuningConfigStore(context)
    val backupSync = RemoteBackupSyncClient(configStore)
    val haLiveRepo: HaLiveStateRepository by lazy {
        HaLiveStateRepository(
            cacheFile = File(context.applicationContext.filesDir, "ha_live_cache_v1.json"),
            context = context.applicationContext,
        )
    }
    val mediaTabRepo: MediaTabRepository by lazy {
        MediaTabRepository(context.applicationContext, configStore)
    }
    val hermesDomainClient: HermesDomainClient by lazy {
        HermesDomainClient(
            hub = HermesHubClient({ configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } }, { configStore.current.hermesToken }),
            cache = HermesOfflineCache(File(context.applicationContext.filesDir, "hermes_domain_cache.json")),
        )
    }
    val prewarmer: LauncherPrewarmer by lazy { LauncherPrewarmer(this, context.applicationContext) }
    val playbackController: de.faserf.mediahub.controller.FaserfPlaybackController by lazy { de.faserf.mediahub.controller.FaserfPlaybackController.getOrCreate(context, configStore, castDiscovery = castDiscovery, castPairedPeerStore = castPeerStore) }
    val cinemaSettingsStore: CinemaSettingsStore by lazy { CinemaSettingsStore(context.applicationContext) }
    val cinemaVaultManager: CinemaVaultManager by lazy { CinemaVaultManager(context.applicationContext) }
    val cinemaOfflineStore: CinemaOfflineStore by lazy { CinemaOfflineStore(context.applicationContext) }
    val cinemaCoordinator: CinemaSessionCoordinator by lazy {
        CinemaSessionCoordinator(context.applicationContext, cinemaVaultManager, cinemaSettingsStore, castPeerRegistry = castDiscovery.registry, pairedStore = castPeerStore)
    }
    val unifiedContinueRepo: de.faserf.cinema.state.UnifiedContinueRepository by lazy {
        de.faserf.cinema.state.UnifiedContinueRepository(context.applicationContext, cinemaCoordinator)
    }
    val videoHubController: VideoHubController by lazy {
        VideoHubController(gateway = de.faserf.videohub.NativeVideoHubGateway(context.applicationContext, configStore, ComponentName(context.applicationContext, LauncherNotificationListenerService::class.java), { configStore.current.mediaHubUrl }, { configStore.current.mediaHubToken }), initialPreferredBackend = configStore.current.videoBackendPreference)
    }
    val shortsHubController: de.faserf.shortshub.ShortsHubController by lazy {
        val appCtx = context.applicationContext
        val vault = de.faserf.videoengine.auth.VideoAuthVault(de.faserf.videoengine.auth.SharedPrefsVideoKeyValueStore.createEncrypted(appCtx, "faserf_video_oauth_vault"))
        val library = de.faserf.videoengine.auth.LocalVideoLibraryStore(de.faserf.videoengine.auth.SharedPrefsVideoKeyValueStore.createEncrypted(appCtx, "faserf_video_library"))
        val innerTube = de.faserf.videoengine.innertube.InnerTubeClient(accessTokenProvider = { vault.currentSession()?.accessToken.orEmpty() })
        de.faserf.shortshub.ShortsHubController(
            storageDir = File(appCtx.filesDir, "shorts_hub"),
            innerTube = innerTube,
            sessionVault = de.faserf.shortshub.providers.EncryptedProviderSessionVault(appCtx),
            hasYouTubeVaultAuth = { vault.currentSession()?.accessToken?.isNotBlank() == true },
            localVideoLibrary = library,
            hermesUrlProvider = { configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } },
            hermesTokenProvider = { configStore.current.hermesToken },
            mediaHubUrlProvider = { configStore.current.mediaHubUrl },
            mediaHubTokenProvider = { configStore.current.mediaHubToken },
        )
    }

    init {
        de.faserf.cinema.state.CinemaTrailerRouter.nativeTrailerLauncher = { videoId ->
            openVideoOrBridge(videoId, finishOnEnded = true, nativeOnly = true)
        }
        ioScope.launch {
            configStore.state.collect {
                de.faserf.integrations.virtualandroid.VirtualAndroidNotificationBridge.syncFromConfig(
                    context.applicationContext,
                    configStore,
                )
            }
        }
    }
    val googleCastBridge: GoogleCastNsdBridge by lazy { GoogleCastNsdBridge(context.applicationContext) }
    val universalHandoff: UniversalHandoffCoordinator by lazy {
        UniversalHandoffCoordinator(
            context = context.applicationContext,
            configStore = configStore,
            faserfDiscovery = castDiscovery,
            googleCastBridge = googleCastBridge,
            haLiveRepo = haLiveRepo,
            peerStore = castPeerStore,
            onPauseLocalMedia = { if (playbackController.uiState.value.isPlaying) playbackController.togglePlayPause() },
        ).also { de.faserf.common.handoff.UniversalHandoffBridgeHost.instance = it }
    }
    val agyController: de.faserf.antigravity.AgyFeatureController by lazy {
        de.faserf.antigravity.AgyFeatureController(
            context = context.applicationContext,
            configProvider = { configStore.current },
        )
    }
    internal val pluginRuntime: PluginRuntimeBinder by lazy {
        PluginRuntimeBinder(context = context.applicationContext, ecosystem = this)
    }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bundledPluginsBootstrapped = java.util.concurrent.atomic.AtomicBoolean(false)

    val eyeCare: app.flick.tv.eyecare.EyeCareEcosystemCoordinator by lazy {
        app.flick.tv.eyecare.EyeCareEcosystemCoordinator(context = context.applicationContext, ecosystem = this)
    }

    val pluginStoreController: PluginStoreController by lazy {
        PluginStoreController(
            ecosystemConfigStore = configStore,
            storageDir = File(context.applicationContext.filesDir, "plugins_config"),
            secretVault = AndroidPluginSecretVault(context.applicationContext),
            autoSyncScope = ioScope,
            onPluginsSyncChanged = { devId, reason ->
                de.faserf.hamqtt.PluginRelayRouter.notifyPluginsSyncChanged(devId, reason)
            },
        )
    }

    /** Schedules bundled YAML plugin manifest loading on [Dispatchers.IO] without blocking the main thread. */
    fun bootstrapBundledPlugins() {
        if (!bundledPluginsBootstrapped.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        ioScope.launch {
            runCatching {
                val ctrl = pluginStoreController
                BundledOfficialPluginsLoader.loadFromAssets(appContext.assets)?.let { ctrl.bootstrapCatalog(it) }
            }.onFailure { err ->
                bundledPluginsBootstrapped.set(false)
                if (err is CancellationException) throw err
                FaserfLogger.w("EcosystemHost", "Failed loading bundled plugins: ${err.message}", err)
            }
        }
    }

    val castPeerStore: JsonFileCastPairedPeerStore by lazy {
        JsonFileCastPairedPeerStore(File(context.applicationContext.filesDir, "cast_paired_peers.json"))
    }
    val castDiscovery: NsdCastDiscovery by lazy { NsdCastDiscovery(context.applicationContext) }
    private val _pairedCastPeers = MutableStateFlow<List<CastPairedPeer>>(emptyList())
    val pairedCastPeers: StateFlow<List<CastPairedPeer>> = _pairedCastPeers.asStateFlow()
    private val _castBoundPort = MutableStateFlow(-1)
    val castBoundPort: StateFlow<Int> = _castBoundPort.asStateFlow()
    private val _pendingCastPairing = MutableStateFlow<CastPairingRequest?>(null)
    val pendingCastPairing: StateFlow<CastPairingRequest?> = _pendingCastPairing.asStateFlow()
    @Volatile
    private var pendingPairingDeferred: CompletableDeferred<Boolean>? = null
    @Volatile
    private var castReceiverServer: CastReceiverServer? = null

    @Volatile
    var ambilight: app.flick.tv.ambilight.AmbilightController? = null

    @Volatile
    var launchedStandalone: Boolean = false
        private set

    fun ambilightStatus(): JSONObject = ambilight?.status()
        ?: JSONObject().put("ok", true).put("running", false).put("mode", "uninitialized")

    fun triggerAmbilightCalibrate(): JSONObject {
        val ctrl = ambilight ?: return JSONObject().put("ok", false).put("error", "Ambilight not initialized")
        ctrl.startCalibration()
        return JSONObject().put("ok", true).put("action", "calibrate_started")
    }

    fun triggerAmbilightRestore(): JSONObject {
        val ctrl = ambilight ?: return JSONObject().put("ok", false).put("error", "Ambilight not initialized")
        ctrl.restoreAndPause()
        return JSONObject().put("ok", true).put("action", "restore_queued")
    }

    private val _overlay = MutableStateFlow<EcosystemOverlay>(EcosystemOverlay.None)
    val overlay: StateFlow<EcosystemOverlay> = _overlay.asStateFlow()
    private val _setupSessionSkipped = MutableStateFlow(false)
    val setupSessionSkipped: StateFlow<Boolean> = _setupSessionSkipped.asStateFlow()
    private val _setupWizardStep = MutableStateFlow(app.flick.tv.home.SetupStep.WELCOME)
    val setupWizardStep: StateFlow<app.flick.tv.home.SetupStep> = _setupWizardStep.asStateFlow()
    private val _requestedTab = MutableStateFlow<app.flick.tv.home.LauncherTab?>(null)
    val requestedTab: StateFlow<app.flick.tv.home.LauncherTab?> = _requestedTab.asStateFlow()
    fun requestTab(tab: app.flick.tv.home.LauncherTab) { _requestedTab.value = tab }
    fun clearRequestedTab() { _requestedTab.value = null }

    fun setSetupWizardStep(step: app.flick.tv.home.SetupStep) {
        _setupWizardStep.value = step
    }

    fun openSetupWizard(step: app.flick.tv.home.SetupStep = app.flick.tv.home.SetupStep.WELCOME) {
        _setupSessionSkipped.value = false
        _setupWizardStep.value = step
        openOverlay(EcosystemOverlay.SetupWizard)
    }

    /** Closes Initial Setup for the current session only; it will reappear on the next cold start. */
    fun skipSetupForSession() {
        _setupSessionSkipped.value = true
    }

    fun clearSetupSessionSkip() {
        _setupSessionSkipped.value = false
    }

    @Volatile
    private var bridgeStarted = false

    fun startBridge() {
        runCatching { app.flick.tv.audio.OnnxAudioSeparationBinding.register() }
        de.faserf.common.handoff.UniversalHandoffBridgeHost.instance = universalHandoff
        de.faserf.hamqtt.RemoteSettingsSyncBridge.phonePrefsExporter = {
            app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).exportSyncJson()
        }
        de.faserf.hamqtt.RemoteSettingsSyncBridge.phonePrefsApplier = { patch ->
            app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).applySyncPatch(patch)
        }
        if (!bridgeStarted) {
            bridgeStarted = true
            FaserfLogger.i("EcosystemHost", "Starting HA MQTT bridge & centralized Cast receiver")
            runCatching { HaMqttBridgeService.start(context) }
                .onFailure {
                    bridgeStarted = false
                    FaserfLogger.w("EcosystemHost", "Bridge start skipped: ${it.message}", it)
                }
            runCatching { de.faserf.hamqtt.AutomationRuntimeBridge.ensureInitialized(context) }
                .onFailure { FaserfLogger.w("EcosystemHost", "Automation bridge init skipped: ${it.message}", it) }
            pluginRuntime.startSyncAndMonitors()
        }
        startCastReceiver()
    }

    fun startCastReceiver() {
        if (castReceiverServer?.isRunning == true) return
        refreshPairedCastPeers()
        val cfg = configStore.current
        val receiverName = cfg.deviceName.ifBlank { android.os.Build.MODEL.orEmpty().ifBlank { "Smart Home Launcher" } }
        val server = CastReceiverServer(
            receiverId = cfg.deviceId,
            receiverName = receiverName,
            peerStore = castPeerStore,
            capabilities = NsdCastDiscovery.DEFAULT_CAPABILITIES,
            expectedHubFingerprint = EcosystemGlueHelpers.hubFingerprint(cfg),
            handler = object : CastReceiverHandler {
                override suspend fun onPairingRequest(request: CastPairingRequest): Boolean {
                    val deferred = CompletableDeferred<Boolean>()
                    pendingPairingDeferred = deferred
                    _pendingCastPairing.value = request
                    val accepted = try { deferred.await() } finally {
                        pendingPairingDeferred = null
                        _pendingCastPairing.value = null
                    }
                    if (accepted) refreshPairedCastPeers()
                    return accepted
                }

                override suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand) {
                    FaserfLogger.i("CastReceiver", "Received ${command::class.simpleName} from ${session.peerName}")
                    EcosystemGlueHelpers.dispatchCastReceiverCommand(
                        context = context,
                        command = command,
                        videoBackendPreference = configStore.current.videoBackendPreference,
                        playbackController = playbackController,
                        sendEvent = { ev -> castReceiverServer?.sendEvent(session.sessionId, ev) },
                        callbacks = EcosystemGlueHelpers.buildCastLoadCallbacks(this@FaserfEcosystemHost) { ev ->
                            castReceiverServer?.sendEvent(session.sessionId, ev)
                        },
                    )
                }
            },
        )
        runCatching {
            val port = server.start()
            castReceiverServer = server
            _castBoundPort.value = port
            castDiscovery.start()
            googleCastBridge.start()
            castDiscovery.advertise(
                CastServiceAnnouncement(
                    id = cfg.deviceId,
                    name = receiverName,
                    host = EcosystemGlueHelpers.resolveCastAdvertiseIpv4(),
                    port = port,
                    wsPath = CastProtocol.DEFAULT_WS_PATH,
                    capabilities = NsdCastDiscovery.DEFAULT_CAPABILITIES,
                    source = CastDiscoverySource.MDNS,
                ),
            )
            FaserfLogger.i("EcosystemHost", "CastReceiverServer listening on :$port")
        }.onFailure { FaserfLogger.w("EcosystemHost", "CastReceiverServer start failed: ${it.message}", it) }
    }

    /** Converts live HA entities into [HaControl] items for phone Universal Search. */
    fun liveHaControls(): List<HaControl> = haLiveRepo.state.value.entities.map { it.toHaControl() }

    /** Interactive physical HA devices only (excludes automations, scenes, scripts, sensors). */
    fun liveHaDeviceEntities(): List<de.faserf.ecosystem.ha.HaLiveEntity> =
        haLiveRepo.state.value.entities.filter {
            it.domain in de.faserf.ecosystem.ha.HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS
        }

    fun answerCastPairing(accepted: Boolean) {
        pendingPairingDeferred?.complete(accepted)
    }

    fun unpairCastPeer(peerId: String) {
        castReceiverServer?.unpairPeer(peerId) ?: castPeerStore.remove(peerId)
        refreshPairedCastPeers()
    }

    private fun refreshPairedCastPeers() {
        _pairedCastPeers.value = runCatching { castPeerStore.getAll() }.getOrDefault(emptyList())
    }

    fun openOverlay(target: EcosystemOverlay, standalone: Boolean = launchedStandalone) {
        launchedStandalone = standalone
        _overlay.value = target
        universalHandoff.reportActiveContext(target::class.simpleName.orEmpty(), target::class.simpleName.orEmpty())
    }

    fun closeOverlay() {
        _overlay.value = EcosystemOverlay.None
    }

    fun openMusicWithPayload(trackIdOrQuery: String, standalone: Boolean = launchedStandalone) {
        val clean = trackIdOrQuery.trim()
        if (clean.isNotBlank()) {
            playbackController.connect()
            playbackController.searchCatalog(clean)
        }
        openOverlay(EcosystemOverlay.Music, standalone)
    }

    suspend fun syncCinemaVault() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            de.faserf.common.UnifiedMediaCredentials.syncFromMediaHub(configStore)
            cinemaVaultManager.syncFromEcosystemConfig()
            cinemaVaultManager.ensureAllUserIdsResolved()
            unifiedContinueRepo.refresh()
        }.onFailure { FaserfLogger.w("EcosystemHost", "Cinema vault sync failed: ${it.message}", it) }
    }

    fun onForegroundChanged(active: Boolean) {
        prewarmer.onForegroundChanged(active)
        if (active) {
            haLiveRepo.resume()
            playbackController.resumeSocket()
            ioScope.launch { runCatching { unifiedContinueRepo.refresh() } }
            if (castReceiverServer?.isRunning == true) {
                runCatching { castDiscovery.start() }
                runCatching { universalHandoff.startDiscovery() }
                runCatching { de.faserf.mediahub.cast.SpotifyConnectReceiverManager.get(context) { configStore.current.deviceName }.start() }
            }
        } else {
            haLiveRepo.pause()
            playbackController.pauseSocket()
            runCatching { castDiscovery.stop() }
            runCatching { universalHandoff.stopDiscovery() }
            if (configStore.current.agyPluginEnabled) runCatching { agyController.wsClient.close() }
        }
    }

    fun openVideoOrBridge(urlOrId: String? = null, finishOnEnded: Boolean = false, nativeOnly: Boolean = false): Boolean {
        if (EcosystemGlueHelpers.isNativeVideoEnabled(configStore.current)) {
            openOverlay(EcosystemOverlay.Video(initialVideoId = urlOrId?.takeIf { it.isNotBlank() }, finishOnEnded = finishOnEnded), standalone = false)
            return true
        }
        return if (nativeOnly) false else launchExternalYouTube(urlOrId)
    }

    fun launchExternalYouTube(urlOrId: String? = null): Boolean = EcosystemGlueHelpers.launchExternalYouTube(context, configStore.current.videoBackendPreference, urlOrId)

    fun openSurfaceById(rawId: String, standalone: Boolean = false): Boolean {
        val id = rawId.trim().lowercase()
        if (id == VirtualAppRegistry.CORE_VIDEO || id == "video" || id == "youtube") return openVideoOrBridge()
        if (id == VirtualAppRegistry.CORE_HERMES && !standalone && AresCompanionBridge.isInstalled(context)) {
            if (AresCompanionBridge.openQuickChatOrFallback(context)) return true
        }
        val target = when (id) {
            VirtualAppRegistry.CORE_SETTINGS, "central_settings", "launcher_settings" -> EcosystemOverlay.LauncherSettings()
            VirtualAppRegistry.CORE_TV_REMOTE, "remote" -> EcosystemOverlay.TvRemote
            VirtualAppRegistry.CORE_MEDIA -> EcosystemOverlay.Media()
            VirtualAppRegistry.CORE_CINEMA, "media_hub", "mediahub" -> EcosystemOverlay.Media(initialTab = "cinema")
            VirtualAppRegistry.CORE_MUSIC -> EcosystemOverlay.Music
            VirtualAppRegistry.CORE_SHORTS, "shorts", "shorts_hub", "reels" -> EcosystemOverlay.Shorts()
            VirtualAppRegistry.CORE_HERMES -> EcosystemOverlay.HermesAgent
            "updates", "fleet_updates" -> EcosystemOverlay.Updates
            "private_dns", "privatedns", "dns" -> EcosystemOverlay.PrivateDns
            "integrations", "integrations_hub" -> EcosystemOverlay.IntegrationsHub
            "tailscale" -> EcosystemOverlay.Tailscale
            "dbf", "dbf_departures" -> EcosystemOverlay.DbfDepartures
            "notification_blocker", "notif_blocker" -> EcosystemOverlay.NotificationBlocker
            "ai_notifications", "ai-notifications", "notif_hub", "notification_hub" -> EcosystemOverlay.AiNotificationHub()
            "routines", "routine_studio", "automation", "automations" -> EcosystemOverlay.RoutineStudio
            "issue_reporter", "diagnostics" -> EcosystemOverlay.IssueReporter
            "pwa", "pwa_manager", "web_apps" -> EcosystemOverlay.PwaManager
            "store", "plugins", "plugin_store" -> EcosystemOverlay.StoreAndPlugins()
            "app_store", "app-store", "appstore" -> EcosystemOverlay.StoreAndPlugins(initialTab = "apps")
            "streaming_hub", "streaming-hub", "streaming" -> EcosystemOverlay.Media(initialTab = "streaming")
            "messaging_hub", "messaging-hub", "messaging", "messages" -> EcosystemOverlay.MessagingHub()
            "google_home", "google-home", "googlehome" -> EcosystemOverlay.GoogleHome()
            VirtualAppRegistry.CORE_VIRTUAL_ANDROID, "virtual-android", "cloud_android", "cloud-android" -> EcosystemOverlay.VirtualAndroid()
            "agents", "agy", "antigravity", "agy_headless", "coding_fleet" -> EcosystemOverlay.Agents()
            else -> {
                val manifest = VirtualAppRegistry.findById(id) ?: return false
                EcosystemOverlay.VirtualApp(manifest.id)
            }
        }
        if (!standalone && !BuildConfig.TV_ONLY && de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride)) {
            if (VirtualAppHostActivity.launch(context, id)) return true
        }
        launchedStandalone = standalone
        _overlay.value = target
        return true
    }

    fun handleIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if (EcosystemGlueHelpers.handleNfcHandoffIfPresent(intent, this)) return true
        val data = intent.data
        val scheme = data?.scheme?.lowercase().orEmpty()
        if (scheme in setOf("faserf-app", "http", "https", "smarthome-launcher", "homeassistant") &&
            EcosystemDeepLinkRouter.dispatch(context, data!!, this, standalone = true)
        ) return true
        if (data?.scheme.equals("mediahub", ignoreCase = true) && data?.host.equals("recognize", ignoreCase = true)) { openOverlay(EcosystemOverlay.Music, standalone = true); return true }
        if (PassDeepLinkHandler.isPassUri(data)) { PassDeepLinkHandler.handle(data!!, configStore, ioScope); return true }
        val extraSurface = intent.getStringExtra(AliasIconManager.EXTRA_START_SURFACE)
        if (!extraSurface.isNullOrBlank()) return openSurfaceById(extraSurface, standalone = true)
        val componentSurface = intent.component?.let { cmp ->
            runCatching { context.packageManager.getActivityInfo(cmp, PackageManager.GET_META_DATA).metaData?.getString(AliasIconManager.EXTRA_START_SURFACE) }
                .onFailure { FaserfLogger.w("EcosystemHost", "Unable to read activity metadata for ${cmp.className}", it) }
                .getOrNull()
        }
        if (!componentSurface.isNullOrBlank()) return openSurfaceById(componentSurface, standalone = true)
        launchedStandalone = false
        handleAuthCallback(data)
        return false
    }

    fun virtualEntries(installed: List<AppEntry>): List<AppEntry> {
        val cfg = configStore.current
        val isPhone = !BuildConfig.TV_ONLY && de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
        val registryEntries = app.flick.tv.apps.VirtualAppCatalogueBuilder.buildAll(context, cfg, isTv = !isPhone)
        val all = registryEntries + SystemLauncherBridge.buildVirtualEntry(context) + PwaLauncherBridge.buildAppEntries(context)
        return all.distinctBy { it.packageName }
    }

    fun interceptLaunch(packageName: String): Boolean {
        if (packageName == SystemLauncherBridge.PKG_SYSTEM_LAUNCHER) return SystemLauncherBridge.launchOriginalOsLauncherOnce(context)
        if (PwaLauncherBridge.tryLaunch(context, packageName)) return true
        VirtualAppRegistry.allApps.firstOrNull { it.virtualPackage.equals(packageName, ignoreCase = true) }?.let { app ->
            return openSurfaceById(app.id, standalone = false)
        }
        val surface = when (packageName) {
            VirtualApps.LAUNCHER_PKG, VirtualApps.SETTINGS_PKG -> "settings"
            VirtualApps.CINEMA_PKG -> "cinema"
            "de.faserf.virtual.media" -> "media"
            "de.faserf.virtual.integrations" -> "integrations"
            "de.faserf.virtual.updates" -> "updates"
            VirtualApps.MUSIC_PKG, VirtualApps.MEDIA_HUB_PKG -> "music"
            "de.faserf.virtual.shorts" -> "shorts"
            "de.faserf.virtual.android" -> "virtual_android"
            VirtualApps.VIDEO_PKG -> return openVideoOrBridge()
            VirtualApps.HERMES_PKG -> "hermes"
            VirtualApps.AUTOMATIONS_PKG, "de.faserf.virtual.automations" -> "automations"
            "de.faserf.virtual.hermes.agy" -> "agents"
            VirtualApps.TV_REMOTE_PKG -> "tv_remote"
            VirtualApps.PLAY_STORE_PKG -> {
                if (configStore.current.appStoreEnabled) return openSurfaceById("app_store", standalone = false)
                val intent = (context.packageManager.getLeanbackLaunchIntentForPackage(VirtualApps.REAL_PLAY_STORE_PKG) ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://home"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }.onFailure { FaserfLogger.w("EcosystemHost", "Play Store launch failed", it) }
                return true
            }
            else -> return false
        }
        return openSurfaceById(surface, standalone = false)
    }

    fun handleAuthCallback(uri: Uri?) =
        NativeAuthClaimClient.handleCallback(uri, configStore, ioScope) { pluginRuntime.triggerPluginSync() }
}
