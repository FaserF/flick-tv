package de.faserf.desktop.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.state.DesktopMusicController

/**
 * Persistent bottom Desktop music bar — keeps playback accessible across all Desktop panels
 * without hijacking into the fullscreen Cinema video overlay.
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

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xF00B0B12))
            .clickable(onClick = onExpand)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Color(0xFF9CA3AF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { music.previous() }) {
                Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White)
            }
            IconButton(
                onClick = { music.togglePlayPause() },
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFF1ED760)),
            ) {
                Icon(if (st.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", tint = Color(0xFF041108))
            }
            IconButton(onClick = { music.next() }) {
                Icon(Icons.Default.SkipNext, "Next", tint = Color.White)
            }
            IconButton(onClick = { music.toggleLike(track.id) }) {
                Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like", tint = if (liked) Color(0xFFFB7185) else Color.White)
            }
            IconButton(onClick = onOpenAudioLab) {
                Icon(Icons.Default.Tune, "Audio Lab", tint = Color.White)
            }
        }
    }
}
