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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cast
import de.faserf.hamqtt.LauncherNotificationListenerService
import androidx.compose.material.icons.rounded.Explore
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.R
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.JellyfinRecItem
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.designsystem.launcher.ExpressiveBentoEntityTile
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.hermesjarvis.HermesInsight
import de.faserf.hermesjarvis.HermesIntelligenceClient
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videohub.InlineVideoFocusPreview
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

private enum class MinusOneMode { BENTO, BRIEFING, GOOGLE }

private data class MiniDeckSlice(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val uri: String = "",
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val shuffle: Boolean = false,
    val queueIds: List<String> = emptyList(),
)

/**
 * Tri-mode Minus-One Dashboard (Pager Page 0, left of Home):
 * - **Smart Bento**: Antigravity Agents card, Music Deck, Watch & Continue strip, Live HA `ExpressiveBentoEntityTile` grid
 * - **Briefing**: Hermes News/Briefings + Google Discover bridge
 * - **Google**: Pixel-style Google Search pill, Quick Actions, and Google Discover hero with live headlines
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
    ecoConfig: FaserfRuntimeConfig? = null,
    agentsCard: (@Composable () -> Unit)? = null,
    pluginShelvesSlot: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(MinusOneMode.BENTO) }
    val bentoCols = metrics.bentoColumns.coerceIn(1, 3)
    val phonePrefs = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val prefsCfg by phonePrefs.state.collectAsStateWithLifecycle()
    val liveUpdates by LauncherNotificationListenerService.liveUpdates.collectAsStateWithLifecycle()

    // Slice playback flow without positionMs to prevent 250ms full-grid recomposition!
    val deckFlow = remember(playbackController) {
        playbackController?.uiState?.map { ui ->
            MiniDeckSlice(
                trackId = ui.track?.id.orEmpty(),
                title = ui.track?.title.orEmpty(),
                artist = ui.track?.artist.orEmpty(),
                artworkUrl = ui.track?.artworkUrl.orEmpty(),
                uri = ui.track?.uri.orEmpty(),
                durationMs = ui.durationMs,
                isPlaying = ui.isPlaying,
                shuffle = ui.shuffle,
                queueIds = ui.queue.map { it.id },
            )
        }?.distinctUntilChanged()
    }
    val deck by (deckFlow?.collectAsStateWithLifecycle(initialValue = MiniDeckSlice())
        ?: remember { mutableStateOf(MiniDeckSlice()) })

    var briefings by remember { mutableStateOf<List<HermesInsight>>(emptyList()) }
    LaunchedEffect(mode, ecoConfig?.haUrl, ecoConfig?.hermesUrl) {
        if (ecoConfig != null && briefings.isEmpty()) {
            briefings = listOf(
                HermesIntelligenceClient.fetchAutoBriefing(ecoConfig, JSONObject(), false),
                HermesIntelligenceClient.fetchMovieInsight(ecoConfig),
                HermesIntelligenceClient.fetchLightsInsight(ecoConfig, false),
            )
        }
    }

    val horizontalPad = if (metrics.smallestWidthDp >= 520) 14.dp else 12.dp
    LazyVerticalGrid(
        columns = GridCells.Fixed(bentoCols),
        contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 8.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        item(key = "mode_switcher", span = { GridItemSpan(bentoCols) }) {
            Surface(
                shape = LauncherShapeTokens.Pill,
                color = Color(0xAD0F172A),
                border = BorderStroke(1.dp, Color(0x24FFFFFF)),
            ) {
                Row(
                    modifier = Modifier.padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ModePill(stringResource(R.string.phone_minus_one_bento), mode == MinusOneMode.BENTO, Modifier.weight(1f)) {
                        mode = MinusOneMode.BENTO
                    }
                    ModePill(stringResource(R.string.phone_minus_one_discover), mode == MinusOneMode.BRIEFING, Modifier.weight(1f)) {
                        mode = MinusOneMode.BRIEFING
                    }
                    ModePill(stringResource(R.string.phone_minus_one_google), mode == MinusOneMode.GOOGLE, Modifier.weight(1f)) {
                        mode = MinusOneMode.GOOGLE
                    }
                }
            }
        }

        if (mode == MinusOneMode.GOOGLE) {
            googleMinusOneTabItems(context = context, bentoCols = bentoCols, headlines = briefings)
            return@LazyVerticalGrid
        }

        if (mode == MinusOneMode.BRIEFING) {
            item(key = "google_discover_bridge", span = { GridItemSpan(bentoCols) }) {
                Surface(
                    onClick = { launchGoogleDiscover(context) },
                    shape = LauncherShapeTokens.CardLarge,
                    color = Color(0xC20F172A),
                    border = BorderStroke(1.dp, Color(0x2E7DD3FC)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0x3338BDF8)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Explore, null, tint = FaserfDarkColors.Info)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.phone_discover_title), color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.phone_discover_subtitle), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                        }
                    }
                }
            }
            items(briefings, key = { it.id }, span = { GridItemSpan(bentoCols) }) { insight ->
                Surface(
                    shape = LauncherShapeTokens.CardLarge,
                    color = Color(0xC20F172A),
                    border = BorderStroke(1.dp, Color(0x26FFFFFF)),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                            Text(insight.badge, color = MaterialTheme.colorScheme.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(insight.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(insight.body, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
                    }
                }
            }
            return@LazyVerticalGrid
        }

        // Unified Pixel Launcher Overview: embedded Google Search & Discover + Smart Bento below
        googleMinusOneTabItems(context = context, bentoCols = bentoCols, headlines = briefings)
        if (prefsCfg.liveUpdatesEnabled && liveUpdates.isNotEmpty()) {
            item(key = "live_updates_strip", span = { GridItemSpan(bentoCols) }) {
                PhoneLiveUpdatesStrip(liveUpdates = liveUpdates)
            }
        }
        item(key = "companion_quick_rail", span = { GridItemSpan(bentoCols) }) {
            PhoneCompanionQuickRail(
                haLightsOnCount = haEntities.count { it.domain == "light" && it.state.equals("on", ignoreCase = true) },
            )
        }
        if (agentsCard != null) {
            item(key = "antigravity_agents", span = { GridItemSpan(bentoCols) }) { agentsCard() }
        }
        if (pluginShelvesSlot != null) {
            item(key = "plugin_shelves", span = { GridItemSpan(bentoCols) }) { pluginShelvesSlot() }
        }
        item(key = "music_deck", span = { GridItemSpan(bentoCols) }) {
            Surface(
                onClick = onOpenMusic,
                shape = LauncherShapeTokens.CardLarge,
                color = Color(0xC20F172A),
                border = BorderStroke(1.dp, Color(0x26FFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), Color.Transparent)))
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x26FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (deck.artworkUrl.isNotBlank()) {
                                val deckReq = remember(deck.artworkUrl) {
                                    ImageRequest.Builder(context).data(deck.artworkUrl).size(156, 156).crossfade(false).build()
                                }
                                AsyncImage(model = deckReq, contentDescription = deck.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color(0xFF93C5FD))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(deck.title.ifBlank { "Music Media Hub" }, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(deck.artist.ifBlank { "Spotify · YT Music · Jellyfin · Radio" }, color = Color(0xB8CBD5E1), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (playbackController != null) {
                            IconButton(
                                onClick = { playbackController.togglePlayPause() },
                                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0x2EFFFFFF)),
                            ) {
                                Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.White)
                            }
                            IconButton(
                                onClick = { playbackController.skipNext() },
                                modifier = Modifier.size(34.dp).clip(CircleShape).background(Color(0x1EFFFFFF)),
                            ) {
                                Icon(Icons.Rounded.SkipNext, null, tint = Color.White)
                            }
                        }
                        IconButton(
                            onClick = {
                                val trackIds = deck.queueIds.ifEmpty { listOf(deck.trackId.ifBlank { "current" }) }
                                onRequestHandoff(
                                    UniversalHandoffPayload(
                                        kind = HandoffContentKind.MUSIC_AUDIO,
                                        title = deck.title.ifBlank { "Music Media Hub" },
                                        subtitle = deck.artist,
                                        artworkUrl = deck.artworkUrl,
                                        streamUrl = deck.uri,
                                        contentType = "audio/mpeg",
                                        durationMs = deck.durationMs,
                                        isPlaying = deck.isPlaying,
                                        trackIds = trackIds,
                                        startIndex = trackIds.indexOf(deck.trackId).coerceAtLeast(0),
                                        shuffle = deck.shuffle,
                                    ),
                                )
                            },
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0x3838BDF8)),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = "Cast music", tint = FaserfDarkColors.Info)
                        }
                    }
                }
            }
        }

        if (videoItems.isNotEmpty() || jellyfinRecs.isNotEmpty()) {
            item(key = "media_strip", span = { GridItemSpan(bentoCols) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.OndemandVideo, null, tint = M3ExpressiveTokens.AccentDanger, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.phone_dashboard_watch_continue), color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        videoItems.take(8).forEach { vid ->
                            DashboardMediaCard(vid.title, vid.channelName.orEmpty().ifBlank { "Video" }, vid.thumbnailUrl, vid.videoId.ifBlank { vid.watchUrl }, { onOpenVideoItem(vid) }) {
                                onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.VIDEO_YOUTUBE, vid.title, vid.channelName.orEmpty(), vid.thumbnailUrl.orEmpty(), videoId = vid.videoId, itemId = vid.id))
                            }
                        }
                        jellyfinRecs.take(8).forEach { rec ->
                            val sub = listOfNotNull(rec.year.ifBlank { null }, rec.reasonTag.ifBlank { null }).joinToString(" · ").ifBlank { "Cinema" }
                            DashboardMediaCard(rec.title, sub, rec.backdropUrl, null, { onOpenJellyfinItem(rec) }) {
                                onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.CINEMA_VIDEO, rec.title, rec.subtitle, rec.backdropUrl, itemId = rec.id))
                            }
                        }
                    }
                }
            }
        }

        item(key = "ha_header", span = { GridItemSpan(bentoCols) }) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpenHomeAssistant).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Hub, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.phone_dashboard_smart_home_live), color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Text("${haEntities.size} entities", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.5.sp)
            }
        }

        items(haEntities.take(12), key = { it.entityId }) { entity ->
            val isOn = entity.state.equals("on", ignoreCase = true) || entity.state.equals("playing", ignoreCase = true)
            val icon = when (entity.domain) {
                "light" -> Icons.Rounded.Lightbulb
                "climate" -> Icons.Rounded.Thermostat
                else -> Icons.Rounded.PowerSettingsNew
            }
            var scrub by remember(entity.entityId, entity.brightness) {
                mutableFloatStateOf(if (entity.brightness in 0..255) entity.brightness / 255f else 0.7f)
            }
            ExpressiveBentoEntityTile(
                title = entity.name,
                subtitle = entity.detail.ifBlank { entity.state.uppercase() },
                isActive = isOn,
                accentColor = if (entity.domain == "light") FaserfDarkColors.Warn else M3ExpressiveTokens.AccentPrimary,
                onToggle = { onToggleHaEntity(entity) },
                scrubValue = if (entity.domain == "light" && isOn) scrub else null,
                onScrubChange = if (entity.domain == "light" && isOn) ({ scrub = it }) else null,
                icon = {
                    Icon(icon, null, tint = if (isOn) Color.White else M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(19.dp))
                },
            )
        }
    }
}

@Composable
private fun ModePill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(LauncherShapeTokens.Pill)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
        shape = LauncherShapeTokens.Dialog,
        color = Color(0xBA0F172A),
        border = BorderStroke(1.dp, Color(0x24FFFFFF)),
        modifier = Modifier.width(196.dp),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(106.dp).background(M3ExpressiveTokens.SurfaceContainerHigh)) {
                if (!thumbUrl.isNullOrBlank()) {
                    val thumbCtx = LocalContext.current
                    val thumbReq = remember(thumbUrl) {
                        ImageRequest.Builder(thumbCtx).data(thumbUrl).size(512, 288).crossfade(false).build()
                    }
                    AsyncImage(model = thumbReq, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                if (!videoIdForPreview.isNullOrBlank()) {
                    InlineVideoFocusPreview(focused = previewArmed, videoUrlOrId = videoIdForPreview, thumbnailUrl = thumbUrl)
                }
                Box(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(Color(0xB8020617)).clickable { previewArmed = !previewArmed; onCast() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Cast to TV", tint = FaserfDarkColors.Info, modifier = Modifier.size(15.dp))
                }
            }
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
