// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import coil.compose.AsyncImage
import de.faserf.cinemaproto.api.MediaItem

/**
 * 10-foot D-Pad + touch focusable components for native Jellyfin, Collections & Seerr views.
 * Every card shows a crisp border + scale feedback on D-Pad focus and supports optional long-click.
 */
@Composable
fun CinemaTvPosterCard(
    item: MediaItem,
    modifier: Modifier = Modifier,
    width: Dp = 152.dp,
    badgeNote: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val progress = item.playedPercentage?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
        ?: if (item.runTimeMs != null && item.runTimeMs!! > 0L && item.playbackPositionMs > 0L) {
            (item.playbackPositionMs.toFloat() / item.runTimeMs!!.toFloat()).coerceIn(0f, 1f)
        } else 0f
    val topBadge = badgeNote ?: when {
        item.badges.hasDolbyVision -> "DV"
        item.badges.hdrLabel != null -> item.badges.hdrLabel
        else -> item.badges.resolutionLabel
    }
    val ratings = formatRatingBadges(item.communityRating, item.criticRating)
    val ratingText = ratings.community
    val criticText = ratings.critic

    val tileModifier = if (onLongClick != null) {
        modifier.width(width).dpadSelectHoldAndMenu(onShortPress = onClick, onHoldMenu = onLongClick)
    } else modifier.width(width)

    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = tileModifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = CinemaColors.SurfaceGlass,
            contentColor = CinemaColors.TextPrimary,
            focusedContainerColor = CinemaColors.SurfaceElevated,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, CinemaColors.BorderGlass), shape = RoundedCornerShape(14.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(14.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                AsyncImage(
                    model = remember(item.primaryImageUrl, ctx) {
                        CinemaImageSizing.imageRequest(ctx, item.primaryImageUrl, 320, 480)
                    },
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.scrim.copy(alpha = 0.85f)))),
                )
                if (!topBadge.isNullOrBlank()) {
                    Text(
                        text = topBadge,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (topBadge.contains("DV", true)) CinemaColors.BadgeDv else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.80f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (ratingText != null || criticText != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (ratingText != null) {
                            Text(
                                text = ratingText,
                                color = MaterialTheme.colorScheme.tertiary,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.76f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                        if (criticText != null) {
                            Text(
                                text = criticText,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.76f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (progress > 0.01f) {
                    Box(modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.27f))) {
                        Box(modifier = Modifier.fillMaxWidth(progress).fillMaxHeight().background(CinemaColors.Accent))
                    }
                }
            }
            Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                Text(
                    text = item.seriesName?.takeIf { it.isNotBlank() } ?: item.name,
                    color = CinemaColors.TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = buildList {
                    item.productionYear?.let { add(it.toString()) }
                    if (!item.seriesName.isNullOrBlank()) add(item.name)
                    else item.genres.firstOrNull()?.let { add(it) }
                }.joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(sub, color = CinemaColors.TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun CinemaTvActionChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) CinemaColors.Accent else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.33f),
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else CinemaColors.TextPrimary,
            focusedContainerColor = Color.White,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) CinemaColors.Accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f)), shape = CircleShape),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
fun CinemaTvButton(
    label: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) CinemaColors.Accent else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.40f),
            contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
