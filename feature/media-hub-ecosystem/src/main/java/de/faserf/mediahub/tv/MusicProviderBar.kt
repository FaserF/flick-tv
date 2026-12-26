package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.playServerAlbum
import de.faserf.mediahub.controller.playServerArtist
import de.faserf.mediahub.controller.playServerInstantMix
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * 10-ft D-Pad provider filter bar:
 * `All` / `Spotify` / `YouTube Music` / `Jellyfin & Emby` / `SoundCloud` / `Radio`.
 */
@Composable
internal fun MusicProviderFilterBar(
    selected: MusicProviderFilter,
    onSelect: (MusicProviderFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(MusicProviderFilter.entries, key = { it.name }) { filter ->
            val active = filter == selected
            Surface(
                onClick = { onSelect(filter) },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (active) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f),
                    contentColor = if (active) M3ExpressiveTokens.SurfaceBase else FaserfDarkColors.Text,
                    focusedContainerColor = FaserfTvTokens.FocusFill,
                    focusedContentColor = FaserfTvTokens.FocusInverseText,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, if (active) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(999.dp)),
                    focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                ),
            ) {
                Text(
                    filter.label,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Bitrate quality selector backed by `de.faserf.cinemaproto.api.MusicBitratePreset`.
 */
@Composable
internal fun MusicBitrateBar(
    selected: MusicBitratePreset,
    onSelect: (MusicBitratePreset) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(MusicBitratePreset.entries, key = { it.wireName }) { preset ->
            ActionChip(preset.label, selected = preset == selected) { onSelect(preset) }
        }
    }
}

/**
 * Jellyfin & Emby Music section displaying Artists, Albums, Tracks, Instant Mix, and bitrate presets.
 */
@Composable
internal fun JellyfinEmbyMusicTvSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
    val server = ui.serverMusic
    var selectedCollection by remember { androidx.compose.runtime.mutableStateOf<de.faserf.mediahub.ui.MusicCollectionDetail?>(null) }
    selectedCollection?.let { detail ->
        de.faserf.mediahub.ui.MusicCollectionDetailView(
            collection = detail,
            activeTrackId = ui.track?.id,
            onPlayTrack = onPlay,
            onPlayNext = controller::playNext,
            onBack = { selectedCollection = null },
        )
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(key = "jf_header") {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        if (server.serverName.isNotBlank()) "${server.serverName} Music" else "Jellyfin & Emby Music",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Streaming: ${ui.musicBitratePreset.label} · ${server.artists.size} artists · ${server.albums.size} albums",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 12.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = { controller.refreshServerMusic() },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.40f), contentColor = Color.White),
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(14.dp))
                            Text(stringResource(R.string.media_refresh), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    server.tracks.firstOrNull()?.let { seed ->
                        Surface(
                            onClick = { controller.playServerInstantMix(seed.id, "Instant Mix: ${seed.title}") },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                            colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.AccentTertiary, contentColor = M3ExpressiveTokens.SurfaceBase),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AutoAwesome, null, modifier = Modifier.size(14.dp))
                                Text(stringResource(R.string.media_instant_mix), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        item(key = "jf_bitrate") {
            MusicBitrateBar(ui.musicBitratePreset, controller::setMusicBitratePreset)
        }
        if (server.error.isNotBlank() && server.tracks.isEmpty()) {
            item(key = "jf_err") {
                Text(server.error, color = M3ExpressiveTokens.AccentWarning, fontSize = 12.5.sp)
            }
        }
        if (server.artists.isNotEmpty()) {
            item(key = "jf_artists") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.media_artists), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(server.artists, key = { it.id }) { artist ->
                            ServerTile(
                                title = artist.name,
                                subtitle = "Artist",
                                imageUrl = artist.primaryImageUrl.orEmpty(),
                                isArtist = true,
                                onClick = {
                                    val matching = server.tracks.filter { it.artist.contains(artist.name, ignoreCase = true) }
                                    if (matching.isNotEmpty()) {
                                        selectedCollection = de.faserf.mediahub.ui.MusicCollectionDetail(
                                            id = artist.id, title = artist.name, subtitle = "Artist · ${matching.size} tracks",
                                            source = server.serverKind.name.lowercase(), artworkUrl = artist.primaryImageUrl.orEmpty(),
                                            tracks = matching,
                                        )
                                    } else {
                                        controller.playServerArtist(artist.id)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        if (server.albums.isNotEmpty()) {
            item(key = "jf_albums") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.media_albums), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(server.albums, key = { it.id }) { album ->
                            ServerTile(
                                title = album.name,
                                subtitle = album.artists.firstOrNull().orEmpty().ifBlank { "Album" },
                                imageUrl = album.primaryImageUrl.orEmpty(),
                                isArtist = false,
                                onClick = {
                                    val matching = server.tracks.filter { it.album.equals(album.name, ignoreCase = true) }
                                    if (matching.isNotEmpty()) {
                                        selectedCollection = de.faserf.mediahub.ui.MusicCollectionDetail(
                                            id = album.id, title = album.name, subtitle = album.artists.firstOrNull().orEmpty().ifBlank { "Album" },
                                            source = server.serverKind.name.lowercase(), artworkUrl = album.primaryImageUrl.orEmpty(),
                                            tracks = matching,
                                        )
                                    } else {
                                        controller.playServerAlbum(album.id)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        if (server.tracks.isNotEmpty()) {
            item(key = "jf_tracks") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.media_tracks), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(server.tracks, key = { it.id }) { track ->
                            TrackCard(track) { onPlay(track, server.tracks) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerTile(
    title: String,
    subtitle: String,
    imageUrl: String,
    isArtist: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.47f),
            contentColor = Color.White,
            focusedContainerColor = M3ExpressiveTokens.SurfaceContainerHigh.copy(alpha = 0.87f),
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, FaserfTvTokens.FocusFill), shape = RoundedCornerShape(16.dp)),
        ),
        modifier = Modifier.width(156.dp),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(if (isArtist) 52.dp else 10.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (imageUrl.isNotBlank()) {
                    val ctx = LocalContext.current
                    AsyncImage(
                        model = remember(imageUrl, ctx) { ImageRequest.Builder(ctx).data(imageUrl).size(240, 240).build() },
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(if (isArtist) Icons.Default.Person else Icons.Default.Album, null, tint = FaserfDarkColors.Info, modifier = Modifier.size(32.dp))
                }
            }
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
