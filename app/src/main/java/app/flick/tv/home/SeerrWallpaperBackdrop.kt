package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem

/**
 * Projectivy / Apple-TV cinematic full-bleed backdrop for Seerr recommendations
 * and focused Continue Watching items. Metadata stays inside the open top hero zone
 * (112..210.dp) and fades out smoothly when scrolling so it never collides with rows.
 */
@Composable
fun SeerrWallpaperBackdrop(
    item: SeerrWallpaperItem,
    isPhone: Boolean,
    isFocusedContinue: Boolean = false,
    showHeroMeta: Boolean = true,
    browseDirection: Int = 1,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val glassTier = de.faserf.designsystem.glass.LocalFaserfGlassTier.current
    val isOledZeroBlur = glassTier == de.faserf.designsystem.glass.FaserfGlassTier.OLED_ZERO_BLUR
    val metaAlpha by animateFloatAsState(if (showHeroMeta && !isPhone) 1f else 0f, tween(if (isOledZeroBlur) 0 else 180), label = "heroMetaAlpha")
    val shadow = remember { Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 2f), 10f) }
    val scrimColor = M3Theme.colorScheme.scrim
    val verticalScrim = remember(scrimColor) {
        Brush.verticalGradient(
            0.0f to scrimColor.copy(alpha = 0.69f),
            0.18f to scrimColor.copy(alpha = 0.13f),
            0.38f to scrimColor.copy(alpha = 0.16f),
            0.58f to scrimColor.copy(alpha = 0.83f),
            1.0f to scrimColor.copy(alpha = 0.98f),
        )
    }
    val horizontalScrim = remember(scrimColor) {
        Brush.horizontalGradient(
            0.0f to scrimColor.copy(alpha = 0.80f),
            0.45f to scrimColor.copy(alpha = 0.27f),
            1.0f to scrimColor.copy(alpha = 0.33f),
        )
    }
    val targetW = if (isPhone) 1280 else 960
    val targetH = if (isPhone) 720 else 540

    val transitionDuration = if (isOledZeroBlur) 0 else if (isPhone) 340 else 180
    val slideSign = if (browseDirection < 0) -1 else 1
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = item,
            transitionSpec = {
                if (isOledZeroBlur) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    (fadeIn(tween(transitionDuration)) + slideInHorizontally(tween(transitionDuration)) { slideSign * (it / 36) }) togetherWith
                        (fadeOut(tween(transitionDuration)) + slideOutHorizontally(tween(transitionDuration)) { -slideSign * (it / 36) })
                }
            },
            contentKey = { "${it.id}:${it.backdropUrl}" },
            label = "SeerrBackdropSlideCrossfade",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            val req = remember(current.backdropUrl, targetW, targetH, context) {
                ImageRequest.Builder(context)
                    .data(current.backdropUrl)
                    .size(targetW, targetH)
                    .crossfade(false)
                    .allowHardware(true)
                    .allowRgb565(true)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            Box(Modifier.fillMaxSize()) {
                AsyncImage(
                    model = req,
                    contentDescription = current.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Single-pass merged scrim (cuts TV GPU overdraw in half)
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        drawRect(brush = verticalScrim)
                        drawRect(brush = horizontalScrim)
                    },
                )
                if (!isPhone && current.title.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .graphicsLayer { alpha = metaAlpha }
                            .padding(start = 48.dp, top = 80.dp, end = 48.dp)
                            .widthIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MetaChip(
                                if (isFocusedContinue) "CONTINUE WATCHING" else "FOR ${current.recommendedFor.uppercase()}",
                                if (isFocusedContinue) M3Theme.colorScheme.primary.copy(alpha = 0.90f) else M3Theme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                                if (isFocusedContinue) M3Theme.colorScheme.onPrimary else M3Theme.colorScheme.inverseOnSurface,
                            )
                            if (current.rating.isNotBlank()) MetaChip("★ ${current.rating}", Color(0xEEF5C518), Color.Black)
                            if (current.year.isNotBlank()) MetaChip(current.year, M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.60f), M3Theme.colorScheme.onSurface)
                            current.genres.take(2).forEach { g ->
                                MetaChip(g, M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.47f), M3Theme.colorScheme.onSurface)
                            }
                        }
                        Text(
                            current.title,
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 22.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.SemiBold,
                                shadow = shadow,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (current.overview.isNotBlank()) {
                            Text(
                                current.overview,
                                style = TextStyle(
                                    color = Color.White.copy(alpha = 0.80f),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    shadow = shadow,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Standalone metadata overlay used alongside [app.flick.tv.wallpaper.SmoothBackdropLayer]
 * inside `LauncherBackdropHost` so text crossfades independently of the static outer scrim.
 */
@Composable
fun SeerrWallpaperMetadataOverlay(
    item: SeerrWallpaperItem,
    isFocusedContinue: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shadow = remember { Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 2f), 10f) }
    if (item.title.isBlank()) return
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 48.dp, top = 80.dp, end = 48.dp)
                .widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val isAmbient = item.source.equals("ambient", ignoreCase = true)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetaChip(
                    when {
                        isFocusedContinue -> "CONTINUE WATCHING"
                        isAmbient -> "4K AMBIENT"
                        else -> "FOR ${item.recommendedFor.uppercase()}"
                    },
                    when {
                        isFocusedContinue -> M3Theme.colorScheme.primary.copy(alpha = 0.90f)
                        isAmbient -> M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
                        else -> M3Theme.colorScheme.inverseSurface.copy(alpha = 0.85f)
                    },
                    when {
                        isFocusedContinue -> M3Theme.colorScheme.onPrimary
                        isAmbient -> M3Theme.colorScheme.onSurface
                        else -> M3Theme.colorScheme.inverseOnSurface
                    },
                )
                if (!isAmbient && item.rating.isNotBlank()) MetaChip("★ ${item.rating}", Color(0xEEF5C518), Color.Black)
                if (!isAmbient && item.year.isNotBlank()) MetaChip(item.year, M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.60f), M3Theme.colorScheme.onSurface)
                if (!isAmbient) {
                    item.genres.take(2).forEach { g ->
                        MetaChip(g, M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.47f), M3Theme.colorScheme.onSurface)
                    }
                }
            }
            Text(
                item.title,
                style = TextStyle(
                    color = Color.White,
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    shadow = shadow,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.overview.isNotBlank()) {
                Text(
                    item.overview,
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.80f),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        shadow = shadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MetaChip(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
            .background(bg)
            .border(0.5.dp, Color.White.copy(alpha = 0.19f), RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text, color = fg, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
