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
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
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
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.tv.DEFAULT_JELLYFIN_TV_PKG
import de.faserf.mediahub.tv.MediaPlaybackTarget
import de.faserf.mediahub.tv.TvVideoPlayerOverlay
import de.faserf.mediahub.tv.isAppInstalled
import de.faserf.mediahub.tv.launchMediaTarget
import de.faserf.mediahub.tv.resolvePlezyPackage
import de.faserf.mediahub.tv.resolvePreferredMediaTarget
import kotlinx.coroutines.launch

private data class ActiveVideoPlayback(val title: String, val url: String, val subtitle: String, val isLive: Boolean)

private data class HeroSpotlight(
    val badge: String,
    val title: String,
    val subtitle: String,
    val meta: String = "",
    val imageUrl: String = "",
    val accent: Color = Color(0xFF38BDF8),
)

/**
 * Google TV-grade Media tab:
 * - Dynamic Hero Spotlight with provider & rating metadata
 * - Filter pills: All / Movies / Series / Live TV
 * - Jellyfin Continue Watching & Personalized For You (Movies & Series)
 * - Seerr Trending Movies & Series with 1-click requests
 * - Live TV / IPTV + Native TV Players (Plezy, Jellyfin, SmartTube, Emby)
 * - Full-screen MediaDetailOverlay on click (Plezy-first playback priority)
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
    topContentInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { MediaHubEcosystemClient(configStore) }
    val entryFocus = remember { FocusRequester() }

    var activeFilter by remember { mutableStateOf(MediaFilter.ALL) }
    var jfItems by remember { mutableStateOf<List<EcosystemMediaItem>>(emptyList()) }
    var jfRecs by remember { mutableStateOf<List<JellyfinRecItem>>(emptyList()) }
    var iptv by remember { mutableStateOf<List<IptvChannelItem>>(emptyList()) }
    var seerrMovies by remember { mutableStateOf<List<SeerrDiscoverItem>>(emptyList()) }
    var seerrSeries by remember { mutableStateOf<List<SeerrDiscoverItem>>(emptyList()) }
    var statusMsg by remember { mutableStateOf("") }
    var requestStatus by remember { mutableStateOf("") }
    var selectedDetail by remember { mutableStateOf<MediaDetailItem?>(null) }
    var activeVideo by remember { mutableStateOf<ActiveVideoPlayback?>(null) }

    var hero by remember {
        mutableStateOf(
            HeroSpotlight(
                badge = "MEDIA",
                title = "Movies, Series & Live TV",
                subtitle = "Focus any title to preview details, play in Plezy / Jellyfin, or request on Seerr.",
            ),
        )
    }

    fun startNativePlayback(detail: MediaDetailItem) {
        if (controller?.uiState?.value?.isPlaying == true) controller.togglePlayPause()
        selectedDetail = null
        activeVideo = ActiveVideoPlayback(detail.title, detail.streamUrl, detail.overview.take(120), detail.isLive)
    }

    fun launchWithTarget(detail: MediaDetailItem, target: MediaPlaybackTarget) {
        launchMediaTarget(
            context = context,
            target = target,
            configStore = configStore,
            streamUrl = detail.streamUrl,
            title = detail.title,
            onNativePlay = { startNativePlayback(detail) },
            onExternalPlay = { t, u -> (onOpenExternalVideo ?: onPlayStream).invoke(t, u) },
        )
    }

    fun handleSeerrRequest(detail: MediaDetailItem) {
        val seerrId = detail.seerrId ?: return
        val reqItem = SeerrDiscoverItem(
            id = seerrId,
            mediaType = detail.mediaType,
            title = detail.title,
            overview = detail.overview,
            posterUrl = detail.posterUrl,
            status = detail.seerrStatus,
            backdropUrl = detail.backdropUrl,
            year = detail.year,
            rating = detail.tmdb,
        )
        scope.launch {
            val ok = client.submitSeerrRequest(reqItem)
            requestStatus = if (ok) "Requested on Seerr: ${detail.title}" else "Request failed: ${detail.title}"
            statusMsg = requestStatus
            if (ok) {
                selectedDetail = detail.copy(seerrStatus = 2)
                seerrMovies = seerrMovies.map { if (it.id == seerrId) it.copy(status = 2) else it }
                seerrSeries = seerrSeries.map { if (it.id == seerrId) it.copy(status = 2) else it }
            }
        }
    }

    LaunchedEffect(configStore.current.mediaHubUrl, configStore.current.jellyfinUrl, configStore.current.seerrUrl) {
        launch { jfItems = client.fetchJellyfinContinueWatching() }
        launch { jfRecs = JellyfinRecommendationEngine.fetchRecommendations(configStore.current) }
        launch { iptv = client.fetchIptvChannels() }
        launch {
            val movies = client.fetchSeerrDiscover("movies")
            val trending = if (movies.isEmpty()) client.fetchSeerrDiscover("trending") else emptyList()
            seerrMovies = movies.ifEmpty { trending.filter { it.mediaType.equals("movie", true) } }
        }
        launch {
            val tv = client.fetchSeerrDiscover("tv")
            seerrSeries = tv
        }
    }

    LaunchedEffect(jfItems, seerrMovies, seerrSeries) {
        if (hero.imageUrl.isBlank()) {
            jfItems.firstOrNull()?.let { first ->
                hero = HeroSpotlight("JELLYFIN", first.title, first.overview.ifBlank { first.subtitle }, listOfNotNull(first.year.ifBlank { null }, first.rating.takeIf { it.isNotBlank() }?.let { "â˜… $it" }).joinToString(" Â· "), first.backdropUrl.ifBlank { first.imageUrl }, Color(0xFF38BDF8))
            } ?: seerrMovies.firstOrNull()?.let { first ->
                hero = HeroSpotlight("SEERR Â· MOVIE", first.title, first.overview.take(140), listOfNotNull(first.year.ifBlank { null }, first.rating.takeIf { it.isNotBlank() }?.let { "TMDb $it" }).joinToString(" Â· "), first.backdropUrl.ifBlank { first.posterUrl }, Color(0xFFFBBF24))
            }
        }
    }

    LaunchedEffect(onBindFocusAction, activeVideo, selectedDetail) {
        if (activeVideo == null && selectedDetail == null) {
            onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
        }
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

    selectedDetail?.let { detail ->
        MediaDetailOverlay(
            item = detail,
            configStore = configStore,
            onDismiss = {
                selectedDetail = null
                requestStatus = ""
            },
            onPlayPlezy = {
                val plezyPkg = resolvePlezyPackage(configStore)
                val target = resolvePreferredMediaTarget(
                    isLive = detail.isLive,
                    plezyInstalled = isAppInstalled(context, plezyPkg),
                    jellyfinInstalled = isAppInstalled(context, DEFAULT_JELLYFIN_TV_PKG),
                    hasStreamUrl = detail.streamUrl.isNotBlank(),
                    hasNativeController = controller != null,
                    videoPlayerMode = videoPlayerMode,
                )
                launchWithTarget(detail, target)
            },
            onPlayJellyfin = { launchWithTarget(detail, MediaPlaybackTarget.JELLYFIN_APP) },
            onPlayNative = { startNativePlayback(detail) },
            onRequestSeerr = { handleSeerrRequest(detail) },
            requestStatusText = requestStatus,
        )
        return
    }

    val filteredCw = remember(jfItems, activeFilter) {
        jfItems.filter { matchesMediaFilter(activeFilter, it.mediaType, isLive = false) }
    }
    val filteredRecs = remember(jfRecs, activeFilter) {
        jfRecs.filter { matchesMediaFilter(activeFilter, it.mediaType, isLive = false) }
    }
    val showSeerrMovies = activeFilter == MediaFilter.ALL || activeFilter == MediaFilter.MOVIES
    val showSeerrSeries = activeFilter == MediaFilter.ALL || activeFilter == MediaFilter.SERIES
    val showLive = activeFilter == MediaFilter.ALL || activeFilter == MediaFilter.LIVE_TV

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 44.dp),
        contentPadding = PaddingValues(top = topContentInset + 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Dynamic Cinema Hero Spotlight
        item(key = "hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(142.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(Color(0xCC0F172A), Color(0xAA1E1B4B))))
                    .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(22.dp)),
            ) {
                if (hero.imageUrl.isNotBlank()) {
                    AsyncImage(model = hero.imageUrl, contentDescription = hero.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xF5020617), Color(0xBC020617), Color(0x28020617)))))
                Column(
                    modifier = Modifier.align(Alignment.CenterStart).fillMaxWidth(0.70f).padding(horizontal = 22.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            hero.badge,
                            color = Color(0xFF020617),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.background(hero.accent, RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                        if (hero.meta.isNotBlank()) Text(hero.meta, color = Color(0xFFFDE68A), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        if (statusMsg.isNotBlank()) Text(statusMsg, color = Color(0xFF7DD3FC), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(hero.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(hero.subtitle, color = Color(0xFFE2E8F0), fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // 2. Google TV-style Filter Pills (All Â· Movies Â· Series Â· Live TV)
        item(key = "filter_bar") {
            MediaFilterBar(selected = activeFilter, onSelect = { activeFilter = it }, firstItemFocus = entryFocus)
        }

        // 3. Continue Watching (Jellyfin)
        if (filteredCw.isNotEmpty()) {
            item(key = "jf_cw") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaRowHeader("Continue Watching", "Jellyfin Â· Plezy Â· ${filteredCw.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        itemsIndexed(filteredCw, key = { _, itm -> itm.id }) { _, itm ->
                            CinemaWideCard(
                                title = itm.title,
                                subtitle = itm.subtitle,
                                imageUrl = itm.backdropUrl.ifBlank { itm.imageUrl },
                                progress = itm.progress,
                                badge = "JELLYFIN",
                                meta = itm.rating.takeIf { it.isNotBlank() }?.let { "â˜… $it" }.orEmpty(),
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) {
                                        hero = HeroSpotlight("JELLYFIN", itm.title, itm.overview.ifBlank { itm.subtitle }, listOfNotNull(itm.year.ifBlank { null }, itm.rating.takeIf { r -> r.isNotBlank() }?.let { r -> "â˜… $r" }).joinToString(" Â· "), itm.backdropUrl.ifBlank { itm.imageUrl }, Color(0xFF38BDF8))
                                    }
                                },
                                onClick = { selectedDetail = fromEcosystemItem(itm) },
                            )
                        }
                    }
                }
            }
        }

        // 4. Jellyfin For You (Movies & Series)
        if (filteredRecs.isNotEmpty()) {
            item(key = "jf_recs") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaRowHeader("For You Â· Jellyfin", "Plezy Ready Â· ${filteredRecs.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(filteredRecs, key = { "rec_${it.id}" }) { rec ->
                            CinemaWideCard(
                                title = rec.title,
                                subtitle = rec.genres.take(2).joinToString(" Â· ").ifBlank { rec.mediaType },
                                imageUrl = rec.backdropUrl,
                                progress = 0f,
                                badge = rec.reasonTag.ifBlank { "JELLYFIN" },
                                meta = listOfNotNull(rec.imdb.takeIf { it.isNotBlank() }?.let { "â˜… $it" }, rec.qualityTag.ifBlank { null }).joinToString(" "),
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) {
                                        hero = HeroSpotlight("JELLYFIN Â· PLEZY", rec.title, rec.subtitle, listOfNotNull(rec.year.ifBlank { null }, rec.imdb.takeIf { r -> r.isNotBlank() }?.let { r -> "â˜… $r" }, rec.qualityTag.ifBlank { null }).joinToString(" Â· "), rec.backdropUrl, Color(0xFF818CF8))
                                    }
                                },
                                onClick = { selectedDetail = fromJellyfinRec(rec) },
                            )
                        }
                    }
                }
            }
        }

        // 5. Seerr Trending Movies
        if (showSeerrMovies && seerrMovies.isNotEmpty()) {
            item(key = "seerr_movies") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaRowHeader("Trending Movies Â· Seerr", "${seerrMovies.size} titles")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(seerrMovies, key = { "sm_${it.id}" }) { s ->
                            SeerrPosterTile(
                                item = s,
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) {
                                        hero = HeroSpotlight("SEERR Â· ${seerrStatusLabel(s.status)}", s.title, s.overview.ifBlank { "Trending movie" }, listOfNotNull(s.year.ifBlank { null }, s.rating.takeIf { r -> r.isNotBlank() }?.let { r -> "TMDb $r" }).joinToString(" Â· "), s.backdropUrl.ifBlank { s.posterUrl }, Color(0xFFFBBF24))
                                    }
                                },
                                onClick = { selectedDetail = fromSeerrItem(s) },
                            )
                        }
                    }
                }
            }
        }

        // 6. Seerr Trending Series
        if (showSeerrSeries && seerrSeries.isNotEmpty()) {
            item(key = "seerr_series") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaRowHeader("Trending Series Â· Seerr", "${seerrSeries.size} shows")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(seerrSeries, key = { "ss_${it.id}" }) { s ->
                            SeerrPosterTile(
                                item = s,
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) {
                                        hero = HeroSpotlight("SEERR Â· ${seerrStatusLabel(s.status)}", s.title, s.overview.ifBlank { "Trending series" }, listOfNotNull(s.year.ifBlank { null }, s.rating.takeIf { r -> r.isNotBlank() }?.let { r -> "TMDb $r" }).joinToString(" Â· "), s.backdropUrl.ifBlank { s.posterUrl }, Color(0xFFF59E0B))
                                    }
                                },
                                onClick = { selectedDetail = fromSeerrItem(s) },
                            )
                        }
                    }
                }
            }
        }

        // 7. Live TV / IPTV
        if (showLive && iptv.isNotEmpty()) {
            item(key = "iptv") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaRowHeader("Live TV & IPTV", "${iptv.size} channels")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(iptv, key = { it.id }) { ch ->
                            LiveChannelTile(
                                ch = ch,
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) {
                                        hero = HeroSpotlight("LIVE TV Â· CH ${ch.number}", ch.name, ch.currentProgram.ifBlank { "Press OK to watch live" }, "", ch.logoUrl, Color(0xFF2DD4BF))
                                    }
                                },
                                onClick = { selectedDetail = fromIptvChannel(ch) },
                            )
                        }
                    }
                }
            }
        }

        // 8. Native Video Players (Audio/DJ Mix moved natively into the Music tab)
        item(key = "players") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MediaRowHeader("Media Players", "Direct launch")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                    item { PlayerTile("Plezy", "Primary Player", Icons.Default.Tv, Color(0xFFF59E0B)) { launchTvApp(context, configStore.current.plezyPackage) } }
                    item { PlayerTile("Jellyfin", "Movies & Series", Icons.Default.Movie, Color(0xFF818CF8)) { launchTvApp(context, DEFAULT_JELLYFIN_TV_PKG) } }
                    item { PlayerTile("SmartTube", "Ad-free YouTube", Icons.Default.PlayArrow, Color(0xFFEF4444)) { launchTvApp(context, configStore.current.smartTubePackage) } }
                    item { PlayerTile("Emby", "Live TV & Media", Icons.Default.LiveTv, Color(0xFF38BDF8)) { launchTvApp(context, "tv.emby.embyatv") } }
                }
            }
        }
    }
}

