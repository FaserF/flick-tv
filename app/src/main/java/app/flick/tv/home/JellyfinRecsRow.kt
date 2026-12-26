package app.flick.tv.home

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Text
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.theme.TvLayout
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Personalized Jellyfin Recommendation Rail (40% Latest + 60% Taste-Matched Back-Catalog).
 * Placed directly beneath Continue Watching; opens native Cinema playback or configured client.
 */
@Composable
internal fun JellyfinRecsRow(
    items: List<JellyfinRecItem>,
    scrollState: LazyListState,
    startPad: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    cardWidth: androidx.compose.ui.unit.Dp = 184.dp,
    focusedScale: Float = 1.06f,
    itemModifier: (Int, JellyfinRecItem) -> Modifier,
    onFocused: (SeerrWallpaperItem) -> Unit,
    onClick: (JellyfinRecItem) -> Unit,
) {
    LazyRow(
        state = scrollState,
        modifier = Modifier.fillMaxWidth().horizontalFadingEdges(scrollState, startFade = 56.dp, endFade = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 6.dp, bottom = 10.dp),
    ) {
        itemsIndexed(
            items,
            key = { _, it -> "jf_rec_${it.id}" },
            contentType = { _, _ -> "jf_rec_card" },
        ) { index, rec ->
            JellyfinRecCard(
                item = rec,
                enabled = enabled,
                cardWidth = cardWidth,
                focusedScale = focusedScale,
                modifier = itemModifier(index, rec),
                onFocused = {
                    if (rec.backdropUrl.startsWith("http")) {
                        onFocused(
                            SeerrWallpaperItem(
                                id = "jf_${rec.id}",
                                title = rec.title,
                                year = rec.year,
                                rating = rec.imdb,
                                genres = listOfNotNull(
                                    rec.rottenTomatoes.takeIf { it.isNotBlank() }?.let { "🍅 $it" },
                                    rec.qualityTag.takeIf { it.isNotBlank() },
                                    rec.reasonTag.takeIf { it.isNotBlank() },
                                ),
                                overview = rec.subtitle,
                                backdropUrl = rec.backdropUrl,
                                recommendedFor = "YOU",
                                mediaType = rec.mediaType,
                            ),
                        )
                    }
                },
                onClick = { onClick(rec) },
            )
        }
    }
}

@Composable
private fun JellyfinRecCard(
    item: JellyfinRecItem,
    enabled: Boolean,
    cardWidth: androidx.compose.ui.unit.Dp = 184.dp,
    focusedScale: Float = 1.06f,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val req = remember(item.backdropUrl, context) {
        ImageRequest.Builder(context)
            .data(item.backdropUrl)
            .size(392, 220)
            .crossfade(false)
            .allowHardware(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }
    TvFocusSurface(
        onClick = onClick,
        enabled = enabled,
        focusedScale = focusedScale,
        focusedBorderColor = Color.White,
        focusedBorderWidth = 2.5.dp,
        focusedGlowColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
        focusedGlowElevation = 14.dp,
        modifier = modifier
            .width(cardWidth)
            .aspectRatio(16f / 9f)
            .onFocusChanged { if (it.isFocused) onFocused() },
    ) {
        AsyncImage(
            model = req,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.62f).background(
                Brush.verticalGradient(listOf(Color.Transparent, M3Theme.colorScheme.scrim.copy(alpha = 0.92f))),
            ),
        )
        Row(
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.newRegularEpisodeCount > 0 || item.hasNewEpisodesWithin30d) {
                val badgeText = if (item.newRegularEpisodeCount > 0) {
                    androidx.compose.ui.res.stringResource(app.flick.tv.R.string.evening_badge_new_ep, item.newRegularEpisodeCount)
                } else {
                    androidx.compose.ui.res.stringResource(app.flick.tv.R.string.evening_badge_new_single)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(M3ExpressiveTokens.AccentPositive.copy(alpha = 0.93f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(badgeText, color = Color(0xFF022C22), fontSize = 7.2.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
            val matchLabel = when {
                item.reasonTag.isNotBlank() -> item.reasonTag
                item.score >= 0.5 -> "${(item.score * 100).toInt().coerceIn(50, 99)}% MATCH"
                item.isNew -> "NEW"
                else -> "FOR YOU"
            }
            val isNewPill = item.isNew && item.newRegularEpisodeCount <= 0
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isNewPill) M3ExpressiveTokens.AccentPositive.copy(alpha = 0.87f) else M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.72f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    matchLabel,
                    color = if (isNewPill) Color(0xFF022C22) else M3Theme.colorScheme.onSurface,
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(M3Theme.colorScheme.tertiary.copy(alpha = 0.76f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text("CINEMA", color = M3Theme.colorScheme.onTertiary, fontSize = 6.8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        if (item.imdb.isNotBlank() || item.rottenTomatoes.isNotBlank() || item.year.isNotBlank() || item.qualityTag.isNotBlank()) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.76f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (item.imdb.isNotBlank()) Text("★ ${item.imdb}", color = Color(0xFFF5C518), fontSize = 7.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (item.rottenTomatoes.isNotBlank()) Text("🍅 ${item.rottenTomatoes}", color = M3ExpressiveTokens.AccentDanger, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (item.year.isNotBlank()) Text(item.year, color = M3Theme.colorScheme.onSurface, fontSize = 7.5.sp, maxLines = 1)
                if (item.qualityTag.isNotBlank()) Text(item.qualityTag, color = FaserfDarkColors.Info, fontSize = 7.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(item.genres.take(2).joinToString(" · ").ifBlank { item.mediaType }, maxLines = 1, overflow = TextOverflow.Ellipsis, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 9.5.sp)
        }
    }
}
