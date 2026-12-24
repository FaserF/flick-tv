// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopSponsorBlockDefaults
import de.faserf.desktop.state.DesktopVideoController
import de.faserf.desktop.state.DesktopVideoSettings
import de.faserf.desktop.state.DesktopVideoUiState
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopVideoSettingsDialog(
    ui: DesktopVideoUiState,
    videoController: DesktopVideoController,
    onDismiss: () -> Unit,
) {
    val s = ui.settings
    var keywordsText by remember(s.blockedKeywords) { mutableStateOf(s.blockedKeywords.joinToString(", ")) }
    var channelsText by remember(s.blockedChannels) { mutableStateOf(s.blockedChannels.joinToString(", ")) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(de.faserf.desktop.i18n.tr("desk_vid_settings_title"), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DialogSection("Playback & Quality")
                Text(de.faserf.desktop.i18n.tr("desk_vid_quality"), style = MaterialTheme.typography.labelMedium, color = DesktopColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopVideoSettings.QUALITY_OPTIONS.forEach { q ->
                        ProviderPill(q.uppercase(Locale.US), s.preferredQuality == q) {
                            videoController.updateSettings { it.copy(preferredQuality = q) }
                        }
                    }
                }
                Text(de.faserf.desktop.i18n.tr("desk_vid_codec"), style = MaterialTheme.typography.labelMedium, color = DesktopColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopVideoSettings.CODEC_OPTIONS.forEach { c ->
                        ProviderPill(c.uppercase(Locale.US), s.preferredCodec == c) {
                            videoController.updateSettings { it.copy(preferredCodec = c) }
                        }
                    }
                }
                ToggleRow("Prefer 4K streams", s.prefer4k) { v -> videoController.updateSettings { it.copy(prefer4k = v) } }
                ToggleRow("Prefer HDR output", s.preferHdr) { v -> videoController.updateSettings { it.copy(preferHdr = v) } }
                ToggleRow("Force original audio track", s.forceOriginalAudio) { v -> videoController.updateSettings { it.copy(forceOriginalAudio = v) } }
                Text("Playback Speed (${s.playbackSpeed}x)", style = MaterialTheme.typography.labelMedium, color = DesktopColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopVideoSettings.SPEED_PRESETS.forEach { sp ->
                        ProviderPill("${sp}x", s.playbackSpeed == sp) {
                            videoController.updateSettings { it.copy(playbackSpeed = sp) }
                        }
                    }
                }
                ToggleRow("Preserve audio pitch", s.preservePitch) { v -> videoController.updateSettings { it.copy(preservePitch = v) } }

                HorizontalDivider(color = DesktopColors.Border)
                DialogSection("SponsorBlock (All 9 Categories)")
                DesktopSponsorBlockDefaults.CATEGORY_LABELS.forEach { (cat, label) ->
                    val current = s.sponsorPolicy[cat] ?: DesktopSponsorBlockDefaults.DEFAULT_POLICY.getValue(cat)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(label, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            DesktopSponsorBlockDefaults.VALID_ACTIONS.forEach { action ->
                                ProviderPill(actionLabel(action), current == action) {
                                    videoController.updateSettings { cfg ->
                                        cfg.copy(sponsorPolicy = cfg.sponsorPolicy + (cat to action))
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = DesktopColors.Border)
                DialogSection("DeArrow, RYD & Content Filters")
                ToggleRow("DeArrow titles & thumbnails", s.deArrowEnabled) { v -> videoController.updateSettings { it.copy(deArrowEnabled = v) } }
                ToggleRow("Return YouTube Dislike (RYD)", s.rydEnabled) { v -> videoController.updateSettings { it.copy(rydEnabled = v) } }
                ToggleRow("Hide Shorts", s.hideShorts) { v -> videoController.updateSettings { it.copy(hideShorts = v) } }
                ToggleRow("Hide Live streams", s.hideLive) { v -> videoController.updateSettings { it.copy(hideLive = v) } }
                ToggleRow("Disable auto-refresh", s.disableAutoRefresh) { v -> videoController.updateSettings { it.copy(disableAutoRefresh = v) } }
                OutlinedTextField(
                    value = keywordsText,
                    onValueChange = { keywordsText = it },
                    label = { Text(de.faserf.desktop.i18n.tr("desk_vid_blocked_kw")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = channelsText,
                    onValueChange = { channelsText = it },
                    label = { Text(de.faserf.desktop.i18n.tr("desk_vid_blocked_ch")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        videoController.updateSettings {
                            it.copy(
                                blockedKeywords = keywordsText.split(',').map(String::trim).filter(String::isNotEmpty),
                                blockedChannels = channelsText.split(',').map(String::trim).filter(String::isNotEmpty),
                            )
                        }
                    },
                ) { Text(de.faserf.desktop.i18n.tr("desk_vid_apply_filters")) }

                HorizontalDivider(color = DesktopColors.Border)
                DialogSection("UI & Privacy")
                ToggleRow("Liquid Glass surfaces", s.liquidGlassEnabled) { v -> videoController.updateSettings { it.copy(liquidGlassEnabled = v) } }
                ToggleRow("Stats for Nerds", s.statsForNerds) { v -> videoController.updateSettings { it.copy(statsForNerds = v) } }
                ToggleRow("Incognito (pause watch history)", s.incognito) { v -> videoController.updateSettings { it.copy(incognito = v) } }

                HorizontalDivider(color = DesktopColors.Border)
                DialogSection("Cross-Device YouTube OAuth Sync")
                ToggleRow("Sync account across devices", s.syncAuthAcrossDevices) { v -> videoController.updateSettings { it.copy(syncAuthAcrossDevices = v) } }
                val auth = ui.authStatus
                Text(
                    text = if (auth.signedIn) {
                        "Signed in as ${auth.accountName.ifBlank { auth.email.ifBlank { "YouTube Account" } }} (${auth.syncedDevices} synced)"
                    } else if (auth.userCode.isNotBlank()) {
                        "Enter code ${auth.userCode} at ${auth.verificationUrl.ifBlank { "https://www.google.com/device" }}"
                    } else {
                        auth.statusMessage.ifBlank { "Not signed in" }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (auth.signedIn) DesktopColors.AccentSecondary else DesktopColors.TextMuted,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { videoController.triggerAuthAction("sync") }) { Text(de.faserf.desktop.i18n.tr("desk_vid_sync_now")) }
                    if (!auth.signedIn) {
                        OutlinedButton(onClick = { videoController.triggerAuthAction("start") }) { Text(de.faserf.desktop.i18n.tr("desk_vid_start_tv_login")) }
                    } else {
                        OutlinedButton(onClick = { videoController.triggerAuthAction("sign_out") }) { Text(de.faserf.desktop.i18n.tr("desk_vid_sign_out")) }
                    }
                }

                HorizontalDivider(color = DesktopColors.Border)
                DialogSection("Runtime Config & Sidecar Health")
                val health = ui.health
                Text(
                    text = when {
                        health == null -> "Health: not checked"
                        health.ok -> "Healthy (${health.engine} ${health.version}) — ${health.message}"
                        else -> "Unavailable: ${health.message}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (health?.ok == true) DesktopColors.AccentSecondary else DesktopColors.Warning,
                )
                if (ui.runtimeConfigSummary.isNotBlank()) {
                    Text(ui.runtimeConfigSummary, style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { videoController.refreshRuntimeConfig() }) { Text(de.faserf.desktop.i18n.tr("desk_vid_refresh_cfg")) }
                    OutlinedButton(onClick = { videoController.refreshHealth() }) { Text(de.faserf.desktop.i18n.tr("desk_vid_check_health")) }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text(de.faserf.desktop.i18n.tr("desk_vid_done")) } },
        dismissButton = { TextButton(onClick = { videoController.syncSettingsFromServer() }) { Text(de.faserf.desktop.i18n.tr("desk_vid_pull_server")) } },
    )
}

@Composable
private fun DialogSection(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = DesktopColors.Accent, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun actionLabel(action: String): String = when (action) {
    DesktopSponsorBlockDefaults.ACTION_AUTO_SKIP -> "Auto-Skip"
    DesktopSponsorBlockDefaults.ACTION_TOAST -> "Toast"
    DesktopSponsorBlockDefaults.ACTION_MARKER -> "Marker"
    else -> "Off"
}
