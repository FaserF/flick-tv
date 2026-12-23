// SPDX-License-Identifier: MIT
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfigStore
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesOfflineCache
import de.faserf.mediahub.MediaTabRepository
import java.io.File
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.launcherux.RemoteBackupSyncClient
import de.faserf.launcherux.VirtualApps
import de.faserf.virtualapps.VirtualAppRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

sealed interface EcosystemOverlay {
    data object None : EcosystemOverlay
    data object LauncherThreeWay : EcosystemOverlay
    data object HermesAgent : EcosystemOverlay
    data object MediaHub : EcosystemOverlay
    data object LauncherSettings : EcosystemOverlay
    data object QrSsoLogin : EcosystemOverlay
    data object SetupWizard : EcosystemOverlay
    data object TvRemote : EcosystemOverlay
    data class VirtualApp(val appId: String) : EcosystemOverlay
}

/**
 * Thin glue host isolating all Smart Home Launcher multi-module extensions from upstream `:app`.
 */
class FaserfEcosystemHost(private val context: Context) {
    val configStore = EcosystemConfigStore(context)
    val tuning = TuningConfigStore(context)
    val backupSync = RemoteBackupSyncClient(configStore)
    val haLiveRepo: HaLiveStateRepository by lazy {
        HaLiveStateRepository(cacheFile = File(context.applicationContext.filesDir, "ha_live_cache_v1.json"))
    }
    val mediaTabRepo: MediaTabRepository by lazy {
        MediaTabRepository(context.applicationContext, configStore)
    }
    val hermesDomainClient: HermesDomainClient by lazy {
        val hub = HermesHubClient(
            baseUrlProvider = { configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } },
            tokenProvider = { configStore.current.hermesToken },
        )
        val cache = HermesOfflineCache(File(context.applicationContext.filesDir, "hermes_domain_cache.json"))
        HermesDomainClient(hub = hub, cache = cache)
    }
    val prewarmer: LauncherPrewarmer by lazy { LauncherPrewarmer(this) }
    val playbackController: de.faserf.mediahub.controller.FaserfPlaybackController by lazy {
        de.faserf.mediahub.controller.FaserfPlaybackController.getOrCreate(context, configStore)
    }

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

    fun startBridge() {
        FaserfLogger.i("EcosystemHost", "Starting HA MQTT bridge service")
        runCatching { HaMqttBridgeService.start(context) }
            .onFailure { FaserfLogger.w("EcosystemHost", "Bridge start skipped: ${it.message}", it) }
    }

    fun openOverlay(target: EcosystemOverlay) {
        _overlay.value = target
    }

    fun closeOverlay() {
        _overlay.value = EcosystemOverlay.None
    }

    fun openSurfaceById(rawId: String, standalone: Boolean = false): Boolean {
        val id = rawId.trim().lowercase()
        val target = when (id) {
            VirtualAppRegistry.CORE_SETTINGS, "central_settings", "launcher_settings" -> EcosystemOverlay.LauncherSettings
            VirtualAppRegistry.CORE_TV_REMOTE, "remote", "tellyscope" -> EcosystemOverlay.TvRemote
            VirtualAppRegistry.CORE_MEDIA_HUB, "revera", "mediahub" -> EcosystemOverlay.MediaHub
            VirtualAppRegistry.CORE_HERMES -> EcosystemOverlay.HermesAgent
            else -> {
                val manifest = VirtualAppRegistry.findById(id) ?: return false
                EcosystemOverlay.VirtualApp(manifest.id)
            }
        }
        launchedStandalone = standalone
        _overlay.value = target
        return true
    }

    fun handleIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val data = intent.data
        if (data?.scheme == "faserf-app") {
            val id = data.host.orEmpty().ifBlank { data.lastPathSegment.orEmpty() }
            if (id.isNotBlank()) return openSurfaceById(id, standalone = true)
        }
        val extraSurface = intent.getStringExtra(AliasIconManager.EXTRA_START_SURFACE)
        if (!extraSurface.isNullOrBlank()) {
            return openSurfaceById(extraSurface, standalone = true)
        }
        val componentSurface = intent.component?.let { cmp ->
            runCatching {
                val info = context.packageManager.getActivityInfo(cmp, PackageManager.GET_META_DATA)
                info.metaData?.getString(AliasIconManager.EXTRA_START_SURFACE)
            }.onFailure {
                FaserfLogger.w("EcosystemHost", "Unable to read activity metadata for ${cmp.className}", it)
            }.getOrNull()
        }
        if (!componentSurface.isNullOrBlank()) {
            return openSurfaceById(componentSurface, standalone = true)
        }
        launchedStandalone = false
        handleAuthCallback(data)
        return false
    }

    fun virtualEntries(installed: List<AppEntry>): List<AppEntry> {
        val pkgSet = installed.map { it.packageName }.toSet()
        val cfg = configStore.current
        return VirtualApps.buildVisibleSpecs(
            launcherTileHidden = cfg.launcherTileHidden,
            installedPackages = pkgSet,
            includeTvRemote = de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride),
            mediaHubNativeEnabled = cfg.mediaHubNativeEnabled,
            mediaHubIconEnabled = cfg.mediaHubIconEnabled,
            hermesIconEnabled = cfg.hermesIconEnabled,
        ).map { spec ->
            val iconRes = when (spec.packageName) {
                VirtualApps.LAUNCHER_PKG, VirtualApps.SETTINGS_PKG -> R.drawable.banner_virtual_settings
                VirtualApps.MEDIA_HUB_PKG -> R.drawable.banner_media_hub
                VirtualApps.HERMES_PKG -> R.drawable.banner_virtual_hermes
                VirtualApps.TV_REMOTE_PKG -> R.drawable.banner_virtual_remote
                else -> R.drawable.banner_play_store
            }
            AppEntry(
                packageName = spec.packageName,
                name = spec.label,
                artwork = ContextCompat.getDrawable(context, iconRes),
                system = false,
                artworkIsBanner = true,
                canUninstall = false,
            )
        }
    }

    fun interceptLaunch(packageName: String): Boolean = when (packageName) {
        VirtualApps.LAUNCHER_PKG, VirtualApps.SETTINGS_PKG -> {
            launchedStandalone = false
            _overlay.value = EcosystemOverlay.LauncherSettings
            true
        }
        VirtualApps.MEDIA_HUB_PKG -> {
            launchedStandalone = false
            _overlay.value = EcosystemOverlay.MediaHub
            true
        }
        VirtualApps.HERMES_PKG -> {
            launchedStandalone = false
            _overlay.value = EcosystemOverlay.HermesAgent
            true
        }
        VirtualApps.TV_REMOTE_PKG -> {
            launchedStandalone = false
            _overlay.value = EcosystemOverlay.TvRemote
            true
        }
        VirtualApps.PLAY_STORE_PKG -> {
            val intent = context.packageManager.getLeanbackLaunchIntentForPackage(VirtualApps.REAL_PLAY_STORE_PKG)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://home"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
                .onFailure { FaserfLogger.w("EcosystemHost", "Play Store launch failed", it) }
            true
        }
        else -> false
    }

    fun handleAuthCallback(uri: Uri?) {
        if (uri == null) return
        val token = uri.getQueryParameter("token") ?: uri.getQueryParameter("code") ?: return
        val scheme = uri.scheme.orEmpty()
        if (scheme == "revera") {
            configStore.update { it.copy(mediaHubToken = token) }
        } else {
            configStore.update { it.copy(haToken = token) }
        }
        FaserfLogger.i("AuthCallback", "Stored auth token for scheme=$scheme")
    }
}
