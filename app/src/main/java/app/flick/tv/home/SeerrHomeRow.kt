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
import androidx.compose.ui.unit.Dp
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
import de.faserf.common.SeerrWallpaperItem
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.mediahub.seerrStatusLabel
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Compact Seerr Trending rail for Home ("For you") matching Projectivy active-row focus styling.
 * Clicking any card opens the shared Google TV-style MediaDetailOverlay.
 */
@Composable
internal fun SeerrHomeRow(
    items: List<SeerrDiscoverItem>,
    scrollState: LazyListState,
    startPad: Dp,
    enabled: Boolean,
    cardWidth: Dp = 184.dp,
    focusedScale: Float = 1.06f,
    itemModifier: (Int, SeerrDiscoverItem) -> Modifier,
    onFocused: (SeerrWallpaperItem) -> Unit,
    onClick: (SeerrDiscoverItem) -> Unit,
    onDismiss: ((SeerrDiscoverItem) -> Unit)? = null,
) {
    LazyRow(
        state = scrollState,
        modifier = Modifier.fillMaxWidth().horizontalFadingEdges(scrollState, startFade = 56.dp, endFade = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 6.dp, bottom = 10.dp),
    ) {
        itemsIndexed(
            items,
            key = { _, it -> "seerr_home_${it.mediaType}_${it.id}" },
            contentType = { _, _ -> "seerr_home_card" },
        ) { index, item ->
            SeerrHomeCard(
                item = item,
                enabled = enabled,
                cardWidth = cardWidth,
                focusedScale = focusedScale,
                modifier = itemModifier(index, item),
                onFocused = {
                    val img = item.backdropUrl.ifBlank { item.posterUrl }
                    if (img.startsWith("http")) {
                        onFocused(
                            SeerrWallpaperItem(
                                id = "seerr_${item.id}",
                                title = item.title,
                                year = item.year,
                                rating = item.rating,
                                genres = listOf("SEERR", seerrStatusLabel(item.status)),
                                overview = item.overview,
                                backdropUrl = img,
                                recommendedFor = "TRENDING",
                                mediaType = item.mediaType,
                            ),
                        )
                    }
                },
                onClick = { onClick(item) },
                onDismiss = onDismiss?.let { cb -> { cb(item) } },
            )
        }
    }
}

@Composable
private fun SeerrHomeCard(
    item: SeerrDiscoverItem,
    enabled: Boolean,
    cardWidth: Dp,
    focusedScale: Float,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val imageUrl = item.backdropUrl.ifBlank { item.posterUrl }
    val req = remember(imageUrl, context) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(392, 220)
            .crossfade(false)
            .allowHardware(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }
    val statusColor = when (item.status) {
        5 -> M3ExpressiveTokens.AccentPositive
        2, 3 -> M3ExpressiveTokens.AccentWarning
        else -> FaserfDarkColors.Warn
    }
    TvFocusSurface(
        onClick = onClick,
        enabled = enabled,
        focusedScale = focusedScale,
        focusedBorderColor = Color.White,
        focusedBorderWidth = 2.5.dp,
        focusedGlowColor = FaserfDarkColors.Warn.copy(alpha = 0.40f),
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
            Text(
                "SEERR",
                color = M3ExpressiveTokens.SurfaceBase,
                fontSize = 7.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(FaserfDarkColors.Warn).padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Text(
                seerrStatusLabel(item.status),
                color = if (item.status == 5) Color(0xFF022C22) else M3ExpressiveTokens.SurfaceBase,
                fontSize = 7.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(statusColor).padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        if (item.rating.isNotBlank() || item.year.isNotBlank()) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(M3Theme.colorScheme.surfaceContainerLowest.copy(alpha = 0.76f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.rating.isNotBlank()) Text("★ ${item.rating}", color = Color(0xFFF5C518), fontSize = 7.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (item.year.isNotBlank()) Text(item.year, color = M3Theme.colorScheme.onSurface, fontSize = 7.5.sp, maxLines = 1)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (item.mediaType.equals("tv", true)) "Series" else "Movie", maxLines = 1, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 9.5.sp)
                Text(
                    androidx.compose.ui.res.stringResource(app.flick.tv.R.string.evening_seerr_hint),
                    maxLines = 1,
                    color = FaserfDarkColors.Warn.copy(alpha = 0.65f),
                    fontSize = 7.2.sp,
                )
            }
        }
        if (onDismiss != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 26.dp, end = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.60f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp)),
            ) {
                Text(
                    "✕",
                    color = M3Theme.colorScheme.onSurface,
                    fontSize = 8.sp,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}
