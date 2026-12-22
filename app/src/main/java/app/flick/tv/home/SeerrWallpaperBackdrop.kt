package app.flick.tv.home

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
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val req = remember(item.backdropUrl, context) {
        ImageRequest.Builder(context)
            .data(item.backdropUrl)
            .size(1280, 720)
            .crossfade(false)
            .allowHardware(true)
            .allowRgb565(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }
    Box(modifier = modifier.fillMaxSize()) {
        AsyncImage(
            model = req,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        M3ExpressiveTokens.ScrimTop,
                        M3ExpressiveTokens.ScrimMid,
                        M3ExpressiveTokens.ScrimBottom,
                    ),
                ),
            ),
        )
        if (!isPhone) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 48.dp, top = 76.dp, end = 48.dp)
                    .widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MetaChip("FOR ${item.recommendedFor.uppercase()}", M3ExpressiveTokens.AccentPrimary, Color(0xFF020617))
                    if (item.rating.isNotBlank()) MetaChip("★ ${item.rating}", Color(0xEEFBBF24), Color(0xFF020617))
                    if (item.year.isNotBlank()) MetaChip(item.year, M3ExpressiveTokens.GlassFillStrong, Color.White)
                    item.genres.take(2).forEach { g ->
                        MetaChip(g, M3ExpressiveTokens.GlassFill, Color(0xFFE2E8F0))
                    }
                }
                Text(
                    item.title,
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.overview.isNotBlank()) {
                    Text(
                        item.overview,
                        color = Color(0xD9E2E8F0),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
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
