// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import android.content.Intent
import android.net.Uri
import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cast.model.CastItem
import de.faserf.cinema.player.CinemaDeepLinkDispatcher
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.player.CinemaPlayerRemoteOps
import de.faserf.cinema.state.CinemaDownloadWorker
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaPluginsBridge
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.NativeTrailerStream
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.offline.ShowSyncRule
import de.faserf.cinemaproto.ratings.AggregatedRatings
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Full Movie / Series Detail overlay: ratings row (MDBList/IMDb/RT/Metacritic/Letterboxd/TMDb),
 * YouTube Trailers via 4-tier Video bridge (`finish_on_ended=true` returning straight here!),
 * Cast & Crew, Extras, Seasons/Episodes, Multi-version & stream pickers, File Info sheet,
 * Download trigger, Inline Seerr 4K/per-season request modal, Share/QR link, and Cast button.
 */
@Composable
fun CinemaDetailScreen(
    item: MediaItem,
    coordinator: CinemaSessionCoordinator,
    offlineStore: CinemaOfflineStore,
    onPlay: (MediaItem, String?, Long) -> Unit,
    onPlayExternally: (MediaItem, String?, Long) -> Unit = onPlay,
    onOpenCast: () -> Unit,
    onBack: () -> Unit,
    onOpenSoundtrack: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var detail by remember(item.id) { mutableStateOf(item) }
    var seasons by remember(item.id) { mutableStateOf<List<MediaItem>>(emptyList()) }
    var episodes by remember(item.id) { mutableStateOf<List<MediaItem>>(emptyList()) }
    var extras by remember(item.id) { mutableStateOf<List<MediaItem>>(emptyList()) }
    var remoteTrailers by remember(item.id) { mutableStateOf<List<String>>(emptyList()) }
    var nativeTrailer by remember(item.id) { mutableStateOf<NativeTrailerStream?>(null) }
    var ratings by remember(item.id) { mutableStateOf(AggregatedRatings()) }
    var selectedSourceId by remember(item.id) { mutableStateOf(item.mediaSources.firstOrNull()?.id) }
    var showFileInfo by remember { mutableStateOf(false) }
    var showShareDialog by remember { mutableStateOf(false) }
    var showSeerrModal by remember { mutableStateOf(false) }
    var showEditMetadata by remember { mutableStateOf(false) }
    var showWatchParty by remember { mutableStateOf(false) }
    var selectedPersonId by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(item.id, item.serverId) {
        val srv = coordinator.vaultManager.ensureUserIdResolved(item.serverId)
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: return@LaunchedEffect
        try {
            val full = client.browse.getItemDetails(item.id)
            detail = full
            selectedSourceId = full.mediaSources.firstOrNull()?.id
            extras = runCatching { client.browse.getSpecialFeatures(full.id) }.getOrDefault(emptyList())
            nativeTrailer = CinemaPluginsBridge.fetchNativeTrailerStream(client, full.id)
            remoteTrailers = CinemaPlayerRemoteOps.fetchRemoteTrailers(client, full.id, coordinator.httpClient)
            if (full.type.equals("Series", ignoreCase = true)) {
                seasons = client.browse.getSeasons(full.id)
                episodes = client.browse.getEpisodes(full.id)
            }
            ratings = coordinator.ratingsAggregator().fetchRatings(
                mediaType = if (full.type.equals("Series", ignoreCase = true)) "tv" else "movie",
                imdbId = full.externalIds.imdbId,
                tmdbId = full.externalIds.tmdbId,
                tvdbId = full.externalIds.tvdbId,
            )
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("CinemaDetailScreen", "Failed enriching item ${item.id}", ex)
        }
    }

    FaserfGlassAmbientStage(
        modifier = Modifier.fillMaxSize(),
        accentPrimary = CinemaColors.Accent,
        accentSecondary = MaterialTheme.colorScheme.secondary,
    ) {
        val bottomInset = LocalBottomBarInsetDp.current
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset + 36.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Box(modifier = Modifier.fillMaxWidth().height(280.dp)) {
                    AsyncImage(
                        model = CinemaImageSizing.imageRequest(
                            context = context,
                            url = detail.backdropImageUrl ?: detail.primaryImageUrl,
                            widthPx = 1280,
                            heightPx = 720,
                        ),
                        contentDescription = detail.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(FaserfDarkColors.Overlay.copy(alpha = 0.45f), MaterialTheme.colorScheme.background))))
                    IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = FaserfDarkColors.Text)
                    }
                    Column(modifier = Modifier.align(Alignment.BottomStart).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!detail.logoImageUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = CinemaImageSizing.imageRequest(
                                    context = context,
                                    url = detail.logoImageUrl,
                                    widthPx = 560,
                                    heightPx = 160,
                                ),
                                contentDescription = detail.name,
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterStart,
                                modifier = Modifier.height(68.dp).fillMaxWidth(0.75f),
                            )
                        } else {
                            Text(detail.name, color = FaserfDarkColors.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        }
                        CinemaBadgeRow(detail.badges)
                    }
                }
            }

            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item {
                        Button(onClick = { onPlay(detail, selectedSourceId, detail.playbackPositionMs) }) {
                            Icon(Icons.Rounded.PlayArrow, null)
                            Text(if (detail.playbackPositionMs > 0L) "Resume" else "Play")
                        }
                    }
                    item {
                        OutlinedButton(onClick = { onPlayExternally(detail, selectedSourceId, detail.playbackPositionMs) }) {
                            Icon(Icons.Rounded.OpenInNew, null)
                            Text(stringResource(R.string.cinema_play_externally))
                        }
                    }
                    item {
                        OutlinedButton(onClick = {
                            val localTrailer = nativeTrailer
                            if (localTrailer != null) {
                                context.startActivity(
                                    CinemaPlayerIntentBuilder.playOfflineFile(
                                        context = context,
                                        localPath = localTrailer.streamUrl,
                                        title = localTrailer.title ?: "${detail.name} — Trailer",
                                    ),
                                )
                                statusNotice = "Playing native trailer"
                            } else {
                                val trailerTarget = remoteTrailers.firstOrNull()
                                    ?: "${detail.name} ${detail.productionYear ?: ""} trailer"
                                val result = coordinator.launchTrailer(trailerTarget)
                                statusNotice = result.fold(
                                    onSuccess = { "Playing trailer via ${it.displayLabel}" },
                                    onFailure = { it.message ?: "No trailer backend available" },
                                )
                            }
                        }) {
                            Icon(Icons.Rounded.SmartDisplay, null)
                            Text(if (nativeTrailer != null) "Play Trailer" else stringResource(R.string.cinema_trailer))
                        }
                    }
                    item {
                        OutlinedButton(onClick = {
                            val link = CinemaPluginsBridge.buildSoundtrackDeepLink(detail.name)
                            if (onOpenSoundtrack != null) {
                                onOpenSoundtrack(link)
                            } else {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }.onFailure { statusNotice = "Open Music to search soundtrack" }
                            }
                        }) {
                            Icon(Icons.Rounded.MusicNote, null)
                            Text("Soundtrack")
                        }
                    }
                    if (detail.type.equals("Series", ignoreCase = true)) {
                        item {
                            OutlinedButton(onClick = {
                                offlineStore.upsertRule(
                                    ShowSyncRule(
                                        seriesId = detail.id,
                                        serverId = detail.serverId,
                                        targetUnwatchedCount = 3,
                                        enabled = true,
                                    ),
                                )
                                CinemaDownloadWorker.enqueueSyncAndOutbox(context)
                                statusNotice = "Auto-sync rule enabled (keep next 3 unwatched)"
                            }) {
                                Icon(Icons.Rounded.Sync, null)
                                Text(stringResource(R.string.cinema_auto_sync_series))
                            }
                        }
                    }
                    item {
                        IconButton(onClick = {
                            CinemaDownloadWorker.enqueueDownload(context, detail.serverId, detail.id)
                            statusNotice = "Queued for offline download"
                        }) { Icon(Icons.Rounded.Download, "Download", tint = CinemaColors.TextPrimary) }
                    }
                    item {
                        IconButton(onClick = {
                            val srv = coordinator.vaultManager.clientForServerId(detail.serverId)?.config
                            val video = CastItem.Video(
                                itemId = detail.id,
                                startMs = detail.playbackPositionMs.coerceAtLeast(0L),
                                mediaSourceId = selectedSourceId,
                                title = detail.name,
                                artworkUrl = detail.primaryImageUrl ?: detail.backdropImageUrl,
                            )
                            val dispatched = coordinator.handoffItem(
                                server = srv,
                                item = video,
                                title = detail.name,
                                artworkUrl = detail.primaryImageUrl ?: detail.backdropImageUrl.orEmpty(),
                            )
                            if (!dispatched) onOpenCast()
                        }) { Icon(Icons.Rounded.Cast, "Cast / Handoff", tint = CinemaColors.TextPrimary) }
                    }
                    item {
                        IconButton(onClick = {
                            UniversalHandoffBridgeHost.instance?.startTogetherRoom(
                                mediaKind = "cinema",
                                itemId = detail.id,
                                title = detail.name,
                                positionMs = detail.playbackPositionMs.coerceAtLeast(0L),
                            ) ?: run { statusNotice = "Together Mode unavailable right now" }
                        }) { Icon(Icons.Rounded.Groups, "Together Mode", tint = CinemaColors.Accent) }
                    }
                    item {
                        IconButton(onClick = {
                            scope.launch {
                                val client = coordinator.vaultManager.clientForServerId(detail.serverId) ?: return@launch
                                runCatching { client.browse.setFavorite(detail.id, !detail.isFavorite) }
                                    .onSuccess { fav -> detail = detail.copy(isFavorite = fav) }
                            }
                        }) { Icon(if (detail.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favorite", tint = CinemaColors.Accent) }
                    }
                    item { IconButton(onClick = { showEditMetadata = true }) { Icon(Icons.Rounded.Edit, "Edit Metadata", tint = CinemaColors.TextPrimary) } }
                    item { IconButton(onClick = { showWatchParty = true }) { Icon(Icons.Rounded.Groups, "Watch Party Relay", tint = CinemaColors.Accent) } }
                    item { IconButton(onClick = { showFileInfo = true }) { Icon(Icons.Rounded.Info, "File Info", tint = CinemaColors.TextPrimary) } }
                    item { IconButton(onClick = { showShareDialog = true }) { Icon(Icons.Rounded.Share, "Share", tint = CinemaColors.TextPrimary) } }
                }
                statusNotice?.let { Text(it, color = CinemaColors.Accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
            }

            if (ratings.ratings.isNotEmpty()) {
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ratings.ratings) { r ->
                            Surface(shape = RoundedCornerShape(10.dp), color = CinemaColors.SurfaceElevated) {
                                Text("${r.source.displayName}: ${"%.1f".format(r.value)}", color = CinemaColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }

            detail.overview?.let { overview ->
                item { Text(overview, color = CinemaColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp)) }
            }

            item {
                val activeSource = detail.mediaSources.firstOrNull { it.id == selectedSourceId } ?: detail.mediaSources.firstOrNull()
                val audioSummary = activeSource?.streams
                    ?.filter { it.type.equals("Audio", ignoreCase = true) }
                    ?.mapNotNull { it.language?.uppercase() ?: it.displayTitle }
                    ?.distinct()?.take(3)?.joinToString("/")
                val subSummary = activeSource?.streams
                    ?.filter { it.type.equals("Subtitle", ignoreCase = true) }
                    ?.mapNotNull { it.language?.uppercase() ?: it.displayTitle }
                    ?.distinct()?.take(4)?.joinToString("/")
                if (!audioSummary.isNullOrBlank() || !subSummary.isNullOrBlank()) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!audioSummary.isNullOrBlank()) {
                            item {
                                Surface(shape = RoundedCornerShape(999.dp), color = CinemaColors.SurfaceElevated) {
                                    Text("Audio: $audioSummary", color = CinemaColors.TextPrimary, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                        }
                        if (!subSummary.isNullOrBlank()) {
                            item {
                                Surface(shape = RoundedCornerShape(999.dp), color = CinemaColors.SurfaceElevated) {
                                    Text("Sub: $subSummary", color = CinemaColors.TextMuted, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                MultiVersionPickerRow(
                    sources = detail.mediaSources,
                    selectedSourceId = selectedSourceId,
                    onSelectSource = { selectedSourceId = it },
                    onOpenSeerr = { showSeerrModal = true },
                    hasTmdb = !detail.externalIds.tmdbId.isNullOrBlank(),
                )
            }

            if (seasons.isNotEmpty() || episodes.isNotEmpty()) {
                item {
                    SeasonEpisodeBrowser(
                        seasons = seasons,
                        episodes = episodes,
                        onPlayEpisode = { ep -> onPlay(ep, null, ep.playbackPositionMs) },
                    )
                }
            }

            if (detail.people.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.cinema_cast_crew), color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(detail.people.take(20)) { p ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = CinemaColors.SurfaceElevated,
                                    modifier = Modifier.clickable { selectedPersonId = p.id?.takeIf { it.isNotBlank() } ?: p.name },
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                        Text(p.name, color = CinemaColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(p.role ?: p.type.orEmpty(), color = CinemaColors.TextMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (extras.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.cinema_extras_trailers), color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(extras, key = { it.id }) { extra ->
                                CinemaPosterCard(item = extra, onClick = { onPlay(extra, null, 0L) })
                            }
                        }
                    }
                }
            }
        }

        if (showFileInfo) {
            FileInfoTechnicalSheet(detail = detail, selectedSourceId = selectedSourceId, onDismiss = { showFileInfo = false })
        }
        if (showShareDialog) {
            val universalUri = buildString {
                append("faserf-app://play?type=")
                append(if (detail.type.equals("Series", ignoreCase = true)) "show" else "movie")
                detail.externalIds.tmdbId?.takeIf { it.isNotBlank() }?.let { append("&tmdb=$it") }
                detail.externalIds.imdbId?.takeIf { it.isNotBlank() }?.let { append("&imdb=$it") }
                detail.externalIds.tvdbId?.takeIf { it.isNotBlank() }?.let { append("&tvdb=$it") }
            }
            val serverUri = CinemaDeepLinkDispatcher.buildSharePlayUri(detail.serverId, detail.id, detail.playbackPositionMs)
            val shareText = if (universalUri.contains("tmdb=") || universalUri.contains("imdb=")) {
                "$serverUri\n$universalUri"
            } else {
                serverUri
            }
            CinemaShareLinkDialog(
                title = detail.name,
                deepLinkUri = shareText,
                onDismiss = { showShareDialog = false },
            )
        }
        if (showSeerrModal) {
            SeerrInlineRequestDialog(
                item = detail,
                availableSeasons = seasons.mapNotNull { it.indexNumber }.filter { it > 0 }.sorted(),
                coordinator = coordinator,
                onDismiss = { showSeerrModal = false },
                onSubmitted = { msg -> statusNotice = msg; showSeerrModal = false },
            )
        }
        if (showEditMetadata) {
            MetadataEditDialog(
                serverId = detail.serverId,
                itemId = detail.id,
                coordinator = coordinator,
                onSaved = { statusNotice = "Metadata updated" },
                onDismiss = { showEditMetadata = false },
            )
        }
        if (showWatchParty) {
            WatchPartyV2Sheet(onDismiss = { showWatchParty = false })
        }
        selectedPersonId?.let { pid ->
            PersonDetailScreen(
                serverId = detail.serverId,
                personIdOrName = pid,
                coordinator = coordinator,
                onOpenItem = { nextItem ->
                    detail = nextItem
                    selectedPersonId = null
                },
                onBack = { selectedPersonId = null },
            )
        }
    }
}
