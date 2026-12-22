package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.theme.TvLayout
import coil.compose.AsyncImage
import de.faserf.common.FaserfLogger
import de.faserf.common.SmartFeedCard

@Composable
internal fun AppCard(
    app: AppEntry,
    compact: Boolean,
    modifier: Modifier = Modifier,
    moving: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.width(TvLayout.appTileWidth(compact)).aspectRatio(16f / 9f),
    ) {
        if (app.artwork != null) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val iconReq = remember(app.packageName, app.artwork, app.artworkIsBanner, ctx) {
                coil.request.ImageRequest.Builder(ctx)
                    .data(app.artwork)
                    .size(if (app.artworkIsBanner) 288 else 96, if (app.artworkIsBanner) 162 else 96)
                    .crossfade(false)
                    .allowHardware(true)
                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = iconReq,
                contentDescription = app.name,
                contentScale = if (app.artworkIsBanner) ContentScale.Crop else ContentScale.Fit,
                modifier = if (app.artworkIsBanner) Modifier.fillMaxSize() else Modifier.size(44.dp).align(Alignment.Center),
            )
        } else {
            Text(
                app.name,
                modifier = Modifier.align(Alignment.Center).padding(12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (moving) Icon(Icons.Default.SwapHoriz, "Moving ${app.name}", Modifier.align(Alignment.BottomCenter).padding(6.dp))
    }
}

@Composable
internal fun ContinueCard(
    item: ContinueItem,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.size(216.dp, 122.dp),
    ) {
        val candidates = listOfNotNull(
            item.artwork?.takeIf { it.isNotBlank() },
            item.fallbackArtwork?.takeIf { it.isNotBlank() && it != item.artwork },
        )
        var attempt by remember(item.id, candidates) { mutableIntStateOf(0) }
        val activeUrl = candidates.getOrNull(attempt)
        if (activeUrl != null) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val cardReq = remember(activeUrl, context) {
                coil.request.ImageRequest.Builder(context)
                    .data(activeUrl)
                    .size(432, 244)
                    .allowHardware(true)
                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                    .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = cardReq,
                contentDescription = item.title,
                onError = { err ->
                    FaserfLogger.d("ContinueCard", "Artwork failed title='${item.title}' uri='$activeUrl': ${err.result.throwable.message}")
                    attempt++
                },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1E293B))),
                ),
            )
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.58f).background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6020617))),
            ),
        )
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.White,
                fontSize = 13.sp,
            )
            val meta = buildString {
                if (item.remainingMinutes > 0) append("${item.remainingMinutes} min left")
                else if (item.subtitle.isNotBlank()) append(item.subtitle)
            }
            if (meta.isNotBlank()) {
                Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFFCBD5E1), fontSize = 11.sp)
            }
            if (item.progress.isFinite() && item.progress > 0f && item.progress < 1f) {
                Box(
                    Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp)
                        .background(Color.White.copy(alpha = 0.24f), CircleShape),
                ) {
                    Box(
                        Modifier.fillMaxWidth(item.progress).fillMaxHeight()
                            .background(Color(0xFF38BDF8), CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SmartFeedCardTile(
    card: SmartFeedCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = remember(card.accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(Color(0xFF38BDF8))
    }
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x520F172A),
            focusedContainerColor = Color(0x881E293B),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.30f)), shape = RoundedCornerShape(18.dp)),
            focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(18.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = modifier.size(258.dp, 108.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                card.badge,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(card.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.subtitle, color = Color(0xFFCBD5E1), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
