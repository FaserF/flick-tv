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
    val shadow = remember { Shadow(Color(0xD9000000), Offset(0f, 2f), 10f) }
    val verticalScrim = remember {
        Brush.verticalGradient(
            0.0f to Color(0xB0020617),
            0.18f to Color(0x22020617),
            0.38f to Color(0x28020617),
            0.58f to Color(0xD4020617),
            1.0f to Color(0xFA020617),
        )
    }
    val horizontalScrim = remember {
        Brush.horizontalGradient(
            0.0f to Color(0xCC020617),
            0.45f to Color(0x44020617),
            1.0f to Color(0x55020617),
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
                            .padding(start = 48.dp, top = 112.dp, end = 48.dp)
                            .widthIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MetaChip(
                                if (isFocusedContinue) "CONTINUE WATCHING" else "FOR ${current.recommendedFor.uppercase()}",
                                if (isFocusedContinue) Color(0xE638BDF8) else Color(0xD9F8FAFC),
                                Color(0xFF020617),
                            )
                            if (current.rating.isNotBlank()) MetaChip("★ ${current.rating}", Color(0xEEF5C518), Color(0xFF020617))
                            if (current.year.isNotBlank()) MetaChip(current.year, Color(0x990B1221), Color.White)
                            current.genres.take(2).forEach { g ->
                                MetaChip(g, Color(0x770B1221), Color(0xFFE2E8F0))
                            }
                        }
                        Text(
                            current.title,
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 24.sp,
                                lineHeight = 28.sp,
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
                                    color = Color(0xCCE2E8F0),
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
    val shadow = remember { Shadow(Color(0xD9000000), Offset(0f, 2f), 10f) }
    if (item.title.isBlank()) return
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 48.dp, top = 112.dp, end = 48.dp)
                .widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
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
                        isFocusedContinue -> Color(0xE638BDF8)
                        isAmbient -> Color(0xB80F172A)
                        else -> Color(0xD9F8FAFC)
                    },
                    if (isAmbient) Color(0xFFE2E8F0) else Color(0xFF020617),
                )
                if (!isAmbient && item.rating.isNotBlank()) MetaChip("★ ${item.rating}", Color(0xEEF5C518), Color(0xFF020617))
                if (!isAmbient && item.year.isNotBlank()) MetaChip(item.year, Color(0x990B1221), Color.White)
                if (!isAmbient) {
                    item.genres.take(2).forEach { g ->
                        MetaChip(g, Color(0x770B1221), Color(0xFFE2E8F0))
                    }
                }
            }
            Text(
                item.title,
                style = TextStyle(
                    color = Color.White,
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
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
                        color = Color(0xCCE2E8F0),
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
            .border(0.5.dp, Color(0x30FFFFFF), RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text, color = fg, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
