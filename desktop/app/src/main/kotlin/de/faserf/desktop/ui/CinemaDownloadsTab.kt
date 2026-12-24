// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DownloadTaskStatus

/** Background HTTP download queue tab with progress bars, local MPV playback, cancel, and delete. */
@Composable
fun CinemaDownloadsTab(controller: DesktopAppController) {
    val tasks by controller.downloadQueue.tasks.collectAsState()
    val cap = controller.downloads.capacity(controller.downloads.tempDirectory)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("desk_offline_downloads"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text("${tr("desk_directory")}: ${controller.downloads.tempDirectory}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                if (cap != null) {
                    Text(
                        tr("desk_free_space", cap.available / (1024 * 1024 * 1024), cap.total / (1024 * 1024 * 1024)),
                        color = DesktopColors.AccentSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (tasks.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_downloads_empty"), modifier = Modifier.padding(20.dp), color = DesktopColors.TextMuted)
            }
            return@Column
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tasks, key = { it.id }) { task ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(task.title, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${task.status.name} • ${task.bytesDownloaded / (1024 * 1024)} MB${if (task.totalBytes > 0) " / ${task.totalBytes / (1024 * 1024)} MB" else ""}",
                                    color = DesktopColors.TextMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (task.status == DownloadTaskStatus.COMPLETED) {
                                    Button(onClick = { controller.playVideo(task.title, task.targetPath.toUri().toString()) }) {
                                        Text(tr("desk_play"))
                                    }
                                }
                                if (task.status == DownloadTaskStatus.DOWNLOADING || task.status == DownloadTaskStatus.QUEUED) {
                                    OutlinedButton(onClick = { controller.downloadQueue.cancel(task.id) }) {
                                        Text(tr("desk_cancel"))
                                    }
                                }
                                OutlinedButton(onClick = { controller.downloadQueue.delete(task.id) }) {
                                    Text(tr("desk_delete"))
                                }
                            }
                        }
                        if (task.status == DownloadTaskStatus.DOWNLOADING) {
                            LinearProgressIndicator(progress = { task.progress }, modifier = Modifier.fillMaxWidth())
                        }
                        task.errorMessage?.let { err ->
                            Text(err, color = DesktopColors.Danger, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
