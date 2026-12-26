// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.updates.DesktopUpdatePhase

/** OS-style dismissible update banner & post-update What's New dialog for DesktopShell. */
@Composable
internal fun DesktopUpdateBannerAndModal(
    controller: DesktopAppController,
    modifier: Modifier = Modifier,
) {
    val upd by controller.updateManager.state.collectAsState()
    val av = upd.available
    val showBanner = av != null &&
        upd.bannerDismissedForVersion != av.version &&
        (upd.phase == DesktopUpdatePhase.AVAILABLE ||
            upd.phase == DesktopUpdatePhase.READY ||
            upd.phase == DesktopUpdatePhase.COUNTDOWN_INSTALL)

    if (showBanner && av != null) {
        Surface(
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            tonalElevation = 6.dp,
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (upd.phase == DesktopUpdatePhase.COUNTDOWN_INSTALL) {
                                "Installing v${av.version} silently in ${upd.countdownSeconds}s…"
                            } else if (upd.phase == DesktopUpdatePhase.READY) {
                                "Update v${av.version} ready to install (${upd.channel.label})"
                            } else {
                                "Smart Home Launcher v${av.version} available (${upd.channel.label})"
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = DesktopColors.TextPrimary,
                        )
                        Text(
                            av.publishedAt.ifBlank { "Verified release" },
                            style = MaterialTheme.typography.bodySmall,
                            color = DesktopColors.TextMuted,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (upd.phase == DesktopUpdatePhase.COUNTDOWN_INSTALL) {
                            OutlinedButton(onClick = { controller.updateManager.cancelActiveOperation() }) { Text("Cancel") }
                        } else {
                            Button(onClick = { controller.updateManager.downloadAndInstall(installAfterDownload = true) }) {
                                Text(if (upd.phase == DesktopUpdatePhase.READY) "Install" else "Update")
                            }
                            OutlinedButton(onClick = { controller.navigate(DesktopRoute.SETTINGS) }) { Text("Changelog") }
                            TextButton(onClick = { controller.updateManager.snoozeFor24Hours() }) { Text("Snooze") }
                            TextButton(onClick = { controller.updateManager.skipAvailableVersion() }) { Text("Skip") }
                        }
                    }
                }
                if (upd.phase == DesktopUpdatePhase.COUNTDOWN_INSTALL) {
                    LinearProgressIndicator(progress = { (10 - upd.countdownSeconds) / 10f }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    upd.whatsNewRelease?.let { notes ->
        AlertDialog(
            onDismissRequest = { controller.updateManager.dismissWhatsNew() },
            title = { Text("What's New in ${notes.tag}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (notes.sections.isNotEmpty()) {
                        notes.sections.forEach { sec ->
                            Text(sec.category, fontWeight = FontWeight.Bold)
                            sec.items.take(8).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    } else {
                        Text(notes.rawMarkdown.ifBlank { "Successfully updated to v${notes.version}." })
                    }
                }
            },
            confirmButton = {
                Button(onClick = { controller.updateManager.dismissWhatsNew() }) { Text("Done") }
            },
        )
    }
}
