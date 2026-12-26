// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.DesktopSettingsPillarId
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.SettingsTopPillarSpec
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopHotkeyConfig
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.updates.AppcastItem
import de.faserf.desktop.updates.WindowsUpdater
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * Unified Desktop Settings organized by the canonical 5 pillars from [SettingsTopPillarSpec]:
 * 1. Windows Settings (`ms-settings:` deep links, permissions, autostart)
 * 2. Launcher Settings (wallpaper style, language, TV/display/HDR/audio/mpv, hotkeys, backup)
 * 3. In-App Settings (Media Hub, Seerr, Account Sync, MQTT, Cast peers, Plugin Store)
 * 4. Updates (Appcast updater & GitHub releases link)
 * 5. About (Version, Release Date, Repo & Docs links via `FaserfGithubLinks`)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsView(
    state: DesktopUiState,
    controller: DesktopAppController,
    onOpenSetupWizard: () -> Unit = {},
    remoteAgentState: RemoteAgentPanelState = RemoteAgentPanelState(),
    remoteAgentCallbacks: RemoteAgentPanelCallbacks = RemoteAgentPanelCallbacks(),
) {
    val cinema = state.preferences.cinema
    val pairedPeers by controller.cast.pairedPeers.collectAsState()
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    val localDeviceId = remember {
        runCatching { java.net.InetAddress.getLocalHost().hostName.ifBlank { "windows-desktop" } }.getOrDefault("windows-desktop")
    }
    val localRemoteProvider = remember(localDeviceId, controller) {
        de.faserf.desktop.state.DesktopRemoteSettingsProvider(
            deviceId = localDeviceId,
            deviceName = localDeviceId,
            preferencesProvider = { controller.state.value.preferences },
            onUpdatePreferences = { block -> controller.updatePreferences(block) },
        )
    }
    val desktopHaWs = remember(localRemoteProvider) {
        de.faserf.desktop.companion.DesktopHaSyncClient(
            localSchemaProvider = { localRemoteProvider.buildSchema() },
            localMutator = { req -> localRemoteProvider.applyMutation(req) },
        )
    }
    val remoteSession = remember(localDeviceId, desktopHaWs, scope) {
        de.faserf.remotesettings.RemoteSettingsSessionManager(
            localDeviceId = localDeviceId,
            localDeviceName = localDeviceId,
            localPlatform = de.faserf.remotesettings.RemoteDevicePlatform.WINDOWS_DESKTOP,
            transport = de.faserf.remotesettings.HybridRemoteSettingsTransport(haTransport = desktopHaWs),
            scope = scope,
        )
    }
    val remoteState by remoteSession.state.collectAsState()
    androidx.compose.runtime.DisposableEffect(remoteSession, desktopHaWs, state.preferences.haUrl) {
        val haTok = controller.getSecret("ha_access_token")
        val haSec = controller.getSecret("ha_device_secret").ifBlank { haTok }
        if (state.preferences.haUrl.isNotBlank() && haTok.isNotBlank()) {
            desktopHaWs.connect(state.preferences.haUrl, haTok, localDeviceId, haSec)
        }
        remoteSession.start()
        onDispose {
            remoteSession.stop()
            desktopHaWs.disconnect()
        }
    }
    var activePillar by remember { mutableStateOf(DesktopSettingsPillarId.OS_SETTINGS) }
    var mediaHubUrl by remember(state.preferences.mediaHubBaseUrl) { mutableStateOf(state.preferences.mediaHubBaseUrl) }
    var accountUrl by remember(state.preferences.launcherAccountBaseUrl) { mutableStateOf(state.preferences.launcherAccountBaseUrl) }
    var accountToken by remember { mutableStateOf(controller.getSecret("launcher_bearer_token")) }
    var mqttHost by remember(state.preferences.mqttHost) { mutableStateOf(state.preferences.mqttHost) }
    var mqttPort by remember(state.preferences.mqttPort) { mutableStateOf(state.preferences.mqttPort.toString()) }
    var mqttUser by remember(state.preferences.mqttUsername) { mutableStateOf(state.preferences.mqttUsername) }
    var mqttPass by remember { mutableStateOf(controller.getSecret("mqtt_password")) }
    var seerrUrl by remember(state.preferences.seerrBaseUrl) { mutableStateOf(state.preferences.seerrBaseUrl) }
    var mpvConf by remember(cinema.mpvCustomConfig) { mutableStateOf(cinema.mpvCustomConfig) }
    var capturingAction by remember { mutableStateOf<String?>(null) }
    var backupStatus by remember { mutableStateOf("") }
    var updateFeedUrl by remember(state.preferences.updateFeedUrl) { mutableStateOf(state.preferences.updateFeedUrl) }
    var updateStatus by remember { mutableStateOf("") }
    var availableUpdate by remember { mutableStateOf<AppcastItem?>(null) }
    var updateProgress by remember { mutableStateOf<Float?>(null) }

    FaserfScrollableColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("route/settings")
            .onPreviewKeyEvent { event ->
                val target = capturingAction ?: return@onPreviewKeyEvent false
                val combo = formatKeyCombo(event) ?: return@onPreviewKeyEvent false
                if (combo == "ESCAPE") {
                    capturingAction = null
                } else {
                    controller.updatePreferences { it.copy(hotkeys = it.hotkeys.withBinding(target, combo)) }
                    capturingAction = null
                }
                true
            },
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FaserfHeroBanner(
            title = tr("desk_settings_title"),
            subtitle = tr("desk_settings_subtitle"),
            badge = "WINDOWS 11 · DCOMP",
            leadingIcon = Icons.Default.Settings,
        )

        if (remoteState.devices.size > 1) {
            de.faserf.desktop.shell.DesktopDeviceSwitcherBar(
                devices = remoteState.devices,
                selectedDeviceId = remoteState.selectedDeviceId,
                syncStatusLabel = remoteState.syncStatusLabel,
                onSelectDevice = { remoteSession.selectDevice(it) },
            )
        }

        if (remoteState.isViewingRemote) {
            val remoteSchema = remoteState.activeRemoteSchema
            if (remoteState.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("Loading remote device settings…", color = DesktopColors.TextMuted)
            } else if (remoteSchema != null) {
                de.faserf.desktop.shell.DesktopRemoteSettingsRenderer(
                    schema = remoteSchema,
                    onMutate = { req -> remoteSession.requestMutation(req) },
                )
            } else if (!remoteState.lastError.isNullOrBlank()) {
                Text(remoteState.lastError.orEmpty(), color = MaterialTheme.colorScheme.error)
            }
            remoteState.pendingConfirmation?.let { pending ->
                de.faserf.desktop.shell.DesktopRemoteConfirmationDialog(
                    pending = pending,
                    onConfirm = { remoteSession.confirmPendingMutation() },
                    onDismiss = { remoteSession.dismissPendingConfirmation() },
                )
            }
            return@FaserfScrollableColumn
        }

        // Canonical 5-pillar top navigation from SettingsTopPillarSpec.
        FlowRow(
            modifier = Modifier.fillMaxWidth().testTag("settings/pillars"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (pillar in SettingsTopPillarSpec.desktopPillars.sortedBy { it.id.order }) {
                val selected = activePillar == pillar.id
                if (selected) {
                    Button(
                        modifier = Modifier.testTag("pillar/${pillar.id.wireId}"),
                        onClick = { activePillar = pillar.id },
                    ) { Text(pillar.label) }
                } else {
                    OutlinedButton(
                        modifier = Modifier.testTag("pillar/${pillar.id.wireId}"),
                        onClick = { activePillar = pillar.id },
                    ) { Text(pillar.label) }
                }
            }
        }

        when (activePillar) {
            DesktopSettingsPillarId.OS_SETTINGS -> {
                WindowsSettingsDeepLinksCard()
                if (de.faserf.desktop.windows.WindowsAutostart.isWindows()) {
                    var autostartEnabled by remember { mutableStateOf(de.faserf.desktop.windows.WindowsAutostart.isEnabled()) }
                    var autostartCmd by remember { mutableStateOf(de.faserf.desktop.windows.WindowsAutostart.currentCommand().orEmpty()) }
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(tr("desk_autostart_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                                Text(
                                    if (autostartEnabled && autostartCmd.isNotBlank()) "Autostart: $autostartCmd"
                                    else tr("desk_autostart_subtitle"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DesktopColors.TextMuted,
                                )
                            }
                            Switch(
                                checked = autostartEnabled,
                                onCheckedChange = { enabled ->
                                    if (de.faserf.desktop.windows.WindowsAutostart.setEnabled(enabled)) {
                                        autostartEnabled = enabled
                                        autostartCmd = de.faserf.desktop.windows.WindowsAutostart.currentCommand().orEmpty()
                                    }
                                },
                            )
                        }
                    }
                }
                WindowsPermissionsPanel(preferences = state.preferences, controller = controller)
            }

            DesktopSettingsPillarId.LAUNCHER_SETTINGS -> {
                de.faserf.desktop.style.DesktopWallpaperStylePanel()

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Configuration Preset", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                            OutlinedButton(
                                modifier = Modifier.testTag("action/open_setup_wizard"),
                                onClick = onOpenSetupWizard,
                            ) { Text("Open Setup Wizard") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((presetId, label) in listOf(
                                "minimal_standalone" to "Minimal Standalone",
                                "default" to "Default",
                                "faserf_default" to "FaserF Default",
                            )) {
                                ProviderPill(label, selected = state.preferences.activePreset.equals(presetId, true)) {
                                    controller.updatePreferences {
                                        it.copy(
                                            activePreset = presetId,
                                            omnideskEnabled = presetId == "faserf_default",
                                        )
                                    }
                                }
                            }
                        }
                        ToggleRow(
                            "Hide unavailable sidebar items",
                            state.preferences.hideUnavailableFeatures,
                            tag = "setting/hideUnavailableFeatures",
                        ) { v -> controller.updatePreferences { it.copy(hideUnavailableFeatures = v) } }
                        ToggleRow(
                            "Enable OmniDesk hardware sidecar",
                            state.preferences.omnideskEnabled,
                            tag = "setting/omnideskEnabled",
                        ) { v -> controller.updatePreferences { it.copy(omnideskEnabled = v) } }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_language_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((mode, labelKey) in listOf(
                                DesktopI18n.MODE_SYSTEM to "desk_language_system",
                                DesktopI18n.MODE_EN to "desk_language_en",
                                DesktopI18n.MODE_DE to "desk_language_de",
                            )) {
                                ProviderPill(tr(labelKey), selected = DesktopI18n.normalizeMode(state.preferences.language) == mode) {
                                    controller.updatePreferences { it.copy(language = mode) }
                                }
                            }
                        }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_display_engine_audio"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        ToggleRow(tr("desk_toggle_tv_mode"), state.preferences.forceTvMode, tag = "setting/forceTvMode") { controller.toggleForceTvMode() }
                        ToggleRow(tr("desk_toggle_afr"), cinema.autoFrameRate, tag = "setting/cinema.autoFrameRate") { v -> controller.updateCinemaSettings { it.copy(autoFrameRate = v) } }
                        ToggleRow(tr("desk_toggle_res"), cinema.matchDisplayResolution, tag = "setting/cinema.matchDisplayResolution") { v -> controller.updateCinemaSettings { it.copy(matchDisplayResolution = v) } }
                        ToggleRow(tr("desk_toggle_dv"), cinema.dolbyVisionEnabled, tag = "setting/cinema.dolbyVisionEnabled") { v -> controller.updateCinemaSettings { it.copy(dolbyVisionEnabled = v) } }
                        ToggleRow(tr("desk_toggle_tonemap"), cinema.hdrToSdrToneMapping, tag = "setting/cinema.hdrToSdrToneMapping") { v -> controller.updateCinemaSettings { it.copy(hdrToSdrToneMapping = v) } }
                        ToggleRow(tr("desk_toggle_passthrough"), cinema.audioPassthroughEnabled, tag = "setting/cinema.audioPassthroughEnabled") { v -> controller.updateCinemaSettings { it.copy(audioPassthroughEnabled = v) } }
                        ToggleRow(tr("desk_toggle_downmix"), cinema.downmixNormalize, tag = "setting/cinema.downmixNormalize") { v -> controller.updateCinemaSettings { it.copy(downmixNormalize = v) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (preset in ShaderPreset.entries) {
                                ProviderPill(preset.label, selected = cinema.shaderPreset == preset) {
                                    controller.updateCinemaSettings { it.copy(shaderPreset = preset) }
                                }
                            }
                        }
                        OutlinedTextField(value = mpvConf, onValueChange = { mpvConf = it }, label = { Text(tr("desk_custom_mpv_conf")) }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                        Button(onClick = { controller.updateCinemaSettings { it.copy(mpvCustomConfig = mpvConf) } }) { Text(tr("desk_save_mpv")) }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("desk_hotkeys_presets"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        val hk = state.preferences.hotkeys
                        val currentBindings = mapOf(
                            "playPause" to hk.playPause, "toggleFullscreen" to hk.toggleFullscreen,
                            "seekBackward" to hk.seekBackward, "seekForward" to hk.seekForward,
                            "volumeUp" to hk.volumeUp, "volumeDown" to hk.volumeDown,
                            "toggleMute" to hk.toggleMute, "back" to hk.back,
                            "openSearch" to hk.openSearch, "openSettings" to hk.openSettings,
                            "toggleTvMode" to hk.toggleTvMode, "toggleCast" to hk.toggleCast,
                        )
                        for ((actionId, label) in DesktopHotkeyConfig.ACTION_IDS) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = { capturingAction = if (capturingAction == actionId) null else actionId }) {
                                    Text(if (capturingAction == actionId) tr("desk_hotkey_press") else currentBindings[actionId].orEmpty())
                                }
                            }
                        }
                        OutlinedButton(onClick = { controller.updatePreferences { it.copy(hotkeys = DesktopHotkeyConfig()) } }) { Text(tr("desk_reset_hotkeys")) }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("desk_backup_credits"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = {
                                backupStatus = exportSettingsWithDialog(state.preferences.exportJson())
                            }) { Text(tr("desk_export_json")) }
                            OutlinedButton(onClick = {
                                val imported = importSettingsWithDialog()
                                if (imported != null) {
                                    controller.updatePreferences { imported }
                                    backupStatus = i18nBundle.get("desk_import_ok")
                                } else {
                                    backupStatus = i18nBundle.get("desk_import_cancelled")
                                }
                            }) { Text(tr("desk_import_json")) }
                        }
                        if (backupStatus.isNotBlank()) Text(backupStatus, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            DesktopSettingsPillarId.IN_APP_SETTINGS -> {
                RemoteAgentSettingsPanel(
                    state = remoteAgentState,
                    callbacks = remoteAgentCallbacks,
                )

                InAppModulesSummaryCard()

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_media_hub_music"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        OutlinedTextField(value = mediaHubUrl, onValueChange = { mediaHubUrl = it }, label = { Text(tr("desk_media_hub_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = seerrUrl, onValueChange = { seerrUrl = it }, label = { Text(tr("desk_seerr_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = accountUrl, onValueChange = { accountUrl = it }, label = { Text(tr("desk_account_sync_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = accountToken, onValueChange = { accountToken = it }, label = { Text(tr("desk_account_bearer_token")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = mqttHost, onValueChange = { mqttHost = it }, label = { Text(tr("desk_mqtt_host")) }, singleLine = true, modifier = Modifier.weight(0.5f))
                            OutlinedTextField(value = mqttPort, onValueChange = { mqttPort = it }, label = { Text(tr("desk_mqtt_port")) }, singleLine = true, modifier = Modifier.weight(0.2f))
                            OutlinedTextField(value = mqttUser, onValueChange = { mqttUser = it }, label = { Text(tr("desk_username")) }, singleLine = true, modifier = Modifier.weight(0.3f))
                        }
                        OutlinedTextField(value = mqttPass, onValueChange = { mqttPass = it }, label = { Text(tr("desk_mqtt_password")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            controller.updatePreferences {
                                it.copy(
                                    mediaHubBaseUrl = mediaHubUrl.trim(),
                                    seerrBaseUrl = seerrUrl.trim(),
                                    launcherAccountBaseUrl = accountUrl.trim(),
                                    mqttHost = mqttHost.trim(),
                                    mqttPort = mqttPort.toIntOrNull()?.coerceIn(1, 65535) ?: 1883,
                                    mqttUsername = mqttUser.trim(),
                                )
                            }
                            controller.saveSecret("launcher_bearer_token", accountToken)
                            controller.saveSecret("mqtt_password", mqttPass)
                            scope.launch { controller.reconnectRelay() }
                        }) { Text(tr("desk_save_url")) }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${tr("desk_paired_cast")} (${pairedPeers.size})", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        if (pairedPeers.isEmpty()) {
                            Text(tr("desk_no_paired"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        } else {
                            for (peer in pairedPeers) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(peer.peerName, color = DesktopColors.TextPrimary)
                                    OutlinedButton(onClick = { controller.cast.unpair(peer.peerId) }) { Text(tr("desk_unpair")) }
                                }
                            }
                        }
                    }
                }

                PluginStoreView(controller = controller)
            }

            DesktopSettingsPillarId.UPDATES -> {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("desk_updates_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = updateFeedUrl, onValueChange = { updateFeedUrl = it }, label = { Text(tr("desk_update_feed_url")) }, singleLine = true, modifier = Modifier.weight(1f))
                            Button(modifier = Modifier.testTag("action/update.check"), enabled = updateFeedUrl.isNotBlank(), onClick = {
                                controller.updatePreferences { it.copy(updateFeedUrl = updateFeedUrl.trim()) }
                                scope.launch {
                                    runCatching {
                                        val updater = WindowsUpdater(
                                            currentBuild = 1L,
                                            feedUrl = updateFeedUrl.trim(),
                                            publicKey = "",
                                            directory = DesktopCache.dataDirectory().resolve("updates"),
                                            installerName = de.faserf.desktop.windows.LauncherWindowsSupport.INSTALLER_NAME,
                                        )
                                        updater.check()
                                    }.onSuccess { item ->
                                        availableUpdate = item
                                        updateStatus = item?.let { i18nBundle.get("desk_update_found", it.version) } ?: i18nBundle.get("desk_update_up_to_date")
                                    }.onFailure { err -> updateStatus = err.message.orEmpty() }
                                }
                            }) { Text(tr("desk_check_updates")) }
                        }
                        availableUpdate?.let { upd ->
                            Button(onClick = {
                                scope.launch {
                                    runCatching {
                                        val updater = WindowsUpdater(
                                            currentBuild = 1L,
                                            feedUrl = updateFeedUrl.trim(),
                                            publicKey = "",
                                            directory = DesktopCache.dataDirectory().resolve("updates"),
                                            installerName = de.faserf.desktop.windows.LauncherWindowsSupport.INSTALLER_NAME,
                                        )
                                        updater.install(upd) { p -> updateProgress = p }
                                    }.onFailure { err -> updateStatus = err.message.orEmpty() }
                                }
                            }) { Text(tr("desk_install_update", upd.version)) }
                        }
                        updateProgress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) }
                        OutlinedButton(onClick = { updateStatus = openSettingsUri(DesktopAboutMetadata.releasesUrl()) }) {
                            Text("Open GitHub Releases")
                        }
                        if (updateStatus.isNotBlank()) Text(updateStatus, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            DesktopSettingsPillarId.ABOUT -> {
                AboutPillarCard()
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, tag: String? = null, onCheckedChange: (Boolean) -> Unit) {
    val rowMod = if (tag != null) Modifier.fillMaxWidth().testTag(tag) else Modifier.fillMaxWidth()
    Row(modifier = rowMod, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = DesktopColors.TextPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.faserfPointerHand())
    }
}

private fun exportSettingsWithDialog(json: String): String = runCatching {
    val dialog = FileDialog(null as Frame?, "Export Settings JSON", FileDialog.SAVE).apply {
        file = "smarthome-launcher-settings.json"
        isVisible = true
    }
    val dir = dialog.directory ?: return "Export cancelled."
    val name = dialog.file ?: return "Export cancelled."
    val target = File(dir, name)
    target.writeText(json, Charsets.UTF_8)
    "Exported ${target.absolutePath}"
}.getOrElse { err -> "Export failed: ${err.message}" }

private fun importSettingsWithDialog(): DesktopPreferences? = runCatching {
    val dialog = FileDialog(null as Frame?, "Import Settings JSON", FileDialog.LOAD).apply {
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val name = dialog.file ?: return null
    val text = File(dir, name).readText(Charsets.UTF_8)
    DesktopPreferences.importJson(text)
}.getOrNull()
