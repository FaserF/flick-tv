// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyChatMessage
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Structured chat transcript renderer with automatic scroll-to-latest, live agent pulse
 * indicator, and clean monospace styling for fenced code blocks.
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
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0x99070B14), RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(visible = isWorking) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x3356B6C2), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = Color(0xFF56B6C2),
                )
                Text(
                    text = "Agent working on $activeNodeName…",
                    color = FaserfDarkColors.Info,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 150.dp, max = if (isTv) 280.dp else 360.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        "Pick a smart action, speak a prompt, or choose a session.",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(6.dp),
                    )
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    val isUser = msg.role.equals("user", true)
                    val segments = msg.content.split("```")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isUser) Color(0x443B5BDB) else Color(0x880E1422),
                                RoundedCornerShape(12.dp),
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (isUser) "You" else "Agent",
                            color = if (isUser) FaserfDarkColors.Info else Color(0xFF56B6C2),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        segments.forEachIndexed { idx, raw ->
                            val clean = raw.trim()
                            if (clean.isEmpty()) return@forEachIndexed
                            if (idx % 2 == 1) {
                                Text(
                                    text = clean,
                                    color = FaserfDarkColors.Text,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xAA020617), RoundedCornerShape(8.dp))
                                        .padding(8.dp),
                                )
                            } else {
                                Text(
                                    text = clean,
                                    color = Color(0xFFEEF2F9),
                                    fontSize = if (isTv) 13.sp else 12.5.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
