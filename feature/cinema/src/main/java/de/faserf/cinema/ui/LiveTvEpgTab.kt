package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.EpgGridWindow
import de.faserf.cinemaproto.api.LiveTvChannel
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Live TV tab with What's On feed, Favorite filter, instant tune, and 2D horizontally/vertically
 * scrollable EPG time-grid powered by `LiveTvApi.getEpgGridWindow`.
 */
@Composable
fun LiveTvEpgTab(
    coordinator: CinemaSessionCoordinator,
    onTuneChannel: (serverId: String, channelId: String, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var favoritesOnly by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf<List<LiveTvChannel>>(emptyList()) }
    var epg by remember { mutableStateOf<EpgGridWindow?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(favoritesOnly) {
        val client = coordinator.vaultManager.activeClient() ?: run { isLoading = false; return@LaunchedEffect }
        isLoading = true
        try {
            val chPage = client.liveTv.getChannels(limit = 80, isFavorite = if (favoritesOnly) true else null)
            channels = chPage.items
            if (channels.isNotEmpty()) {
                val now = Instant.now().truncatedTo(ChronoUnit.HOURS)
                epg = client.liveTv.getEpgGridWindow(
                    minStartDateIso = now.toString(),
                    maxEndDateIso = now.plus(6, ChronoUnit.HOURS).toString(),
                    channels = channels,
                )
            } else {
                epg = null
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("LiveTvEpgTab", "Failed loading Live TV EPG", ex)
        } finally {
            isLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = !favoritesOnly, onClick = { favoritesOnly = false }, label = { Text(stringResource(R.string.cinema_all_channels)) })
            FilterChip(selected = favoritesOnly, onClick = { favoritesOnly = true }, label = { Text(stringResource(R.string.cinema_favorites)) })
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
            return@Column
        }

        if (channels.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.cinema_no_live_tv), color = CinemaColors.TextMuted)
            }
            return@Column
        }

        val hScroll = rememberScrollState()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(channels, key = { it.id }) { ch ->
                val programs = epg?.programsByChannel?.get(ch.id).orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CinemaColors.SurfaceGlass, RoundedCornerShape(12.dp))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .width(180.dp)
                            .clickable { onTuneChannel(ch.serverId, ch.id, ch.name) }
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${ch.number?.let { "$it · " }.orEmpty()}${ch.name}", color = CinemaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ch.currentProgram?.name ?: "Live", color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = {
                            val client = coordinator.vaultManager.clientForServerId(ch.serverId) ?: return@IconButton
                            scope.launch {
                                runCatching { client.liveTv.setChannelFavorite(ch.id, !ch.isFavorite) }
                                    .onSuccess { fav ->
                                        channels = channels.map { if (it.id == ch.id) it.copy(isFavorite = fav) else it }
                                    }
                            }
                        }) {
                            Icon(if (ch.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", tint = CinemaColors.BadgeHdr)
                        }
                    }

                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(hScroll),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (programs.isEmpty()) {
                            Surface(
                                modifier = Modifier.width(220.dp).clickable { onTuneChannel(ch.serverId, ch.id, ch.name) },
                                shape = RoundedCornerShape(8.dp),
                                color = CinemaColors.SurfaceElevated,
                            ) {
                                Text(stringResource(R.string.cinema_tap_to_tune), color = CinemaColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                            }
                        } else {
                            programs.forEach { prog ->
                                Surface(
                                    modifier = Modifier.width(220.dp).clickable { onTuneChannel(ch.serverId, ch.id, ch.name) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (prog.isLive) CinemaColors.AccentSoft else CinemaColors.SurfaceElevated,
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(prog.name, color = CinemaColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(prog.startDateIso?.substringAfter('T')?.take(5).orEmpty(), color = CinemaColors.TextMuted, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
