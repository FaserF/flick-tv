// SPDX-License-Identifier: MIT
package de.faserf.streaminghub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
import coil.compose.AsyncImage
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.components.FaserfGlassSearchBar
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingTitle
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Adaptive TV D-Pad & Phone UI for Streaming Hub (Disney+, Prime Video, Netflix).
 */
@Composable
fun StreamingHubScreen(
    controller: StreamingHubController,
    isTv: Boolean,
    modifier: Modifier = Modifier,
    onTitleOpened: ((StreamingTitle) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()
    var queryDraft by remember { mutableStateOf(state.searchQuery) }
    var lastOpenedTitle by remember { mutableStateOf<StreamingTitle?>(null) }

    LaunchedEffect(controller) {
        if (state.allMerged.isEmpty()) controller.refresh()
    }

    LaunchedEffect(state.selectedService, state.searchQuery, lastOpenedTitle?.id) {
        val stateJson = JSONObject()
            .put("service", state.selectedService?.name.orEmpty())
            .put("query", state.searchQuery)
            .put("titleId", lastOpenedTitle?.id.orEmpty())
            .toString()
        UniversalHandoffBridgeHost.instance?.reportActiveContext(
            appId = "streaming_hub",
            title = lastOpenedTitle?.title ?: "Streaming Hub",
            stateJson = stateJson,
        )
    }

    val openTitle: (StreamingTitle) -> Unit = { title ->
        lastOpenedTitle = title
        controller.launchTitle(context, title, isTv = isTv)
        onTitleOpened?.invoke(title)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = if (isTv) 32.dp else 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.streaming_hub_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.streaming_hub_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        val bridge = UniversalHandoffBridgeHost.instance ?: return@IconButton
                        val active = lastOpenedTitle
                        val payload = if (active != null && (!active.webUrl.isNullOrBlank() || !active.deepLinkUri.isNullOrBlank())) {
                            UniversalHandoffPayload(
                                kind = if (!active.webUrl.isNullOrBlank()) HandoffContentKind.WEB_URL else HandoffContentKind.VIRTUAL_APP,
                                title = active.title,
                                subtitle = active.service.displayName,
                                artworkUrl = active.backdropUrl ?: active.posterUrl.orEmpty(),
                                webUrl = active.webUrl ?: active.deepLinkUri,
                                provider = active.service.name.lowercase(),
                                virtualAppId = "streaming_hub",
                                virtualAppRoute = "faserf-app://streaming",
                                virtualAppStateJson = JSONObject()
                                    .put("deepLinkUri", active.deepLinkUri.orEmpty())
                                    .put("webUrl", active.webUrl.orEmpty())
                                    .put("provider", active.service.name.lowercase())
                                    .put("service", state.selectedService?.name.orEmpty())
                                    .put("query", queryDraft)
                                    .toString(),
                            )
                        } else {
                            UniversalHandoffPayload(
                                kind = HandoffContentKind.VIRTUAL_APP,
                                title = "Streaming Hub",
                                provider = state.selectedService?.name?.lowercase(),
                                virtualAppId = "streaming_hub",
                                virtualAppRoute = "faserf-app://streaming",
                                virtualAppStateJson = JSONObject()
                                    .put("service", state.selectedService?.name.orEmpty())
                                    .put("query", queryDraft)
                                    .toString(),
                            )
                        }
                        bridge.requestHandoff(payload, payload.title)
                    }) {
                        Icon(Icons.Default.Cast, contentDescription = "Handoff", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { scope.launch { controller.refresh() } }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.streaming_hub_refresh), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        item {
            FaserfGlassChipRow(modifier = Modifier.fillMaxWidth()) {
                FaserfGlassChip(
                    label = stringResource(R.string.streaming_hub_all),
                    selected = state.selectedService == null,
                    onClick = { controller.selectService(null) },
                    accentColor = MaterialTheme.colorScheme.primary,
                )
                for (svc in StreamingService.entries) {
                    if (svc !in state.enabledServices) continue
                    FaserfGlassChip(
                        label = svc.displayName,
                        selected = state.selectedService == svc,
                        onClick = { controller.selectService(svc) },
                        accentColor = Color(svc.accentHex),
                    )
                }
            }
        }

        item {
            FaserfGlassSearchBar(
                query = queryDraft,
                onQueryChange = { next ->
                    queryDraft = next
                    if (next.isBlank()) controller.clearSearch()
                },
                onSubmit = {
                    if (queryDraft.isNotBlank()) scope.launch { controller.search(queryDraft) }
                },
                placeholder = stringResource(R.string.streaming_hub_search_placeholder),
                isLoading = state.isSearching,
                accentColor = MaterialTheme.colorScheme.primary,
            )
        }

        if (state.isLoading || state.isSearching) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.20f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.40f)),
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }
        }

        if (state.searchQuery.isNotBlank()) {
            item {
                StreamingShelfRow(
                    title = stringResource(R.string.streaming_hub_results_for, state.searchQuery),
                    items = state.searchResults,
                    isTv = isTv,
                    wideCards = false,
                    onClick = openTitle,
                )
            }
        }

        if (state.continueWatching.isNotEmpty()) {
            item {
                StreamingShelfRow(
                    title = stringResource(R.string.streaming_hub_continue_watching),
                    items = state.continueWatching,
                    isTv = isTv,
                    wideCards = true,
                    onClick = openTitle,
                )
            }
        }

        if (state.trending.isNotEmpty()) {
            item {
                StreamingShelfRow(
                    title = state.selectedService?.let { stringResource(R.string.streaming_hub_trending_on, it.displayName) }
                        ?: stringResource(R.string.streaming_hub_trending_all),
                    items = state.trending,
                    isTv = isTv,
                    wideCards = false,
                    onClick = openTitle,
                )
            }
        }

        if (!state.isLoading && state.continueWatching.isEmpty() && state.trending.isEmpty() && state.searchQuery.isBlank()) {
            item {
                FaserfEmptyStateCard(
                    title = stringResource(R.string.streaming_hub_empty_hint),
                    icon = Icons.Default.Refresh,
                    actionLabel = stringResource(R.string.streaming_hub_refresh),
                    onAction = { scope.launch { controller.refresh() } },
                    accentColor = MaterialTheme.colorScheme.primary,
                    compact = true,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun StreamingShelfRow(
    title: String,
    items: List<StreamingTitle>,
    isTv: Boolean,
    wideCards: Boolean,
    onClick: (StreamingTitle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.id }) { item ->
                if (isTv) {
                    TvStreamingCard(item = item, wide = wideCards, onClick = { onClick(item) })
                } else {
                    PhoneStreamingCard(item = item, wide = wideCards, onClick = { onClick(item) })
                }
            }
        }
    }
}

@Composable
private fun TvStreamingCard(
    item: StreamingTitle,
    wide: Boolean,
    onClick: () -> Unit,
) {
    val width = if (wide) 248.dp else 156.dp
    val height = if (wide) 140.dp else 232.dp
    TvSurface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = Modifier.width(width),
    ) {
        StreamingCardContent(item = item, height = height)
    }
}

@Composable
private fun PhoneStreamingCard(
    item: StreamingTitle,
    wide: Boolean,
    onClick: () -> Unit,
) {
    val width = if (wide) 228.dp else 136.dp
    val height = if (wide) 128.dp else 204.dp
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.width(width),
    ) {
        StreamingCardContent(item = item, height = height)
    }
}

@Composable
private fun StreamingCardContent(
    item: StreamingTitle,
    height: androidx.compose.ui.unit.Dp,
) {
    val accent = Color(item.service.accentHex)
    val imageUrl = item.backdropUrl?.takeIf { height <= 150.dp } ?: item.posterUrl ?: item.backdropUrl
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.55f to Color.Black.copy(alpha = 0.27f),
                        1.0f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.87f),
                    ),
                ),
        )
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = accent.copy(alpha = 0.88f),
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        ) {
            Text(
                text = item.service.displayName,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        item.rating?.takeIf { it > 0.0 }?.let { score ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.73f),
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            ) {
                Text(
                    text = "%.1f".format(score),
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
        ) {
            Text(
                text = item.title,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            item.progressRatio?.takeIf { it > 0.01f }?.let { ratio ->
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { ratio.coerceIn(0f, 1f) },
                    color = accent,
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.27f),
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}
