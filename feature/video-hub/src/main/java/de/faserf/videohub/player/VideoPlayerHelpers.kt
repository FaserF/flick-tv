// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Rational
import android.view.Surface
import android.view.Window
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.tv.TvPipConfig
import de.faserf.designsystem.tv.TvPipController
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.videoengine.VideoCaptionTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Locked drag gesture axis for conflict-free player touch handling. */
enum class PlayerDragGestureAxis {
    NONE,
    HORIZONTAL_SEEK,
    LEFT_BRIGHTNESS,
    RIGHT_VOLUME,
}

/**
 * Pure JVM-testable conflict-free swipe zone classifier that excludes system edge-to-edge
 * back swipe gutters and top/bottom system bar deadzones.
 */
object VideoPlayerGestureZones {
    fun isInSafeTouchZone(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        edgeMarginPx: Float = 48f,
        topBottomMarginPx: Float = 72f,
    ): Boolean {
        if (width <= 0f || height <= 0f) return false
        val effEdge = edgeMarginPx.coerceAtMost(width * 0.15f)
        val effVert = topBottomMarginPx.coerceAtMost(height * 0.18f)
        return x >= effEdge && x <= (width - effEdge) && y >= effVert && y <= (height - effVert)
    }

    fun classifyDragAxis(
        startX: Float,
        startY: Float,
        dx: Float,
        dy: Float,
        width: Float,
        height: Float,
        slopPx: Float = 14f,
        edgeMarginPx: Float = 48f,
        topBottomMarginPx: Float = 72f,
    ): PlayerDragGestureAxis {
        if (!isInSafeTouchZone(startX, startY, width, height, edgeMarginPx, topBottomMarginPx)) {
            return PlayerDragGestureAxis.NONE
        }
        val adx = abs(dx)
        val ady = abs(dy)
        if (adx < slopPx && ady < slopPx) return PlayerDragGestureAxis.NONE
        return when {
            adx >= ady * 1.15f -> PlayerDragGestureAxis.HORIZONTAL_SEEK
            startX < width * 0.45f -> PlayerDragGestureAxis.LEFT_BRIGHTNESS
            startX > width * 0.55f -> PlayerDragGestureAxis.RIGHT_VOLUME
            else -> PlayerDragGestureAxis.NONE
        }
    }
}

/** Timestamped transcript cue parsed from WebVTT or YouTube timedtext XML/SRV3. */
data class TranscriptCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/** Pure-Kotlin parser and search filter for WebVTT and YouTube timedtext transcripts. */
object TranscriptParser {
    private val VTT_TIMING_REGEX =
        Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{3})""")
    private val XML_TEXT_REGEX =
        Regex("""<text[^>]*start="([0-9.]+)"[^>]*(?:dur="([0-9.]+)")?[^>]*>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL)
    private val SRV3_P_REGEX =
        Regex("""<p[^>]*t="(\d+)"[^>]*(?:d="(\d+)")?[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
    private val TAG_STRIP_REGEX = Regex("""<[^>]+>""")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    }

    fun parse(rawContent: String): List<TranscriptCue> {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return emptyList()
        return when {
            trimmed.contains("-->") -> parseWebVtt(trimmed)
            trimmed.contains("<p ") -> parseSrv3(trimmed)
            trimmed.contains("<text") -> parseTimedTextXml(trimmed)
            else -> emptyList()
        }
    }

    fun filterCues(cues: List<TranscriptCue>, query: String): List<TranscriptCue> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return cues
        return cues.filter { it.text.lowercase(Locale.ROOT).contains(q) }
    }

    suspend fun fetchTranscript(
        track: VideoCaptionTrack,
        translateToLang: String = "",
        client: OkHttpClient = httpClient,
    ): List<TranscriptCue> = withContext(Dispatchers.IO) {
        val url = VideoStreamSelector.normalizeCaptionUrl(track, translateToLang)
        if (url.isBlank()) return@withContext emptyList()
        runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                parse(resp.body?.string().orEmpty())
            }
        }.onFailure { err ->
            FaserfLogger.w("TranscriptParser", "Transcript fetch failed: ${err.message}", err)
        }.getOrDefault(emptyList())
    }

    private fun parseWebVtt(vtt: String): List<TranscriptCue> {
        val lines = vtt.replace("\r\n", "\n").split('\n')
        val out = ArrayList<TranscriptCue>()
        var i = 0
        while (i < lines.size) {
            val match = VTT_TIMING_REGEX.find(lines[i])
            if (match != null) {
                val startMs = toMs(match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4])
                val endMs = toMs(match.groupValues[5], match.groupValues[6], match.groupValues[7], match.groupValues[8])
                i++
                val textLines = ArrayList<String>()
                while (i < lines.size && lines[i].isNotBlank()) {
                    textLines.add(lines[i].trim())
                    i++
                }
                val clean = cleanEntities(textLines.joinToString(" "))
                if (clean.isNotBlank()) out.add(TranscriptCue(startMs, endMs.coerceAtLeast(startMs), clean))
            } else {
                i++
            }
        }
        return out
    }

    private fun parseTimedTextXml(xml: String): List<TranscriptCue> =
        XML_TEXT_REGEX.findAll(xml).mapNotNull { m ->
            val startMs = ((m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null) * 1000.0).toLong()
            val durMs = ((m.groupValues[2].toDoubleOrNull() ?: 2.0) * 1000.0).toLong()
            val clean = cleanEntities(m.groupValues[3])
            if (clean.isBlank()) null else TranscriptCue(startMs, startMs + durMs, clean)
        }.toList()

    private fun parseSrv3(xml: String): List<TranscriptCue> =
        SRV3_P_REGEX.findAll(xml).mapNotNull { m ->
            val startMs = m.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val durMs = m.groupValues[2].toLongOrNull() ?: 2000L
            val clean = cleanEntities(m.groupValues[3])
            if (clean.isBlank()) null else TranscriptCue(startMs, startMs + durMs, clean)
        }.toList()

    private fun toMs(h: String, m: String, s: String, ms: String): Long =
        ((h.toLongOrNull() ?: 0L) * 3600L + (m.toLongOrNull() ?: 0L) * 60L + (s.toLongOrNull() ?: 0L)) * 1000L +
            (ms.toLongOrNull() ?: 0L)

    private fun cleanEntities(raw: String): String = raw
        .replace(TAG_STRIP_REGEX, "")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()
}

/** Media3 hardware helpers: AFR surface rate, Window HDR mode, LoudnessEnhancer DRC/boost, Auto-PiP, Zoom math. */
object VideoMedia3HardwareHelper {
    private const val TAG = "VideoMedia3Hw"

    fun computeZoomFillScale(videoWidth: Int, videoHeight: Int, viewWidth: Int, viewHeight: Int): Float {
        if (videoWidth <= 0 || videoHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return 1f
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        return if (viewAspect > videoAspect) {
            (viewAspect / videoAspect).coerceIn(1f, 2.5f)
        } else {
            (videoAspect / viewAspect).coerceIn(1f, 2.5f)
        }
    }

    fun applyMedia3FrameRate(surface: Surface?, fps: Float, enabled: Boolean) {
        if (surface == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !surface.isValid) return
        val targetRate = if (enabled && fps > 1f) fps else 0f
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    targetRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            } else {
                surface.setFrameRate(targetRate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }.onFailure { err -> FaserfLogger.d(TAG, "AFR setFrameRate skipped: ${err.message}") }
    }

    fun applyWindowHdrMode(window: Window?, hdrActive: Boolean) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (hdrActive && Android18PlatformCompat.enableUltraHdrIfSupported(window)) return
        runCatching {
            window.colorMode = if (hdrActive) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        }.onFailure { err -> FaserfLogger.d(TAG, "Window HDR mode skipped: ${err.message}") }
    }

    fun configureAutoPip(activity: Activity?, enabled: Boolean, isPlaying: Boolean) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            val params = TvPipController.buildPipParams(
                TvPipConfig(aspectWidth = 16, aspectHeight = 9, autoEnterEnabled = enabled && isPlaying, seamlessResizeEnabled = true, isPlaying = isPlaying),
            )
            activity.setPictureInPictureParams(params)
        }.onFailure { err -> FaserfLogger.d(TAG, "Auto-PiP config skipped: ${err.message}") }
    }

    fun updateLoudnessEnhancer(
        audioSessionId: Int,
        boostDb: Int,
        drcNormalization: Boolean,
        existing: LoudnessEnhancer?,
    ): LoudnessEnhancer? {
        val totalGainMb = ((boostDb.coerceIn(0, 12) + if (drcNormalization) 4 else 0) * 100)
        if (audioSessionId <= 0 || totalGainMb <= 0) {
            runCatching { existing?.enabled = false }
            return existing
        }
        return runCatching {
            val enhancer = existing ?: LoudnessEnhancer(audioSessionId)
            enhancer.setTargetGain(totalGainMb)
            enhancer.enabled = true
            enhancer
        }.onFailure { err ->
            FaserfLogger.d(TAG, "LoudnessEnhancer unavailable: ${err.message}")
        }.getOrDefault(existing)
    }
}
