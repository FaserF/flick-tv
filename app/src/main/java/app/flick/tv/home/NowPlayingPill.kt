package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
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
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videohub.VideoHubController
import kotlinx.coroutines.delay
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.motion.faserfSpatialShadow

/**
 * Enhanced universal Now Playing pill merging native Music Hub, Video Hub, Cinema,
 * and system MediaSession (`LauncherNotificationListenerService.media`):
 *  - Album artwork + source app badge + subtle accent ring
 *  - Previous / Play-Pause / Next transport buttons + optional Cast action
 *  - Thin live progress bar ticking every second while playing
 */
@Composable
fun NowPlayingPill(
    onOpenMediaHub: () -> Unit,
    modifier: Modifier = Modifier,
    playbackController: FaserfPlaybackController? = null,
    videoHubController: VideoHubController? = null,
    onCastClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val media by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val emptyMusicFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<de.faserf.mediahub.controller.NativePlayerUiState?>(null) }
    val musicUi by (playbackController?.uiState ?: emptyMusicFlow).collectAsStateWithLifecycle()
    val emptyVideoFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<de.faserf.videohub.VideoHubUiState?>(null) }
    val videoUi by (videoHubController?.uiState ?: emptyVideoFlow).collectAsStateWithLifecycle()

    val nativeTrack = musicUi?.track
    val activeVideo = videoUi?.activePlayingItem
    val useNativeMusic = nativeTrack != null && (musicUi?.isPlaying == true || !media.isActive)
    val useNativeVideo = !useNativeMusic && activeVideo != null && !media.isActive

    val isVisible = useNativeMusic || useNativeVideo || media.isActive
    val displayTitle = when {
        useNativeMusic -> nativeTrack!!.title
        useNativeVideo -> activeVideo!!.title
        else -> media.title.ifBlank { "Now Playing" }
    }
    val displayArtist = when {
        useNativeMusic -> nativeTrack!!.artist
        useNativeVideo -> activeVideo!!.channelName.orEmpty()
        else -> media.artist
    }
    val displaySource = when {
        useNativeMusic -> "Music"
        useNativeVideo -> "Video"
        else -> friendlyMediaSource(media.packageName)
    }
    val displayArtworkUri = when {
        useNativeMusic -> nativeTrack!!.artworkUrl
        useNativeVideo -> activeVideo!!.thumbnailUrl.orEmpty()
        else -> media.artworkUri
    }
    val isPlaying = when {
        useNativeMusic -> musicUi?.isPlaying == true
        useNativeVideo -> true
        else -> media.state == "playing"
    }
    val basePosMs = if (useNativeMusic) (musicUi?.positionMs ?: 0L) else media.positionMs
    val totalDurMs = if (useNativeMusic) (musicUi?.durationMs ?: nativeTrack?.durationMs ?: 0L) else media.durationMs

    var livePosMs by remember(displayTitle, basePosMs, isPlaying) { mutableLongStateOf(basePosMs) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(lifecycleOwner, displayTitle, basePosMs, isPlaying, totalDurMs) {
        livePosMs = basePosMs
        if (!isPlaying || totalDurMs <= 0L) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (livePosMs < totalDurMs) {
                delay(1_000L)
                livePosMs = (livePosMs + 1_000L).coerceAtMost(totalDurMs)
            }
        }
    }

    val progress = if (totalDurMs > 0L) (livePosMs.toFloat() / totalDurMs.toFloat()).coerceIn(0f, 1f) else 0f

    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(tween(240)) + expandHorizontally(tween(260)),
        exit = fadeOut(tween(180)) + shrinkHorizontally(tween(220)),
        modifier = modifier,
    ) {
        val accent = if (!useNativeMusic && media.packageName.contains("spotify", true)) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentPrimary
        Box(
            modifier = Modifier
                .height(40.dp)
                .widthIn(min = 190.dp, max = 340.dp)
                .faserfSpatialShadow(shape = RoundedCornerShape(999.dp), elevated = true)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xC80F172A))
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(999.dp)),
        ) {
            Row(
                modifier = Modifier.fillMaxHeight().padding(start = 5.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Surface(
                    onClick = {
                        if (useNativeMusic || useNativeVideo || media.mediaHubActive) onOpenMediaHub()
                        else LauncherNotificationListenerService.openActiveApp(context)
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        focusedContainerColor = accent.copy(alpha = 0.22f),
                        focusedContentColor = Color.White,
                    ),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Row(
                        modifier = Modifier.padding(end = 5.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(28.dp).clip(CircleShape).background(M3ExpressiveTokens.SurfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                !useNativeMusic && !useNativeVideo && media.artworkBitmap != null -> Image(
                                    bitmap = media.artworkBitmap!!.asImageBitmap(),
                                    contentDescription = displayTitle,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(28.dp),
                                )
                                displayArtworkUri.isNotBlank() && DeniedArtworkAuthorities.isAllowed(displayArtworkUri) -> AsyncImage(
                                    model = displayArtworkUri,
                                    contentDescription = displayTitle,
                                    contentScale = ContentScale.Crop,
                                    onError = { err ->
                                        DeniedArtworkAuthorities.recordDeniedIfPermissionError(displayArtworkUri, err.result.throwable) { auth ->
                                            FaserfLogger.d("NowPlayingPill", "Skipped non-exported artwork provider '$auth'")
                                        }
                                    },
                                    modifier = Modifier.size(28.dp),
                                )
                                else -> Icon(Icons.Default.MusicNote, null, tint = accent, modifier = Modifier.size(16.dp))
                            }
                        }
                        Column(Modifier.widthIn(max = 136.dp)) {
                            Text(
                                displayTitle,
                                color = Color.White,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOf(displaySource, displayArtist).filter { it.isNotBlank() }.joinToString(" · "),
                                color = M3ExpressiveTokens.OnSurfaceMuted,
                                fontSize = 8.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (useNativeMusic || media.canSkipPrev) {
                    MiniTransportButton(
                        icon = Icons.Default.SkipPrevious,
                        contentDescription = "Previous track",
                        accent = accent,
                        onClick = {
                            if (useNativeMusic) playbackController?.skipPrevious()
                            else LauncherNotificationListenerService.sendTransportCommand(context, "previous")
                        },
                    )
                }
                MiniTransportButton(
                    icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play or pause",
                    accent = accent,
                    onClick = {
                        if (useNativeMusic) playbackController?.togglePlayPause()
                        else LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                    },
                )
                if (useNativeMusic || media.canSkipNext) {
                    MiniTransportButton(
                        icon = Icons.Default.SkipNext,
                        contentDescription = "Next track",
                        accent = accent,
                        onClick = {
                            if (useNativeMusic) playbackController?.skipNext()
                            else LauncherNotificationListenerService.sendTransportCommand(context, "next")
                        },
                    )
                }
                if (onCastClick != null) {
                    MiniTransportButton(
                        icon = Icons.Default.Cast,
                        contentDescription = "Cast to device",
                        accent = accent,
                        onClick = onCastClick,
                    )
                }
            }
            if (progress > 0f) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(Color.White.copy(alpha = 0.12f)),
                ) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent))
                }
            }
        }
    }
}

/**
 * Integrated full-width TV Now Playing sub-bar docked cleanly directly below
 * the header tab row (zero floating overlap over tabs, clock, or icons).
 */
@Composable
fun NowPlayingSubBar(
    onOpenMediaHub: () -> Unit,
    modifier: Modifier = Modifier,
    playbackController: FaserfPlaybackController? = null,
    videoHubController: VideoHubController? = null,
    onCastClick: (() -> Unit)? = null,
    onVisibilityChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val media by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val emptyMusicFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<de.faserf.mediahub.controller.NativePlayerUiState?>(null) }
    val musicUi by (playbackController?.uiState ?: emptyMusicFlow).collectAsStateWithLifecycle()
    val emptyVideoFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<de.faserf.videohub.VideoHubUiState?>(null) }
    val videoUi by (videoHubController?.uiState ?: emptyVideoFlow).collectAsStateWithLifecycle()

    val nativeTrack = musicUi?.track
    val activeVideo = videoUi?.activePlayingItem
    val useNativeMusic = nativeTrack != null && (musicUi?.isPlaying == true || !media.isActive)
    val useNativeVideo = !useNativeMusic && activeVideo != null && !media.isActive
    val isVisible = useNativeMusic || useNativeVideo || media.isActive

    LaunchedEffect(isVisible) { onVisibilityChanged(isVisible) }

    val displayTitle = when {
        useNativeMusic -> nativeTrack!!.title
        useNativeVideo -> activeVideo!!.title
        else -> media.title.ifBlank { "Now Playing" }
    }
    val displayArtist = when {
        useNativeMusic -> nativeTrack!!.artist
        useNativeVideo -> activeVideo!!.channelName.orEmpty()
        else -> media.artist
    }
    val displaySource = when {
        useNativeMusic -> "Music"
        useNativeVideo -> "Video"
        else -> friendlyMediaSource(media.packageName)
    }
    val displayArtworkUri = when {
        useNativeMusic -> nativeTrack!!.artworkUrl
        useNativeVideo -> activeVideo!!.thumbnailUrl.orEmpty()
        else -> media.artworkUri
    }
    val isPlaying = when {
        useNativeMusic -> musicUi?.isPlaying == true
        useNativeVideo -> true
        else -> media.state == "playing"
    }
    val basePosMs = if (useNativeMusic) (musicUi?.positionMs ?: 0L) else media.positionMs
    val totalDurMs = if (useNativeMusic) (musicUi?.durationMs ?: nativeTrack?.durationMs ?: 0L) else media.durationMs
    var livePosMs by remember(displayTitle, basePosMs, isPlaying) { mutableLongStateOf(basePosMs) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, displayTitle, basePosMs, isPlaying, totalDurMs) {
        livePosMs = basePosMs
        if (!isPlaying || totalDurMs <= 0L) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (livePosMs < totalDurMs) {
                delay(1_000L)
                livePosMs = (livePosMs + 1_000L).coerceAtMost(totalDurMs)
            }
        }
    }
    val progress = if (totalDurMs > 0L) (livePosMs.toFloat() / totalDurMs.toFloat()).coerceIn(0f, 1f) else 0f

    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(tween(200)) + expandVertically(tween(220)),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(180)),
        modifier = modifier,
    ) {
        val accent = if (!useNativeMusic && media.packageName.contains("spotify", true)) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentPrimary
        val barShape = RoundedCornerShape(14.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp)
                .padding(bottom = 6.dp)
                .height(44.dp)
                .clip(barShape)
                .background(Color(0xB80B1324))
                .border(1.dp, Color.White.copy(alpha = 0.12f), barShape),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    onClick = {
                        if (useNativeMusic || useNativeVideo || media.mediaHubActive) onOpenMediaHub()
                        else LauncherNotificationListenerService.openActiveApp(context)
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        focusedContainerColor = accent.copy(alpha = 0.20f),
                        focusedContentColor = Color.White,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                !useNativeMusic && !useNativeVideo && media.artworkBitmap != null -> Image(
                                    bitmap = media.artworkBitmap!!.asImageBitmap(),
                                    contentDescription = displayTitle,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(30.dp),
                                )
                                displayArtworkUri.isNotBlank() && DeniedArtworkAuthorities.isAllowed(displayArtworkUri) -> AsyncImage(
                                    model = displayArtworkUri,
                                    contentDescription = displayTitle,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(30.dp),
                                )
                                else -> Icon(Icons.Default.MusicNote, null, tint = accent, modifier = Modifier.size(16.dp))
                            }
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(displayTitle, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOf(displaySource, displayArtist).filter { it.isNotBlank() }.joinToString(" · ")
                            if (sub.isNotBlank()) {
                                Text(sub, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (useNativeMusic || media.canSkipPrev) {
                        MiniTransportButton(Icons.Default.SkipPrevious, "Previous track", accent) {
                            if (useNativeMusic) playbackController?.skipPrevious()
                            else LauncherNotificationListenerService.sendTransportCommand(context, "previous")
                        }
                    }
                    MiniTransportButton(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", accent) {
                        if (useNativeMusic) playbackController?.togglePlayPause()
                        else LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                    }
                    if (useNativeMusic || media.canSkipNext) {
                        MiniTransportButton(Icons.Default.SkipNext, "Next track", accent) {
                            if (useNativeMusic) playbackController?.skipNext()
                            else LauncherNotificationListenerService.sendTransportCommand(context, "next")
                        }
                    }
                    if (onCastClick != null) {
                        MiniTransportButton(Icons.Default.Cast, "Cast to device", accent, onCastClick)
                    }
                }
            }
            if (progress > 0f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.10f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent))
                }
            }
        }
    }
}

@Composable
private fun MiniTransportButton(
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
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = CircleShape),
        ),
        modifier = Modifier.size(25.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(14.dp))
        }
    }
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
