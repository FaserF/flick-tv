package de.faserf.mediahub.wallpaper

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.SurfaceHolder
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Live ambient lyrics wallpaper wired to [NowPlayingDreamBus]:
 * - Animates at ~30fps with dynamic track accent palette and synced lyric line ONLY when visible and playing.
 * - Drops strictly to 0fps on `onVisibilityChanged(false)` or `onSurfaceDestroyed`.
 */
class LyricsLiveWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = LyricsEngine()

    private inner class LyricsEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var busJob: Job? = null
        private val powerManager by lazy { getSystemService(PowerManager::class.java) }
        private val audioManager by lazy { getSystemService(AudioManager::class.java) }

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 248, 250, 252)
            textSize = 54f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 203, 213, 225)
            textSize = 34f
            textAlign = Paint.Align.CENTER
        }
        private val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(245, 255, 255, 255)
            textSize = 46f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 248, 250, 252)
            textSize = 148f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(160, 203, 213, 225)
            textSize = 36f
            textAlign = Paint.Align.CENTER
        }

        private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val dateFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())

        private var visible = false
        private var phase = 0.0
        private var currentSnap: DreamNowPlayingSnapshot? = NowPlayingDreamBus.state.value

        private fun shouldAnimate(): Boolean =
            visible &&
                (externalPlaying || audioManager?.isMusicActive == true) &&
                powerManager?.isPowerSaveMode != true

        private val drawLoop = object : Runnable {
            override fun run() {
                if (!visible) return
                drawFrame()
                if (currentSnap?.isPlaying == true) {
                    phase += 0.018
                    handler.postDelayed(this, FRAME_ACTIVE_MS)
                } else {
                    phase += 0.008
                    handler.postDelayed(this, FRAME_IDLE_MS)
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(drawLoop)
            if (visible) {
                startBusCollection()
                handler.post(drawLoop)
            } else {
                stopBusCollection()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(drawLoop)
            stopBusCollection()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(drawLoop)
            stopBusCollection()
            scope.cancel()
            super.onDestroy()
        }

        private fun startBusCollection() {
            if (busJob?.isActive == true) return
            busJob = scope.launch {
                NowPlayingDreamBus.state.collect { snap ->
                    currentSnap = snap
                    if (visible) {
                        handler.removeCallbacks(drawLoop)
                        handler.post(drawLoop)
                    }
                }
            }
        }

        private fun stopBusCollection() {
            busJob?.cancel()
            busJob = null
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas() ?: return
                val w = canvas.width.toFloat()
                val h = canvas.height.toFloat()
                val snap = currentSnap
                val palette = derivePalette(snap)

                val x1 = (0.5 + 0.4 * sin(phase)).toFloat() * w
                val y1 = (0.5 + 0.4 * cos(phase * 0.7)).toFloat() * h
                bgPaint.shader = LinearGradient(
                    x1, y1, w - x1, h - y1,
                    palette,
                    null,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, bgPaint)

                if (snap != null && snap.isPlaying) {
                    drawOrb(canvas, w, h, palette[1])
                    drawPlayingOverlay(canvas, w, h, snap)
                } else {
                    drawAmbientClock(canvas, w, h, snap)
                }
            } finally {
                if (canvas != null) runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        private fun drawOrb(canvas: Canvas, w: Float, h: Float, accent: Int) {
            val cx = w * (0.5f + 0.18f * sin(phase * 0.5).toFloat())
            val cy = h * (0.45f + 0.12f * cos(phase * 0.6).toFloat())
            val radius = (w.coerceAtLeast(h) * 0.55f).coerceAtLeast(100f)
            val glowColor = Color.argb(90, Color.red(accent), Color.green(accent), Color.blue(accent))
            orbPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(glowColor, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, radius, orbPaint)
        }

        private fun drawPlayingOverlay(
            canvas: Canvas,
            w: Float,
            h: Float,
            snap: DreamNowPlayingSnapshot,
        ) {
            val lyric = snap.lyricLine.trim()
            if (lyric.isNotEmpty()) {
                val maxWidth = (w * 0.84f).toInt().coerceAtLeast(120)
                val layout = StaticLayout.Builder
                    .obtain(lyric, 0, lyric.length, lyricPaint, maxWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setMaxLines(4)
                    .build()
                canvas.save()
                canvas.translate((w - maxWidth) / 2f, h * 0.44f - layout.height / 2f)
                layout.draw(canvas)
                canvas.restore()
            } else {
                canvas.drawText(snap.title, w / 2f, h * 0.47f, titlePaint)
            }

            if (snap.title.isNotBlank()) {
                canvas.drawText(snap.title, w / 2f, h * 0.74f, titlePaint)
            }
            if (snap.artist.isNotBlank()) {
                canvas.drawText(snap.artist, w / 2f, h * 0.79f, artistPaint)
            }
        }

        private fun drawAmbientClock(
            canvas: Canvas,
            w: Float,
            h: Float,
            snap: DreamNowPlayingSnapshot?,
        ) {
            val now = Date()
            canvas.drawText(timeFormat.format(now), w / 2f, h * 0.47f, clockPaint)
            canvas.drawText(dateFormat.format(now), w / 2f, h * 0.53f, datePaint)
            if (snap != null && snap.title.isNotBlank()) {
                val subtitle = if (snap.artist.isNotBlank()) "${snap.title} · ${snap.artist}" else snap.title
                canvas.drawText(subtitle, w / 2f, h * 0.80f, artistPaint)
            }
        }

        private fun derivePalette(snap: DreamNowPlayingSnapshot?): IntArray {
            if (snap == null || !snap.isPlaying) {
                return intArrayOf(0xFF090A0D.toInt(), 0xFF111827.toInt(), 0xFF1E293B.toInt())
            }
            val seed = abs("${snap.title}|${snap.artist}|${snap.artworkUrl}".hashCode())
            val hue1 = (seed % 360).toFloat()
            val hue2 = ((hue1 + 48f) % 360f)
            val c1 = Color.HSVToColor(floatArrayOf(hue1, 0.55f, 0.22f))
            val c2 = Color.HSVToColor(floatArrayOf(hue1, 0.65f, 0.42f))
            val c3 = Color.HSVToColor(floatArrayOf(hue2, 0.58f, 0.28f))
            return intArrayOf(c1, c2, c3)
        }
    }

    private companion object {
        const val FRAME_ACTIVE_MS = 33L
        const val FRAME_IDLE_MS = 15_000L
    }

    companion object {
        @Volatile var externalPlaying: Boolean = false
    }
}
