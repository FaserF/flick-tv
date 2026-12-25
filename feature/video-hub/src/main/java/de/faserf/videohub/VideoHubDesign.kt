// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.videoengine.SponsorCategory

/**
 * Shared visual tokens for the Video Virtual App (10-ft TV & M3 Expressive phone),
 * backed by `FaserfColorTokens` and `FaserfTvTokens`.
 */
internal object VideoHubDesign {
    val AccentRed: Color = FaserfDarkColors.Err
    val AccentBrand: Color = FaserfEcoAccents.Switchcraft.accent
    val AccentBlue: Color = FaserfEcoAccents.App.accentTextDark
    val AccentTeal: Color = FaserfEcoAccents.Infra.accentTextDark
    val AccentAmber: Color = FaserfDarkColors.Warn
    val AccentGreen: Color = FaserfDarkColors.Ok
    val AccentPurple: Color = FaserfEcoAccents.Jellyfin.accentTextDark
    val LiveBadge: Color = FaserfDarkColors.Err

    val SurfaceBase: Color = FaserfDarkColors.Bg
    val SurfaceElevated: Color = FaserfDarkColors.Surface2
    val CardFill: Color = FaserfDarkColors.Surface.copy(alpha = 0.72f)
    val CardBorder: Color = FaserfDarkColors.Border
    val PillFill: Color = FaserfDarkColors.Surface3.copy(alpha = 0.65f)
    val TextPrimary: Color = FaserfDarkColors.Text
    val TextMuted: Color = FaserfDarkColors.TextMuted
    val FocusBorderDp: Float = FaserfTvTokens.FocusBorderDp
    val FocusScale: Float = FaserfTvTokens.FocusScale

    val CardRadius = 16.dp
    val PillRadius = 999.dp
    val TvCardWidth = 256.dp
    val TvCardHeight = 144.dp
    val HomeCardWidth = 228.dp
    val HomeCardHeight = 128.dp
    val PhoneCardHeight = 112.dp

    /** Distinct timeline marker colors for all 9 SponsorBlock categories. */
    fun sponsorColor(category: SponsorCategory): Color = when (category) {
        SponsorCategory.SPONSOR -> FaserfDarkColors.Ok
        SponsorCategory.SELFPROMO -> FaserfDarkColors.Warn
        SponsorCategory.INTERACTION -> FaserfEcoAccents.Jellyfin.accent
        SponsorCategory.INTRO -> FaserfEcoAccents.Infra.accentTextDark
        SponsorCategory.OUTRO -> FaserfEcoAccents.App.accent
        SponsorCategory.PREVIEW -> FaserfDarkColors.Info
        SponsorCategory.MUSIC_OFFTOPIC -> FaserfEcoAccents.Switchcraft.accentTextDark
        SponsorCategory.FILLER -> FaserfEcoAccents.Jellyfin.accentTextDark
        SponsorCategory.POI_HIGHLIGHT -> FaserfDarkColors.Err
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
