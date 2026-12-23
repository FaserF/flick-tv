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
    val context = androidx.compose.ui.platform.LocalContext.current
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.size(184.dp, 103.dp),
    ) {
        val candidates = listOfNotNull(
            item.artwork?.takeIf { it.isNotBlank() },
            item.fallbackArtwork?.takeIf { it.isNotBlank() && it != item.artwork },
        )
        var attempt by remember(item.id, candidates) { mutableIntStateOf(0) }
        val activeUrl = candidates.getOrNull(attempt)
        val appFallbackDrawable = remember(item.packageName, context) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationBanner(item.packageName) ?: pm.getApplicationIcon(item.packageName)
            }.getOrNull()
        }
        if (activeUrl != null) {
            val cardReq = remember(activeUrl, context) {
                coil.request.ImageRequest.Builder(context)
                    .data(activeUrl)
                    .size(392, 220)
                    .allowHardware(false)
                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                    .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = cardReq,
                contentDescription = item.title,
                onError = { err ->
                    FaserfLogger.w("ContinueCard", "Artwork failed title='${item.title}' uri='$activeUrl': ${err.result.throwable.message}")
                    attempt++
                },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val hashColor = remember(item.packageName, item.title) {
                val h = (item.packageName.hashCode() and 0x7FFFFFFF) % 4
                when (h) {
                    0 -> listOf(Color(0xFF0F2942), Color(0xFF1E3A5F))
                    1 -> listOf(Color(0xFF1F1D3A), Color(0xFF312E81))
                    2 -> listOf(Color(0xFF0F2F2F), Color(0xFF134E4A))
                    else -> listOf(Color(0xFF2B1B2E), Color(0xFF4C1D4B))
                }
            }
            Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(hashColor)),
                contentAlignment = Alignment.Center,
            ) {
                if (appFallbackDrawable != null) {
                    AsyncImage(
                        model = appFallbackDrawable,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alpha = 0.28f,
                        modifier = Modifier.size(56.dp).align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp),
                    )
                }
            }
        }
        val sourceLabel = remember(item.packageName) {
            app.flick.tv.apps.AndroidCatalogue.humanizePackageLabel(item.packageName)
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.64f).background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0xEC020617))),
            ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(7.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xA6020617))
                .border(0.5.dp, Color(0x40FFFFFF), RoundedCornerShape(999.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
            Text(sourceLabel, color = Color(0xFFF1F5F9), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
            val hasProgress = item.progress.isFinite() && item.progress > 0.01f && item.progress < 1f
            val pct = if (hasProgress) (item.progress * 100f).toInt().coerceIn(1, 99) else 0
            val meta = buildString {
                if (hasProgress) append("$pct%")
                if (item.remainingMinutes > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${item.remainingMinutes} min left")
                }
                if (isEmpty() && item.subtitle.isNotBlank()) append(item.subtitle)
                if (isEmpty()) append("Up next")
            }
            Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (hasProgress) Color(0xFF7DD3FC) else Color(0xFFCBD5E1), fontSize = 10.5.sp)
            if (hasProgress) {
                Box(
                    Modifier.padding(top = 3.dp).fillMaxWidth().height(3.dp)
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
    enabled: Boolean = true,
) {
    val accent = remember(card.accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(Color(0xFF38BDF8))
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x520F172A),
            focusedContainerColor = Color(0x881E293B),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.30f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = modifier.size(236.dp, 82.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    card.badge,
                    color = accent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                if (card.qrUrl.isNotBlank()) {
                    Text(
                        "QR",
                        color = accent,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(card.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.subtitle, color = Color(0xFFCBD5E1), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
