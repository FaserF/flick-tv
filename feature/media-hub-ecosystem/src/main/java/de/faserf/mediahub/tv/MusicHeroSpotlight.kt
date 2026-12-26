package de.faserf.mediahub.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import de.faserf.common.MusicRecItem
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

internal fun resolveMusicSourceBadge(itemSource: String?, fallbackSource: String): Pair<String, Color> {
    val normalized = itemSource.orEmpty().ifBlank { fallbackSource }.lowercase()
    return when {
        normalized.contains("spotify") -> "SPOTIFY" to M3ExpressiveTokens.AccentPositive
        normalized.contains("youtube") || normalized.contains("ytm") || normalized.contains("yt_music") -> "YT MUSIC" to Color(0xFFEF4444)
        normalized.contains("soundcloud") -> "SOUNDCLOUD" to Color(0xFFF97316)
        normalized.contains("jellyfin") -> "JELLYFIN" to M3ExpressiveTokens.AccentTertiary
        normalized.contains("emby") -> "EMBY" to FaserfDarkColors.Ok
        normalized.contains("radio") -> "RADIO" to FaserfDarkColors.Warn
        normalized.contains("omniroute") || normalized == "ai" -> "OMNIROUTE AI" to Color(0xFFA78BFA)
        normalized.contains("media_hub") || normalized.contains("hub") -> "FOR YOU · AI DJ" to M3ExpressiveTokens.AccentPrimary
        else -> "FOR YOU · AI DJ" to M3ExpressiveTokens.AccentSecondary
    }
}

/**
 * Cinema-grade 142.dp dynamic AI Music Hero Spotlight matching Seerr / For You aesthetics.
 * Displays blurred/cropped album artwork backdrop, dark-glass scrim, source badge, mood pill,
 * 1-line "Why this fits" rationale, and 100% native CTAs (`Play Mix`, `Search in Hub`, `Generate Mood Mix`).
 */
@Composable
internal fun MusicHeroSpotlight(
    item: MusicRecItem?,
    activeMood: String,
    sourceLabel: String,
    statusNote: String = "",
    isGenerating: Boolean = false,
    onPlayMix: (MusicRecItem) -> Unit,
    onSearchNative: (MusicRecItem) -> Unit,
    onGenerateMoodMix: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (badgeText, accent) = resolveMusicSourceBadge(item?.source, sourceLabel)
    val title = item?.title?.takeIf { it.isNotBlank() } ?: "AI DJ Mix · $activeMood"
    val artistLine = buildString {
        if (!item?.artist.isNullOrBlank()) append(item?.artist)
        if (!item?.album.isNullOrBlank()) {
            if (isNotEmpty()) append(" · ")
            append(item?.album)
        }
        if (isEmpty()) append("Personalized soundtrack ready")
    }
    val reasonLine = item?.reason?.takeIf { it.isNotBlank() } ?: "Curated for your $activeMood session"
    val moodBadge = item?.mood?.takeIf { it.isNotBlank() } ?: activeMood

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(142.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.87f), M3ExpressiveTokens.SurfaceContainerHigh.copy(alpha = 0.80f))))
            .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(22.dp)),
    ) {
        if (!item?.artworkUrl.isNullOrBlank()) {
            val ctx = LocalContext.current
            val glassTier = LocalFaserfGlassTier.current
            val allowBlur = glassTier == FaserfGlassTier.ULTRA_LENS || glassTier == FaserfGlassTier.FROST_BLUR
            val req = remember(item?.artworkUrl, ctx) {
                ImageRequest.Builder(ctx)
                    .data(item?.artworkUrl)
                    .size(640, 240)
                    .crossfade(false)
                    .allowHardware(true)
                    .allowRgb565(true)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                alpha = if (allowBlur) 0.70f else 0.42f,
                modifier = if (allowBlur) Modifier.fillMaxSize().blur(12.dp) else Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.96f), M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.82f), M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.35f))),
            ),
        )
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        badgeText, color = M3ExpressiveTokens.SurfaceBase, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.background(accent, RoundedCornerShape(999.dp)).padding(horizontal = 9.dp, vertical = 2.dp),
                    )
                    if (moodBadge.isNotBlank()) {
                        Text(
                            moodBadge.uppercase(), color = FaserfDarkColors.Text, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier
                                .background(M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.33f), RoundedCornerShape(999.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    if (statusNote.isNotBlank()) {
                        Text(statusNote, color = FaserfDarkColors.Info, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(artistLine, color = FaserfDarkColors.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "Why this fits: $reasonLine",
                    color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.5.sp, fontStyle = FontStyle.Italic,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Column(Modifier.width(168.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HeroCtaButton("Play Mix", Icons.Default.PlayArrow, accent, M3ExpressiveTokens.SurfaceBase) {
                    if (item != null) onPlayMix(item) else onGenerateMoodMix()
                }
                HeroCtaButton("Search in Hub", Icons.Default.Search, M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.53f), Color.White) {
                    if (item != null) onSearchNative(item) else onGenerateMoodMix()
                }
                HeroCtaButton(
                    if (isGenerating) "Mixing…" else "Generate Mood Mix",
                    Icons.Default.AutoAwesome, M3ExpressiveTokens.SurfaceContainerHigh.copy(alpha = 0.53f), FaserfDarkColors.Text, onGenerateMoodMix,
                )
            }
        }
    }
}

@Composable
private fun HeroCtaButton(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(33.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor, contentColor = contentColor,
            focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)), shape = RoundedCornerShape(10.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(10.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
