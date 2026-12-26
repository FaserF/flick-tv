package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness2
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.designsystem.audio.FaserfWaveformScrubber
import de.faserf.designsystem.audio.WaveformSkipSegment
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.glass.TvAntiBandingBackdrop
import de.faserf.designsystem.lyrics.SweptKaraokeLyricsView
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.watchCurrentTrackVideo
import de.faserf.mediahub.controller.sendUniversalHandoff
import de.faserf.mediahub.controller.startTogetherForCurrentTrack
import kotlinx.coroutines.delay
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * 10-foot 2-column `TvNowPlayingScreen`:
 * - `80.dp` overscan detail margins, `260.dp` artwork, `±10s/±30s` D-Pad scrubber
 * - Right pane toggles `SweptKaraokeLyricsView` vs `Queue`
 * - `8_000ms` idle chrome auto-hide + `#000000` OLED Blackout wake-on-any-key
 * - Exact `BACK` unwind: Blackout -> NowPlaying
 */
@Composable
fun TvNowPlayingScreen(
    controller: FaserfPlaybackController,
    onBack: () -> Unit,
    onToggleAudioOnly: (() -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    val tvTier = rememberTvGraphicsCapabilityTier()
    var oledBlackout by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    var lastActivityMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val chromeAlpha by animateFloatAsState(
        targetValue = if (chromeVisible) 1f else 0.14f,
        animationSpec = tween(durationMillis = 360),
        label = "tv_now_playing_chrome_alpha",
    )

    LaunchedEffect(lastActivityMs, oledBlackout) {
        if (oledBlackout) return@LaunchedEffect
        chromeVisible = true
        delay(FaserfTvTokens.IdleChromeHideMs)
        chromeVisible = false
    }

    BackHandler {
        if (oledBlackout) {
            oledBlackout = false
            lastActivityMs = System.currentTimeMillis()
        } else {
            onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    lastActivityMs = System.currentTimeMillis()
                    if (oledBlackout) {
                        oledBlackout = false
                        return@onPreviewKeyEvent true
                    }
                    chromeVisible = true
                }
                false
            },
    ) {
        TvAntiBandingBackdrop(dominant = ui.palette.dominant, accent = ui.palette.vibrant, oledBlackout = oledBlackout)

        if (oledBlackout) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        oledBlackout = false
                    },
            )
            return@Box
        }

        ProvideFaserfTvPivotScroll(anchorFraction = 0.35f) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = FaserfTvTokens.DetailStartDp.dp, vertical = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left Column: Artwork + Metadata + Scrubber + Transport
            Column(
                modifier = Modifier.weight(0.45f),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                Box(Modifier.size(260.dp).clip(RoundedCornerShape(20.dp)).background(FaserfDarkColors.Surface2)) {
                    if (!ui.track?.artworkUrl.isNullOrBlank()) {
                        val artCtx = LocalContext.current
                        val artUrl = ui.track?.artworkUrl.orEmpty()
                        AsyncImage(
                            model = remember(artUrl, artCtx) { ImageRequest.Builder(artCtx).data(artUrl).size(520, 520).build() },
                            contentDescription = ui.track?.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        ui.track?.title?.ifBlank { "Nothing Playing" } ?: "Nothing Playing",
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                            ui.track?.artist?.takeIf { it.isNotBlank() },
                            ui.codecBadge.takeIf { it.isNotBlank() },
                        ).joinToString("  •  "),
                        color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f),
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TvLiveElasticScrubber(
                    controller = controller,
                    durationMs = ui.durationMs,
                    seed = ui.track?.id ?: "tv-track",
                    skipSegments = ui.sponsorSegments.map {
                        WaveformSkipSegment(
                            startMs = it.startMs,
                            endMs = it.endMs,
                            label = it.category,
                        )
                    },
                )
                // Keep focusable transport controls mounted during idle fade so D-Pad focus is never lost.
                Row(
                    modifier = Modifier.graphicsLayer { alpha = chromeAlpha },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvTransportBtn(Icons.Default.Shuffle, if (ui.shuffle) "Shuffle ON" else "Shuffle OFF", onClick = controller::toggleShuffle, primary = ui.shuffle)
                    TvTransportBtn(Icons.Default.SkipPrevious, "Previous", controller::skipPrevious)
                    TvTransportBtn(
                        if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        "Play or pause",
                        controller::togglePlayPause,
                        primary = true,
                    )
                    TvTransportBtn(Icons.Default.SkipNext, "Next", controller::skipNext)
                    TvTransportBtn(
                        if (ui.repeatMode == "one") Icons.Default.RepeatOne else Icons.Default.Repeat,
                        "Repeat: ${ui.repeatMode}",
                        onClick = controller::cycleRepeatMode,
                        primary = ui.repeatMode != "off",
                    )
                    val liked = ui.track?.id?.let { it in ui.likedTrackIds } == true
                    TvTransportBtn(
                        if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        if (liked) "Unlike" else "Like",
                        onClick = { controller.toggleLikeTrack() },
                        primary = liked,
                    )
                    TvTransportBtn(if (showQueue) Icons.Default.Lyrics else Icons.Default.QueueMusic, "Toggle lyrics or queue", onClick = {
                        showQueue = !showQueue
                    })
                    TvTransportBtn(Icons.Default.Brightness2, "OLED Blackout", onClick = { oledBlackout = true })
                    if (onToggleAudioOnly != null) {
                        TvTransportBtn(Icons.Default.Brightness2, "Audio Only", onClick = { onToggleAudioOnly() })
                    }
                }
                Column(
                    modifier = Modifier.graphicsLayer { alpha = chromeAlpha },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    de.faserf.mediahub.phone.MusicStatsForNerdsHud(controller = controller)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                onClick = { controller.sendUniversalHandoff("phone") },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f),
                                    contentColor = Color.White,
                                    focusedContainerColor = FaserfTvTokens.FocusFill,
                                    focusedContentColor = FaserfTvTokens.FocusInverseText,
                                ),
                                border = ClickableSurfaceDefaults.border(
                                    border = Border(BorderStroke(1.dp, M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f)), shape = RoundedCornerShape(999.dp)),
                                    focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.PhoneAndroid, "Handoff / Multi-Room", modifier = Modifier.size(16.dp))
                                    Text(stringResource(R.string.media_continue_phone), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Surface(
                                onClick = { controller.startTogetherForCurrentTrack() },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f),
                                    contentColor = Color.White,
                                    focusedContainerColor = FaserfTvTokens.FocusFill,
                                    focusedContentColor = FaserfTvTokens.FocusInverseText,
                                ),
                                border = ClickableSurfaceDefaults.border(
                                    border = Border(BorderStroke(1.dp, M3ExpressiveTokens.AccentSecondary.copy(alpha = 0.20f)), shape = RoundedCornerShape(999.dp)),
                                    focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.QrCode2, "Together Mode", modifier = Modifier.size(16.dp))
                                    Text(stringResource(R.string.mh_together), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(12.dp), baseFill = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.27f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            val qrPayload = if (ui.togetherRoomCode.isNotBlank()) {
                                "faserf-app://music?together=${ui.togetherRoomCode}"
                            } else {
                                "faserf-app://music"
                            }
                            de.faserf.mediahub.ui.QrCodeImage(payload = qrPayload, sizeDp = 72.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val hint = if (ui.togetherRoomCode.isNotBlank()) {
                                    "Together Room ${ui.togetherRoomCode}"
                                } else {
                                    "Scan QR to join on phone"
                                }
                                Text(hint, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                ActionChip("Watch Video") {
                                    controller.watchCurrentTrackVideo()
                                }
                            }
                        }
                        if (ui.statusMessage.isNotBlank()) {
                            Text(ui.statusMessage, color = FaserfDarkColors.Info, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                }
            }

            // Right Column: Karaoke Lyrics / Queue
            Box(
                modifier = Modifier
                    .weight(0.55f)
                    .fillMaxHeight()
                    .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(20.dp), baseFill = M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.27f)),
            ) {
                if (showQueue) {
                    LazyColumn(modifier = Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(ui.queue) { idx, track ->
                            Surface(
                                onClick = { controller.playTrack(track, ui.queue) },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = if (track.id == ui.track?.id) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.27f) else M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.20f),
                                    contentColor = Color.White,
                                    focusedContainerColor = FaserfTvTokens.FocusFill,
                                    focusedContentColor = FaserfTvTokens.FocusInverseText,
                                ),
                            ) {
                                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text("${idx + 1}", fontWeight = FontWeight.Bold)
                                    Column {
                                        Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(track.artist, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (ui.lyrics.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.media_synced_lyrics_hint), color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.60f), fontSize = 15.sp)
                        }
                    } else {
                        TvLiveKaraokeLyrics(controller = controller, lines = ui.lyrics)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun TvLiveElasticScrubber(
    controller: FaserfPlaybackController,
    durationMs: Long,
    seed: String,
    skipSegments: List<WaveformSkipSegment>,
) {
    val pos by controller.positionMsFlow.collectAsState()
    FaserfWaveformScrubber(
        positionMs = pos,
        durationMs = durationMs,
        onSeek = controller::seekToMs,
        seed = seed,
        skipSegments = skipSegments,
        accentColor = M3ExpressiveTokens.AccentPrimary,
    )
}

@Composable
private fun TvLiveKaraokeLyrics(
    controller: FaserfPlaybackController,
    lines: List<de.faserf.designsystem.lyrics.LyricLine>,
) {
    val pos by controller.positionMsFlow.collectAsState()
    SweptKaraokeLyricsView(
        lines = lines,
        positionMs = pos,
        onSeekMs = controller::seekToMs,
        baseFontSize = 26.sp,
    )
}

@Composable
private fun TvTransportBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit,
    primary: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f),
            contentColor = if (primary) M3ExpressiveTokens.SurfaceBase else Color.White,
            focusedContainerColor = FaserfTvTokens.FocusFill,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = CircleShape),
        ),
        modifier = Modifier.size(if (primary) 54.dp else 44.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, desc, modifier = Modifier.size(if (primary) 26.dp else 20.dp))
        }
    }
}
