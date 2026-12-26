// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.theme.TvLayout
import coil.compose.AsyncImage
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SmartFeedCard

@Composable
internal fun AppCard(
    app: AppEntry,
    compact: Boolean,
    modifier: Modifier = Modifier,
    moving: Boolean = false,
    enabled: Boolean = true,
    tileWidth: Dp = TvLayout.appTileWidth(compact),
    focusedScale: Float = 1.06f,
    showFocusedLabel: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    var focused by remember { mutableStateOf(false) }
    val surfaceContent: @Composable BoxScope.() -> Unit = {
        val artwork = app.artwork
        if (artwork is android.graphics.drawable.BitmapDrawable && artwork.bitmap != null && !artwork.bitmap.isRecycled) {
            val imgBitmap = remember(app.packageName, artwork.bitmap) { artwork.bitmap.asImageBitmap() }
            androidx.compose.foundation.Image(
                bitmap = imgBitmap,
                contentDescription = app.name,
                contentScale = if (app.artworkIsBanner) ContentScale.Crop else ContentScale.Fit,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                modifier = if (app.artworkIsBanner) Modifier.fillMaxSize() else Modifier.size(44.dp).align(Alignment.Center),
            )
        } else if (artwork != null) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val iconReq = remember(app.packageName, artwork, app.artworkIsBanner, ctx) {
                coil.request.ImageRequest.Builder(ctx)
                    .data(artwork)
                    .memoryCacheKey("app_art:${app.packageName}:${app.artworkIsBanner}")
                    .size(if (app.artworkIsBanner) 360 else 112, if (app.artworkIsBanner) 202 else 112)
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
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    app.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        if (moving) Icon(Icons.Default.SwapHoriz, "Moving ${app.name}", Modifier.align(Alignment.BottomCenter).padding(6.dp))
    }

    val labelAlpha by animateFloatAsState(
        targetValue = if (showFocusedLabel && focused) 1f else 0f,
        animationSpec = tween(140),
        label = "appCardLabelAlpha",
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        TvFocusSurface(
            onClick = onClick,
            onLongClick = onLongClick,
            onFocusChanged = { focused = it },
            enabled = enabled,
            focusedScale = focusedScale,
            focusedBorderColor = Color.White,
            focusedBorderWidth = 2.5.dp,
            focusedGlowColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
            focusedGlowElevation = 14.dp,
            modifier = modifier.width(tileWidth).aspectRatio(16f / 9f),
            content = surfaceContent,
        )
        Box(modifier = Modifier.width(tileWidth).height(15.dp), contentAlignment = Alignment.Center) {
            if (labelAlpha > 0.01f) {
                Text(
                    app.name,
                    color = Color.White.copy(alpha = labelAlpha),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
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
        runCatching { Color(android.graphics.Color.parseColor(card.accentHex)) }.getOrDefault(M3ExpressiveTokens.AccentPrimary)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3ExpressiveTokens.GlassFill,
            focusedContainerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.53f),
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
                Text(card.badge, color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (card.qrUrl.isNotBlank()) {
                    Text(
                        "QR", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(accent.copy(alpha = 0.16f)).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(card.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
