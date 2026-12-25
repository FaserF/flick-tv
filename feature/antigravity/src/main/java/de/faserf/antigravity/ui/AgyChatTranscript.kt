// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyChatMessage

/**
 * M3 Expressive chat transcript renderer with automatic scroll-to-latest, live agent
 * working indicator, and clean monospace fenced code blocks.
 */
@Composable
fun AgyChatTranscript(
    messages: List<AgyChatMessage>,
    activeNodeName: String,
    isWorking: Boolean,
    isTv: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(cs.surfaceContainerLowest),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(visible = isWorking) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(cs.primaryContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = cs.primary)
                Text(
                    text = "Working on $activeNodeName…",
                    color = cs.onPrimaryContainer,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Start a conversation",
                            color = cs.onSurface,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Pick a smart action, speak a prompt, or dispatch a task to $activeNodeName.",
                            color = cs.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    val isUser = msg.role.equals("user", true)
                    val segments = msg.content.split("```")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(
                            topStart = if (isUser) 18.dp else 6.dp,
                            topEnd = if (isUser) 6.dp else 18.dp,
                            bottomStart = 18.dp,
                            bottomEnd = 18.dp,
                        ),
                        color = if (isUser) cs.primaryContainer.copy(alpha = 0.72f) else cs.surfaceContainerHigh,
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (isUser) "You" else activeNodeName,
                                color = if (isUser) cs.primary else cs.secondary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            segments.forEachIndexed { idx, raw ->
                                val clean = raw.trim()
                                if (clean.isEmpty()) return@forEachIndexed
                                if (idx % 2 == 1) {
                                    Text(
                                        text = clean,
                                        color = cs.onSurface,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = if (isTv) 12.sp else 11.5.sp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(cs.surfaceContainerLowest)
                                            .padding(10.dp),
                                    )
                                } else {
                                    Text(
                                        text = clean,
                                        color = cs.onSurface,
                                        style = MaterialTheme.typography.bodyMedium,
                                        lineHeight = if (isTv) 21.sp else 20.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
