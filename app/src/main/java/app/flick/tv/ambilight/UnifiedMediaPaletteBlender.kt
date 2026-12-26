// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.mediahub.controller.NativePlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Composable bridge pushing active palette colors from Music, Video, Cinema, or System
 * MediaSession envelopes into [AmbilightController].
 */
@Composable
internal fun UnifiedCoverAmbilightEffect(
    enabled: Boolean,
    envelope: NowPlayingEnvelope,
    musicUi: NativePlayerUiState,
    ambilight: AmbilightController?,
) {
    val context = LocalContext.current
    LaunchedEffect(
        enabled,
        envelope.source,
        envelope.isPlaying,
        envelope.mediaId,
        envelope.artworkUrl,
        musicUi.palette.dominant,
        musicUi.palette.vibrant,
    ) {
        if (!enabled || !envelope.isActive || !envelope.isPlaying) return@LaunchedEffect
        UnifiedMediaPaletteBlender.pushEnvelopeToAmbilight(
            context = context,
            envelope = envelope,
            musicDominantArgb = musicUi.palette.dominant.toArgb(),
            musicVibrantArgb = musicUi.palette.vibrant.toArgb(),
            ambilight = ambilight,
        )
    }
}

/**
 * Extracts dominant/vibrant ARGB palette pairs from any active [NowPlayingEnvelope]
 * (Video, Cinema, System MediaSession, or Music artwork) so Cover-Ambilight reacts smoothly
 * across all media surfaces, not just native Music playback.
 */
object UnifiedMediaPaletteBlender {
    @Volatile private var lastUrl: String = ""
    @Volatile private var lastPair: Pair<Int, Int>? = null

    suspend fun extractPaletteFromArtwork(
        context: Context,
        artworkUrl: String,
    ): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val clean = artworkUrl.trim()
        if (clean.isEmpty()) return@withContext null
        if (clean == lastUrl && lastPair != null) return@withContext lastPair
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(clean)
                .size(160, 160)
                .allowHardware(false)
                .build()
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return@runCatching null
            val bmp: Bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@runCatching null
            val palette = Palette.from(bmp).maximumColorCount(10).generate()
            val dominant = palette.dominantSwatch?.rgb ?: return@runCatching null
            val vibrant = palette.vibrantSwatch?.rgb ?: palette.mutedSwatch?.rgb ?: dominant
            val pair = dominant to vibrant
            lastUrl = clean
            lastPair = pair
            pair
        }.getOrNull()
    }

    /**
     * Resolves artwork palette colors for non-Music active playback envelopes and pushes them
     * into [AmbilightController] (respecting screen-capture priority and delta-E throttling).
     */
    suspend fun pushEnvelopeToAmbilight(
        context: Context,
        envelope: NowPlayingEnvelope,
        musicDominantArgb: Int,
        musicVibrantArgb: Int,
        ambilight: AmbilightController?,
    ) {
        if (ambilight == null || !envelope.isActive || !envelope.isPlaying) return
        if (envelope.source == NowPlayingSource.MUSIC) {
            ambilight.setMusicPalette(musicDominantArgb, musicVibrantArgb)
            return
        }
        val artworkPalette = extractPaletteFromArtwork(context, envelope.artworkUrl)
        if (artworkPalette != null) {
            ambilight.setMusicPalette(artworkPalette.first, artworkPalette.second)
        } else if (envelope.source == NowPlayingSource.SYSTEM_MEDIA) {
            val sysRgb = withContext(Dispatchers.IO) { MediaArtworkColorResolver(context).resolve() }
            if (sysRgb != null) {
                val packed = (0xFF shl 24) or (sysRgb.r shl 16) or (sysRgb.g shl 8) or sysRgb.b
                ambilight.setMusicPalette(packed, packed)
            }
        }
    }
}
