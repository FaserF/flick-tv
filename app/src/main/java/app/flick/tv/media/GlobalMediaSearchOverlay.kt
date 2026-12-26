// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.EcosystemDeepLinkRouter
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.apps.AppEntry
import app.flick.tv.ui.components.TvSearchField
import coil.compose.AsyncImage
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors
import kotlinx.coroutines.delay

/**
 * Cross-provider media search pane used inside [UnifiedMediaVirtualAppScreen]
 * and directly from the TV Header Search button / `KEYCODE_SEARCH`.
 */
@Composable
fun GlobalMediaSearchOverlay(
    ecosystem: FaserfEcosystemHost,
    installedApps: List<AppEntry> = emptyList(),
    initialQuery: String = "",
    onOpenCinemaItem: (itemId: String, serverId: String) -> Unit = { id, srv ->
        ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = id, serverId = srv.ifBlank { null }))
    },
    onOpenVideoId: (videoId: String) -> Unit = { vid ->
        ecosystem.openVideoOrBridge(vid)
    },
    onOpenMusicQuery: (query: String) -> Unit = { _ ->
        ecosystem.openOverlay(EcosystemOverlay.Music)
    },
    onLaunchAppPackage: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var activeFilter by remember { mutableStateOf<GlobalMediaProvider?>(null) }
    var result by remember { mutableStateOf(GlobalMediaSearchResult()) }
    var isSearching by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val firstChipFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { searchFocus.requestFocus() }
    }

    LaunchedEffect(query, activeFilter) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            result = GlobalMediaSearchResult(query = trimmed)
            isSearching = false
            return@LaunchedEffect
        }
        delay(240L)
        isSearching = true
        try {
            result = GlobalMediaSearchOrchestrator.searchAll(
                query = trimmed,
                ecosystem = ecosystem,
                installedApps = installedApps,
                providerFilter = activeFilter,
            )
        } finally {
            isSearching = false
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TvSearchField(
            query = query,
            onQueryChange = { query = it },
            placeholder = "Search Cinema, YouTube, Music, Streaming, Live TV & Apps…",
            focusRequester = searchFocus,
            onSubmit = { runCatching { firstChipFocus.requestFocus() } },
            onMoveDown = { runCatching { firstChipFocus.requestFocus() } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlobalFilterChip(
                label = "All",
                selected = activeFilter == null,
                onClick = { activeFilter = null },
                modifier = Modifier.focusRequester(firstChipFocus),
            )
            GlobalMediaProvider.entries.forEach { provider ->
                val count = result.countsByProvider[provider] ?: 0
                val label = if (count > 0) "${provider.label} ($count)" else provider.label
                GlobalFilterChip(
                    label = label,
                    selected = activeFilter == provider,
                    onClick = { activeFilter = if (activeFilter == provider) null else provider },
                )
            }
        }

        when {
            isSearching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = FaserfDarkColors.Info)
            }
            query.trim().length < 2 -> Text(
                "Type at least 2 characters to search across all connected providers.",
                color = FaserfDarkColors.TextMuted,
                fontSize = 13.sp,
            )
            result.isEmpty -> Text(
                "No results across Cinema, Video, Music, Streaming, or Apps for \"${query.trim()}\".",
                color = FaserfDarkColors.TextMuted,
                fontSize = 13.sp,
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(result.hits, key = { "${it.provider.name}_${it.id}_${it.title}" }) { hit ->
                    GlobalSearchHitRow(
                        hit = hit,
                        onClick = {
                            when (hit.provider) {
                                GlobalMediaProvider.CINEMA, GlobalMediaProvider.LIVE_TV ->
                                    onOpenCinemaItem(hit.id, hit.serverId)
                                GlobalMediaProvider.VIDEO ->
                                    onOpenVideoId(hit.id)
                                GlobalMediaProvider.MUSIC ->
                                    onOpenMusicQuery(hit.title)
                                GlobalMediaProvider.APP -> {
                                    if (onLaunchAppPackage != null && hit.packageName.isNotBlank()) {
                                        onLaunchAppPackage(hit.packageName)
                                    } else {
                                        ecosystem.interceptLaunch(hit.packageName)
                                    }
                                }
                                GlobalMediaProvider.SEERR, GlobalMediaProvider.STREAMING -> {
                                    val uri = hit.deepLinkUri.takeIf { it.isNotBlank() }?.let(Uri::parse)
                                    if (uri != null) {
                                        EcosystemDeepLinkRouter.dispatch(context, uri, ecosystem, standalone = false)
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun GlobalSearchHitRow(hit: GlobalMediaSearchHit, onClick: () -> Unit) {
    val icon = when (hit.provider) {
        GlobalMediaProvider.CINEMA -> Icons.Rounded.Movie
        GlobalMediaProvider.SEERR -> Icons.Rounded.Explore
        GlobalMediaProvider.VIDEO -> Icons.Rounded.PlayCircle
        GlobalMediaProvider.MUSIC -> Icons.Rounded.MusicNote
        GlobalMediaProvider.STREAMING -> Icons.Rounded.Subscriptions
        GlobalMediaProvider.LIVE_TV -> Icons.Rounded.LiveTv
        GlobalMediaProvider.APP -> Icons.Rounded.Apps
    }
    val shape = RoundedCornerShape(14.dp)
    TvSurface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = FaserfDarkColors.Surface2,
            contentColor = FaserfDarkColors.Text,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF070C18),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, M3ExpressiveTokens.AccentPrimary), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(FaserfDarkColors.Surface3),
                contentAlignment = Alignment.Center,
            ) {
                if (!hit.imageUrl.isNullOrBlank()) {
                    AsyncImage(model = hit.imageUrl, contentDescription = hit.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(icon, contentDescription = null, tint = FaserfDarkColors.Info, modifier = Modifier.size(22.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(hit.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hit.subtitle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                hit.provider.label,
                color = FaserfDarkColors.Info,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun GlobalFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    TvSurface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) M3ExpressiveTokens.AccentPrimary else Color(0x26FFFFFF),
            contentColor = if (selected) Color(0xFF070C18) else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF070C18),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}
