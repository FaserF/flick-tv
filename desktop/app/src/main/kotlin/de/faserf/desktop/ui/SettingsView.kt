package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopHotkeyConfig
import de.faserf.desktop.state.DesktopUiState

/** Unified Desktop Settings covering V3 CinemaSettings, shaders, HDR/display, WASAPI, hotkeys, Cast, and updater. */
@Composable
fun SettingsView(state: DesktopUiState, controller: DesktopAppController) {
    val cinema = state.preferences.cinema
    val pairedPeers by controller.cast.pairedPeers.collectAsState()
    var mediaHubUrl by remember(state.preferences.mediaHubBaseUrl) { mutableStateOf(state.preferences.mediaHubBaseUrl) }
    var mpvConf by remember(cinema.mpvCustomConfig) { mutableStateOf(cinema.mpvCustomConfig) }
    var exportPreview by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionHeader(tr("desk_settings_title"), tr("desk_settings_subtitle"))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("desk_language_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((mode, labelKey) in listOf(
                        DesktopI18n.MODE_SYSTEM to "desk_language_system",
                        DesktopI18n.MODE_EN to "desk_language_en",
                        DesktopI18n.MODE_DE to "desk_language_de",
                    )) {
                        ProviderPill(
                            label = tr(labelKey),
                            selected = DesktopI18n.normalizeMode(state.preferences.language) == mode,
                            onClick = { controller.updatePreferences { it.copy(language = mode) } },
                        )
                    }
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("desk_display_engine_audio"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                ToggleRow(tr("desk_toggle_tv_mode"), state.preferences.forceTvMode) { controller.toggleForceTvMode() }
                ToggleRow(tr("desk_toggle_afr"), cinema.autoFrameRate) { v -> controller.updateCinemaSettings { it.copy(autoFrameRate = v) } }
                ToggleRow(tr("desk_toggle_res"), cinema.matchDisplayResolution) { v -> controller.updateCinemaSettings { it.copy(matchDisplayResolution = v) } }
                ToggleRow(tr("desk_toggle_dv"), cinema.dolbyVisionEnabled) { v -> controller.updateCinemaSettings { it.copy(dolbyVisionEnabled = v) } }
                ToggleRow(tr("desk_toggle_tonemap"), cinema.hdrToSdrToneMapping) { v -> controller.updateCinemaSettings { it.copy(hdrToSdrToneMapping = v) } }
                ToggleRow(tr("desk_toggle_passthrough"), cinema.audioPassthroughEnabled) { v ->
                    controller.updateCinemaSettings { it.copy(audioPassthroughEnabled = v) }
                }
                ToggleRow(tr("desk_toggle_downmix"), cinema.downmixNormalize) { v ->
                    controller.updateCinemaSettings { it.copy(downmixNormalize = v) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (preset in ShaderPreset.entries) {
                        ProviderPill(
                            label = preset.label,
                            selected = cinema.shaderPreset == preset,
                            onClick = { controller.updateCinemaSettings { it.copy(shaderPreset = preset) } },
                        )
                    }
                }
                OutlinedTextField(
                    value = mpvConf,
                    onValueChange = { mpvConf = it },
                    label = { Text(tr("desk_custom_mpv_conf")) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                )
                Button(onClick = { controller.updateCinemaSettings { it.copy(mpvCustomConfig = mpvConf) } }) {
                    Text(tr("desk_save_mpv"))
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("desk_media_hub_music"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = mediaHubUrl,
                        onValueChange = { mediaHubUrl = it },
                        label = { Text(tr("desk_media_hub_url")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { controller.updatePreferences { it.copy(mediaHubBaseUrl = mediaHubUrl.trim()) } }) {
                        Text(tr("desk_save_url"))
                    }
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("desk_hotkeys_presets"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                val hk = state.preferences.hotkeys
                Text("Play/Pause: ${hk.playPause}  •  Fullscreen: ${hk.toggleFullscreen}  •  Seek: ${hk.seekBackward}/${hk.seekForward}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                Text("Volume: ${hk.volumeUp}/${hk.volumeDown}  •  Mute: ${hk.toggleMute}  •  Search: ${hk.openSearch}  •  TV Mode: ${hk.toggleTvMode}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { controller.updatePreferences { it.copy(hotkeys = DesktopHotkeyConfig()) } }) {
                    Text(tr("desk_reset_hotkeys"))
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paired Cast Devices (${pairedPeers.size})", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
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

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("desk_backup_credits"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { exportPreview = state.preferences.exportJson() }) { Text(tr("desk_export_json")) }
                }
                if (exportPreview != null) {
                    Text(exportPreview!!.take(500), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
                Text(tr("desk_credits_line"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = DesktopColors.TextPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
