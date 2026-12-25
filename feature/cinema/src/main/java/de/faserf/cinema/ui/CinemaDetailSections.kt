// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.cinema.R
import de.faserf.cinema.state.CinemaPluginsBridge
import de.faserf.cinemaproto.requests.DuplicateGuardDecision
import de.faserf.designsystem.tokens.FaserfDarkColors
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import de.faserf.designsystem.media.FaserfLandscapeThumbCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSource
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.requests.SeerrRequestPayload
import de.faserf.cinemaproto.requests.SeerrServiceServer
import kotlinx.coroutines.launch

@Composable
fun MultiVersionPickerRow(
    sources: List<MediaSource>,
    selectedSourceId: String?,
    onSelectSource: (String) -> Unit,
    onOpenSeerr: () -> Unit,
    hasTmdb: Boolean,
) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sources.size > 1) {
            items(sources, key = { it.id }) { src ->
                FilterChip(
                    selected = src.id == selectedSourceId,
                    onClick = { onSelectSource(src.id) },
                    label = { Text(src.name ?: src.container?.uppercase() ?: src.id) },
                )
            }
        }
        if (hasTmdb) {
            item {
                OutlinedButton(onClick = onOpenSeerr) { Text(stringResource(R.string.cinema_request_4k_seasons)) }
            }
        }
    }
}

@Composable
fun SeasonEpisodeBrowser(
    seasons: List<MediaItem>,
    episodes: List<MediaItem>,
    onPlayEpisode: (MediaItem) -> Unit,
) {
    val context = LocalContext.current
    var selectedSeasonId by remember(seasons) { mutableStateOf(seasons.firstOrNull()?.id) }
    val visibleEpisodes = remember(selectedSeasonId, episodes) {
        if (selectedSeasonId == null) episodes else episodes.filter { it.seasonId == selectedSeasonId }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (seasons.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasons, key = { it.id }) { season ->
                    FilterChip(selected = season.id == selectedSeasonId, onClick = { selectedSeasonId = season.id }, label = { Text(season.name) })
                }
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(visibleEpisodes, key = { it.id }) { ep ->
                val epLabel = buildString {
                    ep.parentIndexNumber?.let { append("S$it · ") }
                    append("E${ep.indexNumber ?: "?"}")
                }
                val durMs = ep.runTimeMs ?: 0L
                val progress = if (durMs > 0L && ep.playbackPositionMs > 0L) {
                    (ep.playbackPositionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
                val thumbUrl = ep.primaryImageUrl ?: ep.backdropImageUrl
                FaserfLandscapeThumbCard(
                    title = ep.name,
                    subtitle = ep.overview.orEmpty(),
                    width = 246.dp,
                    progressFraction = progress,
                    topLeftBadge = epLabel,
                    watched = ep.played,
                    accentColor = CinemaColors.Accent,
                    onClick = { onPlayEpisode(ep) },
                    imageContent = if (!thumbUrl.isNullOrBlank()) {
                        {
                            AsyncImage(
                                model = CinemaImageSizing.imageRequest(context, thumbUrl, widthPx = 492, heightPx = 276),
                                contentDescription = ep.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else null,
                )
            }
        }
    }
}

@Composable
fun FileInfoTechnicalSheet(
    detail: MediaItem,
    selectedSourceId: String?,
    onDismiss: () -> Unit,
) {
    val source = detail.mediaSources.firstOrNull { it.id == selectedSourceId } ?: detail.mediaSources.firstOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text("File Info — ${detail.name}", color = CinemaColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Container: ${source?.container ?: "unknown"}", color = CinemaColors.TextPrimary, fontSize = 13.sp)
                source?.bitRate?.let { Text("Bitrate: ${it / 1_000_000.0} Mbps", color = CinemaColors.TextPrimary, fontSize = 13.sp) }
                source?.sizeBytes?.let { Text("Size: ${"%.2f".format(it / (1024.0 * 1024.0 * 1024.0))} GB", color = CinemaColors.TextPrimary, fontSize = 13.sp) }
                source?.streams?.forEach { st ->
                    Text("${st.type}: ${st.displayTitle ?: st.codec ?: st.language ?: "Track ${st.index}"}", color = CinemaColors.TextMuted, fontSize = 12.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cinema_close)) } },
    )
}

@Composable
fun SeerrInlineRequestDialog(
    item: MediaItem,
    coordinator: CinemaSessionCoordinator,
    availableSeasons: List<Int> = emptyList(),
    onDismiss: () -> Unit,
    onSubmitted: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val client = remember { coordinator.seerrClient() }
    val adminClient = remember { coordinator.seerrAdminClient() }
    val isTv = item.type.equals("Series", ignoreCase = true)
    var is4k by remember { mutableStateOf(false) }
    var servers by remember { mutableStateOf<List<SeerrServiceServer>>(emptyList()) }
    var selectedServer by remember { mutableStateOf<SeerrServiceServer?>(null) }
    var selectedSeasons by remember(availableSeasons) { mutableStateOf(availableSeasons.toSet()) }
    var duplicateWarning by remember { mutableStateOf<String?>(null) }
    var duplicateBypassed by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(client, isTv) {
        if (client == null) return@LaunchedEffect
        servers = runCatching { if (isTv) client.listSonarrServers() else client.listRadarrServers() }.getOrDefault(emptyList())
        selectedServer = servers.firstOrNull { it.isDefault } ?: servers.firstOrNull()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text(stringResource(R.string.cinema_request_seerr), color = CinemaColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (client == null) {
                    Text(stringResource(R.string.cinema_configure_seerr_short), color = CinemaColors.TextMuted, fontSize = 13.sp)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cinema_request_4k), color = CinemaColors.TextPrimary)
                        Switch(checked = is4k, onCheckedChange = { is4k = it })
                    }
                    if (isTv && availableSeasons.isNotEmpty()) {
                        Text(stringResource(R.string.cinema_select_seasons), color = CinemaColors.TextMuted, fontSize = 12.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(availableSeasons) { seasonNum ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = seasonNum in selectedSeasons,
                                        onCheckedChange = { checked ->
                                            selectedSeasons = if (checked) selectedSeasons + seasonNum else selectedSeasons - seasonNum
                                        },
                                    )
                                    Text("S$seasonNum", color = CinemaColors.TextPrimary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    if (servers.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(servers, key = { it.id }) { srv ->
                                FilterChip(selected = selectedServer?.id == srv.id, onClick = { selectedServer = srv }, label = { Text(srv.name) })
                            }
                        }
                    }
                    duplicateWarning?.let { Text(it, color = FaserfDarkColors.Warn, fontSize = 12.sp) }
                    errorMsg?.let { Text(it, color = FaserfDarkColors.Err, fontSize = 12.sp) }
                }
            }
        },
        confirmButton = {
            if (client != null) {
                Button(onClick = {
                    val tmdb = item.externalIds.tmdbId?.toIntOrNull() ?: run { errorMsg = "Missing TMDb ID"; return@Button }
                    scope.launch {
                        val payload = SeerrRequestPayload(
                            mediaType = if (isTv) SeerrMediaType.TV else SeerrMediaType.MOVIE,
                            mediaId = tmdb,
                            is4k = is4k,
                            serverId = selectedServer?.id,
                            profileId = selectedServer?.activeProfileId,
                            rootFolder = selectedServer?.activeDirectory,
                        )
                        val guardEval = CinemaPluginsBridge.evaluateSeerrDuplicate(
                            api = coordinator.vaultManager.activeClient()?.faserfPlugins,
                            payload = payload,
                            libraryItems = listOf(item),
                            tvdbId = item.externalIds.tvdbId?.toIntOrNull(),
                            imdbId = item.externalIds.imdbId,
                        )
                        if (guardEval.decision == DuplicateGuardDecision.BLOCK_DUPLICATE) {
                            errorMsg = guardEval.message
                            return@launch
                        }
                        if (guardEval.decision == DuplicateGuardDecision.WARN_DUPLICATE && !duplicateBypassed) {
                            duplicateWarning = "${guardEval.message} Tap Submit again to continue."
                            duplicateBypassed = true
                            return@launch
                        }
                        val res = if (isTv && selectedSeasons.isNotEmpty() && adminClient.isConfigured()) {
                            adminClient.submitGranularRequest(
                                mediaType = "tv",
                                tmdbId = tmdb,
                                is4k = is4k,
                                seasons = selectedSeasons.sorted(),
                                serverId = selectedServer?.id,
                                profileId = selectedServer?.activeProfileId,
                                rootFolder = selectedServer?.activeDirectory,
                            ).map { "Request submitted (S${selectedSeasons.sorted().joinToString(",")})" }
                        } else {
                            runCatching { client.submitRequest(payload) }
                                .map { "Request submitted (${it.status.label})" }
                        }
                        res.onSuccess(onSubmitted)
                            .onFailure { errorMsg = it.message ?: "Request failed" }
                    }
                }) { Text(stringResource(R.string.cinema_submit)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cinema_close)) } },
    )
}
