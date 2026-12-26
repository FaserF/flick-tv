// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.R
import de.faserf.videoengine.VideoComment

/** Right-edge YouTube Shorts / Instagram Reels action rail. */
@Composable
fun ShortsActionRail(
    item: ShortItem,
    isLiked: Boolean,
    isDisliked: Boolean,
    isSaved: Boolean,
    hideCounts: Boolean,
    hideComments: Boolean,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onComments: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onOpenInMedia: (() -> Unit)?,
    onOpenInMusic: (() -> Unit)?,
    onLessLikeThis: () -> Unit,
    onBlockCreator: () -> Unit,
    onBlockTopic: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RailAction(
            icon = Icons.Rounded.ThumbUp,
            tint = if (isLiked) Color(0xFFF43F5E) else Color.White,
            label = if (hideCounts || item.likeCount < 0) "" else item.likeCount.toString(),
            onClick = onLike,
        )
        RailAction(
            icon = Icons.Rounded.ThumbDown,
            tint = if (isDisliked) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
            label = "",
            onClick = onDislike,
        )
        if (!hideComments) {
            RailAction(
                icon = Icons.Rounded.ChatBubbleOutline,
                tint = Color.White,
                label = if (hideCounts || item.commentCount < 0) "" else item.commentCount.toString(),
                onClick = onComments,
            )
        }
        RailAction(
            icon = if (isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            tint = if (isSaved) MaterialTheme.colorScheme.tertiary else Color.White,
            label = "",
            onClick = onSave,
        )
        RailAction(icon = Icons.Rounded.Share, tint = Color.White, label = "", onClick = onShare)
        if (item.provider == ShortProvider.YOUTUBE && onOpenInMusic != null) {
            RailAction(icon = Icons.Rounded.MusicNote, tint = MaterialTheme.colorScheme.secondary, label = "", onClick = onOpenInMusic)
        }
        IconButton(onClick = { menuOpen = true }) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "More", tint = Color.White)
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (item.provider == ShortProvider.YOUTUBE && onOpenInMedia != null) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.OpenInNew, null) },
                        text = { Text(stringResource(R.string.shorts_open_in_media)) },
                        onClick = { menuOpen = false; onOpenInMedia() },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.shorts_less_like_this)) },
                    onClick = { menuOpen = false; onLessLikeThis() },
                )
                item.hashtags.firstOrNull()?.let { tag ->
                    DropdownMenuItem(
                        text = { Text("${stringResource(R.string.shorts_block_topic)}: #$tag") },
                        onClick = { menuOpen = false; onBlockTopic(tag) },
                    )
                }
                if (item.creatorId.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.shorts_block_creator)) },
                        onClick = { menuOpen = false; onBlockCreator() },
                    )
                }
            }
        }
    }
}

@Composable
private fun RailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)),
        ) {
            Icon(icon, contentDescription = null, tint = tint)
        }
        if (label.isNotBlank()) {
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortsCommentsSheet(
    comments: List<VideoComment>,
    isLoading: Boolean,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.shorts_comments), style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            if (isLoading) {
                Text("Loading…", color = Color.White.copy(alpha = 0.65f))
            } else if (comments.isEmpty()) {
                Text(stringResource(R.string.shorts_comments_empty), color = Color.White.copy(alpha = 0.65f))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                    items(comments, key = { it.id }) { c ->
                        Column {
                            Text(c.author, color = Color(0xFFF43F5E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(c.text, color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
