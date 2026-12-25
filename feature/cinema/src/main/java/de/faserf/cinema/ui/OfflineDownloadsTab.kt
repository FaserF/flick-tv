// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.R
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.state.CinemaDownloadWorker
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.offline.OfflineDownloadState

/**
 * Offline Downloads tab displaying active queue progress, pause/resume/delete controls,
 * SAF custom download folder picker, transcoded download quality selector, per-show auto-sync rules,
 * watched-state outbox status, plus quick access to External Trackers and `mpv.conf` / Diagnostics.
 */
@Composable
fun OfflineDownloadsTab(
    offlineStore: CinemaOfflineStore,
) {
    val context = LocalContext.current
    val settingsStore = remember(context) { CinemaSettingsStore(context) }
    val records by offlineStore.records.collectAsState()
    val metadataMap by offlineStore.recordMetadata.collectAsState()
    val rules by offlineStore.rules.collectAsState()
    val outbox by offlineStore.outbox.collectAsState()
    val downloadFolderUri by offlineStore.downloadFolderUri.collectAsState()
    val downloadQuality by offlineStore.downloadQualityPreset.collectAsState()
    var showTrackersDialog by remember { mutableStateOf(false) }
    var showMpvConfigDialog by remember { mutableStateOf(false) }

    val safFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        offlineStore.setDownloadFolderUri(uri.toString())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(stringResource(R.string.cinema_offline_downloads), color = CinemaColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("${records.size} item(s) · ${outbox.size} pending watch sync(s)", color = CinemaColors.TextMuted, fontSize = 12.sp)
                }
                Button(onClick = { CinemaDownloadWorker.enqueueSyncAndOutbox(context) }) {
                    Icon(Icons.Rounded.Refresh, null)
                    Text(stringResource(R.string.cinema_sync_now))
                }
            }
        }

        // SAF download folder + transcoded download profile + Trackers / mpv.conf tools
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceGlass, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Download Storage Folder (SAF)", color = CinemaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                downloadFolderUri ?: "App internal storage (default)",
                                color = CinemaColors.TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(onClick = { safFolderPicker.launch(null) }) {
                            Icon(Icons.Rounded.FolderOpen, null)
                            Text("Choose")
                        }
                    }
                    Text("Download Transcode Profile", color = CinemaColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(StreamQualityPreset.entries) { preset ->
                            FilterChip(
                                selected = downloadQuality == preset,
                                onClick = { offlineStore.setDownloadQualityPreset(preset) },
                                label = { Text(preset.label, fontSize = 11.sp) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showTrackersDialog = true }) { Text("External Trackers") }
                        OutlinedButton(onClick = { showMpvConfigDialog = true }) { Text("mpv.conf & Logs") }
                    }
                }
            }
        }

        if (rules.isNotEmpty()) {
            item { Text(stringResource(R.string.cinema_auto_sync_rules), color = CinemaColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            items(rules, key = { "${it.serverId}:${it.seriesId}" }) { rule ->
                Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceGlass, modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Series ${rule.seriesId}", color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("Keep ${rule.targetUnwatchedCount} unwatched · Specials: ${if (rule.includeSpecials) "Included" else "Excluded"}", color = CinemaColors.TextMuted, fontSize = 12.sp)
                        }
                        Switch(checked = rule.includeSpecials, onCheckedChange = { offlineStore.upsertRule(rule.copy(includeSpecials = it)) })
                    }
                }
            }
        }

        if (records.isEmpty()) {
            item { Text(stringResource(R.string.cinema_no_downloads), color = CinemaColors.TextMuted, fontSize = 13.sp) }
        } else {
            items(records, key = { "${it.serverId}:${it.itemId}" }) { rec ->
                val meta = metadataMap["${rec.serverId}:${rec.itemId}"]
                val displayTitle = meta?.title?.takeIf { it.isNotBlank() } ?: rec.itemId
                val subtitleLine = buildString {
                    meta?.seriesName?.takeIf { it.isNotBlank() }?.let { append(it); append(" · ") }
                    meta?.episodeLabel?.takeIf { it.isNotBlank() }?.let { append(it); append(" · ") }
                    append("${rec.state.wireName.uppercase()} · ${rec.progressPercent}% · ${rec.qualityPreset.label}")
                }
                Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceGlass, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            meta?.posterUrl?.takeIf { it.isNotBlank() }?.let { url ->
                                AsyncImage(
                                    model = CinemaImageSizing.imageRequest(context, url, widthPx = 132, heightPx = 198),
                                    contentDescription = displayTitle,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(width = 44.dp, height = 66.dp).clip(RoundedCornerShape(6.dp)),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(displayTitle, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(subtitleLine, color = CinemaColors.TextMuted, fontSize = 11.sp)
                            }
                            if (rec.state == OfflineDownloadState.COMPLETED && rec.localPath != null) {
                                IconButton(onClick = {
                                    context.startActivity(CinemaPlayerIntentBuilder.playOfflineFile(context, rec.localPath!!, displayTitle, rec.serverId, rec.itemId))
                                }) { Icon(Icons.Rounded.PlayArrow, "Play Offline", tint = CinemaColors.Accent) }
                            } else if (rec.state == OfflineDownloadState.DOWNLOADING) {
                                IconButton(onClick = { CinemaDownloadWorker.pauseOrCancel(context, rec.serverId, rec.itemId) }) {
                                    Icon(Icons.Rounded.Pause, "Pause", tint = CinemaColors.TextPrimary)
                                }
                            } else {
                                IconButton(onClick = { CinemaDownloadWorker.enqueueDownload(context, rec.serverId, rec.itemId, downloadQuality) }) {
                                    Icon(Icons.Rounded.Refresh, "Retry", tint = CinemaColors.Accent)
                                }
                            }
                            IconButton(onClick = {
                                CinemaDownloadWorker.pauseOrCancel(context, rec.serverId, rec.itemId)
                                offlineStore.removeRecord(rec.serverId, rec.itemId)
                            }) { Icon(Icons.Rounded.Delete, "Delete", tint = CinemaColors.TextMuted) }
                        }
                        if (rec.state == OfflineDownloadState.DOWNLOADING || rec.state == OfflineDownloadState.QUEUED) {
                            LinearProgressIndicator(progress = { rec.progressPercent / 100f }, modifier = Modifier.fillMaxWidth(), color = CinemaColors.Accent)
                        }
                    }
                }
            }
        }
    }

    if (showTrackersDialog) {
        ExternalTrackersSettingsDialog(onDismiss = { showTrackersDialog = false })
    }
    if (showMpvConfigDialog) {
        MpvConfigEditorDialog(
            initialConfigText = settingsStore.current.mpvCustomConfig,
            onApply = { updated -> settingsStore.update { it.copy(mpvCustomConfig = updated) } },
            onDismiss = { showMpvConfigDialog = false },
        )
    }
}
