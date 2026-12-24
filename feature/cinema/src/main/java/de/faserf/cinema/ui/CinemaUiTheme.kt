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

/** Shared adaptive palette matching `TV_TONAL_GLASS` on TV and `M3 Expressive` dark surfaces on phone. */
object CinemaColors {
    val Bg = Color(0xFF0A0D14)
    val SurfaceGlass = Color(0xCC161B26)
    val SurfaceElevated = Color(0xFF1E2534)
    val Accent = Color(0xFF7CB7FF)
    val AccentSoft = Color(0x337CB7FF)
    val BadgeHdr = Color(0xFFF5B041)
    val BadgeDv = Color(0xFFBB86FC)
    val TextPrimary = Color(0xFFF2F5FA)
    val TextMuted = Color(0xFF9AA5B8)
    val BorderGlass = Color(0x33FFFFFF)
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
    Column(
        modifier = modifier
            .width(152.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(CinemaColors.SurfaceGlass)
            .border(1.dp, CinemaColors.BorderGlass, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            val ctx = LocalContext.current
            AsyncImage(
                model = CinemaImageSizing.imageRequest(ctx, item.primaryImageUrl, widthPx = 320, heightPx = 480),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(52.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC0A0D14)))),
            )
            val topBadge = badgeNote ?: item.badges.hdrLabel ?: if (item.badges.hasDolbyVision) "DV" else item.badges.resolutionLabel
            topBadge?.let { label ->
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = if (label.contains("DV", ignoreCase = true)) CinemaColors.BadgeDv else Color(0xCC111622),
                ) {
                    Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
            if (progress != null && progress > 0.01f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    color = CinemaColors.Accent,
                    trackColor = Color(0x55FFFFFF),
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
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.take(6).forEach { badge ->
            val bg = when {
                badge.startsWith("DV") || badge.contains("Dolby") -> CinemaColors.BadgeDv.copy(alpha = 0.25f)
                badge.contains("HDR") -> CinemaColors.BadgeHdr.copy(alpha = 0.25f)
                else -> CinemaColors.SurfaceElevated
            }
            Surface(shape = RoundedCornerShape(6.dp), color = bg) {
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
