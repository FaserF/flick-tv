// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.cinemaproto.api.BifArchive
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.designsystem.tokens.FaserfDarkColors
import java.net.URLEncoder

/**
 * Exact sub-tile coordinates inside a Jellyfin Trickplay sprite sheet for a seek timestamp.
 */
data class TrickplayTileCrop(
    val tileUrl: String,
    val sheetIndex: Int,
    val row: Int,
    val col: Int,
    val gridWidth: Int,
    val gridHeight: Int,
    val tileWidthPx: Int,
    val tileHeightPx: Int,
) {
    companion object {
        fun compute(
            baseUrl: String,
            manifest: TrickplayManifest,
            positionMs: Long,
            apiKey: String? = null,
        ): TrickplayTileCrop {
            val interval = manifest.intervalMs.coerceAtLeast(1)
            val cols = manifest.tileWidth.coerceAtLeast(1)
            val rows = manifest.tileHeight.coerceAtLeast(1)
            val perSheet = (cols * rows).coerceAtLeast(1)
            val maxThumbIdx = (manifest.thumbnailCount - 1).coerceAtLeast(0)
            val globalThumbIdx = ((positionMs.coerceAtLeast(0L) / interval).toInt()).coerceIn(0, maxThumbIdx)
            val sheetIndex = globalThumbIdx / perSheet
            val indexInSheet = globalThumbIdx % perSheet
            val row = indexInSheet / cols
            val col = indexInSheet % cols
            val rawUrl = manifest.tileUrl(baseUrl, sheetIndex)
            val authUrl = if (!apiKey.isNullOrBlank() && !rawUrl.contains("api_key=", ignoreCase = true)) {
                val sep = if (rawUrl.contains('?')) '&' else '?'
                val enc = URLEncoder.encode(apiKey, Charsets.UTF_8.name())
                "$rawUrl${sep}api_key=$enc"
            } else {
                rawUrl
            }
            return TrickplayTileCrop(
                tileUrl = authUrl,
                sheetIndex = sheetIndex,
                row = row,
                col = col,
                gridWidth = cols,
                gridHeight = rows,
                tileWidthPx = manifest.width.coerceAtLeast(1),
                tileHeightPx = manifest.height.coerceAtLeast(1),
            )
        }

        /** Extracts the nearest Emby BIF scrub frame bytes for [positionMs]. */
        fun fromBifArchive(archive: BifArchive?, positionMs: Long): BifPreviewFrame? {
            if (archive == null) return null
            val frame = archive.frameAtPositionMs(positionMs) ?: return null
            if (frame.length <= 0) return null
            val bytes = archive.readFrameBytes(frame)
            return if (bytes.isNotEmpty()) BifPreviewFrame(frame.timestampMs, bytes) else null
        }
    }
}

/**
 * Renders the exact `(row, col)` frame cropped from a Jellyfin Trickplay sprite sheet.
 * Coil caches each sheet URL so scrubbing across frames on the same sheet is instant.
 */
@Composable
fun TrickplayTilePreview(
    crop: TrickplayTileCrop,
    authHeaders: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var sheetBitmap by remember(crop.tileUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(crop.tileUrl, authHeaders) {
        val loader = context.imageLoader
        val reqBuilder = ImageRequest.Builder(context)
            .data(crop.tileUrl)
            .allowHardware(false)
        authHeaders.forEach { (k, v) -> if (k.isNotBlank()) reqBuilder.addHeader(k, v) }
        val result = loader.execute(reqBuilder.build())
        if (result is SuccessResult) {
            sheetBitmap = (result.drawable as? BitmapDrawable)?.bitmap
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(FaserfDarkColors.Surface2),
    ) {
        val bmp = sheetBitmap
        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
            val cellW = (bmp.width / crop.gridWidth.coerceAtLeast(1)).coerceAtLeast(1)
            val cellH = (bmp.height / crop.gridHeight.coerceAtLeast(1)).coerceAtLeast(1)
            val srcX = (crop.col * cellW).coerceIn(0, (bmp.width - cellW).coerceAtLeast(0))
            val srcY = (crop.row * cellH).coerceIn(0, (bmp.height - cellH).coerceAtLeast(0))
            val imageBmp = remember(bmp) { bmp.asImageBitmap() }
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(
                    image = imageBmp,
                    srcOffset = IntOffset(srcX, srcY),
                    srcSize = IntSize(cellW, cellH),
                    dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                )
            }
        }
    }
}

/**
 * Renders a decoded thumbnail frame extracted from an Emby BIF archive (`EmbyBifScrubParser`).
 */
@Composable
fun EmbyBifFramePreview(
    frame: BifPreviewFrame,
    modifier: Modifier = Modifier,
) {
    val imageBitmap = remember(frame) {
        runCatching {
            BitmapFactory.decodeByteArray(frame.bytes, 0, frame.bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(FaserfDarkColors.Surface2),
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "Scrub preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
