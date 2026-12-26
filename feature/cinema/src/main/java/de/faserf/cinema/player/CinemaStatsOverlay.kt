// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R

/**
 * Compact semi-transparent Stats-for-Nerds overlay displaying real-time codec, HW decoder,
 * resolution, container/display FPS, dropped frames, bitrate, HDR/DV, audio, and cache metrics.
 */
@Composable
fun CinemaStatsOverlay(
    stats: CinemaPlaybackStats,
    engineLabel: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(min = 240.dp, max = 330.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.80f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = "${stringResource(R.string.cinema_stats_for_nerds)} · $engineLabel",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
        StatLine("Video", "${stats.videoCodec} · ${stats.resolution} · ${stats.dynamicRange}") // i18n-ignore
        StatLine("HWDec", stats.hwDecoder) // i18n-ignore
        StatLine("FPS", "${stats.containerFps} / ${stats.displayFps} Hz") // i18n-ignore
        StatLine("Dropped", "${stats.droppedFrames}") // i18n-ignore
        stats.videoBitrateMbps?.let { br ->
            StatLine("Bitrate", String.format(java.util.Locale.US, "%.2f Mbps", br)) // i18n-ignore
        }
        StatLine("Audio", "${stats.audioCodec} · ${stats.audioChannels}") // i18n-ignore
        StatLine("Cache", String.format(java.util.Locale.US, "%.1f s", stats.cacheSeconds)) // i18n-ignore
    }
}

@Composable
private fun StatLine(key: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(key, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
        Text(value, color = Color.White, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
    }
}
