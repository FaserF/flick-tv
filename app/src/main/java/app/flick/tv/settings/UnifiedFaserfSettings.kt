// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.BuildConfig
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.AdaptiveFaserfSettingsHost
import de.faserf.settingsui.SettingsAccountHeader
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsTone

/**
 * Single unified adaptive Settings entrypoint:
 * - Phone: Pixel 11 Pro Android 16/17 M3 Expressive segmented UI
 * - Android TV: Google TV Streamer 420.dp quick-settings -> 2-pane split view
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

    val schema = remember(cfg, tuning, ambilightStatusText, isTv) {
        val osAndLauncher = buildOsAndLauncherSections(
            configStore = configStore,
            tuningStore = tuningStore,
            openIntent = openIntent,
            onOpenCoreSettings = onOpenCoreSettings,
            onOpenScreensaverSettings = onOpenScreensaverSettings,
            onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup,
            onTriggerRestore = onTriggerRestore,
        )
        val remoteAndMedia = buildRemoteAndMediaSections(
            configStore = configStore,
            tuningStore = tuningStore,
            ambilightStatusText = ambilightStatusText,
            onOpenRemote = onOpenRemote,
            onOpenMediaHub = onOpenMediaHub,
            onAmbilightCalibrate = onAmbilightCalibrate,
            onAmbilightRestore = onAmbilightRestore,
        )
        val hermesAndAbout = buildHermesAndAboutSections(
            context = context,
            configStore = configStore,
            onOpenHermes = onOpenHermes,
            onOpenQrLogin = onOpenQrLogin,
            onOpenUpdates = onOpenUpdates,
            onOpenDocsUrl = onOpenDocsUrl,
            onMessage = onMessage,
        )
        val displayDevice = if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            android.os.Build.MODEL.orEmpty().ifBlank { "Smart Home Launcher" }
        } else {
            cfg.deviceName
        }
        SettingsSchema(
            sections = osAndLauncher + remoteAndMedia + hermesAndAbout,
            accountHeader = SettingsAccountHeader(
                displayName = displayDevice,
                subtitle = if (cfg.hermesConfigured) "Connected to Hermes Hub" else "Offline / Local Mode",
                deviceLabel = "v${BuildConfig.VERSION_NAME}",
                initials = displayDevice.take(2).uppercase().ifBlank { "SH" },
                badge = SettingsBadge(if (isTv) "TV" else "Phone", SettingsTone.INFO),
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
