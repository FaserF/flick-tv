package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.designsystem.components.BeatReactiveBars
import de.faserf.hamqtt.LauncherNotificationListenerService

/**
 * Sleek glassmorphic Now Playing pill integrated inside the Launcher top bar.
 * Universal across Spotify, YouTube Music, SmartTube, Plezy, Jellyfin, and Media Hub.
 * Clicking the body opens the playing app; quick controls handle Play/Pause & Skip Next.
 */
@Composable
fun NowPlayingPill(
    onOpenMediaHub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val media by LauncherNotificationListenerService.media.collectAsState()
    AnimatedVisibility(
        visible = media.isActive,
        enter = fadeIn(tween(240)) + expandHorizontally(tween(260)),
        exit = fadeOut(tween(180)) + shrinkHorizontally(tween(220)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .height(38.dp)
                .widthIn(min = 180.dp, max = 300.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xB80F172A))
                .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(999.dp))
                .padding(start = 5.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                onClick = {
                    if (media.mediaHubActive) onOpenMediaHub()
                    else LauncherNotificationListenerService.openActiveApp(context)
                },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    focusedContainerColor = Color(0x3338BDF8),
                    focusedContentColor = Color.White,
                ),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Row(
                    modifier = Modifier.padding(end = 6.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF1E293B)),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            media.artworkBitmap != null -> Image(
                                bitmap = media.artworkBitmap!!.asImageBitmap(),
                                contentDescription = media.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(28.dp),
                            )
                            media.artworkUri.isNotBlank() -> AsyncImage(
                                model = media.artworkUri,
                                contentDescription = media.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(28.dp),
                            )
                            else -> Icon(Icons.Default.MusicNote, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                        }
                    }
                    Column(Modifier.widthIn(max = 150.dp)) {
                        Text(
                            media.title.ifBlank { "Now Playing" },
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (media.artist.isNotBlank()) {
                            Text(
                                media.artist,
                                color = Color(0xFF94A3B8),
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            BeatReactiveBars(
                isPlaying = media.state == "playing",
                color = Color(0xFF38BDF8),
                modifier = Modifier.size(width = 16.dp, height = 12.dp),
            )
            MiniTransportButton(
                icon = if (media.state == "playing") Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = "Play or pause",
                onClick = { LauncherNotificationListenerService.sendTransportCommand(context, "play_pause") },
            )
            if (media.canSkipNext) {
                MiniTransportButton(
                    icon = Icons.Default.SkipNext,
                    contentDescription = "Next track",
                    onClick = { LauncherNotificationListenerService.sendTransportCommand(context, "next") },
                )
            }
        }
    }
}

@Composable
private fun MiniTransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x441E293B),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = CircleShape),
        ),
        modifier = Modifier.size(26.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(15.dp))
        }
    }
}
