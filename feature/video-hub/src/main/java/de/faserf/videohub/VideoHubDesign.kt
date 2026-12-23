package de.faserf.videohub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Shared visual tokens for the Video Virtual App (10-ft `TV_TONAL_GLASS` and M3 Expressive phone).
 */
internal object VideoHubDesign {
    val AccentRed = Color(0xFFFF4D5A)
    val AccentBlue = Color(0xFF38BDF8)
    val AccentTeal = Color(0xFF2DD4BF)
    val AccentAmber = Color(0xFFF59E0B)
    val LiveBadge = Color(0xFFEF4444)

    val SurfaceBase = Color(0xFF040A16)
    val CardFill = Color(0x66111B2E)
    val CardBorder = Color(0x28FFFFFF)
    val PillFill = Color(0x4D0F172A)

    val CardRadius = 16.dp
    val PillRadius = 999.dp
    val TvCardWidth = 256.dp
    val TvCardHeight = 144.dp
    val HomeCardWidth = 228.dp
    val HomeCardHeight = 128.dp
    val PhoneCardHeight = 112.dp

    /** Formats a playback duration in seconds or milliseconds to `m:ss` or `h:mm:ss`. */
    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val totalSeconds = durationMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    /** Formats a tier priority badge string like `Tier 1`. */
    fun formatTierBadge(priorityRank: Int): String = "Tier ${priorityRank.coerceAtLeast(1)}"
}
