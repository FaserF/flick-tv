// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass
import de.faserf.videobridge.manifest.MostReplayedHeatmap
import de.faserf.videobridge.manifest.StoryboardSpriteParser
import de.faserf.videoengine.SponsorSegment
import de.faserf.videoengine.VideoChapter
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign

/**
 * Interactive player HUD overlay featuring 1-tap "Listen in Music" pill, Zoom-to-fill toggle,
 * Storyboard scrub preview, Most Replayed heatmap, Chapter ticks, 9-category SponsorBlock bar,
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
    zoomToFill: Boolean = false,
    sponsorNotice: String?,
    canUndoSkip: Boolean,
    gestureHudText: String?,
    showStats: Boolean,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onSeekRelativeMs: (Long) -> Unit,
    onToggleZoomFill: () -> Unit = {},
    onUndoSkip: () -> Unit,
    onOpenQuickDrawer: () -> Unit,
    onOpenSocialSheet: () -> Unit,
    onOpenEnhancements: () -> Unit = {},
    onOpenChannel: (() -> Unit)? = null,
    onEnterPip: (() -> Unit)?,
    onAudioOnlyHandoff: (() -> Unit)?,
    onListenInMusic: (() -> Unit)? = null,
    scrubPreviewMs: Long? = null,
    onScrubPreviewChanged: ((Long?) -> Unit)? = null,
    loopBadgeText: String? = null,
    modifier: Modifier = Modifier,
) {
    val tvTier = rememberTvGraphicsCapabilityTier()
    Box(modifier = modifier.fillMaxSize()) {
        if (showControls) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.video_back), tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(bundle.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (bundle.channelName.isNotBlank()) {
                            Text(
                                text = bundle.channelName,
                                color = if (onOpenChannel != null) VideoHubDesign.AccentBlue else Color.White.copy(alpha = 0.75f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                modifier = if (onOpenChannel != null) Modifier.clickable(onClick = onOpenChannel) else Modifier,
                            )
                        }
                        if (bundle.deArrow != null) {
                            Text(stringResource(R.string.video_dearrow_badge), color = VideoHubDesign.AccentTeal, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                        }
                        bundle.rydStats?.let { stats ->
                            Text("${VideoHubDesign.formatCompactCount(stats.likes)} / ${VideoHubDesign.formatCompactCount(stats.dislikes)}", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
                        }
                    }
                }
                if (onListenInMusic != null) {
                    Row(
                        modifier = Modifier
                            .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(VideoHubDesign.PillRadius), baseFill = VideoHubDesign.AccentTeal.copy(alpha = 0.24f))
                            .clickable(onClick = onListenInMusic)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = VideoHubDesign.AccentTeal, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.video_listen_in_music), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                if (onAudioOnlyHandoff != null) {
                    IconButton(onClick = onAudioOnlyHandoff) { Icon(Icons.Default.Headphones, stringResource(R.string.video_audio_only), tint = Color.White) }
                }
                IconButton(onClick = onToggleZoomFill) {
                    Icon(
                        Icons.Default.AspectRatio,
                        contentDescription = stringResource(if (zoomToFill) R.string.video_zoom_fit else R.string.video_zoom_fill),
                        tint = if (zoomToFill) VideoHubDesign.AccentAmber else Color.White,
                    )
                }
                if (onEnterPip != null) {
                    IconButton(onClick = onEnterPip) { Icon(Icons.Default.PictureInPictureAlt, stringResource(R.string.video_pip), tint = Color.White) }
                }
                IconButton(onClick = onOpenSocialSheet) { Icon(Icons.AutoMirrored.Filled.Comment, stringResource(R.string.video_social_comments), tint = Color.White) }
                IconButton(onClick = onOpenEnhancements) { Icon(Icons.Default.MoreVert, stringResource(R.string.video_loop_mode), tint = Color.White) }
                IconButton(onClick = onOpenQuickDrawer) { Icon(Icons.Default.Tune, stringResource(R.string.video_quick_settings), tint = Color.White) }
            }

            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onSeekRelativeMs(-10_000L) },
                    modifier = Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.48f), CircleShape),
                ) { Icon(Icons.Default.Replay10, stringResource(R.string.video_seek_back_10), tint = Color.White, modifier = Modifier.size(28.dp)) }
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
                ) { Icon(Icons.Default.Forward10, stringResource(R.string.video_seek_forward_10), tint = Color.White, modifier = Modifier.size(28.dp)) }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                val activeChapter = bundle.chapters.lastOrNull { it.startMs <= (scrubPreviewMs ?: positionMs) }?.title.orEmpty()
                val posLabel = VideoHubDesign.formatDuration(positionMs).ifBlank { "0:00" }
                val durLabel = VideoHubDesign.formatDuration(durationMs).ifBlank { "0:00" }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = buildString {
                            append("$posLabel / $durLabel")
                            if (!loopBadgeText.isNullOrBlank()) append(" · $loopBadgeText")
                        },
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                    if (activeChapter.isNotBlank()) {
                        Text(activeChapter, color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (scrubPreviewMs != null) {
                    val slice = bundle.storyboardManifest?.bestLevel()?.let { level ->
                        StoryboardSpriteParser.resolveFrameAt(level, scrubPreviewMs, durationMs)
                    }
                    if (slice != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 4.dp),
                        ) {
                            AsyncImage(
                                model = slice.sheetUrl,
                                contentDescription = "Scrub preview",
                                modifier = Modifier.width(104.dp).height(58.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black),
                            )
                            Column {
                                Text(VideoHubDesign.formatDuration(scrubPreviewMs).ifBlank { "0:00" }, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                if (activeChapter.isNotBlank()) Text(activeChapter, color = VideoHubDesign.TextMuted, fontSize = 10.sp, maxLines = 1)
                            }
                        }
                    }
                }
                HeatmapBar(heatmap = bundle.heatmap, modifier = Modifier.fillMaxWidth().height(16.dp))
                SponsorAndChapterTimelineBar(
                    segments = bundle.sponsorSegments,
                    chapters = bundle.chapters,
                    durationMs = durationMs,
                    modifier = Modifier.fillMaxWidth().height(6.dp).padding(vertical = 1.dp),
                )
                Slider(
                    value = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { frac ->
                        if (durationMs > 0L) {
                            val target = (frac * durationMs).toLong()
                            onScrubPreviewChanged?.invoke(target)
                            onSeekToMs(target)
                        }
                    },
                    onValueChangeFinished = { onScrubPreviewChanged?.invoke(null) },
                    colors = SliderDefaults.colors(
                        thumbColor = VideoHubDesign.AccentRed,
                        activeTrackColor = VideoHubDesign.AccentRed,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (!sponsorNotice.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 20.dp, bottom = 92.dp)
                    .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(VideoHubDesign.PillRadius), baseFill = Color.Black.copy(alpha = 0.82f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(sponsorNotice, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (canUndoSkip) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onUndoSkip) {
                        Text(stringResource(R.string.video_undo), color = VideoHubDesign.AccentAmber, fontSize = 12.sp)
                    }
                }
            }
        }

        if (!gestureHudText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(VideoHubDesign.PillRadius), baseFill = Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(gestureHudText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (showStats) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 64.dp)
                    .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(8.dp), baseFill = Color.Black.copy(alpha = 0.7f))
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
private fun HeatmapBar(heatmap: MostReplayedHeatmap?, modifier: Modifier = Modifier) {
    val pts = heatmap?.points.orEmpty()
    if (pts.size < 2 || (heatmap?.durationMs ?: 0L) <= 0L) return
    val dur = heatmap!!.durationMs.toFloat().coerceAtLeast(1f)
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(0f, size.height)
            pts.forEach { p ->
                val x = (p.startMs.toFloat() / dur).coerceIn(0f, 1f) * size.width
                val y = size.height * (1f - p.intensityNormalized.toFloat().coerceIn(0f, 1f))
                lineTo(x, y)
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, color = Color.White.copy(alpha = 0.24f))
    }
}

@Composable
private fun SponsorAndChapterTimelineBar(
    segments: List<SponsorSegment>,
    chapters: List<VideoChapter>,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    if ((segments.isEmpty() && chapters.isEmpty()) || durationMs <= 0L) {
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
            drawRect(color = VideoHubDesign.sponsorColor(seg.category), topLeft = Offset(x, 0f), size = Size(w, size.height))
        }
        chapters.forEach { ch ->
            if (ch.startMs > 0L) {
                val x = (ch.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) * size.width
                drawRect(color = Color.Black.copy(alpha = 0.85f), topLeft = Offset(x, 0f), size = Size(2f, size.height))
            }
        }
    }
}
