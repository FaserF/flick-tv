// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videoengine.SponsorSegment
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign

/**
 * Interactive player HUD overlay featuring 9-category SponsorBlock scrub markers,
 * auto-skip Undo toast, gesture feedback pill, Stats for Nerds, and top/bottom controls.
 */
@Composable
internal fun VideoPlayerOverlay(
    bundle: VideoPlaybackBundle,
    engineLabel: String,
    videoWidth: Int,
    videoHeight: Int,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    showControls: Boolean,
    sponsorNotice: String?,
    canUndoSkip: Boolean,
    gestureHudText: String?,
    showStats: Boolean,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onSeekRelativeMs: (Long) -> Unit,
    onUndoSkip: () -> Unit,
    onOpenQuickDrawer: () -> Unit,
    onOpenSocialSheet: () -> Unit,
    onEnterPip: (() -> Unit)?,
    onAudioOnlyHandoff: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        if (showControls) {
            // Top gradient bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.video_back), tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bundle.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (bundle.channelName.isNotBlank()) {
                            Text(text = bundle.channelName, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1)
                        }
                        if (bundle.deArrow != null) {
                            Text(
                                text = stringResource(R.string.video_dearrow_badge),
                                color = VideoHubDesign.AccentTeal,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        bundle.rydStats?.let { stats ->
                            Text(
                                text = "${VideoHubDesign.formatCompactCount(stats.likes)} / ${VideoHubDesign.formatCompactCount(stats.dislikes)}",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
                if (onAudioOnlyHandoff != null) {
                    IconButton(onClick = onAudioOnlyHandoff) {
                        Icon(Icons.Default.Headphones, contentDescription = stringResource(R.string.video_audio_only), tint = Color.White)
                    }
                }
                if (onEnterPip != null) {
                    IconButton(onClick = onEnterPip) {
                        Icon(Icons.Default.PictureInPictureAlt, contentDescription = stringResource(R.string.video_pip), tint = Color.White)
                    }
                }
                IconButton(onClick = onOpenSocialSheet) {
                    Icon(Icons.AutoMirrored.Filled.Comment, contentDescription = stringResource(R.string.video_social_comments), tint = Color.White)
                }
                IconButton(onClick = onOpenQuickDrawer) {
                    Icon(Icons.Default.Tune, contentDescription = stringResource(R.string.video_quick_settings), tint = Color.White)
                }
            }

            // Center transport buttons
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onSeekRelativeMs(-10_000L) },
                    modifier = Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.48f), CircleShape),
                ) {
                    Icon(Icons.Default.Replay10, contentDescription = stringResource(R.string.video_seek_back_10), tint = Color.White, modifier = Modifier.size(28.dp))
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(66.dp).background(VideoHubDesign.AccentRed.copy(alpha = 0.9f), CircleShape),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.video_pause else R.string.video_play),
                        tint = Color.White,
                        modifier = Modifier.size(36.dp),
                    )
                }
                IconButton(
                    onClick = { onSeekRelativeMs(10_000L) },
                    modifier = Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.48f), CircleShape),
                ) {
                    Icon(Icons.Default.Forward10, contentDescription = stringResource(R.string.video_seek_forward_10), tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }

            // Bottom scrubber + SponsorBlock markers
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                val activeChapter = bundle.chapters.lastOrNull { it.startMs <= positionMs }?.title.orEmpty()
                val posLabel = VideoHubDesign.formatDuration(positionMs).ifBlank { "0:00" }
                val durLabel = VideoHubDesign.formatDuration(durationMs).ifBlank { "0:00" }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "$posLabel / $durLabel",
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                    if (activeChapter.isNotBlank()) {
                        Text(text = activeChapter, color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                SponsorTimelineBar(
                    segments = bundle.sponsorSegments,
                    durationMs = durationMs,
                    modifier = Modifier.fillMaxWidth().height(6.dp).padding(vertical = 1.dp),
                )
                Slider(
                    value = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { frac -> if (durationMs > 0L) onSeekToMs((frac * durationMs).toLong()) },
                    colors = SliderDefaults.colors(
                        thumbColor = VideoHubDesign.AccentRed,
                        activeTrackColor = VideoHubDesign.AccentRed,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // SponsorBlock skip toast + Undo
        if (!sponsorNotice.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 20.dp, bottom = 92.dp)
                    .background(Color.Black.copy(alpha = 0.82f), RoundedCornerShape(VideoHubDesign.PillRadius))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = sponsorNotice, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (canUndoSkip) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onUndoSkip) {
                        Text(text = stringResource(R.string.video_undo), color = VideoHubDesign.AccentAmber, fontSize = 12.sp)
                    }
                }
            }
        }

        // Gesture indicator pill
        if (!gestureHudText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(VideoHubDesign.PillRadius))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(text = gestureHudText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // Stats for Nerds HUD
        if (showStats) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 64.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.video_stats_hud_format,
                        engineLabel,
                        bundle.sourceTier,
                        videoWidth,
                        videoHeight,
                        bundle.clientProfile.ifBlank { "-" },
                    ),
                    color = VideoHubDesign.AccentGreen,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun SponsorTimelineBar(
    segments: List<SponsorSegment>,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    if (segments.isEmpty() || durationMs <= 0L) {
        Spacer(modifier = modifier)
        return
    }
    val durationSec = durationMs / 1000.0
    Canvas(modifier = modifier.background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(4.dp))) {
        segments.forEach { seg ->
            val startFrac = (seg.startSec / durationSec).toFloat().coerceIn(0f, 1f)
            val endFrac = (seg.endSec / durationSec).toFloat().coerceIn(startFrac, 1f)
            val x = startFrac * size.width
            val w = ((endFrac - startFrac) * size.width).coerceAtLeast(3f)
            drawRect(
                color = VideoHubDesign.sponsorColor(seg.category),
                topLeft = Offset(x, 0f),
                size = Size(w, size.height),
            )
        }
    }
}
