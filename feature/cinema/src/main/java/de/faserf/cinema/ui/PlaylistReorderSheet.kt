// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class ReorderablePlaylistEntry(val id: String, val title: String, val subtitle: String = "")

/**
 * Playlist reorder modal supporting drag-to-reorder on touch and D-Pad Up/Down buttons on TV.
 */
@Composable
fun PlaylistReorderSheet(
    playlistName: String,
    initialItems: List<ReorderablePlaylistEntry>,
    onCommitOrder: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var items by remember(initialItems) { mutableStateOf(initialItems) }
    var dragAccumY by remember { mutableFloatStateOf(0f) }

    fun move(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices || from == to) return
        items = items.toMutableList().apply { add(to, removeAt(from)) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text("Reorder · $playlistName", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(items, key = { _, it -> it.id }) { idx, entry ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CinemaColors.Bg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(entry.id, items.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragAccumY = 0f },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragAccumY += dragAmount.y
                                        val stepPx = 110f
                                        if (dragAccumY > stepPx && idx < items.lastIndex) {
                                            move(idx, idx + 1)
                                            dragAccumY = 0f
                                        } else if (dragAccumY < -stepPx && idx > 0) {
                                            move(idx, idx - 1)
                                            dragAccumY = 0f
                                        }
                                    },
                                )
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.DragHandle, "Drag", tint = CinemaColors.TextMuted, modifier = Modifier.padding(end = 8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, color = CinemaColors.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (entry.subtitle.isNotBlank()) {
                                    Text(entry.subtitle, color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                            IconButton(enabled = idx > 0, onClick = { move(idx, idx - 1) }) {
                                Icon(Icons.Rounded.ArrowUpward, "Move up", tint = CinemaColors.TextPrimary)
                            }
                            IconButton(enabled = idx < items.lastIndex, onClick = { move(idx, idx + 1) }) {
                                Icon(Icons.Rounded.ArrowDownward, "Move down", tint = CinemaColors.TextPrimary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onCommitOrder(items.map { it.id }); onDismiss() }) { Text("Save Order") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
