// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.common.M3ExpressiveTokens
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.SystemMediaState
import kotlinx.coroutines.delay

/**
 * Translucent glass TV control sheet for external `MediaSession` apps (Spotify, YouTube,
 * Jellyfin, etc.) and Video Hub playback with full D-Pad transport, volume/mute, Cast,
 * and open-source-app controls.
 */
@Composable
internal fun TvExternalMediaSheet(
    title: String,
    subtitle: String,
    sourceLabel: String,
    artworkUri: String,
    sysMedia: SystemMediaState,
    isPlaying: Boolean,
    basePositionMs: Long,
    durationMs: Long,
    onOpenSourceApp: () -> Unit,
    onCastClick: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    var isMuted by remember { mutableStateOf(audioManager?.isStreamMute(AudioManager.STREAM_MUSIC) == true) }
    val playFocus = remember { FocusRequester() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var livePosMs by remember(title, basePositionMs, isPlaying) { mutableLongStateOf(basePositionMs) }

    LaunchedEffect(lifecycleOwner, title, basePositionMs, isPlaying, durationMs) {
        livePosMs = basePositionMs
        if (!isPlaying || durationMs <= 0L) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (livePosMs < durationMs) {
                delay(1_000L)
                livePosMs = (livePosMs + 1_000L).coerceAtMost(durationMs)
            }
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { playFocus.requestFocus() }
    }

    BackHandler(onBack = onDismiss)

    val accent = if (sourceLabel.equals("Spotify", true)) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentPrimary
    val progress = if (durationMs > 0L) (livePosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC2050A14))
            .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.24f), Color.Transparent), radius = 860f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 480.dp, max = 720.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xD90E1729))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(28.dp))
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(116.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF17223B)),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        sysMedia.artworkBitmap != null -> Image(
                            bitmap = sysMedia.artworkBitmap!!.asImageBitmap(),
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        artworkUri.isNotBlank() && DeniedArtworkAuthorities.isAllowed(artworkUri) -> AsyncImage(
                            model = artworkUri,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        else -> Icon(Icons.Rounded.MusicNote, null, tint = accent, modifier = Modifier.size(44.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (sourceLabel.isNotBlank()) {
                        Text(
                            sourceLabel.uppercase(),
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(accent.copy(alpha = 0.18f))
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    Text(title.ifBlank { "Now Playing" }, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, color = Color(0xFFB8C4D9), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (durationMs > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatClock(livePosMs), color = Color(0xFFA3B1C6), fontSize = 11.sp)
                        Text(formatClock(durationMs), color = Color(0xFFA3B1C6), fontSize = 11.sp)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SheetActionButton(Icons.Rounded.SkipPrevious, "Previous", accent) {
                    LauncherNotificationListenerService.sendTransportCommand(context, "previous")
                }
                Spacer(Modifier.size(12.dp))
                SheetActionButton(
                    icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    desc = if (isPlaying) "Pause" else "Play",
                    accent = accent,
                    primary = true,
                    modifier = Modifier.focusRequester(playFocus),
                ) {
                    LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                }
                Spacer(Modifier.size(12.dp))
                SheetActionButton(Icons.Rounded.SkipNext, "Next", accent) {
                    LauncherNotificationListenerService.sendTransportCommand(context, "next")
                }
                Spacer(Modifier.size(22.dp))
                SheetActionButton(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down", accent) {
                    audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                }
                Spacer(Modifier.size(8.dp))
                SheetActionButton(
                    icon = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    desc = if (isMuted) "Unmute" else "Mute",
                    accent = accent,
                ) {
                    audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                    isMuted = !isMuted
                }
                Spacer(Modifier.size(8.dp))
                SheetActionButton(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up", accent) {
                    audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onCastClick != null) {
                    SheetPillButton(Icons.Rounded.Cast, "Cast", accent, onClick = onCastClick)
                }
                SheetPillButton(Icons.AutoMirrored.Rounded.OpenInNew, if (sourceLabel.isNotBlank()) "Open $sourceLabel" else "Open App", accent) {
                    onDismiss(); onOpenSourceApp()
                }
                SheetPillButton(Icons.Rounded.Close, "Close", accent, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun SheetActionButton(
    icon: ImageVector,
    desc: String,
    accent: Color,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val sizeDp = if (primary) 58.dp else 46.dp
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) accent else Color.White.copy(alpha = 0.12f),
            contentColor = if (primary) Color(0xFF070C18) else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF070C18),
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = CircleShape)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        modifier = modifier.size(sizeDp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(if (primary) 28.dp else 22.dp))
        }
    }
}

@Composable
private fun SheetPillButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.12f),
            contentColor = Color.White,
            focusedContainerColor = accent,
            focusedContentColor = Color(0xFF070C18),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

private fun formatClock(ms: Long): String {
    val totalSec = (ms / 1_000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSec / 60L, totalSec % 60L)
}

internal enum class UnifiedMediaSourceKind {
    NATIVE_MUSIC,
    NATIVE_VIDEO,
    EXTERNAL_SESSION,
    NONE,
}

internal fun resolveUnifiedMediaSource(
    hasNativeMusicTrack: Boolean,
    nativeMusicPlaying: Boolean,
    hasActiveVideo: Boolean,
    externalMediaActive: Boolean,
): UnifiedMediaSourceKind = when {
    hasNativeMusicTrack && (nativeMusicPlaying || !externalMediaActive) -> UnifiedMediaSourceKind.NATIVE_MUSIC
    hasActiveVideo && !externalMediaActive -> UnifiedMediaSourceKind.NATIVE_VIDEO
    externalMediaActive -> UnifiedMediaSourceKind.EXTERNAL_SESSION
    hasNativeMusicTrack -> UnifiedMediaSourceKind.NATIVE_MUSIC
    else -> UnifiedMediaSourceKind.NONE
}

internal fun friendlyMediaSource(packageName: String): String = when {
    packageName.contains("spotify", true) -> "Spotify"
    packageName.contains("youtube.tvmusic", true) || packageName.contains("music", true) -> "YT Music"
    packageName.contains("smarttube", true) -> "SmartTube"
    packageName.contains("cinema", true) -> "Cinema"
    packageName.contains("jellyfin", true) -> "Jellyfin"
    packageName.contains("mediahub", true) || packageName.contains("de.fabiseitz.launcher", true) -> "Music"
    packageName.isBlank() -> ""
    else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
}

@Composable
internal fun MiniTransportButton(
    icon: ImageVector,
    contentDescription: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x441E293B),
            contentColor = Color.White,
            focusedContainerColor = accent,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = CircleShape)),
        modifier = Modifier.size(25.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(14.dp))
        }
    }
}
