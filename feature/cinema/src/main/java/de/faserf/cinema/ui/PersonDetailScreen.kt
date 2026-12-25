// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.PersonDetail
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.dpad.faserfFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Full Person biography, metadata, and clickable filmography screen
 * backed by [de.faserf.cinemaproto.api.PersonAndFiltersApi].
 */
@Composable
fun PersonDetailScreen(
    serverId: String,
    personIdOrName: String,
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var detail by remember(personIdOrName) { mutableStateOf<PersonDetail?>(null) }
    var filmography by remember(personIdOrName) { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember(personIdOrName) { mutableStateOf(true) }
    var errorMsg by remember(personIdOrName) { mutableStateOf<String?>(null) }

    LaunchedEffect(serverId, personIdOrName) {
        loading = true
        errorMsg = null
        val srv = coordinator.vaultManager.ensureUserIdResolved(serverId)
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: run {
            errorMsg = "Server unavailable"
            loading = false
            return@LaunchedEffect
        }
        try {
            val person = client.personAndFilters.getPersonDetail(personIdOrName)
            detail = person
            filmography = client.personAndFilters.getPersonFilmography(person.id)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("PersonDetailScreen", "Failed loading person $personIdOrName", ex)
            errorMsg = ex.message ?: "Failed loading person details"
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CinemaColors.Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.faserfFocus(shape = CircleShape)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = CinemaColors.TextPrimary)
            }
            Text(
                text = detail?.name ?: personIdOrName,
                color = CinemaColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            detail?.let { person ->
                IconButton(
                    onClick = {
                        val client = coordinator.vaultManager.clientForServerId(serverId) ?: return@IconButton
                        scope.launch {
                            runCatching { client.browse.setFavorite(person.id, !person.isFavorite) }
                                .onSuccess { fav -> detail = person.copy(isFavorite = fav) }
                        }
                    },
                ) {
                    Icon(
                        if (person.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite person",
                        tint = CinemaColors.Accent,
                    )
                }
            }
        }

        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
            errorMsg != null && detail == null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(errorMsg.orEmpty(), color = CinemaColors.TextMuted)
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        val imgUrl = detail?.primaryImageUrl
                        if (!imgUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = imgUrl,
                                contentDescription = detail?.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(116.dp).clip(CircleShape),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            val lifeSpan = buildString {
                                detail?.birthDateIso?.take(10)?.let { append("Born $it") }
                                detail?.deathDateIso?.take(10)?.let {
                                    if (isNotEmpty()) append(" · ")
                                    append("Died $it")
                                }
                            }
                            if (lifeSpan.isNotEmpty()) {
                                Text(lifeSpan, color = CinemaColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            detail?.productionLocations?.takeIf { it.isNotEmpty() }?.let { locs ->
                                Text(locs.joinToString(" · "), color = CinemaColors.TextMuted, fontSize = 12.sp)
                            }
                            val extBadges = buildList {
                                detail?.externalIds?.imdbId?.let { add("IMDb $it") }
                                detail?.externalIds?.tmdbId?.let { add("TMDb $it") }
                            }
                            if (extBadges.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    extBadges.forEach { tag ->
                                        Surface(shape = RoundedCornerShape(6.dp), color = CinemaColors.SurfaceElevated) {
                                            Text(tag, color = CinemaColors.TextMuted, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                        }
                                    }
                                }
                            }
                            detail?.overview?.takeIf { it.isNotBlank() }?.let { bio ->
                                Text(bio, color = CinemaColors.TextPrimary, fontSize = 13.sp, lineHeight = 19.sp)
                            }
                        }
                    }
                }
                if (filmography.isNotEmpty()) {
                    item {
                        Text(
                            "Filmography (${filmography.size})",
                            color = CinemaColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(276.dp)) {
                            items(filmography, key = { "${it.serverId}:${it.id}" }) { entry ->
                                CinemaPosterCard(
                                    item = entry,
                                    modifier = Modifier.faserfFocus(shape = RoundedCornerShape(14.dp)),
                                    onClick = { onOpenItem(entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compatibility alias forwarding to [PersonDetailScreen]. */
@Composable
fun PersonScreen(
    serverId: String,
    personIdOrName: String,
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
    onBack: () -> Unit,
) = PersonDetailScreen(serverId, personIdOrName, coordinator, onOpenItem, onBack)
