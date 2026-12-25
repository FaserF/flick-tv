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
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Home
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
import androidx.compose.runtime.Immutable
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
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hermesjarvis.HermesInsight
import de.faserf.hermesjarvis.HermesIntelligenceClient
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videohub.InlineVideoFocusPreview
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/** Kept for source compatibility with callers referencing MinusOneMode. */
enum class MinusOneMode { BENTO, BRIEFING, GOOGLE }

@Immutable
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

private val HOME_FAVORITE_DOMAINS = setOf("light", "climate", "scene", "media_player", "cover", "fan", "lock")
private val NOISY_ENTITY_KEYWORDS = listOf("5 ghz", "2.4 ghz", "radio", "wifi", "wi-fi", "router", "reboot", "update", "diagnostic", "led", "rssi", "uptime")

/** Filters out router/network/diagnostic switches so Minus-One only shows clean home favorites. */
internal fun filterSmartHomeFavorites(entities: List<HaLiveEntity>, maxItems: Int = 6): List<HaLiveEntity> =
    entities.filter { entity ->
        val domainOk = entity.domain.lowercase() in HOME_FAVORITE_DOMAINS
        val label = "${entity.name} ${entity.entityId}".lowercase()
        domainOk && NOISY_ENTITY_KEYWORDS.none { label.contains(it) }
    }.take(maxItems)

/**
 * Full-bleed Google-Discover-grade Editorial Minus-One Dashboard (Pager Page 0, left of Home):
 * 1. Top Google Search + Voice + Lens pill & Discover quick action
 * 2. Compact live status strip (Antigravity + Now Playing + Live Updates)
 * 3. Filtered Smart Home Favorites (no noisy router/radio switches)
 * 4. Editorial Briefing/Discover Feed + 16:9 Watch & Listen media strip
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
    val cs = MaterialTheme.colorScheme
    val bentoCols = metrics.bentoColumns.coerceIn(1, 3)
    val phonePrefs = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val prefsCfg by phonePrefs.state.collectAsStateWithLifecycle()
    val liveUpdates by LauncherNotificationListenerService.liveUpdates.collectAsStateWithLifecycle()
    val favoriteEntities = remember(haEntities) { filterSmartHomeFavorites(haEntities, maxItems = if (bentoCols >= 3) 6 else 4) }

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
    LaunchedEffect(ecoConfig?.haUrl, ecoConfig?.hermesUrl) {
        if (ecoConfig != null && briefings.isEmpty()) {
            briefings = listOf(
                HermesIntelligenceClient.fetchAutoBriefing(ecoConfig, JSONObject(), false),
                HermesIntelligenceClient.fetchMovieInsight(ecoConfig),
                HermesIntelligenceClient.fetchLightsInsight(ecoConfig, false),
            )
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(bentoCols),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        googleMinusOneTabItems(context = context, bentoCols = bentoCols, headlines = briefings)

        if (prefsCfg.liveUpdatesEnabled && liveUpdates.isNotEmpty()) {
            item(key = "live_updates_strip", span = { GridItemSpan(bentoCols) }) {
                PhoneLiveUpdatesStrip(liveUpdates = liveUpdates)
            }
        }

        if (agentsCard != null) {
            item(key = "antigravity_agents", span = { GridItemSpan(bentoCols) }) { agentsCard() }
        }

        if (deck.title.isNotBlank() || deck.isPlaying) {
            item(key = "music_deck", span = { GridItemSpan(bentoCols) }) {
                CompactMusicDeckCard(
                    deck = deck,
                    playbackController = playbackController,
                    onOpenMusic = onOpenMusic,
                    onRequestHandoff = onRequestHandoff,
                )
            }
        }

        if (favoriteEntities.isNotEmpty()) {
            item(key = "ha_header", span = { GridItemSpan(bentoCols) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpenHomeAssistant).padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Home, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.phone_dashboard_smart_home_live), color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("See all", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                }
            }
            items(favoriteEntities, key = { it.entityId }) { entity ->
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
                    accentColor = if (entity.domain == "light") Color(0xFFF59E0B) else cs.primary,
                    onToggle = { onToggleHaEntity(entity) },
                    scrubValue = if (entity.domain == "light" && isOn) scrub else null,
                    onScrubChange = if (entity.domain == "light" && isOn) ({ scrub = it }) else null,
                    icon = { Icon(icon, null, tint = if (isOn) Color.White else cs.onSurfaceVariant, modifier = Modifier.size(19.dp)) },
                )
            }
        }

        items(briefings, key = { "brief_${it.id}" }, span = { GridItemSpan(bentoCols) }) { insight ->
            EditorialInsightCard(insight = insight, onClick = { launchGoogleDiscover(context) })
        }

        if (videoItems.isNotEmpty() || jellyfinRecs.isNotEmpty()) {
            item(key = "media_strip", span = { GridItemSpan(bentoCols) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.OndemandVideo, null, tint = cs.error, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.phone_dashboard_watch_continue), color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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

        if (pluginShelvesSlot != null) {
            item(key = "plugin_shelves", span = { GridItemSpan(bentoCols) }) { pluginShelvesSlot() }
        }
    }
}

@Composable
private fun CompactMusicDeckCard(
    deck: MiniDeckSlice,
    playbackController: FaserfPlaybackController?,
    onOpenMusic: () -> Unit,
    onRequestHandoff: (UniversalHandoffPayload) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    Surface(
        onClick = onOpenMusic,
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.horizontalGradient(listOf(cs.primary.copy(alpha = 0.2f), Color.Transparent)))
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (deck.artworkUrl.isNotBlank()) {
                        val req = remember(deck.artworkUrl) { ImageRequest.Builder(context).data(deck.artworkUrl).size(144, 144).crossfade(false).build() }
                        AsyncImage(model = req, contentDescription = deck.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Rounded.MusicNote, null, tint = cs.primary)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(deck.title.ifBlank { "Now Playing" }, color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(deck.artist.ifBlank { "Music Hub" }, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (playbackController != null) {
                    IconButton(onClick = { playbackController.togglePlayPause() }, modifier = Modifier.size(36.dp).clip(CircleShape).background(cs.surfaceContainerHighest)) {
                        Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = cs.onSurface)
                    }
                    IconButton(onClick = { playbackController.skipNext() }, modifier = Modifier.size(34.dp).clip(CircleShape).background(cs.surfaceContainer)) {
                        Icon(Icons.Rounded.SkipNext, null, tint = cs.onSurface)
                    }
                }
                IconButton(
                    onClick = {
                        val trackIds = deck.queueIds.ifEmpty { listOf(deck.trackId.ifBlank { "current" }) }
                        onRequestHandoff(
                            UniversalHandoffPayload(
                                kind = HandoffContentKind.MUSIC_AUDIO,
                                title = deck.title,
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
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.7f)),
                ) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Cast music", tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp))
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
    val cs = MaterialTheme.colorScheme
    var previewArmed by remember(videoIdForPreview) { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.width(216.dp),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(120.dp).background(cs.surfaceContainerLowest)) {
                if (!thumbUrl.isNullOrBlank()) {
                    val thumbCtx = LocalContext.current
                    val thumbReq = remember(thumbUrl) { ImageRequest.Builder(thumbCtx).data(thumbUrl).size(512, 288).crossfade(false).build() }
                    AsyncImage(model = thumbReq, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                if (!videoIdForPreview.isNullOrBlank()) {
                    InlineVideoFocusPreview(focused = previewArmed, videoUrlOrId = videoIdForPreview, thumbnailUrl = thumbUrl)
                }
                Box(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(30.dp).clip(CircleShape).background(cs.surface.copy(alpha = 0.82f)).clickable { previewArmed = !previewArmed; onCast() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Cast to TV", tint = cs.primary, modifier = Modifier.size(15.dp))
                }
            }
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(title, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
