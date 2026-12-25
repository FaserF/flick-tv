// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinemaproto.api.MediaBadges
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass

/** Shared adaptive palette backed by `FaserfColorTokens` / `FaserfTvTokens` (10-ft TV & M3 Expressive dark). */
object CinemaColors {
    val Bg: Color = FaserfDarkColors.Bg
    val SurfaceGlass: Color = FaserfDarkColors.Surface.copy(alpha = 0.84f)
    val SurfaceElevated: Color = FaserfDarkColors.Surface2
    val Accent: Color = FaserfEcoAccents.Jellyfin.accentTextDark
    val AccentSoft: Color = FaserfEcoAccents.Jellyfin.accent.copy(alpha = 0.22f)
    val BadgeHdr: Color = FaserfDarkColors.Warn
    val BadgeDv: Color = FaserfEcoAccents.Jellyfin.accent
    val TextPrimary: Color = FaserfDarkColors.Text
    val TextMuted: Color = FaserfDarkColors.TextMuted
    val BorderGlass: Color = FaserfDarkColors.Border
    val FocusBorderDp: Float = FaserfTvTokens.FocusBorderDp
    val FocusScale: Float = FaserfTvTokens.FocusScale
}

@Composable
fun CinemaPosterCard(
    item: MediaItem,
    modifier: Modifier = Modifier,
    badgeNote: String? = null,
    onClick: () -> Unit,
) {
    val progress = item.playedPercentage?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
        ?: if (item.runTimeMs != null && item.runTimeMs!! > 0L && item.playbackPositionMs > 0L) {
            (item.playbackPositionMs.toFloat() / item.runTimeMs!!.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
    val tvTier = rememberTvGraphicsCapabilityTier()
    Column(
        modifier = modifier
            .width(152.dp)
            .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(14.dp), baseFill = CinemaColors.SurfaceGlass)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)),
        ) {
            val ctx = LocalContext.current
            AsyncImage(
                model = CinemaImageSizing.imageRequest(ctx, item.primaryImageUrl, widthPx = 320, heightPx = 480),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(52.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, FaserfDarkColors.Overlay))),
            )
            val topBadge = badgeNote ?: item.badges.hdrLabel ?: if (item.badges.hasDolbyVision) "DV" else item.badges.resolutionLabel
            topBadge?.let { label ->
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = if (label.contains("DV", ignoreCase = true)) CinemaColors.BadgeDv else FaserfDarkColors.Surface2.copy(alpha = 0.88f),
                ) {
                    Text(label, color = FaserfDarkColors.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
            if (progress != null && progress > 0.01f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    color = CinemaColors.Accent,
                    trackColor = FaserfDarkColors.BorderStrong,
                )
            }
        }
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = item.seriesName?.takeIf { it.isNotBlank() } ?: item.name,
                color = CinemaColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = when {
                item.seriesName != null -> buildString {
                    item.parentIndexNumber?.let { append("S$it") }
                    item.indexNumber?.let { append("E$it ") }
                    append(item.name)
                }
                item.productionYear != null -> item.productionYear.toString()
                else -> item.type
            }
            Text(sub, color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun CinemaBadgeRow(badges: MediaBadges, modifier: Modifier = Modifier) {
    val chips = buildList {
        badges.resolutionLabel?.let(::add)
        badges.videoCodec?.let { add(it.uppercase()) }
        if (badges.hasDolbyVision) {
            add(badges.dolbyVisionProfile?.let { "DV P$it" } ?: "Dolby Vision")
        } else {
            badges.hdrLabel?.let(::add)
        }
        if (badges.hasAtmos) add("Atmos")
        if (badges.hasDtsX) add("DTS:X")
        badges.audioCodec?.let { if (!badges.hasAtmos && !badges.hasDtsX) add(it.uppercase()) }
        badges.audioChannelsLabel?.let(::add)
    }.distinct()
    if (chips.isEmpty()) return
    val tvTier = rememberTvGraphicsCapabilityTier()
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.take(6).forEach { badge ->
            val bg = when {
                badge.startsWith("DV") || badge.contains("Dolby") -> CinemaColors.BadgeDv.copy(alpha = 0.25f)
                badge.contains("HDR") -> CinemaColors.BadgeHdr.copy(alpha = 0.25f)
                else -> CinemaColors.SurfaceElevated
            }
            GlassSurface(tier = tvTier.toGlassTier(), shape = RoundedCornerShape(6.dp), fill = bg) {
                Text(badge, color = CinemaColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
            }
        }
    }
}

@Composable
fun CinemaShareLinkDialog(
    title: String,
    deepLinkUri: String,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text("Share $title", color = CinemaColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.cinema_deep_link_label), color = CinemaColors.TextMuted, fontSize = 12.sp)
                Surface(shape = RoundedCornerShape(10.dp), color = CinemaColors.Bg) {
                    Text(deepLinkUri, color = CinemaColors.Accent, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                }
                Text(stringResource(R.string.cinema_qr_resume_hint), color = CinemaColors.TextMuted, fontSize = 11.sp)
            }
        },
        confirmButton = {
            Button(onClick = { clipboard.setText(AnnotatedString(deepLinkUri)); onDismiss() }) { Text(stringResource(R.string.cinema_copy_link)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cinema_close)) } },
    )
}
