package app.flick.tv.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem

/**
 * On-device IMDb/TMDB-style personalized recommendation wallpaper backdrop.
 * Keeps metadata cleanly inside the top open wallpaper safe zone (matching Projectivy spacing)
 * so Home rows never collide with the artwork title, rating, or tagline.
 */
@Composable
fun SeerrWallpaperBackdrop(
    item: SeerrWallpaperItem,
    isPhone: Boolean,
    isFocusedContinue: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Box(modifier = modifier.fillMaxSize()) {
        Crossfade(
            targetState = item,
            animationSpec = tween(550),
            label = "SeerrBackdropCrossfade",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            val req = remember(current.backdropUrl, context) {
                ImageRequest.Builder(context)
                    .data(current.backdropUrl)
                    .size(1280, 720)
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
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0x99020617),
                                Color(0x66020617),
                                Color(0xDD020617),
                                Color(0xF5020617),
                            ),
                        ),
                    ),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            listOf(Color(0xB8020617), Color(0x33020617), Color(0x66020617)),
                        ),
                    ),
                )
                if (!isPhone && current.title.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 48.dp, top = 74.dp, end = 48.dp)
                            .widthIn(max = 520.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MetaChip(
                                if (isFocusedContinue) "CONTINUE WATCHING" else "FOR ${current.recommendedFor.uppercase()}",
                                if (isFocusedContinue) Color(0xE638BDF8) else M3ExpressiveTokens.AccentPrimary,
                                Color(0xFF020617),
                            )
                            if (current.rating.isNotBlank()) MetaChip("★ ${current.rating}", Color(0xEEF5C518), Color(0xFF020617))
                            if (current.year.isNotBlank()) MetaChip(current.year, M3ExpressiveTokens.GlassFillStrong, Color.White)
                            current.genres.take(2).forEach { g ->
                                MetaChip(g, M3ExpressiveTokens.GlassFill, Color(0xFFE2E8F0))
                            }
                        }
                        Text(
                            current.title,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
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
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(text, color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
