package app.flick.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.launcherux.RemoteBackupSyncClient
import de.faserf.launcherux.VirtualApps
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
    val backupSync = RemoteBackupSyncClient(configStore)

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

/**
 * Runtime ADB configuration receiver for zero-hardcoding provisioning & redacted log dumps.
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
                    FaserfLogger.i("ConfigReceiver", "CONFIG_APPLIED=${host.configStore.redactedSummaryJson()}")
                }.onFailure { err ->
                    FaserfLogger.w("ConfigReceiver", "CONFIG_ERROR=${err.message}", err)
                }
            }
            "dump_config" -> FaserfLogger.i("ConfigReceiver", "CONFIG_STATE=${host.configStore.redactedSummaryJson()}")
            "dump_logs" -> FaserfLogger.i("ConfigReceiver", "LOGS_JSON=${FaserfLogger.snapshotJson(40)}")
            "dump_log_counts" -> FaserfLogger.i("ConfigReceiver", "LOG_COUNTS=${FaserfLogger.countsJson()}")
            "dump_errors" -> FaserfLogger.i("ConfigReceiver", "ERRORS_JSON=${FaserfLogger.snapshotJson(40, FaserfLogger.Level.WARNING)}")
            "open_overlay" -> {
                when (intent.getStringExtra("target")) {
                    "launcher" -> host.openOverlay(EcosystemOverlay.LauncherThreeWay)
                    "hermes" -> host.openOverlay(EcosystemOverlay.HermesAgent)
                    "media_hub" -> host.openOverlay(EcosystemOverlay.MediaHub)
                    "settings" -> host.openOverlay(EcosystemOverlay.LauncherSettings)
                    "qr_login" -> host.openOverlay(EcosystemOverlay.QrSsoLogin)
                    "wizard" -> host.openOverlay(EcosystemOverlay.SetupWizard)
                    "tv_remote" -> host.openOverlay(EcosystemOverlay.TvRemote)
                    else -> host.closeOverlay()
                }
            }
            else -> FaserfLogger.w("ConfigReceiver", "UNKNOWN_CONFIG_CMD=$cmd")
        }
    }

    companion object {
        const val ACTION_CONFIG_CMD = "de.fabiseitz.launcher.CONFIG_CMD"
    }
}
