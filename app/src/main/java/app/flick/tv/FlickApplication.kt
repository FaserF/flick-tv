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
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
        // Defer non-critical background initialization past the first rendered frame.
        // Foreground services (HaMqttBridgeService) are started strictly from MainActivity.onStart()
        // so Android 12-16 background starts never crash with ForegroundServiceStartNotAllowedException.
        appScope.launch {
            delay(400L)
            runCatching {
                ecosystem.ambilight = app.flick.tv.ambilight.AmbilightController(
                    context = this@FlickApplication,
                    ecosystemStore = ecosystem.configStore,
                    tuningStore = ecosystem.tuning,
                )
            }
            runCatching { CinemaWatchNextSyncWorker.schedulePeriodic(this@FlickApplication) }
            runCatching { app.flick.tv.diagnostics.LauncherIssueReporterBridge.processPendingAsync(this@FlickApplication) }
            runCatching { PwaLauncherBridge.startMediaBridge(appScope) }
            runCatching {
                val isTv = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                if (!isTv) app.flick.tv.style.DynamicLockscreenWallpaperController.start(this@FlickApplication)
            }
            runCatching { de.faserf.feature.pixelai.LauncherAppFunctionsBridge.publishDynamicShortcuts(this@FlickApplication) }
            runCatching {
                val isDe = de.faserf.common.FaserfLocaleManager.resolveLocale(
                    de.faserf.common.FaserfLocaleManager.readPersistedMode(this@FlickApplication),
                ).language.equals("de", ignoreCase = true)
                de.faserf.notify.android.FaserfNotificationChannelRegistry.registerAll(this@FlickApplication, isGerman = isDe)
            }
            runCatching {
                val updatePrefs = UpdatePreferencesStore(this@FlickApplication)
                updatePrefs.persistDevChannelIfNeeded(BuildConfig.VERSION_NAME)
                val repo = ecosystem.configStore.current.launcherRepo.trim().ifBlank { "FaserF/smarthome-launcher" }
                if (updatePrefs.backgroundNotificationsEnabled) {
                    UpdateWorker.schedule(
                        context = this@FlickApplication,
                        ownerRepo = repo,
                        channel = if (updatePrefs.includePrerelease) UpdateChannel.DEV else UpdateChannel.STABLE,
                        policy = AutoUpdatePolicy.CHECK_ONLY,
                        wifiOnly = updatePrefs.wifiOnlyMeteredGuard,
                        flavor = if (BuildConfig.FULL_FLEET) "fullfleet" else null,
                        interval = updatePrefs.scheduleInterval,
                    )
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { app.flick.tv.phone.PhoneIconCache.trim(level) }
            runCatching { imageLoader.memoryCache?.trimMemory(level) }
        }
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
                    .maxSizePercent(if (lowRam) 0.14 else 0.22)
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
