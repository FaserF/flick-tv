// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences

private data class DesktopPresetOption(val id: String, val label: String, val description: String)

private val PRESET_OPTIONS = listOf(
    DesktopPresetOption("minimal_standalone", "Minimal Standalone", "Local playback and minimal controls only."),
    DesktopPresetOption("default", "Default", "Media Hub, Smart Home, and standard connectors."),
    DesktopPresetOption("faserf_default", "FaserF Default", "Full ecosystem including Hermes AI, agents, and OmniDesk."),
)

/** First-run desktop configuration wizard for preset selection and optional server/HA endpoints. */
@Composable
fun DesktopSetupWizardDialog(
    prefs: DesktopPreferences,
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    var selectedPreset by remember(prefs.activePreset) { mutableStateOf(prefs.activePreset.ifBlank { "default" }) }
    var serverUrl by remember(prefs.launcherAccountBaseUrl, prefs.mediaHubBaseUrl) {
        mutableStateOf(prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl })
    }
    var haUrl by remember(prefs.haUrl) { mutableStateOf(prefs.haUrl) }
    var hideUnavailable by remember(prefs.hideUnavailableFeatures) { mutableStateOf(prefs.hideUnavailableFeatures) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog/setup_wizard"),
        title = {
            Text(
                text = "Smart Home Launcher Setup",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Choose a configuration preset and optionally connect your Hub or Home Assistant.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesktopColors.TextMuted,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PRESET_OPTIONS.forEach { preset ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = selectedPreset == preset.id,
                                onClick = {
                                    selectedPreset = preset.id
                                    hideUnavailable = preset.id == "minimal_standalone"
                                },
                                label = { Text(preset.label) },
                            )
                            Text(
                                text = preset.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = DesktopColors.TextMuted,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Hub / Media Server URL (optional)") },
                    placeholder = { Text("https://YOUR_HUB_HOST:8198") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = haUrl,
                    onValueChange = { haUrl = it },
                    label = { Text("Home Assistant URL (optional)") },
                    placeholder = { Text("https://YOUR_HA_HOST:8123") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Hide unavailable sidebar features", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = hideUnavailable, onCheckedChange = { hideUnavailable = it })
                }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("action/setup_wizard.save"),
                onClick = {
                    val cleanServer = serverUrl.trim()
                    val cleanHa = haUrl.trim()
                    controller.updatePreferences {
                        it.copy(
                            activePreset = selectedPreset,
                            hideUnavailableFeatures = hideUnavailable,
                            omnideskEnabled = selectedPreset == "faserf_default",
                            launcherAccountBaseUrl = cleanServer,
                            mediaHubBaseUrl = it.mediaHubBaseUrl.ifBlank { cleanServer },
                            haUrl = cleanHa,
                            setupCompleted = true,
                        )
                    }
                    onDismiss()
                },
            ) {
                Text("Save & Start")
            }
        },
        dismissButton = {
            TextButton(
                modifier = Modifier.testTag("action/setup_wizard.skip"),
                onClick = {
                    controller.updatePreferences { it.copy(setupCompleted = true) }
                    onDismiss()
                },
            ) {
                Text("Skip for now")
            }
        },
    )
}
