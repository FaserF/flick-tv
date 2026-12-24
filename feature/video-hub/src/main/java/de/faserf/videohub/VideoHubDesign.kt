// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.videoengine.SponsorCategory

/**
 * Shared visual tokens for the Video Virtual App (10-ft `TV_TONAL_GLASS` and M3 Expressive phone).
 */
internal object VideoHubDesign {
    val AccentRed = Color(0xFFFF4D5A)
    val AccentBrand = Color(0xFFFA233B)
    val AccentBlue = M3ExpressiveTokens.AccentPrimary
    val AccentTeal = M3ExpressiveTokens.AccentSecondary
    val AccentAmber = M3ExpressiveTokens.AccentWarning
    val AccentGreen = M3ExpressiveTokens.AccentPositive
    val AccentPurple = M3ExpressiveTokens.AccentTertiary
    val LiveBadge = Color(0xFFEF4444)

    val SurfaceBase = Color(0xFF040A16)
    val SurfaceElevated = Color(0xFF0E1729)
    val CardFill = Color(0x66111B2E)
    val CardBorder = M3ExpressiveTokens.GlassHairline
    val PillFill = Color(0x4D0F172A)

    val CardRadius = 16.dp
    val PillRadius = 999.dp
    val TvCardWidth = 256.dp
    val TvCardHeight = 144.dp
    val HomeCardWidth = 228.dp
    val HomeCardHeight = 128.dp
    val PhoneCardHeight = 112.dp

    /** Distinct timeline marker colors for all 9 SponsorBlock categories. */
    fun sponsorColor(category: SponsorCategory): Color = when (category) {
        SponsorCategory.SPONSOR -> Color(0xFF00D400)
        SponsorCategory.SELFPROMO -> Color(0xFFFFFF00)
        SponsorCategory.INTERACTION -> Color(0xFFCC00FF)
        SponsorCategory.INTRO -> Color(0xFF00FFFF)
        SponsorCategory.OUTRO -> Color(0xFF0202ED)
        SponsorCategory.PREVIEW -> Color(0xFF008FD6)
        SponsorCategory.MUSIC_OFFTOPIC -> Color(0xFFFF9900)
        SponsorCategory.FILLER -> Color(0xFF7300FF)
        SponsorCategory.POI_HIGHLIGHT -> Color(0xFFFF1684)
    }

    /** Formats a playback duration in milliseconds to `m:ss` or `h:mm:ss`. */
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

    /** Formats large integer counts compactly (e.g. `1.4K`, `2.3M`). */
    fun formatCompactCount(count: Long): String = when {
        count >= 1_000_000_000L -> "%.1fB".format(count / 1_000_000_000.0)
        count >= 1_000_000L -> "%.1fM".format(count / 1_000_000.0)
        count >= 1_000L -> "%.1fK".format(count / 1_000.0)
        count > 0L -> count.toString()
        else -> "0"
    }

    /** Formats a tier priority badge string like `Tier 1`. */
    fun formatTierBadge(priorityRank: Int): String = "Tier ${priorityRank.coerceAtLeast(1)}"
}
