// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import de.faserf.desktop.media.FaserfDesktopWaveformBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.formatVideoTimestamp
import de.faserf.desktop.ui.DesktopColors

/**
 * Persistent bottom Desktop music bar wired directly to the shared [DesktopMusicController]
 * with live progress, playback controls, Like, Audio Lab toggle, and 1-tap Audio ↔ Video switch.
 */
@Composable
fun DesktopMusicMiniBar(
    music: DesktopMusicController,
    onOpenAudioLab: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val st by music.state.collectAsState()
    val track = st.currentTrack ?: return
    val liked = track.id in st.likedIds
    val progress = if (st.durationSec > 0.0) (st.positionSec / st.durationSec).toFloat().coerceIn(0f, 1f) else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DesktopColors.SurfaceGlass)
            .clickable(onClick = onExpand),
    ) {
        if (st.durationSec > 0.0) {
            FaserfDesktopWaveformBar(
                positionSec = st.positionSec,
                durationSec = st.durationSec,
                onSeekSec = { target -> music.seekTo(target) },
                seed = track.id.ifBlank { track.title },
                showTimestamps = false,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = DesktopColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val deckTag = if (st.isCrossfading) " · Crossfading" else ""
                Text(
                    text = "${track.artist} · ${formatVideoTimestamp(st.positionSec)}$deckTag",
                    color = DesktopColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { music.previous() }) {
                    Icon(Icons.Default.SkipPrevious, "Previous", tint = DesktopColors.TextPrimary)
                }
                IconButton(
                    onClick = { music.togglePlayPause() },
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(DesktopColors.AccentSecondary),
                ) {
                    Icon(if (st.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", tint = DesktopColors.OnSuccess)
                }
                IconButton(onClick = { music.next() }) {
                    Icon(Icons.Default.SkipNext, "Next", tint = DesktopColors.TextPrimary)
                }
                IconButton(onClick = { music.toggleLike(track.id) }) {
                    Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like", tint = if (liked) DesktopColors.Danger else DesktopColors.TextPrimary)
                }
                IconButton(onClick = { music.switchCurrentToVideo() }) {
                    Icon(Icons.Default.Movie, "Watch Video", tint = DesktopColors.Accent)
                }
                IconButton(onClick = onOpenAudioLab) {
                    Icon(Icons.Default.Tune, "Audio Lab", tint = DesktopColors.TextPrimary)
                }
            }
        }
    }
}
