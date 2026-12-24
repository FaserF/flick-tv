package de.faserf.cinema.ui

import android.content.Context
import coil.request.ImageRequest

/**
 * Quantized image sizing helper for Cinema cards, backdrops, and thumbnails.
 * Appends `maxWidth=<bucket>&quality=<quality>` to Jellyfin/Emby `/Images/` URLs
 * and sets explicit Coil decode dimensions to prevent decoding full 4K bitmaps.
 */
object CinemaImageSizing {
    private val BUCKETS = intArrayOf(240, 320, 480, 640, 960, 1280)

    fun quantizeWidth(widthPx: Int): Int {
        val target = widthPx.coerceAtLeast(1)
        return BUCKETS.firstOrNull { it >= target } ?: BUCKETS.last()
    }

    fun sizedMediaImageUrl(url: String?, maxWidthPx: Int, quality: Int = 80): String? {
        if (url.isNullOrBlank()) return null
        if (!url.contains("/Images/", ignoreCase = true)) return url
        val hasMaxWidth = url.contains("maxWidth=", ignoreCase = true) || url.contains("width=", ignoreCase = true)
        if (hasMaxWidth) return url
        val bucket = quantizeWidth(maxWidthPx)
        val sep = if (url.contains('?')) '&' else '?'
        return "$url${sep}maxWidth=$bucket&quality=${quality.coerceIn(40, 95)}"
    }

    fun imageRequest(
        context: Context,
        url: String?,
        widthPx: Int,
        heightPx: Int,
        quality: Int = 80,
    ): ImageRequest {
        val sizedUrl = sizedMediaImageUrl(url, widthPx, quality)
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1))
            .crossfade(false)
            .build()
    }
}
