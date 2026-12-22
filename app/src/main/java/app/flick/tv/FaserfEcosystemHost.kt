package app.flick.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.projectivyux.RemoteBackupSyncClient
import de.faserf.projectivyux.VirtualApps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

sealed interface EcosystemOverlay {
    data object None : EcosystemOverlay
    data object LauncherThreeWay : EcosystemOverlay
    data object HermesAgent : EcosystemOverlay
    data object MediaHub : EcosystemOverlay
    data object ProjectivySettings : EcosystemOverlay
}

/**
 * Thin glue host isolating all FaserF multi-module extensions from upstream `:app` code.
 */
class FaserfEcosystemHost(private val context: Context) {
    val configStore = EcosystemConfigStore(context)
    val backupSync = RemoteBackupSyncClient(configStore)

    private val _overlay = MutableStateFlow<EcosystemOverlay>(EcosystemOverlay.None)
    val overlay: StateFlow<EcosystemOverlay> = _overlay.asStateFlow()

    fun startBridge() {
        runCatching { HaMqttBridgeService.start(context) }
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
        ).map { spec ->
            val iconRes = when (spec.packageName) {
                VirtualApps.LAUNCHER_PKG -> R.drawable.flick_banner
                VirtualApps.MEDIA_HUB_PKG -> android.R.drawable.ic_media_play
                else -> android.R.drawable.sym_def_app_icon
            }
            AppEntry(
                packageName = spec.packageName,
                name = spec.label,
                artwork = ContextCompat.getDrawable(context, iconRes),
                system = false,
                artworkIsBanner = spec.packageName == VirtualApps.LAUNCHER_PKG,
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
        VirtualApps.PLAY_STORE_PKG -> {
            val intent = context.packageManager.getLeanbackLaunchIntentForPackage(VirtualApps.REAL_PLAY_STORE_PKG)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://home"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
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
    }
}

/**
 * Runtime ADB configuration receiver for zero-hardcoding provisioning.
 * Usage: `adb shell am broadcast -a de.fabiseitz.launcher.CONFIG_CMD --es cmd apply_json --es json '{...}'`
 */
class FaserfConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CONFIG_CMD) return
        val host = (context.applicationContext as? FlickApplication)?.ecosystem ?: return
        when (val cmd = intent.getStringExtra("cmd").orEmpty()) {
            "apply_json" -> {
                val raw = intent.getStringExtra("json").orEmpty()
                runCatching {
                    host.configStore.applyJsonPatch(JSONObject(raw))
                    HaMqttBridgeService.start(context, raw)
                    Log.i(TAG, "CONFIG_APPLIED=${host.configStore.redactedSummaryJson()}")
                }.onFailure { err ->
                    Log.w(TAG, "CONFIG_ERROR=${err.message}")
                }
            }
            "dump_config" -> Log.i(TAG, "CONFIG_STATE=${host.configStore.redactedSummaryJson()}")
            "open_overlay" -> {
                when (intent.getStringExtra("target")) {
                    "launcher" -> host.openOverlay(EcosystemOverlay.LauncherThreeWay)
                    "hermes" -> host.openOverlay(EcosystemOverlay.HermesAgent)
                    "media_hub" -> host.openOverlay(EcosystemOverlay.MediaHub)
                    "settings" -> host.openOverlay(EcosystemOverlay.ProjectivySettings)
                    else -> host.closeOverlay()
                }
            }
            else -> Log.w(TAG, "UNKNOWN_CONFIG_CMD=$cmd")
        }
    }

    companion object {
        const val ACTION_CONFIG_CMD = "de.fabiseitz.launcher.CONFIG_CMD"
        private const val TAG = "FaserfConfig"
    }
}
