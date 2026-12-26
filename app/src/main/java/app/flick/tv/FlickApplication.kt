package app.flick.tv

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import app.flick.tv.updates.UpdateForegroundCoordinator
import de.faserf.cinema.watchnext.CinemaWatchNextSyncWorker
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.ecosystem.platform.FaserfMemoryPressureGovernor
import de.faserf.ecosystem.platform.MemoryTrimSeverity
import de.faserf.feature.pixelai.LauncherAppFunctionHost
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.updater.AutoUpdatePolicy
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

class FlickApplication : Application(), ImageLoaderFactory {
    val runtime: FlickRuntime by lazy { FlickRuntime(this) }
    val ecosystem: FaserfEcosystemHost by lazy { FaserfEcosystemHost(this) }
    private val appScope = CoroutineScope(SupervisorJob() + app.flick.tv.platform.TvBackgroundDispatcher.dispatcher)

    private val _trimMemoryEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val trimMemoryEvents: SharedFlow<Int> = _trimMemoryEvents.asSharedFlow()

    val isLowRamDevice: Boolean by lazy {
        val am = getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        am?.isLowRamDevice == true || (info.totalMem in 1L..3_500_000_000L)
    }

    override fun onCreate() {
        super.onCreate()
        UpdateForegroundCoordinator.install(this)
        app.flick.tv.diagnostics.LauncherIssueReporterBridge.install(this)
        FaserfMemoryPressureGovernor.install(this)
        FaserfMemoryPressureGovernor.registerEvictor("tv_artwork_cache", priority = 85) { severity ->
            runCatching { app.flick.tv.apps.TvAndPhoneDiskArtworkCache.trim(severity) }
        }
        FaserfMemoryPressureGovernor.registerEvictor("phone_icon_cache", priority = 80) { severity ->
            val level = when (severity) {
                MemoryTrimSeverity.CRITICAL -> ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
                MemoryTrimSeverity.MODERATE -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                MemoryTrimSeverity.SOFT_BACKGROUND -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
            }
            runCatching { app.flick.tv.phone.PhoneIconCache.trim(level) }
        }
        FaserfMemoryPressureGovernor.registerEvictor("coil_image_cache", priority = 70) { severity ->
            val memCache = runCatching { imageLoader.memoryCache }.getOrNull() ?: return@registerEvictor
            when (severity) {
                MemoryTrimSeverity.CRITICAL -> memCache.clear()
                MemoryTrimSeverity.MODERATE -> memCache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                MemoryTrimSeverity.SOFT_BACKGROUND -> memCache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            }
        }
        // Defer non-critical background initialization past the first rendered frame.
        // Foreground services (HaMqttBridgeService) are started strictly from MainActivity.onStart()
        // so Android 12-16 background starts never crash with ForegroundServiceStartNotAllowedException.
        appScope.launch {
            delay(1_200L)
            if (ecosystem.tuning.current.ambilightEnabled && ecosystem.isPluginActive("ambilight-spatial")) {
                runCatching { ecosystem.ensureAmbilight() }
            }
            if (ecosystem.isPluginActive("eye-care-wellbeing")) {
                runCatching { ecosystem.eyeCare.start() }
            }
            runCatching { CinemaWatchNextSyncWorker.schedulePeriodic(this@FlickApplication) }
            runCatching { app.flick.tv.backup.AutoBackupScheduler.syncWithConfig(this@FlickApplication) }
            runCatching { app.flick.tv.diagnostics.LauncherIssueReporterBridge.processPendingAsync(this@FlickApplication) }
            runCatching { PwaLauncherBridge.startMediaBridge(appScope) }
            runCatching {
                val isTv = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                if (!isTv) app.flick.tv.style.DynamicLockscreenWallpaperController.start(this@FlickApplication)
            }
            runCatching { bindAppFunctionsHost() }
            runCatching { LauncherAppFunctionsBridge.publishDynamicShortcuts(this@FlickApplication) }
            if (BuildConfig.FULL_FLEET && !BuildConfig.TV_ONLY) {
                runCatching {
                    val cls = Class.forName("app.flick.tv.audio.OnnxAudioSeparationBinding")
                    val instance = cls.getField("INSTANCE").get(null)
                    cls.getMethod("register", android.content.Context::class.java)
                        .invoke(instance, this@FlickApplication)
                }
            }
            if (!BuildConfig.TV_ONLY) {
                runCatching {
                    val eco = ecosystem.configStore.current
                    val plCfg = de.faserf.hamqtt.phonelink.PhoneLinkConfigStore(this@FlickApplication)
                    plCfg.syncFromEcosystem(eco.hermesHubUrl.ifBlank { eco.hermesUrl }, eco.hermesToken)
                    if (plCfg.enabled) {
                        de.faserf.hamqtt.phonelink.PhoneLinkService.start(this@FlickApplication)
                    }
                }
            }
            runCatching {
                val isDe = de.faserf.common.FaserfLocaleManager.resolveLocale(
                    de.faserf.common.FaserfLocaleManager.readPersistedMode(this@FlickApplication),
                ).language.equals("de", ignoreCase = true)
                de.faserf.notify.android.FaserfNotificationChannelRegistry.registerAll(this@FlickApplication, isGerman = isDe)
                de.faserf.notify.android.VirtualAppNotificationRegistry.registerAll(this@FlickApplication, isGerman = isDe)
            }
            runCatching {
                val updatePrefs = UpdatePreferencesStore(this@FlickApplication)
                val otaSettings = app.flick.tv.updates.LauncherOtaSettings(this@FlickApplication)
                updatePrefs.persistDevChannelIfNeeded(BuildConfig.VERSION_NAME)
                if (UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME) && otaSettings.channel == UpdateChannel.STABLE) {
                    otaSettings.setChannel(UpdateChannel.DEV)
                }
                if (updatePrefs.backgroundNotificationsEnabled && otaSettings.checkIntervalHours > 0) {
                    app.flick.tv.updates.LauncherOtaScheduler.reschedule(this@FlickApplication)
                    app.flick.tv.updates.LauncherOtaScheduler.scheduleStartupCheck(this@FlickApplication, delaySeconds = 30L)
                } else {
                    app.flick.tv.updates.LauncherOtaScheduler.cancelAll(this@FlickApplication)
                }
            }
        }
    }

    private fun bindAppFunctionsHost() {
        LauncherAppFunctionsBridge.bindHost(object : LauncherAppFunctionHost {
            override suspend fun toggleHaEntity(entityId: String): Result<String> = runCatching {
                val ok = ecosystem.haLiveRepo.toggle(entityId)
                check(ok) { "Failed to toggle $entityId" }
                "toggled:$entityId"
            }

            override suspend fun activateHaScene(sceneId: String): Result<String> = runCatching {
                runtime.homeAssistant.runScene(sceneId)
                "scene:$sceneId"
            }

            override suspend fun executeRoutine(routineId: String): Result<String> = runCatching {
                val engine = AutomationRuntimeBridge.ensureInitialized(this@FlickApplication)
                val record = engine.testRun(routineId) ?: error("Routine not found: $routineId")
                if (record.allSucceeded) "routine_ok:$routineId" else "routine_partial:$routineId"
            }

            override suspend fun mediaControl(action: String): Result<String> = runCatching {
                val ctl = ecosystem.playbackController
                when (action.lowercase()) {
                    "play" -> if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                    "pause" -> if (ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                    "next" -> ctl.skipNext()
                    "prev", "previous" -> ctl.skipPrevious()
                    else -> ctl.togglePlayPause()
                }
                "media:$action"
            }

            override suspend fun mediaSearch(query: String): Result<String> = runCatching {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"))
                "media_search:$query"
            }

            override suspend fun tvRemoteAction(action: String): Result<String> = runCatching {
                ecosystem.openOverlay(EcosystemOverlay.TvRemote)
                "tv_remote:$action"
            }
        })
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        FaserfMemoryPressureGovernor.dispatchTrim(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            _trimMemoryEvents.tryEmit(level)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val lowRam = isLowRamDevice
        return ImageLoader.Builder(this)
            .okHttpClient { FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 12_000) }
            .respectCacheHeaders(false)
            .allowRgb565(true)
            .crossfade(false)
            .bitmapFactoryMaxParallelism(if (lowRam) 2 else 4)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (lowRam) 0.10 else 0.22)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(if (lowRam) 48L * 1024L * 1024L else 128L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
