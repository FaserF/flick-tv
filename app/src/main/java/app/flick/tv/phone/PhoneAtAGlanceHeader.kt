// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.common.OsDateTimeFormat
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.delay
import java.util.Date

/**
 * Clean Pixel 17 Pro+ Morphing At-a-Glance Live-Space:
 * - Single borderless Date + Live Weather + HA status row (zero top-right button clutter).
 * - Smoothly morphs a compact Live Media pill directly underneath when playback is active.
 */
@Composable
fun PhoneAtAGlanceHeader(
    weather: WeatherReading?,
    haConfigured: Boolean,
    aiLabel: String,
    playbackController: FaserfPlaybackController?,
    onExpandPlayer: () -> Unit,
    onOpenAtAGlance: () -> Unit,
    modifier: Modifier = Modifier,
    extraPill: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var dateLabel by remember { mutableStateOf(OsDateTimeFormat.formatShortDate(context, Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            dateLabel = OsDateTimeFormat.formatShortDate(context, Date())
            delay(30_000L)
        }
    }

    val sysMedia by LauncherNotificationListenerService.media.collectAsState()
    val hubUi = playbackController?.uiState?.collectAsState()?.value
    val liveTitle = hubUi?.track?.title?.takeIf { it.isNotBlank() } ?: sysMedia.title.takeIf { sysMedia.isActive }.orEmpty()
    val liveArtist = hubUi?.track?.artist?.takeIf { it.isNotBlank() } ?: sysMedia.artist
    val isPlaying = if (hubUi?.track != null) hubUi.isPlaying else sysMedia.state == "playing"
    val showMedia = liveTitle.isNotBlank()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenAtAGlance)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = dateLabel,
                color = Color.White,
                fontSize = 25.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (weather != null) {
                    Icon(
                        imageVector = weather.icon,
                        contentDescription = weather.condition.label,
                        tint = Color(0xFFBAE6FD),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "${weather.temperature}°C",
                        color = Color(0xFFE0F2FE),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text("•", color = Color(0x88FFFFFF), fontSize = 12.sp) // i18n-ignore
                }
                Text(
                    text = if (haConfigured) "● Home connected · $aiLabel" else aiLabel,
                    color = if (haConfigured) Color(0xFF6EE7B7) else Color(0xCCFFFFFF),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        extraPill?.invoke()

        AnimatedContent(
            targetState = showMedia,
            transitionSpec = {
                (fadeIn() + slideInVertically { -it / 3 }) togetherWith (fadeOut() + slideOutVertically { -it / 3 })
            },
            label = "atAGlanceMorph",
        ) { hasMedia ->
            if (hasMedia) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0x99111827))
                        .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(22.dp))
                        .clickable {
                            if (hubUi?.track != null) onExpandPlayer()
                            else LauncherNotificationListenerService.openActiveApp(context)
                        }
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                            .padding(5.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = liveTitle,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (liveArtist.isNotBlank()) {
                            Text(
                                text = liveArtist,
                                color = Color(0xB3E2E8F0),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            if (hubUi?.track != null) playbackController?.togglePlayPause()
                            else LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            if (hubUi?.track != null) playbackController?.skipNext()
                            else LauncherNotificationListenerService.sendTransportCommand(context, "next")
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next",
                            tint = Color(0xFFE2E8F0),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        PhoneContinuityCard()
    }
}
