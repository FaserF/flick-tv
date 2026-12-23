package de.faserf.mediahub

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.tv.TvVideoPlayerOverlay
import de.faserf.mediahub.tv.VideoRouteTarget
import de.faserf.mediahub.tv.resolveVideoRoute
import kotlinx.coroutines.launch

private data class ActiveVideoPlayback(val title: String, val url: String, val subtitle: String, val isLive: Boolean)

private data class HeroSpotlight(
    val badge: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String = "",
    val accent: Color = Color(0xFF38BDF8),
)

/**
 * Cinema Hero Spotlight + single-scroll Google TV Leanback carousels (no nested sub-tab bar):
 * 1. Dynamic Hero Spotlight updated on focus
 * 2. Jellyfin Continue Watching (Media Hub + direct Jellyfin fallback)
 * 3. Seerr Trending & 1-click Requests (Media Hub + direct Seerr fallback)
 * 4. Live TV / IPTV Channels
 * 5. Inline Audio & DJ Mix controls + Music Players
 * 6. Native TV Media Apps
 */
@Composable
fun MediaHubEcosystemScreen(
    configStore: EcosystemConfigStore,
    onPlayStream: (title: String, url: String) -> Unit,
    onBack: () -> Unit,
    nowPlaying: NowPlayingBannerState? = null,
    onMediaTransport: (String) -> Unit = {},
    onOpenPlayingApp: () -> Unit = {},
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    videoPlayerMode: String = "auto",
    onOpenExternalVideo: ((title: String, url: String) -> Unit)? = null,
    controller: FaserfPlaybackController? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { MediaHubEcosystemClient(configStore) }
    val entryFocus = remember { FocusRequester() }
    var jfItems by remember { mutableStateOf<List<EcosystemMediaItem>>(emptyList()) }
    var iptv by remember { mutableStateOf<List<IptvChannelItem>>(emptyList()) }
    var seerr by remember { mutableStateOf<List<SeerrDiscoverItem>>(emptyList()) }
    var statusMsg by remember { mutableStateOf("") }
    var activeVideo by remember { mutableStateOf<ActiveVideoPlayback?>(null) }

    fun routeStream(title: String, url: String, subtitle: String, source: String, isLive: Boolean) {
        val jfInstalled = context.packageManager.getLeanbackLaunchIntentForPackage("org.jellyfin.androidtv") != null ||
            context.packageManager.getLaunchIntentForPackage("org.jellyfin.androidtv") != null
        when (resolveVideoRoute(source, url, videoPlayerMode, controller != null, jfInstalled)) {
            VideoRouteTarget.NATIVE_MEDIA3 -> {
                if (controller?.uiState?.value?.isPlaying == true) controller.togglePlayPause()
                activeVideo = ActiveVideoPlayback(title, url, subtitle, isLive)
            }
            VideoRouteTarget.JELLYFIN_CLIENT -> launchTvApp(context, "org.jellyfin.androidtv")
            VideoRouteTarget.EXTERNAL_FALLBACK -> (onOpenExternalVideo ?: onPlayStream).invoke(title, url)
        }
    }
    var hero by remember {
        mutableStateOf(
            HeroSpotlight(
                badge = "CINEMA & AUDIO",
                title = "Movies, Live TV & DJ Mix",
                subtitle = "Focus any movie, show or channel below to preview details, play, or request.",
            ),
        )
    }
    var audioPrefs by remember {
        mutableStateOf(
            MediaHubAudioPrefs(
                crossfadeSeconds = configStore.current.crossfadeSeconds,
                djMixEnabled = configStore.current.djMixEnabled,
                gaplessPreload = configStore.current.gaplessPreload,
                normalizeVolume = configStore.current.normalizeVolume,
            ),
        )
    }

    LaunchedEffect(configStore.current.mediaHubUrl, configStore.current.jellyfinUrl, configStore.current.seerrUrl) {
        jfItems = client.fetchJellyfinContinueWatching()
        iptv = client.fetchIptvChannels()
        seerr = client.fetchSeerrDiscover()
        client.fetchAudioPrefs()?.let { audioPrefs = it }
        jfItems.firstOrNull()?.let { first ->
            hero = HeroSpotlight("JELLYFIN", first.title, first.subtitle.ifBlank { "Continue watching" }, first.imageUrl, Color(0xFF38BDF8))
        } ?: seerr.firstOrNull()?.let { first ->
            hero = HeroSpotlight("SEERR TRENDING", first.title, first.overview.take(120), first.posterUrl, Color(0xFFFBBF24))
        }
    }
    LaunchedEffect(onBindFocusAction, activeVideo) {
        if (activeVideo == null) onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    activeVideo?.let { vid ->
        val hubBase = configStore.current.mediaHubUrl.trimEnd('/')
        val token = configStore.current.mediaHubToken
        val auth = if (token.isNotBlank() && hubBase.isNotBlank() && vid.url.startsWith(hubBase)) {
            mapOf("Authorization" to "Bearer $token")
        } else emptyMap()
        TvVideoPlayerOverlay(vid.title, vid.url, onDismiss = { activeVideo = null }, vid.subtitle, vid.isLive, auth, onOpenExternalVideo ?: onPlayStream)
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 44.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (nowPlaying != null) {
            item(key = "now_playing_studio") {
                NowPlayingStudioCard(
                    state = nowPlaying,
                    onTransport = onMediaTransport,
                    onOpenApp = onOpenPlayingApp,
                )
            }
        }
        // 1. Dynamic Cinema Hero Spotlight
        item(key = "hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(136.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(Color(0xCC0F172A), Color(0xAA1E1B4B))))
                    .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(22.dp)),
            ) {
                if (hero.imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = hero.imageUrl,
                        contentDescription = hero.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            listOf(Color(0xF2020617), Color(0xBA020617), Color(0x28020617)),
                        ),
                    ),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(0.68f)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            hero.badge,
                            color = Color(0xFF020617),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.background(hero.accent, RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                        if (statusMsg.isNotBlank()) {
                            Text(statusMsg, color = Color(0xFF7DD3FC), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(hero.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(hero.subtitle, color = Color(0xFFE2E8F0), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // 2. Continue Watching (Jellyfin)
        if (jfItems.isNotEmpty()) {
            item(key = "jf_cw") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowHeader("Continue Watching", "Jellyfin · ${jfItems.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        itemsIndexed(jfItems, key = { _, itm -> itm.id }) { idx, itm ->
                            CinemaWideCard(
                                title = itm.title,
                                subtitle = itm.subtitle,
                                imageUrl = itm.imageUrl,
                                progress = itm.progress,
                                badge = "JELLYFIN",
                                modifier = (if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier)
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            hero = HeroSpotlight("JELLYFIN", itm.title, itm.subtitle.ifBlank { "Press OK to resume" }, itm.imageUrl, Color(0xFF38BDF8))
                                        }
                                    },
                                onClick = { routeStream(itm.title, itm.streamUrl, itm.subtitle, itm.source, isLive = false) },
                            )
                        }
                    }
                }
            }
        }

        // 3. Seerr Trending & Requests
        if (seerr.isNotEmpty()) {
            item(key = "seerr") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowHeader("Seerr Trending & Requests", "${seerr.size} titles")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        itemsIndexed(seerr, key = { _, s -> s.id }) { idx, s ->
                            val bindFocus = jfItems.isEmpty() && idx == 0
                            SeerrPosterTile(
                                item = s,
                                modifier = (if (bindFocus) Modifier.focusRequester(entryFocus) else Modifier)
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            val st = when (s.status) { 5 -> "AVAILABLE"; 2, 3 -> "REQUESTED"; else -> "PRESS OK TO REQUEST" }
                                            hero = HeroSpotlight("SEERR · $st", s.title, s.overview.ifBlank { "Trending title" }, s.posterUrl, Color(0xFFFBBF24))
                                        }
                                    },
                                onClick = {
                                    scope.launch {
                                        val ok = client.submitSeerrRequest(s)
                                        statusMsg = if (ok) "Requested: ${s.title}" else "Request failed: ${s.title}"
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // 4. Live TV / IPTV
        if (iptv.isNotEmpty()) {
            item(key = "iptv") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowHeader("Live TV & IPTV", "${iptv.size} channels")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(iptv, key = { it.id }) { ch ->
                            LiveChannelTile(
                                ch = ch,
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) {
                                        hero = HeroSpotlight("LIVE TV · CH ${ch.number}", ch.name, ch.currentProgram.ifBlank { "Press OK to watch live" }, ch.logoUrl, Color(0xFF2DD4BF))
                                    }
                                },
                                onClick = { routeStream(ch.name, ch.streamUrl, ch.currentProgram, "iptv", isLive = true) },
                            )
                        }
                    }
                }
            }
        }

        // 5. Audio & DJ Mix + TV Media Apps
        item(key = "audio_apps") {
            val needEntry = jfItems.isEmpty() && seerr.isEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RowHeader("Audio & DJ Mix", "Crossfade ${audioPrefs.crossfadeSeconds}s")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                    item {
                        AudioToggleChip(
                            label = "Crossfade ${audioPrefs.crossfadeSeconds}s",
                            active = audioPrefs.crossfadeSeconds > 0,
                            icon = Icons.Default.GraphicEq,
                            modifier = if (needEntry) Modifier.focusRequester(entryFocus) else Modifier,
                        ) {
                            val steps = listOf(0, 2, 4, 6, 8, 12)
                            val next = audioPrefs.copy(crossfadeSeconds = steps[(steps.indexOf(audioPrefs.crossfadeSeconds) + 1) % steps.size])
                            audioPrefs = next
                            scope.launch { statusMsg = if (client.pushAudioPrefs(next)) "Synced to Media Hub" else "Saved locally" }
                        }
                    }
                    item {
                        AudioToggleChip("DJ AutoMix", audioPrefs.djMixEnabled, Icons.Default.QueueMusic) {
                            val next = audioPrefs.copy(djMixEnabled = !audioPrefs.djMixEnabled)
                            audioPrefs = next
                            scope.launch { statusMsg = if (client.pushAudioPrefs(next)) "DJ AutoMix updated" else "Saved locally" }
                        }
                    }
                    item {
                        AudioToggleChip("Gapless", audioPrefs.gaplessPreload, Icons.Default.MusicNote) {
                            val next = audioPrefs.copy(gaplessPreload = !audioPrefs.gaplessPreload)
                            audioPrefs = next
                            scope.launch { client.pushAudioPrefs(next) }
                        }
                    }
                    item {
                        AudioToggleChip("Normalize", audioPrefs.normalizeVolume, Icons.Default.GraphicEq) {
                            val next = audioPrefs.copy(normalizeVolume = !audioPrefs.normalizeVolume)
                            audioPrefs = next
                            scope.launch { client.pushAudioPrefs(next) }
                        }
                    }
                }
                RowHeader("Native TV Players", "Instant launch")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                    item { PlayerTile("Plezy", "Direct Play", Icons.Default.Tv, Color(0xFFF59E0B)) { launchTvApp(context, configStore.current.plezyPackage) } }
                    item { PlayerTile("SmartTube", "Ad-free YouTube", Icons.Default.PlayArrow, Color(0xFFEF4444)) { launchTvApp(context, configStore.current.smartTubePackage) } }
                    item { PlayerTile("Jellyfin", "Movies & Series", Icons.Default.Movie, Color(0xFF818CF8)) { launchTvApp(context, "org.jellyfin.androidtv") } }
                    item { PlayerTile("Spotify", "Music & Mixes", Icons.Default.MusicNote, Color(0xFF22C55E)) { launchTvApp(context, "com.spotify.tv.android") } }
                    item { PlayerTile("Emby", "Live TV & Media", Icons.Default.LiveTv, Color(0xFF38BDF8)) { launchTvApp(context, "tv.emby.embyatv") } }
                }
            }
        }
    }
}

@Composable
private fun RowHeader(title: String, meta: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(meta, color = Color(0xFF94A3B8), fontSize = 11.sp)
    }
}

@Composable
private fun CinemaWideCard(title: String, subtitle: String, imageUrl: String, progress: Float, badge: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF0F172A)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(16.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = modifier.width(228.dp).aspectRatio(16f / 9f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (imageUrl.isNotBlank()) AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.62f).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE020617)))))
            Text(badge, fontSize = 9.sp, color = Color(0xFF020617), fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopStart).padding(7.dp).background(Color(0xFF38BDF8), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                if (subtitle.isNotBlank()) Text(subtitle, color = Color(0xFFCBD5E1), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress > 0.01f && progress < 1f) {
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f), CircleShape)) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color(0xFF38BDF8), CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
private fun SeerrPosterTile(item: SeerrDiscoverItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF0F172A)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFFFBBF24)), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = modifier.width(136.dp).aspectRatio(2f / 3f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (item.posterUrl.isNotBlank()) AsyncImage(model = item.posterUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.55f).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE020617)))))
            val chipLabel = when (item.status) { 5 -> "AVAILABLE"; 2, 3 -> "REQUESTED"; else -> "REQUEST" }
            val chipColor = when (item.status) { 5 -> Color(0xFF22C55E); 2, 3 -> Color(0xFFF59E0B); else -> Color(0xFF38BDF8) }
            Text(chipLabel, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFF020617), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(chipColor, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
            Text(item.title, color = Color.White, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
    }
}

@Composable
private fun LiveChannelTile(ch: IptvChannelItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.width(216.dp).height(76.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x660F172A), focusedContainerColor = Color(0xAA1E293B)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFF2DD4BF)), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ch.logoUrl.isNotBlank()) AsyncImage(model = ch.logoUrl, contentDescription = ch.name, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
            Column(Modifier.weight(1f)) {
                Text("${ch.number} ${ch.name}".trim(), color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(ch.currentProgram.ifBlank { "Live TV" }, color = Color(0xFF94A3B8), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun AudioToggleChip(label: String, active: Boolean, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (active) Color(0xCC38BDF8) else Color(0x440F172A),
            contentColor = if (active) Color(0xFF020617) else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF020617),
        ),
        border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun PlayerTile(title: String, subtitle: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x660F172A), focusedContainerColor = Color(0xAA1E293B)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = Modifier.width(178.dp).height(70.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(36.dp).background(accent.copy(alpha = 0.22f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Column {
                Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = Color(0xFF94A3B8), fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

private fun launchTvApp(context: android.content.Context, pkg: String) {
    val intent = context.packageManager.getLeanbackLaunchIntentForPackage(pkg)
        ?: context.packageManager.getLaunchIntentForPackage(pkg)
        ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
