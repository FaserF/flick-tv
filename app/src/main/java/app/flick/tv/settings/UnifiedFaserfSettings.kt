// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import app.flick.tv.R
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.AdaptiveFaserfSettingsHost
import de.faserf.settingsui.SettingsAccountHeader
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsTone

/**
 * Single unified adaptive Settings entrypoint exposing OS, Launcher, Remote,
 * Cinema (~49 V3 settings + Subtitles), Video Bridge (4-tier backend),
 * Servers & Cast paired devices, Music Hub, Hermes Core-6, and GPL-3.0 Credits.
 */
@Composable
fun UnifiedFaserfSettingsHost(
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    ambilightStatusText: String,
    cinemaSettings: CinemaSettings = CinemaSettings(),
    onUpdateCinemaSettings: ((CinemaSettings) -> CinemaSettings) -> Unit = {},
    castBoundPort: Int = -1,
    pairedCastPeers: List<CastPairedPeer> = emptyList(),
    onUnpairCastPeer: (String) -> Unit = {},
    openIntent: (Intent) -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenCinema: () -> Unit = onOpenMediaHub,
    onOpenVideo: () -> Unit = {},
    onOpenStore: () -> Unit = {},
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
    val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
    var showCredits by remember { mutableStateOf(false) }

    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }
    val exportCinemaJson: () -> Unit = {
        val json = cinemaSettings.exportJson()
        clipboard?.setPrimaryClip(ClipData.newPlainText("CinemaSettings", json))
        onMessage(context.getString(R.string.msg_cinema_json_copied))
    }
    val importCinemaJson: () -> Unit = {
        val raw = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        if (raw.isBlank()) {
            onMessage(context.getString(R.string.msg_clipboard_empty))
        } else {
            runCatching { CinemaSettings.importJson(raw) }
                .onSuccess { imported ->
                    onUpdateCinemaSettings { imported }
                    onMessage(context.getString(R.string.msg_cinema_json_imported))
                }
                .onFailure { onMessage(context.getString(R.string.msg_cinema_json_invalid)) }
        }
    }

    val schema = remember(context, cfg, tuning, ambilightStatusText, isTv, cinemaSettings, castBoundPort, pairedCastPeers) {
        val osAndLauncher = buildOsAndLauncherSections(
            context = context,
            configStore = configStore,
            tuningStore = tuningStore,
            openIntent = openIntent,
            onOpenCoreSettings = onOpenCoreSettings,
            onOpenScreensaverSettings = onOpenScreensaverSettings,
            onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup,
            onTriggerRestore = onTriggerRestore,
        )
        val cinemaSection = buildCinemaSection(cinemaSettings, onUpdateCinemaSettings, onOpenCinema, exportCinemaJson, importCinemaJson)
        val subtitlesSection = buildCinemaSubtitlesSection(cinemaSettings, onUpdateCinemaSettings)
        val videoSection = buildVideoBackendSection(context, configStore, onOpenVideo, onMessage)
        val serversSection = buildServersAndCastSection(configStore, castBoundPort, pairedCastPeers, onUnpairCastPeer, onOpenCinema, onOpenQrLogin)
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
            onOpenCredits = { showCredits = true },
            onMessage = onMessage,
        )
        val displayDevice = if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            android.os.Build.MODEL.orEmpty().ifBlank { "Smart Home Launcher" }
        } else {
            cfg.deviceName
        }
        val storeSection = de.faserf.settingsui.SettingsSection(
            id = "section_store_plugins",
            title = "Store & Plugins",
            subtitle = "Official plugins, Audio Extensions, GitHub plugins & AI Studio",
            iconKey = "apps",
            iconTint = SettingsTone.TEAL,
            order = 7,
            keywords = listOf("store", "plugins", "extensions", "marketplace", "github", "studio", "ai"),
            groups = listOf(
                de.faserf.settingsui.SettingsCardGroup(
                    id = "store_plugins_group",
                    title = "Marketplace & Configuration",
                    entries = listOf(
                        de.faserf.settingsui.SettingsEntry.Action(
                            id = "open_store_plugins",
                            title = "Open Store & Plugins",
                            summary = "Configure Media Hub, Jellyfin/Emby, Seerr & Home Assistant built-ins or install third-party plugins",
                            iconKey = "apps",
                            iconTint = SettingsTone.TEAL,
                            onClick = onOpenStore,
                        ),
                    ),
                ),
            ),
        )
        SettingsSchema(
            sections = (osAndLauncher + cinemaSection + subtitlesSection + videoSection + serversSection + storeSection + remoteAndMedia + hermesAndAbout)
                .sortedBy { it.order },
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

    if (showCredits) {
        OpenSourceCreditsDialog(onDismiss = { showCredits = false })
    }
}
