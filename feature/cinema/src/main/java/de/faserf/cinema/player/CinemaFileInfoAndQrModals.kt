// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URLEncoder

/** Video zoom presets spanning 50%–200% (v3 parity). */
val VIDEO_ZOOM_PERCENT_PRESETS: List<Int> = listOf(50, 75, 100, 125, 150, 175, 200)

/** Builds canonical `faserf-app://play?type=...&tmdb=...` deep link URI. */
fun buildShowLinkDeepLink(
    mediaType: String,
    tmdbId: String? = null,
    imdbId: String? = null,
    itemId: String? = null,
    serverId: String? = null,
): String {
    val enc = { s: String -> URLEncoder.encode(s, Charsets.UTF_8.name()) }
    val params = buildList {
        add("type=${enc(mediaType.lowercase())}")
        tmdbId?.takeIf { it.isNotBlank() }?.let { add("tmdb=${enc(it)}") }
        imdbId?.takeIf { it.isNotBlank() }?.let { add("imdb=${enc(it)}") }
        itemId?.takeIf { it.isNotBlank() }?.let { add("itemId=${enc(it)}") }
        serverId?.takeIf { it.isNotBlank() }?.let { add("serverId=${enc(it)}") }
    }
    return "faserf-app://play?${params.joinToString("&")}"
}

/**
 * Displays complete technical media metadata: versions, container, bitrate, codecs, HDR/DV profile, and streams.
 */
@Composable
fun CinemaFileInfoDialog(
    state: CinemaPlayerUiState,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF141821),
        title = { Text("File Info", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InfoRow("Title", state.title.ifBlank { "—" })
                InfoRow("Engine", state.activeEngineLabel)
                InfoRow("Summary", state.fileInfoSummary.ifBlank { "Direct Play" })
                InfoRow("Zoom", "${state.zoomPercent}% (${state.zoomPreset.label})")
                InfoRow("Duration", CinemaPlayerStateLogic.formatTimeMs(state.durationMs))
                if (state.audioTracks.isNotEmpty()) {
                    Text("Audio Streams", color = Color(0xFF9FB4D9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    state.audioTracks.forEach { t ->
                        Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1D2330), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${if (t.selected) "● " else ""}${t.title ?: t.language ?: "Track ${t.id}"} · ${t.codec ?: "unknown"}",
                                color = Color.White,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
                if (state.subtitleTracks.isNotEmpty()) {
                    Text("Subtitle Streams", color = Color(0xFF9FB4D9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    state.subtitleTracks.forEach { t ->
                        Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1D2330), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${if (t.selected) "● " else ""}${t.title ?: t.language ?: "Sub ${t.id}"} · ${t.codec ?: "text"}${if (t.isExternal) " (ext)" else ""}",
                                color = Color.White,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFF9AA3B5), fontSize = 12.sp)
        Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * Deterministic visual QR-style matrix modal displaying `faserf-app://play?type=...&tmdb=...`.
 */
@Composable
fun CinemaShowLinkQrModal(
    title: String,
    deepLinkUri: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF141821),
        title = { Text("Show Link", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(title, color = Color(0xFFDCE3F2), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                QrMatrixCanvas(payload = deepLinkUri, modifier = Modifier.size(168.dp).background(Color.White, RoundedCornerShape(10.dp)).padding(10.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1D2330), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        deepLinkUri,
                        color = Color(0xFF9FB4D9),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun QrMatrixCanvas(payload: String, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val n = 21
        val cell = size.width / n
        val bytes = payload.toByteArray(Charsets.UTF_8)
        for (r in 0 until n) {
            for (c in 0 until n) {
                val inTopLeft = r < 7 && c < 7
                val inTopRight = r < 7 && c >= n - 7
                val inBottomLeft = r >= n - 7 && c < 7
                val dark = when {
                    inTopLeft || inTopRight || inBottomLeft -> {
                        val lr = if (r >= n - 7) r - (n - 7) else r
                        val lc = if (c >= n - 7) c - (n - 7) else c
                        lr == 0 || lr == 6 || lc == 0 || lc == 6 || (lr in 2..4 && lc in 2..4)
                    }
                    else -> {
                        val idx = (r * n + c) % bytes.size.coerceAtLeast(1)
                        val bit = ((bytes.getOrElse(idx) { 0 }.toInt() xor (r * 31 + c * 17)) ushr ((r + c) % 7)) and 1
                        bit == 1
                    }
                }
                if (dark) {
                    drawRect(Color.Black, topLeft = Offset(c * cell, r * cell), size = Size(cell + 0.5f, cell + 0.5f))
                }
            }
        }
    }
}

@Composable
fun VideoZoomPresetRow(
    zoomPercent: Int,
    onSelectZoomPercent: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        VIDEO_ZOOM_PERCENT_PRESETS.forEach { pct ->
            FilterChip(
                selected = zoomPercent == pct,
                onClick = { onSelectZoomPercent(pct) },
                label = { Text("$pct%", fontSize = 11.sp) },
            )
        }
    }
}
