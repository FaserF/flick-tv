// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import coil.compose.AsyncImage
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.JellyfinRecItem
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videohub.InlineVideoFocusPreview
import de.faserf.videohub.VideoHubItem

/**
 * DPI-adaptive Bento Minus-One Smart Dashboard (Pager Page 0, left of Home):
 * 1. Music Media Hub Live Deck (artwork glow, live track, 1-Tap Universal Cast/Handoff to all speakers/TVs)
 * 2. SmartTube/YouTube & Jellyfin Continue Watching strip (muted inline preview + 1-Tap Cast to TV)
 * 3. Real-time Home Assistant Quick-Control Bento tiles (lights, climate, switches, scenes)
 */
@Composable
fun PhoneMinusOneDashboard(
    metrics: AdaptiveViewportMetrics,
    playbackController: FaserfPlaybackController?,
    haEntities: List<HaLiveEntity>,
    videoItems: List<VideoHubItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    onToggleHaEntity: (HaLiveEntity) -> Unit,
    onOpenMusic: () -> Unit,
    onOpenVideoItem: (VideoHubItem) -> Unit,
    onOpenJellyfinItem: (JellyfinRecItem) -> Unit,
    onRequestHandoff: (UniversalHandoffPayload) -> Unit,
    onOpenHomeAssistant: () -> Unit,
    modifier: Modifier = Modifier,
    agentsCard: (@Composable () -> Unit)? = null,
) {
    val playerUi = playbackController?.uiState?.collectAsState()?.value
    val activeTrack = playerUi?.track
    val isPlaying = playerUi?.isPlaying == true
    val bentoCols = metrics.bentoColumns.coerceIn(1, 3)

    LazyVerticalGrid(
        columns = GridCells.Fixed(bentoCols),
        contentPadding = PaddingValues(horizontal = if (metrics.smallestWidthDp >= 520) 14.dp else 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        // 1. Music Media Hub Live Deck (full span)
        if (agentsCard != null) {
            item(key = "antigravity_agents", span = { GridItemSpan(bentoCols) }) {
                agentsCard()
            }
        }
        item(key = "music_deck", span = { GridItemSpan(bentoCols) }) {
            Surface(
                onClick = onOpenMusic,
                shape = RoundedCornerShape(24.dp),
                color = Color(0xCC0F172A),
                border = BorderStroke(1.dp, Color(0x2EFFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                    Color(0x000F172A),
                                ),
                            ),
                        )
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x26FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!activeTrack?.artworkUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = activeTrack?.artworkUrl,
                                    contentDescription = activeTrack?.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color(0xFF93C5FD))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeTrack?.title?.ifBlank { "Music Media Hub" } ?: "Music Media Hub",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = activeTrack?.artist?.ifBlank { "Tap to play Spotify · YTM · Jellyfin" }
                                    ?: "Spotify · YT Music · Jellyfin · Radio",
                                color = Color(0xB8CBD5E1),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (playbackController != null) {
                            IconButton(
                                onClick = { playbackController.togglePlayPause() },
                                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0x2EFFFFFF)),
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                )
                            }
                            IconButton(
                                onClick = { playbackController.skipNext() },
                                modifier = Modifier.size(34.dp).clip(CircleShape).background(Color(0x1EFFFFFF)),
                            ) {
                                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White)
                            }
                        }
                        IconButton(
                            onClick = {
                                val queue = playerUi?.queue.orEmpty()
                                val trackIds = queue.map { it.id }.ifEmpty { listOf(activeTrack?.id ?: "current") }
                                onRequestHandoff(
                                    UniversalHandoffPayload(
                                        kind = HandoffContentKind.MUSIC_AUDIO,
                                        title = activeTrack?.title?.ifBlank { "Music Queue" } ?: "Music Media Hub",
                                        subtitle = activeTrack?.artist.orEmpty(),
                                        artworkUrl = activeTrack?.artworkUrl.orEmpty(),
                                        streamUrl = activeTrack?.uri.orEmpty(),
                                        contentType = "audio/mpeg",
                                        positionMs = playerUi?.positionMs ?: 0L,
                                        durationMs = playerUi?.durationMs ?: 0L,
                                        isPlaying = isPlaying,
                                        trackIds = trackIds,
                                        startIndex = trackIds.indexOf(activeTrack?.id).coerceAtLeast(0),
                                        shuffle = playerUi?.shuffle == true,
                                        repeatMode = playerUi?.repeatMode,
                                    ),
                                )
                            },
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0x3838BDF8)),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = "Cast music", tint = Color(0xFF7DD3FC))
                        }
                    }
                }
            }
        }

        // 2. SmartTube / YouTube & Jellyfin Continue Strip (full span)
        if (videoItems.isNotEmpty() || jellyfinRecs.isNotEmpty()) {
            item(key = "media_strip", span = { GridItemSpan(bentoCols) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.OndemandVideo, contentDescription = null, tint = Color(0xFFFB7185), modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.phone_dashboard_watch_continue), color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        videoItems.take(8).forEach { vid ->
                            DashboardMediaCard(
                                title = vid.title,
                                subtitle = vid.channelName.orEmpty().ifBlank { "Video" },
                                thumbUrl = vid.thumbnailUrl,
                                videoIdForPreview = vid.videoId.ifBlank { vid.watchUrl },
                                onClick = { onOpenVideoItem(vid) },
                                onCast = {
                                    onRequestHandoff(
                                        UniversalHandoffPayload(
                                            kind = HandoffContentKind.VIDEO_YOUTUBE,
                                            title = vid.title,
                                            subtitle = vid.channelName.orEmpty(),
                                            artworkUrl = vid.thumbnailUrl.orEmpty(),
                                            videoId = vid.videoId,
                                            itemId = vid.id,
                                        ),
                                    )
                                },
                            )
                        }
                        jellyfinRecs.take(8).forEach { rec ->
                            DashboardMediaCard(
                                title = rec.title,
                                subtitle = listOfNotNull(rec.year.ifBlank { null }, rec.reasonTag.ifBlank { null }).joinToString(" · ").ifBlank { "Jellyfin" },
                                thumbUrl = rec.backdropUrl,
                                videoIdForPreview = null,
                                onClick = { onOpenJellyfinItem(rec) },
                                onCast = {
                                    onRequestHandoff(
                                        UniversalHandoffPayload(
                                            kind = HandoffContentKind.CINEMA_VIDEO,
                                            title = rec.title,
                                            subtitle = rec.subtitle,
                                            artworkUrl = rec.backdropUrl,
                                            itemId = rec.id,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        // 3. Home Assistant Live Bento Header
        item(key = "ha_header", span = { GridItemSpan(bentoCols) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenHomeAssistant)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Hub, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.phone_dashboard_smart_home_live), color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Text("${haEntities.size} entities", color = Color(0xFF94A3B8), fontSize = 11.5.sp)
            }
        }

        // 4. Live HA Entity Tiles
        items(haEntities.take(12), key = { it.entityId }) { entity ->
            val isOn = entity.state.equals("on", ignoreCase = true) || entity.state.equals("playing", ignoreCase = true)
            val icon = when (entity.domain) {
                "light" -> Icons.Rounded.Lightbulb
                "climate" -> Icons.Rounded.Thermostat
                else -> Icons.Rounded.PowerSettingsNew
            }
            Surface(
                onClick = { onToggleHaEntity(entity) },
                shape = RoundedCornerShape(20.dp),
                color = if (isOn) Color(0x3338BDF8) else Color(0xB80F172A),
                border = BorderStroke(1.dp, if (isOn) Color(0x6638BDF8) else Color(0x22FFFFFF)),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Icon(icon, contentDescription = null, tint = if (isOn) Color(0xFF7DD3FC) else Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                        Text(
                            entity.state.uppercase(),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isOn) Color(0xFFBAE6FD) else Color(0xFF94A3B8),
                        )
                    }
                    Text(entity.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (entity.brightness in 0..255 && entity.domain == "light") {
                        LinearProgressIndicator(
                            progress = { (entity.brightness / 255f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                            color = Color(0xFFFBBF24),
                            trackColor = Color(0x28FFFFFF),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardMediaCard(
    title: String,
    subtitle: String,
    thumbUrl: String?,
    videoIdForPreview: String?,
    onClick: () -> Unit,
    onCast: () -> Unit,
) {
    var previewArmed by remember(videoIdForPreview) { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC0F172A),
        border = BorderStroke(1.dp, Color(0x24FFFFFF)),
        modifier = Modifier.width(196.dp),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(106.dp).background(Color(0xFF1E293B))) {
                if (!thumbUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = thumbUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!videoIdForPreview.isNullOrBlank()) {
                    InlineVideoFocusPreview(
                        focused = previewArmed,
                        videoUrlOrId = videoIdForPreview,
                        thumbnailUrl = thumbUrl,
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xB8020617))
                        .clickable {
                            previewArmed = !previewArmed
                            onCast()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Cast to TV", tint = Color(0xFF7DD3FC), modifier = Modifier.size(15.dp))
                }
            }
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
