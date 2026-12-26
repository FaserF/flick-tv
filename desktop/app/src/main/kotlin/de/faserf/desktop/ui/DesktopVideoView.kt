// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopVideoBookmark
import de.faserf.desktop.state.DesktopVideoItem
import de.faserf.desktop.state.DesktopVideoTab
import de.faserf.desktop.state.filterVideos
import de.faserf.desktop.state.formatVideoTimestamp
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopVideoView(controller: DesktopAppController) {
    val videoController = controller.videoController
    val ui by videoController.state.collectAsState()
    val appState by controller.state.collectAsState()
    var query by remember { mutableStateOf(ui.searchQuery) }

    LaunchedEffect(Unit) {
        if (ui.feedItems.isEmpty()) videoController.refreshAll()
    }

    val accountLabel = when {
        ui.authStatus.signedIn -> ui.authStatus.accountName.ifBlank { "YouTube Synced" }
        ui.authStatus.userCode.isNotBlank() -> "Code: ${ui.authStatus.userCode}"
        else -> tr("desk_video_signin")
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FaserfHeroBanner(
            title = tr("desk_video_title"),
            subtitle = tr("desk_video_subtitle"),
            badge = accountLabel,
            leadingIcon = Icons.Default.VideoLibrary,
            actions = {
                AssistChip(
                    onClick = { videoController.setSettingsDialogOpen(true) },
                    label = { Text(accountLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                ProviderPill(tr("desk_video_dearrow"), ui.settings.deArrowEnabled) { videoController.toggleDeArrow() }
                ProviderPill(tr("desk_video_ryd"), ui.settings.rydEnabled) { videoController.toggleRyd() }
                TooltipIconButton(Icons.Default.Refresh, "Refresh", { videoController.refreshAll() })
                TooltipIconButton(Icons.Default.Settings, tr("desk_video_settings"), { videoController.setSettingsDialogOpen(true) })
            },
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DesktopVideoTab.entries.forEach { tab ->
                val countSuffix = when (tab) {
                    DesktopVideoTab.WATCH_LATER -> " (${ui.library.watchLater.size})"
                    DesktopVideoTab.BOOKMARKS -> " (${ui.library.bookmarks.size})"
                    DesktopVideoTab.QUEUE -> " (${ui.queue.size})"
                    else -> ""
                }
                ProviderPill("${tabLabel(tab)}$countSuffix", ui.activeTab == tab) { videoController.selectTab(tab) }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(tr("desk_video_search_hint")) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, contentDescription = "Clear") }
                    }
                },
                modifier = Modifier.weight(1f),
            )
            Button(enabled = query.isNotBlank(), onClick = { videoController.search(query) }) { Text(tr("desk_search")) }
        }

        if (ui.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (ui.statusMessage.isNotBlank()) Text(ui.statusMessage, style = MaterialTheme.typography.bodySmall, color = DesktopColors.Warning)

        val active = ui.activeVideo
        if (active != null) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (ui.settings.deArrowEnabled && active.deArrowTitle.isNotBlank()) active.deArrowTitle else active.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = DesktopColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                if (active.channelName.isNotBlank()) add(active.channelName)
                                if (ui.settings.rydEnabled && active.rydRatio != null) add("RYD ${(active.rydRatio * 100).toInt()}%")
                                if (active.sponsorSegments.isNotEmpty()) add("SB: ${active.sponsorSegments.size} segments")
                                if (ui.settings.statsForNerds) add("${ui.settings.preferredQuality} • ${ui.settings.preferredCodec} • ${ui.settings.playbackSpeed}x")
                            }.joinToString(" • ")
                            Text(meta, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            val pos = appState.playback?.positionSeconds ?: 0.0
                            IconButton(onClick = { videoController.addBookmark(active.videoId, active.title, pos) }) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark current position")
                            }
                            if (ui.queue.isNotEmpty()) {
                                IconButton(onClick = { videoController.playNextInQueue() }) {
                                    Icon(Icons.Default.SkipNext, contentDescription = "Play next in queue")
                                }
                            }
                        }
                    }
                    if (ui.activeSponsorNotice.isNotBlank()) {
                        BadgePill(ui.activeSponsorNotice, DesktopColors.Warning)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { videoController.toggleChaptersExpanded() }) {
                            Text("${tr("desk_video_chapters")} (${active.chapters.size})")
                        }
                        TextButton(onClick = { videoController.toggleCommentsExpanded() }) {
                            Text("${tr("desk_video_comments")} (${ui.comments.size})")
                        }
                    }
                    if (ui.chaptersExpanded && active.chapters.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            active.chapters.forEach { ch ->
                                AssistChip(
                                    onClick = { videoController.seekToChapter(ch.startSec) },
                                    label = { Text("${formatVideoTimestamp(ch.startSec)} ${ch.title}", maxLines = 1) },
                                )
                            }
                        }
                    }
                    if (ui.commentsExpanded && ui.comments.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ui.comments.take(6).forEach { c ->
                                Text(
                                    text = "${c.author}: ${c.text}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DesktopColors.TextMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        val visibleItems = when (ui.activeTab) {
            DesktopVideoTab.FOR_YOU -> filterVideos(ui.feedItems, ui.settings)
            DesktopVideoTab.SUBSCRIPTIONS -> filterVideos(ui.library.subscriptions, ui.settings)
            DesktopVideoTab.WATCH_LATER -> filterVideos(ui.library.watchLater, ui.settings)
            DesktopVideoTab.HISTORY -> filterVideos(ui.library.history, ui.settings)
            DesktopVideoTab.SEARCH -> filterVideos(ui.searchResults, ui.settings)
            DesktopVideoTab.QUEUE -> ui.queue
            DesktopVideoTab.BOOKMARKS -> emptyList()
        }

        if (ui.activeTab == DesktopVideoTab.BOOKMARKS) {
            BookmarksList(
                bookmarks = ui.library.bookmarks,
                onOpen = { bm -> videoController.playItem(DesktopVideoItem(bm.videoId, bm.videoId, bm.title), bm.positionSec) },
                onDelete = { videoController.removeBookmark(it.id) },
            )
        } else {
            if (ui.activeTab == DesktopVideoTab.QUEUE && ui.queue.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = { videoController.clearQueue() }) { Text(de.faserf.desktop.i18n.tr("desk_vid_clear_queue")) }
                }
            }
            if (visibleItems.isEmpty() && !ui.isLoading) {
                FaserfEmptyState(
                    icon = Icons.Default.VideoLibrary,
                    title = tr("desk_video_title"),
                    description = tr("desk_video_empty"),
                    actionLabel = tr("desk_refresh"),
                    onAction = { videoController.refreshAll() },
                )
            } else {
                FaserfScrollableLazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visibleItems, key = { "${ui.activeTab.name}_${it.videoId}" }) { item ->
                        FaserfContextMenuArea(
                            items = {
                                desktopContextMenuItems(
                                    copyLabel = "Copy Video Title",
                                    copyText = item.displayTitle(ui.settings.deArrowEnabled),
                                    openLabel = "Play",
                                    onOpen = { videoController.playItem(item) },
                                    refreshLabel = "Refresh Feed",
                                    onRefresh = { videoController.refreshAll() },
                                )
                            },
                        ) {
                            VideoRowCard(
                            item = item,
                            useDeArrow = ui.settings.deArrowEnabled,
                            showRyd = ui.settings.rydEnabled,
                            inWatchLater = ui.library.watchLater.any { it.videoId == item.videoId },
                            isQueueTab = ui.activeTab == DesktopVideoTab.QUEUE,
                            onPlay = { videoController.playItem(item) },
                            onToggleWatchLater = { videoController.toggleWatchLater(item) },
                            onQueueOrRemove = {
                                if (ui.activeTab == DesktopVideoTab.QUEUE) videoController.removeFromQueue(item.videoId)
                                else videoController.addToQueue(item)
                            },
                            onBookmark = { videoController.addBookmark(item.videoId, item.displayTitle(ui.settings.deArrowEnabled), 0.0) },
                        )
                        }
                    }
                }
            }
        }
    }

    if (ui.settingsDialogOpen) {
        DesktopVideoSettingsDialog(
            ui = ui,
            videoController = videoController,
            onDismiss = { videoController.setSettingsDialogOpen(false) },
        )
    }
}

@Composable
private fun VideoRowCard(
    item: DesktopVideoItem,
    useDeArrow: Boolean,
    showRyd: Boolean,
    inWatchLater: Boolean,
    isQueueTab: Boolean,
    onPlay: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onQueueOrRemove: () -> Unit,
    onBookmark: () -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onPlay) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.displayTitle(useDeArrow),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = DesktopColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.channelName.isNotBlank()) {
                        Text(item.channelName, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted, maxLines = 1)
                    }
                    if (item.durationMs > 0L && !item.isLive) {
                        Text(formatVideoTimestamp(item.durationMs / 1000.0), style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted)
                    }
                    if (useDeArrow && item.deArrowTitle.isNotBlank()) BadgePill("DA", DesktopColors.Accent)
                    if (showRyd && item.rydRatio != null) {
                        BadgePill(String.format(Locale.US, "%d%%", (item.rydRatio * 100).toInt()), DesktopColors.AccentSecondary)
                    }
                    if (item.isShort) BadgePill("SHORT", DesktopColors.Warning)
                    if (item.isLive) BadgePill("LIVE", DesktopColors.Danger)
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPlay) { Icon(Icons.Default.PlayArrow, contentDescription = "Play") }
                IconButton(onClick = onToggleWatchLater) {
                    Icon(Icons.Default.WatchLater, contentDescription = "Watch Later", tint = if (inWatchLater) DesktopColors.Accent else DesktopColors.TextMuted)
                }
                IconButton(onClick = onQueueOrRemove) {
                    Icon(if (isQueueTab) Icons.Default.Delete else Icons.Default.QueueMusic, contentDescription = if (isQueueTab) "Remove" else "Queue")
                }
                IconButton(onClick = onBookmark) { Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark") }
            }
        }
    }
}

@Composable
private fun BookmarksList(
    bookmarks: List<DesktopVideoBookmark>,
    onOpen: (DesktopVideoBookmark) -> Unit,
    onDelete: (DesktopVideoBookmark) -> Unit,
) {
    if (bookmarks.isEmpty()) {
        Text(de.faserf.desktop.i18n.tr("desk_vid_no_bookmarks"), style = MaterialTheme.typography.bodyMedium, color = DesktopColors.TextMuted, modifier = Modifier.padding(top = 12.dp))
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(bookmarks, key = { it.id }) { bm ->
            GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { onOpen(bm) }) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(bm.title, style = MaterialTheme.typography.titleSmall, color = DesktopColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${formatVideoTimestamp(bm.positionSec)} ${if (bm.note.isNotBlank()) "— ${bm.note}" else ""}", style = MaterialTheme.typography.bodySmall, color = DesktopColors.Accent)
                    }
                    IconButton(onClick = { onDelete(bm) }) { Icon(Icons.Default.Delete, contentDescription = "Delete bookmark") }
                }
            }
        }
    }
}

@Composable
private fun BadgePill(text: String, tint: Color) {
    Surface(shape = MaterialTheme.shapes.small, color = tint.copy(alpha = 0.18f)) {
        Text(text, color = tint, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

@Composable
private fun tabLabel(tab: DesktopVideoTab): String = when (tab) {
    DesktopVideoTab.FOR_YOU -> tr("desk_video_tab_for_you")
    DesktopVideoTab.SUBSCRIPTIONS -> tr("desk_video_tab_subs")
    DesktopVideoTab.WATCH_LATER -> tr("desk_video_tab_watch_later")
    DesktopVideoTab.HISTORY -> tr("desk_video_tab_history")
    DesktopVideoTab.BOOKMARKS -> tr("desk_video_tab_bookmarks")
    DesktopVideoTab.SEARCH -> tr("desk_search")
    DesktopVideoTab.QUEUE -> tr("desk_video_tab_queue")
}
