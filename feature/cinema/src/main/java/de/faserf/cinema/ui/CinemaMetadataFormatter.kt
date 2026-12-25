// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import java.util.Locale

private val YEAR_PREFIX_REGEX = Regex("""^(\d{4})\b""")

/**
 * Uniformly resolves a media item's display year from [productionYear] with
 * fallback to the leading 4-digit year of ISO [premiereDate] (`YYYY-MM-DD...`).
 */
fun resolveDisplayYear(productionYear: Int?, premiereDate: String?): Int? {
    if (productionYear != null && productionYear in 1900..2100) return productionYear
    val parsed = premiereDate?.trim()?.let { YEAR_PREFIX_REGEX.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
    return parsed?.takeIf { it in 1900..2100 }
}

/** Formats IMDb/TMDb community rating (`★ 7.8`) and Rotten Tomatoes critic rating (`🍅 85%`). */
data class RatingBadges(
    val community: String?,
    val critic: String?,
)

fun formatRatingBadges(communityRating: Double?, criticRating: Double?): RatingBadges {
    val community = communityRating
        ?.takeIf { !it.isNaN() && it > 0.0 }
        ?.let { String.format(Locale.US, "★ %.1f", it.coerceAtMost(10.0)) }
    val critic = criticRating
        ?.takeIf { !it.isNaN() && it > 0.0 }
        ?.let { "${it.toInt().coerceIn(0, 100)}%" }
        ?.let { "🍅 $it" }
    return RatingBadges(community = community, critic = critic)
}
