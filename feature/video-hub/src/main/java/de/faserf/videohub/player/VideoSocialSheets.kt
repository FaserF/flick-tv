// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoChapter
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubItem

internal object VideoSocialTab {
    const val CHAPTERS = "chapters"
    const val BOOKMARKS = "bookmarks"
    const val COMMENTS = "comments"
    const val LIVE_CHAT = "live_chat"
    const val QUEUE = "queue"
}

/**
 * In-player social & navigation panel hosting Chapters (click-to-seek),
 * Timestamped Bookmarks CRUD, Comments, Live Chat, and Up-Next Queue reorder/remove.
 */
@Composable
fun VideoSocialSheets(
    activeTab: String,
    videoId: String,
    videoTitle: String,
    currentPositionMs: Long,
    chapters: List<VideoChapter>,
    bookmarks: List<VideoBookmark>,
    comments: List<VideoComment>,
    isLoadingComments: Boolean,
    liveChat: List<VideoLiveChatMessage>,
    queue: List<VideoHubItem>,
    onSelectTab: (String) -> Unit,
    onSeekToMs: (Long) -> Unit,
    onAddBookmark: (note: String) -> Unit,
    onDeleteBookmark: (id: String) -> Unit,
    onLoadComments: () -> Unit,
    onPlayQueueItem: (VideoHubItem) -> Unit,
    onMoveQueueItem: (from: Int, to: Int) -> Unit,
    onRemoveQueueItem: (index: Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val videoBookmarks = remember(bookmarks, videoId) {
        bookmarks.filter { it.videoId == videoId }.sortedBy { it.positionMs }
    }
    Column(
        modifier = modifier
            .width(360.dp)
            .fillMaxHeight()
            .background(VideoHubDesign.SurfaceElevated.copy(alpha = 0.96f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TabChip(VideoSocialTab.CHAPTERS, R.string.video_social_chapters, activeTab, onSelectTab)
                TabChip(VideoSocialTab.BOOKMARKS, R.string.video_social_bookmarks, activeTab, onSelectTab)
                TabChip(VideoSocialTab.COMMENTS, R.string.video_social_comments, activeTab, onSelectTab)
                TabChip(VideoSocialTab.LIVE_CHAT, R.string.video_social_live_chat, activeTab, onSelectTab)
                TabChip(VideoSocialTab.QUEUE, R.string.video_social_queue, activeTab, onSelectTab)
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.video_close), tint = Color.White)
            }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        when (activeTab) {
            VideoSocialTab.CHAPTERS -> ChaptersList(chapters, onSeekToMs)
            VideoSocialTab.BOOKMARKS -> BookmarksPanel(videoTitle, currentPositionMs, videoBookmarks, onSeekToMs, onAddBookmark, onDeleteBookmark)
            VideoSocialTab.COMMENTS -> CommentsPanel(comments, isLoadingComments, onLoadComments)
            VideoSocialTab.LIVE_CHAT -> LiveChatPanel(liveChat)
            VideoSocialTab.QUEUE -> QueuePanel(queue, onPlayQueueItem, onMoveQueueItem, onRemoveQueueItem)
            else -> ChaptersList(chapters, onSeekToMs)
        }
    }
}

@Composable
private fun TabChip(id: String, labelRes: Int, activeTab: String, onSelect: (String) -> Unit) {
    FilterChip(
        selected = activeTab == id,
        onClick = { onSelect(id) },
        label = { Text(text = stringResource(labelRes), fontSize = 11.sp, maxLines = 1) },
        shape = RoundedCornerShape(VideoHubDesign.PillRadius),
    )
}

@Composable
private fun ChaptersList(chapters: List<VideoChapter>, onSeekToMs: (Long) -> Unit) {
    if (chapters.isEmpty()) {
        EmptySheetHint(R.string.video_no_chapters)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(chapters, key = { "${it.startMs}_${it.title}" }) { ch ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VideoHubDesign.CardFill, RoundedCornerShape(10.dp))
                    .clickable { onSeekToMs(ch.startMs) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = ch.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = VideoHubDesign.formatDuration(ch.startMs),
                    color = VideoHubDesign.AccentBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun BookmarksPanel(
    videoTitle: String,
    currentPositionMs: Long,
    bookmarks: List<VideoBookmark>,
    onSeekToMs: (Long) -> Unit,
    onAddBookmark: (note: String) -> Unit,
    onDeleteBookmark: (id: String) -> Unit,
) {
    var note by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = { Text(text = stringResource(R.string.video_bookmark_note_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    onAddBookmark(note.ifBlank { videoTitle })
                    note = ""
                },
            ) {
                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(text = VideoHubDesign.formatDuration(currentPositionMs).ifBlank { "0:00" }, fontSize = 12.sp)
            }
        }
        if (bookmarks.isEmpty()) {
            EmptySheetHint(R.string.video_empty_bookmarks)
            return
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(bookmarks, key = { "${it.videoId}@${it.positionMs}" }) { bm ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(VideoHubDesign.CardFill, RoundedCornerShape(10.dp))
                        .clickable { onSeekToMs(bm.positionMs) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = VideoHubDesign.formatDuration(bm.positionMs).ifBlank { "0:00" },
                        color = VideoHubDesign.AccentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = bm.note.ifBlank { bm.title },
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onDeleteBookmark("${bm.videoId}@${bm.positionMs}") }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentsPanel(
    comments: List<VideoComment>,
    isLoading: Boolean,
    onLoadComments: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onLoadComments, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (isLoading) {
                    stringResource(R.string.video_loading)
                } else if (comments.isEmpty()) {
                    stringResource(R.string.video_load_comments)
                } else {
                    stringResource(R.string.video_load_more)
                },
            )
        }
        if (comments.isEmpty() && !isLoading) {
            EmptySheetHint(R.string.video_no_comments)
            return
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(comments, key = { it.id }) { c ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(VideoHubDesign.CardFill, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = c.author, color = VideoHubDesign.AccentBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        if (c.isCreator) {
                            Text(text = stringResource(R.string.video_creator_badge), color = VideoHubDesign.AccentAmber, fontSize = 10.sp)
                        }
                        if (c.isPinned) {
                            Text(text = stringResource(R.string.video_pinned_badge), color = VideoHubDesign.AccentTeal, fontSize = 10.sp)
                        }
                        if (c.publishedText.isNotBlank()) {
                            Text(text = c.publishedText, color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp)
                        }
                    }
                    Text(text = c.text, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp)
                    if (c.likeCountText.isNotBlank()) {
                        Text(text = c.likeCountText, color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveChatPanel(messages: List<VideoLiveChatMessage>) {
    if (messages.isEmpty()) {
        EmptySheetHint(R.string.video_no_live_chat)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(messages, key = { it.id }) { msg ->
            val bg = if (msg.superChatAmount.isNotBlank()) VideoHubDesign.AccentAmber.copy(alpha = 0.25f) else VideoHubDesign.CardFill
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bg, RoundedCornerShape(8.dp))
                    .padding(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(text = msg.author, color = VideoHubDesign.AccentTeal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    if (msg.superChatAmount.isNotBlank()) {
                        Text(text = msg.superChatAmount, color = VideoHubDesign.AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(text = msg.message, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun QueuePanel(
    queue: List<VideoHubItem>,
    onPlay: (VideoHubItem) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (index: Int) -> Unit,
) {
    if (queue.isEmpty()) {
        EmptySheetHint(R.string.video_queue_empty)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(queue, key = { idx, item -> "${idx}_${item.videoId.ifBlank { item.id }}" }) { index, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VideoHubDesign.CardFill, RoundedCornerShape(10.dp))
                    .clickable { onPlay(item) }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = VideoHubDesign.AccentRed, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = item.title, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.channelName.isNotBlank()) {
                        Text(text = item.channelName, color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, maxLines = 1)
                    }
                }
                if (index > 0) {
                    IconButton(onClick = { onMove(index, index - 1) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.video_move_up), tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
                if (index < queue.lastIndex) {
                    IconButton(onClick = { onMove(index, index + 1) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = stringResource(R.string.video_move_down), tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
                IconButton(onClick = { onRemove(index) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun EmptySheetHint(textRes: Int) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(4.dp))
        Text(text = stringResource(textRes), color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
    }
}
