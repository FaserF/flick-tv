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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.updates.DesktopAutoUpdatePolicy
import de.faserf.desktop.updates.DesktopUpdateChannel
import de.faserf.desktop.updates.DesktopUpdateLogic
import de.faserf.desktop.updates.DesktopUpdatePhase

/** Rich OS-style Desktop Update Center replacing the barebones Sparkle text-field card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopUpdatesPanel(controller: DesktopAppController) {
    val appState by controller.state.collectAsState()
    val prefs = appState.preferences
    val upd by controller.updateManager.state.collectAsState()

    var showAdvanced by remember { mutableStateOf(prefs.updateFeedUrl.isNotBlank() || prefs.updateCustomRepo.isNotBlank()) }
    var customRepo by remember(prefs.updateCustomRepo) { mutableStateOf(prefs.updateCustomRepo) }
    var feedUrl by remember(prefs.updateFeedUrl) { mutableStateOf(prefs.updateFeedUrl) }
    var statusText by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Smart Home Launcher Updates", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Text(
                            "Installed v${upd.currentVersion} · Channel: ${upd.channel.label}" +
                                if (upd.checkIntervalHours > 0) " · Every ${upd.checkIntervalHours}h" else " · Manual",
                            style = MaterialTheme.typography.bodySmall,
                            color = DesktopColors.TextMuted,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            modifier = Modifier.testTag("action/update.check"),
                            enabled = upd.phase != DesktopUpdatePhase.CHECKING && upd.phase != DesktopUpdatePhase.DOWNLOADING,
                            onClick = { controller.updateManager.checkNow(userInitiated = true) },
                        ) { Text(if (upd.phase == DesktopUpdatePhase.CHECKING) "Checking…" else "Check Now") }
                        OutlinedButton(onClick = { statusText = openSettingsUri(DesktopAboutMetadata.releasesUrl()) }) {
                            Text("Releases")
                        }
                    }
                }

                upd.message?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
                }
                if (statusText.isNotBlank()) {
                    Text(statusText, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                }

                if (upd.phase == DesktopUpdatePhase.DOWNLOADING || upd.phase == DesktopUpdatePhase.VERIFYING) {
                    LinearProgressIndicator(progress = { upd.progress }, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "${(upd.progress * 100).toInt()}% (${formatMb(upd.downloadedBytes)} / ${formatMb(upd.totalBytes)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = DesktopColors.TextMuted,
                        )
                        TextButton(onClick = { controller.updateManager.cancelActiveOperation() }) { Text("Cancel") }
                    }
                }

                upd.available?.let { av ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { controller.updateManager.downloadAndInstall(installAfterDownload = true) },
                        ) {
                            Text(
                                if (upd.phase == DesktopUpdatePhase.READY) "Install v${av.version}"
                                else "Download & Install v${av.version}",
                            )
                        }
                        if (upd.phase == DesktopUpdatePhase.COUNTDOWN_INSTALL) {
                            OutlinedButton(onClick = { controller.updateManager.cancelActiveOperation() }) {
                                Text("Cancel (${upd.countdownSeconds}s)")
                            }
                        } else {
                            OutlinedButton(onClick = { controller.updateManager.snoozeFor24Hours() }) { Text("Snooze 24h") }
                            TextButton(onClick = { controller.updateManager.skipAvailableVersion() }) { Text("Skip") }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (av.publishedAt.isNotBlank()) AssistChip(onClick = {}, label = { Text(av.publishedAt) })
                        if (av.sizeBytes > 0L) AssistChip(onClick = {}, label = { Text(formatMb(av.sizeBytes)) })
                        av.sha256?.let { AssistChip(onClick = {}, label = { Text("SHA-256 ${it.take(12)}…") }) }
                    }
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Channel & Automation", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopUpdateChannel.entries.forEach { ch ->
                        FilterChip(
                            selected = upd.channel == ch,
                            onClick = { controller.updateManager.setChannel(ch) },
                            label = { Text(if (ch == DesktopUpdateChannel.DEV) "Dev (auto 4h)" else ch.label) },
                        )
                    }
                }
                Text("Check Interval", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopUpdateLogic.ALLOWED_INTERVAL_HOURS.forEach { hrs ->
                        FilterChip(
                            selected = upd.checkIntervalHours == hrs,
                            onClick = { controller.updateManager.setCheckIntervalHours(hrs) },
                            label = { Text(if (hrs == 0) "Manual" else "${hrs}h") },
                        )
                    }
                }
                Text("Auto-Update Policy", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopAutoUpdatePolicy.entries.forEach { pol ->
                        FilterChip(
                            selected = upd.autoPolicy == pol,
                            onClick = { controller.updateManager.setAutoPolicy(pol) },
                            label = { Text(pol.label) },
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Silent Install (/VERYSILENT)", color = DesktopColors.TextPrimary)
                    Switch(
                        checked = prefs.updateSilentInstall,
                        onCheckedChange = { v -> controller.updatePreferences { it.copy(updateSilentInstall = v) } },
                        modifier = Modifier.faserfPointerHand(),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Defer During Media Playback", color = DesktopColors.TextPrimary)
                    Switch(
                        checked = prefs.updateDeferDuringPlayback,
                        onCheckedChange = { v -> controller.updatePreferences { it.copy(updateDeferDuringPlayback = v) } },
                        modifier = Modifier.faserfPointerHand(),
                    )
                }
                TextButton(onClick = { showAdvanced = !showAdvanced }) {
                    Text(if (showAdvanced) "Hide Advanced Sources" else "Show Advanced Sources")
                }
                if (showAdvanced) {
                    OutlinedTextField(
                        value = customRepo,
                        onValueChange = { customRepo = it },
                        label = { Text("Custom GitHub Repo (owner/repo)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = feedUrl,
                        onValueChange = { feedUrl = it },
                        label = { Text("Optional Sparkle Appcast Feed URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = {
                        controller.updatePreferences {
                            it.copy(updateCustomRepo = customRepo.trim(), updateFeedUrl = feedUrl.trim())
                        }
                        statusText = "Saved advanced update source."
                    }) { Text("Save Source") }
                }
            }
        }

        upd.available?.takeIf { it.changelogEntries.isNotEmpty() || it.changelogMarkdown.isNotBlank() }?.let { av ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp).heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Changelog (${av.changelogEntries.size.coerceAtLeast(1)} release(s))", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                    if (av.changelogEntries.isNotEmpty()) {
                        av.changelogEntries.forEach { entry ->
                            Text("${entry.tag}${if (entry.publishedAt.isNotBlank()) " · ${entry.publishedAt}" else ""}", fontWeight = FontWeight.SemiBold, color = DesktopColors.AccentSecondary)
                            entry.sections.forEach { sec ->
                                Text(sec.category, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = DesktopColors.TextPrimary)
                                sec.items.forEach { line ->
                                    Text("• $line", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                                }
                            }
                        }
                    } else {
                        Text(av.changelogMarkdown, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                    }
                }
            }
        }
    }
}

private fun formatMb(bytes: Long): String =
    if (bytes <= 0L) "0 MB" else "%.1f MB".format(bytes / (1024.0 * 1024.0))
