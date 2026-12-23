package app.flick.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfigStore
import de.faserf.ecosystem.auth.DeepLinkTarget
import de.faserf.ecosystem.auth.HaAuthPkceAndDeepLinks
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.launcherux.RemoteBackupSyncClient
import de.faserf.launcherux.VirtualApps
import de.faserf.mediahub.controller.FaserfPlaybackController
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
}

/**
 * Thin glue host isolating all Smart Home Launcher multi-module extensions from upstream `:app`.
 */
class FaserfEcosystemHost(private val context: Context) {
    val configStore = EcosystemConfigStore(context)
    val tuning = TuningConfigStore(context)
    val backupSync = RemoteBackupSyncClient(configStore)
    val playback: FaserfPlaybackController by lazy { FaserfPlaybackController.getOrCreate(context, configStore) }

    @Volatile
    var ambilight: app.flick.tv.ambilight.AmbilightController? = null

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

    fun virtualEntries(installed: List<AppEntry>): List<AppEntry> {
        val pkgSet = installed.map { it.packageName }.toSet()
        return VirtualApps.buildVisibleSpecs(
            launcherTileHidden = configStore.current.launcherTileHidden,
            installedPackages = pkgSet,
            includeTvRemote = de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
        ).map { spec ->
            val iconRes = when (spec.packageName) {
                VirtualApps.LAUNCHER_PKG -> R.drawable.flick_banner
                VirtualApps.MEDIA_HUB_PKG -> R.drawable.banner_media_hub
                VirtualApps.TV_REMOTE_PKG -> android.R.drawable.ic_menu_compass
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
        VirtualApps.LAUNCHER_PKG -> {
            _overlay.value = EcosystemOverlay.LauncherThreeWay
            true
        }
        VirtualApps.MEDIA_HUB_PKG -> {
            _overlay.value = EcosystemOverlay.MediaHub
            true
        }
        VirtualApps.TV_REMOTE_PKG -> {
            _overlay.value = EcosystemOverlay.TvRemote
            true
        }
        VirtualApps.PLAY_STORE_PKG -> {
            val intent = context.packageManager.getLeanbackLaunchIntentForPackage(VirtualApps.REAL_PLAY_STORE_PKG)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://home"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            true
        }
        else -> false
    }

    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val data = intent.data
        if (data != null) {
            handleAuthCallback(data)
            when (val target = HaAuthPkceAndDeepLinks.classifyDeepLink(data.toString())) {
                is DeepLinkTarget.MediaHub, is DeepLinkTarget.OrpheonPass,
                is DeepLinkTarget.ExtensionBundle, is DeepLinkTarget.ExternalMusicShare -> {
                    _overlay.value = EcosystemOverlay.MediaHub
                }
                is DeepLinkTarget.Hermes -> _overlay.value = EcosystemOverlay.HermesAgent
                else -> Unit
            }
        }
        val extraText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        if (intent.action == Intent.ACTION_SEND && extraText.isNotBlank()) {
            when (HaAuthPkceAndDeepLinks.classifyDeepLink(extraText)) {
                is DeepLinkTarget.ExternalMusicShare, is DeepLinkTarget.MediaHub ->
                    _overlay.value = EcosystemOverlay.MediaHub
                is DeepLinkTarget.Hermes -> _overlay.value = EcosystemOverlay.HermesAgent
                else -> _overlay.value = EcosystemOverlay.MediaHub
            }
        }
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
