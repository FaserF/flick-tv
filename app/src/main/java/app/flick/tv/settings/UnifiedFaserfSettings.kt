// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.BuildConfig
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfigStore
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.settingsui.AdaptiveFaserfSettingsHost
import de.faserf.settingsui.SettingsAccountHeader
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsDeviceSwitcher
import de.faserf.settingsui.SettingsDeviceTarget
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsTone
import org.json.JSONObject

/**
 * Abstraction routing setting mutations either to the local [EcosystemConfigStore]
 * (republishing snapshot over HA MQTT) or to a remote sibling Launcher over MQTT.
 */
internal class SettingsMutator(
    val cfg: FaserfRuntimeConfig,
    val isRemote: Boolean,
    private val configStore: EcosystemConfigStore,
    private val onLocalChanged: () -> Unit,
    private val onRemotePatch: (JSONObject) -> Unit,
) {
    fun patch(key: String, value: Any, localTransform: (FaserfRuntimeConfig) -> FaserfRuntimeConfig) {
        if (isRemote) {
            onRemotePatch(JSONObject().put(key, value))
        } else {
            configStore.update(localTransform)
            onLocalChanged()
        }
    }

    fun updateLocalOnly(localTransform: (FaserfRuntimeConfig) -> FaserfRuntimeConfig) {
        configStore.update(localTransform)
        if (!isRemote) onLocalChanged()
    }
}

/**
 * Single unified adaptive Settings entrypoint:
 * - Phone: Pixel 11 Pro Android 16/17 M3 Expressive segmented UI
 * - Android TV: Google TV Streamer 420.dp quick-settings -> 2-pane split view
 * - Fleet Device Switcher: remotely inspect & patch sibling Launchers over HA MQTT
 */
@Composable
fun UnifiedFaserfSettingsHost(
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    ambilightStatusText: String,
    openIntent: (Intent) -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onAmbilightCalibrate: () -> Unit,
    onAmbilightRestore: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cfg by configStore.state.collectAsState()
    val tuning by tuningStore.state.collectAsState()
    val isTv = !DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
    val remoteBridge = remember { HaMqttBridgeService.remoteSettingsOrNull() }
    val remoteDevices by (remoteBridge?.remoteDevices ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    var selectedDeviceId by remember(cfg.deviceId) { mutableStateOf(cfg.deviceId) }
    val isEditingRemote = selectedDeviceId != cfg.deviceId
    val selectedRemote = remoteDevices.firstOrNull { it.deviceId == selectedDeviceId }
    val activeCfg = remember(cfg, selectedRemote, isEditingRemote) {
        if (isEditingRemote && selectedRemote != null) {
            FaserfRuntimeConfig.applyJsonPatch(cfg, JSONObject(selectedRemote.settings))
        } else {
            cfg
        }
    }
    val activeDeviceLabel = if (isEditingRemote) {
        selectedRemote?.deviceName ?: selectedDeviceId
    } else if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
        android.os.Build.MODEL.orEmpty().ifBlank { "Smart Home Launcher" }
    } else {
        cfg.deviceName
    }
    val mutator = remember(activeCfg, isEditingRemote, selectedDeviceId, activeDeviceLabel, isTv, remoteBridge) {
        SettingsMutator(
            cfg = activeCfg,
            isRemote = isEditingRemote,
            configStore = configStore,
            onLocalChanged = { remoteBridge?.publishLocalSnapshot(if (isTv) "android-tv" else "android") },
            onRemotePatch = { patch ->
                remoteBridge?.sendRemotePatch(selectedDeviceId, patch)
                onMessage("Sent update to $activeDeviceLabel")
            },
        )
    }

    val deviceSwitcher = remember(cfg.deviceId, cfg.deviceName, isTv, remoteDevices, selectedDeviceId) {
        val list = buildList {
            add(SettingsDeviceTarget(cfg.deviceId, cfg.deviceName, if (isTv) "android-tv" else "android", online = true, isLocal = true))
            remoteDevices.forEach { d ->
                add(SettingsDeviceTarget(d.deviceId, d.deviceName, d.platform, online = true, isLocal = false))
            }
        }
        if (list.size > 1) {
            SettingsDeviceSwitcher(list, selectedDeviceId) { selectedDeviceId = it }
        } else {
            null
        }
    }

    val schema = remember(context, activeCfg, tuning, ambilightStatusText, isTv, deviceSwitcher, activeDeviceLabel, isEditingRemote, mutator) {
        val osAndLauncher = buildOsAndLauncherSections(
            context = context,
            mutator = mutator,
            tuningStore = tuningStore,
            openIntent = openIntent,
            onOpenCoreSettings = onOpenCoreSettings,
            onOpenScreensaverSettings = onOpenScreensaverSettings,
            onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup,
            onTriggerRestore = onTriggerRestore,
        )
        val remoteAndMedia = buildRemoteAndMediaSections(
            mutator = mutator,
            tuningStore = tuningStore,
            ambilightStatusText = ambilightStatusText,
            onOpenRemote = onOpenRemote,
            onOpenMediaHub = onOpenMediaHub,
            onAmbilightCalibrate = onAmbilightCalibrate,
            onAmbilightRestore = onAmbilightRestore,
        )
        val hermesAndAbout = buildHermesAndAboutSections(
            context = context,
            mutator = mutator,
            onOpenHermes = onOpenHermes,
            onOpenQrLogin = onOpenQrLogin,
            onOpenUpdates = onOpenUpdates,
            onOpenDocsUrl = onOpenDocsUrl,
            onMessage = onMessage,
        )
        SettingsSchema(
            sections = osAndLauncher + remoteAndMedia + hermesAndAbout,
            deviceSwitcher = deviceSwitcher,
            accountHeader = SettingsAccountHeader(
                displayName = activeDeviceLabel,
                subtitle = when {
                    isEditingRemote -> "Remote device via HA MQTT"
                    cfg.mqttConfigured -> "Synced via HA MQTT"
                    else -> "Local Mode (configure HA MQTT to sync)"
                },
                deviceLabel = "v${BuildConfig.VERSION_NAME}",
                initials = activeDeviceLabel.take(2).uppercase().ifBlank { "SH" },
                badge = SettingsBadge(if (isEditingRemote) "Remote" else if (isTv) "TV" else "Phone", SettingsTone.INFO),
                onClick = onOpenQrLogin,
            ),
        )
    }

    AdaptiveFaserfSettingsHost(
        schema = schema,
        title = "Settings",
        isTv = isTv,
        isDark = true,
        onExit = onExit,
        modifier = modifier,
    )
}
