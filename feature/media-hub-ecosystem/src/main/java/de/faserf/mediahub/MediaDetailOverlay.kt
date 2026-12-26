package de.faserf.mediahub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.common.MediaRatings
import de.faserf.common.MediaRatingsEngine
import de.faserf.cinemaproto.settings.ExternalJellyfinIntentSpec
import de.faserf.cinemaproto.settings.FaserfDeepLinks
import java.util.Locale
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/** Builds an external Jellyfin client deep-link spec for [item] when a raw Jellyfin ID is present. */
fun buildExternalJellyfinSpecForDetail(
    configStore: EcosystemConfigStore,
    item: MediaDetailItem,
    clientPackage: String = "org.jellyfin.androidtv",
): ExternalJellyfinIntentSpec? {
    val rawId = item.jellyfinItemId.trim().ifBlank { return null }
    val baseUrl = configStore.current.jellyfinUrl.trim().trimEnd('/')
    return FaserfDeepLinks.buildExternalJellyfinItemSpec(
        clientPackage = clientPackage,
        serverUrl = baseUrl,
        itemId = rawId,
    )
}

/**
 * Google TV-style full-screen Detail Overlay for Movies, Series & Live TV.
 * Supports native Cinema & Media3 playback and 1-click Seerr requests.
 */
@Composable
fun MediaDetailOverlay(
    item: MediaDetailItem,
    configStore: EcosystemConfigStore,
    onDismiss: () -> Unit,
    onPlayJellyfin: () -> Unit = {},
    onPlayNative: () -> Unit,
    onRequestSeerr: () -> Unit,
    requestStatusText: String = "",
    onPlayPrimary: () -> Unit = onPlayNative,
    onPlayExternal: (() -> Unit)? = null,
    onCastHandoff: (() -> Unit)? = null,
) {
    BackHandler(onBack = onDismiss)
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.US
    val isDe = activeLocale.language.equals("de", ignoreCase = true)
    val primaryFocus = remember { FocusRequester() }
    var enriched by remember(item.id) { mutableStateOf<MediaRatings?>(null) }

    LaunchedEffect(item.id) {
        runCatching { primaryFocus.requestFocus() }
        if (!item.isLive && (item.imdb.isBlank() || item.rottenTomatoes.isBlank() || item.year.isBlank())) {
            enriched = MediaRatingsEngine.resolveRatings(configStore.current, item.title)
        }
    }

    val imdb = item.imdb.ifBlank { enriched?.imdb.orEmpty() }
    val rt = item.rottenTomatoes.ifBlank { enriched?.rottenTomatoes.orEmpty() }
    val tmdb = item.tmdb.ifBlank { enriched?.tmdb.orEmpty() }
    val year = item.year.ifBlank { enriched?.year.orEmpty() }
    val runtimeMin = if (item.runtimeMin > 0) item.runtimeMin else (enriched?.runtimeMin ?: 0)
    val quality = item.qualityTag.ifBlank { enriched?.qualityTag.orEmpty() }

    Box(Modifier.fillMaxSize().background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.96f))) {
        if (item.heroImageUrl.isNotBlank()) {
            val heroCtx = LocalContext.current
            AsyncImage(
                model = remember(item.heroImageUrl, heroCtx) { ImageRequest.Builder(heroCtx).data(item.heroImageUrl).size(1280, 720).build() },
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    listOf(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.98f), M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.86f), M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.47f)),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.53f), Color.Transparent, M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.93f)),
                ),
            ),
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 56.dp, vertical = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left metadata & actions column
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val typeLabel = when {
                        item.isLive -> "LIVE TV"
                        item.isSeries -> if (isDe) "SERIE" else "SERIES"
                        else -> if (isDe) "FILM" else "MOVIE"
                    }
                    MetaPill(typeLabel, M3ExpressiveTokens.AccentPrimary, M3ExpressiveTokens.SurfaceBase)
                    item.providers.forEach { provider ->
                        val bg = when (provider) {
                            MediaProvider.JELLYFIN -> Color(0xCC6366F1)
                            MediaProvider.SEERR -> Color(0xCCF59E0B)
                            MediaProvider.IPTV -> Color(0xCC14B8A6)
                        }
                        MetaPill(provider.badge, bg, if (provider == MediaProvider.SEERR) M3ExpressiveTokens.SurfaceBase else Color.White)
                    }
                    if (quality.isNotBlank()) MetaPill(quality, Color.White.copy(alpha = 0.20f), FaserfDarkColors.Info)
                }

                Text(
                    item.title,
                    style = MaterialTheme.typography.displaySmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                // Year, runtime, genres, and ratings row
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (year.isNotBlank()) Text(year, color = FaserfDarkColors.Text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    if (runtimeMin > 0) Text("${runtimeMin} min", color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.5.sp)
                    if (item.genres.isNotEmpty()) {
                        Text(item.genres.take(3).joinToString(" · "), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (imdb.isNotBlank() || rt.isNotBlank() || tmdb.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (imdb.isNotBlank()) MetaPill("★ IMDb $imdb", Color(0x33F5C518), Color(0xFFFDE047))
                        if (rt.isNotBlank()) MetaPill("🍅 RT $rt", Color(0x33FB7185), Color(0xFFFDA4AF))
                        if (tmdb.isNotBlank()) MetaPill("TMDb $tmdb", M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f), FaserfDarkColors.Info)
                    }
                }

                if (item.overview.isNotBlank()) {
                    Text(
                        item.overview,
                        color = FaserfDarkColors.Text,
                        fontSize = 14.5.sp,
                        lineHeight = 21.sp,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (item.progress > 0.01f && item.progress < 1f) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (isDe) "Fortschritt ${(item.progress * 100).toInt()}%" else "Progress ${(item.progress * 100).toInt()}%",
                            color = FaserfDarkColors.Info,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Box(Modifier.fillMaxWidth(0.6f).height(4.dp).background(Color.White.copy(alpha = 0.22f), CircleShape)) {
                            Box(Modifier.fillMaxWidth(item.progress).fillMaxHeight().background(M3ExpressiveTokens.AccentPrimary, CircleShape))
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // Contextual action buttons
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.isLive) {
                        DetailActionButton(
                            label = if (isDe) "Live ansehen" else "Watch Live",
                            icon = Icons.Default.PlayArrow,
                            primary = true,
                            modifier = Modifier.focusRequester(primaryFocus),
                            onClick = onPlayNative,
                        )
                    } else if (item.isAvailableInJellyfin) {
                        DetailActionButton(
                            label = if (isDe) "In Cinema starten" else "Play in Cinema",
                            icon = Icons.Default.PlayArrow,
                            primary = true,
                            modifier = Modifier.focusRequester(primaryFocus),
                            onClick = onPlayPrimary,
                        )
                        DetailActionButton(
                            label = if (isDe) "Jellyfin öffnen" else "Open Jellyfin",
                            icon = Icons.Default.Movie,
                            onClick = onPlayExternal ?: onPlayJellyfin,
                        )
                        if (item.streamUrl.isNotBlank()) {
                            DetailActionButton(
                                label = if (isDe) "Native" else "Native",
                                icon = Icons.Default.Tv,
                                onClick = onPlayNative,
                            )
                        }
                    } else if (item.seerrId != null) {
                        val requested = item.seerrStatus == 2 || item.seerrStatus == 3
                        DetailActionButton(
                            label = when {
                                requested -> if (isDe) "Angefragt" else "Requested"
                                else -> if (isDe) "Auf Seerr anfragen" else "Request on Seerr"
                            },
                            icon = if (requested) Icons.Default.CheckCircle else Icons.Default.Add,
                            primary = !requested,
                            modifier = Modifier.focusRequester(primaryFocus),
                            onClick = onRequestSeerr,
                        )
                        DetailActionButton(
                            label = if (isDe) "In Cinema öffnen" else "Open Cinema",
                            icon = Icons.Default.Tv,
                            onClick = onPlayPrimary,
                        )
                    }
                    val bridge = UniversalHandoffBridgeHost.instance
                    if (onCastHandoff != null || bridge != null) {
                        DetailActionButton(
                            label = if (isDe) "Cast / Handoff" else "Cast / Handoff",
                            icon = Icons.Default.Cast,
                            onClick = {
                                if (onCastHandoff != null) {
                                    onCastHandoff()
                                } else {
                                    val payload = UniversalHandoffPayload(
                                        kind = if (item.isLive) HandoffContentKind.LIVE_TV else HandoffContentKind.CINEMA_VIDEO,
                                        title = item.title,
                                        subtitle = item.genres.take(2).joinToString(" · "),
                                        artworkUrl = item.posterUrl.ifBlank { item.heroImageUrl },
                                        streamUrl = item.streamUrl,
                                        contentType = if (item.isLive) "application/x-mpegURL" else "video/mp4",
                                        itemId = item.jellyfinItemId.ifBlank { item.id },
                                        durationMs = item.runtimeMin.toLong() * 60_000L,
                                        isPlaying = true,
                                    )
                                    bridge?.requestHandoff(payload, item.title)
                                }
                            },
                        )
                    }
                    DetailActionButton(
                        label = if (isDe) "Schließen" else "Close",
                        icon = Icons.Default.Close,
                        onClick = onDismiss,
                    )
                }

                if (requestStatusText.isNotBlank()) {
                    Text(requestStatusText, color = FaserfDarkColors.Info, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            // Right poster preview card
            if (item.posterUrl.isNotBlank() && !item.isLive) {
                val posterCtx = LocalContext.current
                AsyncImage(
                    model = remember(item.posterUrl, posterCtx) { ImageRequest.Builder(posterCtx).data(item.posterUrl).size(400, 600).build() },
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(210.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(18.dp)),
                )
            }
        }
    }
}

@Composable
private fun MetaPill(text: String, bg: Color, fg: Color) {
    Text(
        text,
        color = fg,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(bg, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
private fun DetailActionButton(
    label: String,
    icon: ImageVector,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Color.White else M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.40f),
            contentColor = if (primary) M3ExpressiveTokens.SurfaceBase else Color.White,
            focusedContainerColor = if (primary) M3ExpressiveTokens.AccentPrimary else Color.White,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
