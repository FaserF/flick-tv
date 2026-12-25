// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import coil.compose.AsyncImage
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.hamqtt.LauncherNotificationListenerService

/**
 * Omnipresent Now Playing Mini-Player mounted inside `FaserfMediaShell.miniPlayerSlot`
 * and across `FaserfOverlayHost` overlays. Merges Music Hub, Video Hub, and system
 * MediaSession playback with 1-tap "Open Music" and "Audio <-> Video" switching.
 */
@Composable
fun UnifiedMediaMiniPlayerBar(
    ecosystem: FaserfEcosystemHost,
    onSwitchToVideo: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val musicUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    val videoUi by ecosystem.videoHubController.uiState.collectAsStateWithLifecycle()
    val systemMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()

    val activeVideo = videoUi.activePlayingItem
    val activeTrack = musicUi.track
    val hasMusic = activeTrack != null
    val hasVideo = activeVideo != null
    val hasSystem = systemMedia.isActive

    if (!hasMusic && !hasVideo && !hasSystem) return

    val title = when {
        hasMusic -> activeTrack!!.title
        hasVideo -> activeVideo!!.title
        else -> systemMedia.title.ifBlank { "Now Playing" }
    }
    val subtitle = when {
        hasMusic -> listOf(activeTrack!!.artist, "Music").filter { it.isNotBlank() }.joinToString(" · ")
        hasVideo -> listOf(activeVideo!!.channelName.orEmpty(), "Video").filter { it.isNotBlank() }.joinToString(" · ")
        else -> listOf(systemMedia.artist, systemMedia.album).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Media" }
    }
    val artwork = when {
        hasMusic -> activeTrack!!.artworkUrl
        hasVideo -> activeVideo!!.thumbnailUrl.orEmpty()
        else -> systemMedia.artworkUri
    }
    val isPlaying = when {
        hasMusic -> musicUi.isPlaying
        hasVideo -> true
        else -> systemMedia.state == "playing"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = FaserfDarkColors.Surface2.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, FaserfDarkColors.Border.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (hasMusic || !hasVideo) ecosystem.openOverlay(EcosystemOverlay.Music)
                    else onSwitchToVideo?.invoke() ?: ecosystem.openVideoOrBridge(activeVideo!!.videoId.ifBlank { activeVideo.id })
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(FaserfDarkColors.Surface3),
                contentAlignment = Alignment.Center,
            ) {
                if (artwork.isNotBlank()) {
                    AsyncImage(model = artwork, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.size(38.dp))
                } else {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = FaserfDarkColors.Info, modifier = Modifier.size(18.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 1-tap Audio <-> Video switch bridge
            TextButton(
                onClick = {
                    if (hasVideo) {
                        val vid = activeVideo!!
                        EcosystemGlueHelpers.handoffVideoToAudioPlayer(
                            ecosystem = ecosystem,
                            videoId = vid.videoId.ifBlank { vid.id },
                            title = vid.title,
                            streamUrl = vid.watchUrl,
                        )
                    } else if (onSwitchToVideo != null) {
                        onSwitchToVideo()
                    } else {
                        ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"))
                    }
                },
            ) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = "Switch Audio and Video", tint = FaserfDarkColors.Info, modifier = Modifier.size(16.dp))
                Text(if (hasVideo) "Audio" else "Video", color = FaserfDarkColors.Info, fontSize = 11.sp, modifier = Modifier.padding(start = 3.dp))
            }
            IconButton(
                onClick = { ecosystem.openOverlay(EcosystemOverlay.Music) },
                modifier = Modifier.size(32.dp).clip(CircleShape).background(FaserfDarkColors.Surface3),
            ) {
                Icon(Icons.Rounded.LibraryMusic, contentDescription = "Open Music", tint = FaserfDarkColors.Text, modifier = Modifier.size(16.dp))
            }
            IconButton(
                onClick = {
                    if (hasMusic) ecosystem.playbackController.togglePlayPause()
                    else LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                },
                modifier = Modifier.size(34.dp).clip(CircleShape).background(FaserfDarkColors.Info),
            ) {
                Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play or pause", tint = FaserfDarkColors.Bg, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = {
                    if (hasMusic) ecosystem.playbackController.skipNext()
                    else LauncherNotificationListenerService.sendTransportCommand(context, "next")
                },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = FaserfDarkColors.Text, modifier = Modifier.size(18.dp))
            }
        }
    }
}
