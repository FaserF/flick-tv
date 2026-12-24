package de.faserf.mediahub.wallpaper

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import kotlin.math.cos
import kotlin.math.sin

/**
 * Live ambient lyrics wallpaper: renders at 30fps strictly while visible, playing,
 * and not in Power Saver mode; otherwise draws 1 static frame and stops the loop.
 */
class LyricsLiveWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = LyricsEngine()

    private inner class LyricsEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val powerManager by lazy { getSystemService(PowerManager::class.java) }
        private val audioManager by lazy { getSystemService(AudioManager::class.java) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 248, 250, 252)
            textSize = 48f
            textAlign = Paint.Align.CENTER
        }
        private var visible = false
        private var phase = 0.0

        private fun shouldAnimate(): Boolean =
            visible &&
                (externalPlaying || audioManager?.isMusicActive == true) &&
                powerManager?.isPowerSaveMode != true

        private val drawLoop = object : Runnable {
            override fun run() {
                if (!visible) return
                drawFrame()
                if (!shouldAnimate()) return
                phase += 0.015
                handler.postDelayed(this, 33L)
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(drawLoop)
            if (visible) {
                if (shouldAnimate()) handler.post(drawLoop) else drawFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(drawLoop)
            super.onSurfaceDestroyed(holder)
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas() ?: return
                val w = canvas.width.toFloat()
                val h = canvas.height.toFloat()
                val x1 = (0.5 + 0.4 * sin(phase)).toFloat() * w
                val y1 = (0.5 + 0.4 * cos(phase * 0.7)).toFloat() * h
                paint.shader = LinearGradient(
                    x1, y1, w - x1, h - y1,
                    intArrayOf(0xFF090A0D.toInt(), 0xFF1E3A8A.toInt(), 0xFF311042.toInt()),
                    null,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                canvas.drawText("FaserF Media Hub", w / 2f, h * 0.50f, textPaint)
            } finally {
                if (canvas != null) runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }
    }

    companion object {
        @Volatile var externalPlaying: Boolean = false
    }
}
