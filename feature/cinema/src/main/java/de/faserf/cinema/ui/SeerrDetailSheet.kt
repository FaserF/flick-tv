// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.state.CinemaPluginsBridge
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.JellyfinEnhancedClient
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.requests.DuplicateGuardDecision
import de.faserf.cinemaproto.requests.SeerrAvailabilityMatch
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.requests.SeerrRequestPayload
import de.faserf.designsystem.tokens.FaserfDarkColors
import kotlinx.coroutines.launch

/**
 * Full-screen 10-ft D-Pad & touch Seerr detail + request modal supporting:
 * - Instant Play in Cinema when locally available
 * - On-demand StreamHub playback probe when not yet in local storage
 * - 1-click & advanced 4K / per-season Seerr requests
 * - External YouTube trailer launch (`finish_on_ended=true` auto-return)
 */
@Composable
fun SeerrDetailSheet(
    match: SeerrAvailabilityMatch,
    coordinator: CinemaSessionCoordinator,
    adminClient: SeerrAdminAndIssuesClient,
    enhancedClient: JellyfinEnhancedClient,
    onPlayLocal: (MediaItem) -> Unit,
    onPlayStreamHub: (title: String, streamUrl: String) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val item = match.seerrItem
    val isTv = item.mediaType == SeerrMediaType.TV
    val primaryFocus = remember { FocusRequester() }

    var request4k by remember { mutableStateOf(false) }
    var season1 by remember { mutableStateOf(true) }
    var season2 by remember { mutableStateOf(false) }
    var duplicateBypassed by remember(item.id) { mutableStateOf(false) }
    var streamHubUrl by remember(item.id) { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf("") }

    LaunchedEffect(item.id) {
        runCatching { primaryFocus.requestFocus() }
        if (!match.isInLibrary) {
            val tmdb = item.tmdbId ?: item.id
            streamHubUrl = enhancedClient.resolveStreamHubUrl(tmdb, if (isTv) "tv" else "movie", item.title)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f))) {
        val heroUrl = item.backdropUrl ?: item.posterUrl
        if (!heroUrl.isNullOrBlank()) {
            AsyncImage(
                model = remember(heroUrl, ctx) { CinemaImageSizing.imageRequest(ctx, heroUrl, 1280, 720) },
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(modifier = Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.scrim.copy(alpha = 0.98f), MaterialTheme.colorScheme.scrim.copy(alpha = 0.86f), MaterialTheme.colorScheme.scrim.copy(alpha = 0.44f)))))

        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (isTv) "SEERR · SERIES" else "SEERR · MOVIE",
                    color = MaterialTheme.colorScheme.onTertiary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.tertiary).padding(horizontal = 9.dp, vertical = 3.dp),
                )
                Text(item.title, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                item.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
                }

                if (!match.isInLibrary && item.mediaType != SeerrMediaType.PERSON) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(androidx.compose.ui.res.stringResource(de.faserf.cinema.R.string.cinema_seerr_request_4k), color = Color.White, fontSize = 13.sp)
                        Switch(checked = request4k, onCheckedChange = { request4k = it })
                        if (isTv) {
                            Checkbox(checked = season1, onCheckedChange = { season1 = it })
                            Text("S1", color = Color.White, fontSize = 13.sp)
                            Checkbox(checked = season2, onCheckedChange = { season2 = it })
                            Text("S2", color = Color.White, fontSize = 13.sp)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val localMatch = match.matchedLibraryItems.firstOrNull()
                    if (match.isInLibrary && localMatch != null) {
                        CinemaTvButton(label = "Play in Cinema", primary = true, modifier = Modifier.focusRequester(primaryFocus)) {
                            onPlayLocal(localMatch)
                            onDismiss()
                        }
                    } else if (item.mediaType != SeerrMediaType.PERSON) {
                        CinemaTvButton(label = if (request4k) "Request 4K" else "Request on Seerr", primary = true, modifier = Modifier.focusRequester(primaryFocus)) {
                            scope.launch {
                                val tmdb = item.tmdbId ?: item.id
                                val payload = SeerrRequestPayload(
                                    mediaType = if (isTv) SeerrMediaType.TV else SeerrMediaType.MOVIE,
                                    mediaId = tmdb,
                                    is4k = request4k,
                                )
                                val guard = CinemaPluginsBridge.evaluateSeerrDuplicate(
                                    api = coordinator.vaultManager.activeClient()?.faserfPlugins,
                                    payload = payload,
                                    libraryItems = match.matchedLibraryItems,
                                )
                                if (guard.decision == DuplicateGuardDecision.BLOCK_DUPLICATE) {
                                    notice = guard.message
                                    onStatus(notice)
                                    return@launch
                                }
                                if (guard.decision == DuplicateGuardDecision.WARN_DUPLICATE && !duplicateBypassed) {
                                    duplicateBypassed = true
                                    notice = "${guard.message} Press again to request anyway."
                                    onStatus(notice)
                                    return@launch
                                }
                                val seasons = if (isTv) buildList { if (season1) add(1); if (season2) add(2) } else emptyList()
                                adminClient.submitGranularRequest(
                                    mediaType = if (isTv) "tv" else "movie",
                                    tmdbId = tmdb,
                                    is4k = request4k,
                                    seasons = seasons,
                                ).onSuccess {
                                    notice = "Requested ${item.title}"
                                    onStatus(notice)
                                }.onFailure {
                                    notice = it.message ?: "Request failed"
                                    onStatus(notice)
                                }
                            }
                        }
                    }
                    streamHubUrl?.let { sUrl ->
                        CinemaTvButton(label = "Stream Now (StreamHub)") {
                            onPlayStreamHub(item.title, sUrl)
                        }
                    }
                    CinemaTvButton(label = "Trailer (YouTube)") {
                        val yr = item.releaseDate?.take(4).orEmpty()
                        val res = coordinator.launchTrailer("${item.title} $yr trailer")
                        notice = res.fold({ "Playing trailer in ${it.displayLabel}" }, { it.message ?: "No YouTube app found" })
                    }
                    CinemaTvButton(label = "Close", onClick = onDismiss)
                }
                if (notice.isNotBlank()) {
                    Text(notice, color = CinemaColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            if (!item.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = remember(item.posterUrl, ctx) { CinemaImageSizing.imageRequest(ctx, item.posterUrl, 400, 600) },
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.width(210.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(18.dp)),
                )
            }
        }
    }
}
