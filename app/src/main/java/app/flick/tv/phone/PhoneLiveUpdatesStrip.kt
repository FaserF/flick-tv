// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.hamqtt.LiveUpdateNotification

/**
 * Compact Android 17 QPR3 / 18 `ProgressStyle` Live Updates strip displayed at the top of
 * Minus-One Smart Bento, supporting segmented multi-step routine/task indicators and pills.
 */
@Composable
internal fun PhoneLiveUpdatesStrip(
    liveUpdates: List<LiveUpdateNotification>,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        liveUpdates.take(2).forEach { live ->
            Surface(
                onClick = { runCatching { live.contentIntent?.send() } },
                shape = LauncherShapeTokens.CardLarge,
                color = scheme.surfaceContainerHigh.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(scheme.primary.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Bolt, null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                live.title,
                                color = scheme.onSurface,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = listOf(live.appLabel, live.text).filter { it.isNotBlank() }.joinToString(" · ")
                            if (sub.isNotBlank()) {
                                Text(
                                    sub,
                                    color = M3ExpressiveTokens.OnSurfaceSubtle,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (live.shortCriticalText.isNotBlank()) {
                            Text(
                                live.shortCriticalText,
                                color = scheme.onPrimary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(LauncherShapeTokens.Pill)
                                    .background(scheme.primary)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    when {
                        live.progress != null && live.isProgressStyle -> SegmentedLiveProgressBar(
                            progress = live.progress!!.coerceIn(0f, 1f),
                            activeColor = scheme.primary,
                            trackColor = scheme.onSurface.copy(alpha = 0.18f),
                        )
                        live.progress != null -> LinearProgressIndicator(
                            progress = { live.progress!!.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(LauncherShapeTokens.Pill),
                            color = scheme.primary,
                            trackColor = scheme.onSurface.copy(alpha = 0.18f),
                        )
                        live.progressIndeterminate -> LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(LauncherShapeTokens.Pill),
                            color = scheme.primary,
                            trackColor = scheme.onSurface.copy(alpha = 0.18f),
                        )
                    }
                    if (live.actions.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            live.actions.forEach { act ->
                                Text(
                                    act.title,
                                    color = scheme.primary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(LauncherShapeTokens.Pill)
                                        .background(scheme.surfaceContainerHighest.copy(alpha = 0.7f))
                                        .clickable { runCatching { act.pendingIntent?.send() } }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentedLiveProgressBar(
    progress: Float,
    activeColor: androidx.compose.ui.graphics.Color,
    trackColor: androidx.compose.ui.graphics.Color,
    segments: Int = 4,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val scaled = progress.coerceIn(0f, 1f) * segments
        repeat(segments) { idx ->
            val segFill = (scaled - idx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(LauncherShapeTokens.Pill)
                    .background(trackColor),
            ) {
                if (segFill > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(segFill)
                            .height(4.dp)
                            .clip(LauncherShapeTokens.Pill)
                            .background(activeColor),
                    )
                }
            }
        }
    }
}
