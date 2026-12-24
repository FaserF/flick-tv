// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.app.WallpaperColors
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import app.flick.tv.R
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.hermesjarvis.HermesTvDreamConfig
import de.faserf.hermesjarvis.MediaAmbientBackdropRenderer
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.sin

/**
 * Native Android `WallpaperService` selectable from Android's system Wallpaper & Style picker.
 * Renders smooth crossfades + subtle Ken Burns for active media artwork/fanart, falls back to
 * [UnifiedWallpaperStore] when idle, and reports [onComputeColors] (API 27+) so Android natively
 * colors the Lockscreen clock and Material You theme palette.
 */
class MediaAdaptiveLiveWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = AdaptiveEngine()

    private inner class AdaptiveEngine : Engine() {
        private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val handler = Handler(Looper.getMainLooper())
        private var observeJob: Job? = null
        private var graceJob: Job? = null
        private var currentBitmap: Bitmap? = null
        private var previousBitmap: Bitmap? = null
        private var transitionStartMs: Long = 0L
        private var lastMediaKey: String? = null
        private var widthPx: Int = 1080
        private var heightPx: Int = 1920
        private var isSurfaceVisible: Boolean = false
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dimPaint = Paint().apply { color = Color.BLACK; alpha = 64 }

        private val drawTick = object : Runnable {
            override fun run() {
                if (!isSurfaceVisible) return
                drawFrame()
                handler.postDelayed(this, 33L) // ~30 fps smooth crossfade/ambient drift
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            widthPx = width.coerceAtLeast(320)
            heightPx = height.coerceAtLeast(320)
            if (isSurfaceVisible) drawFrame()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isSurfaceVisible = visible
            handler.removeCallbacks(drawTick)
            if (visible) {
                startObserving()
                handler.post(drawTick)
            } else {
                observeJob?.cancel()
            }
        }

        override fun onDestroy() {
            handler.removeCallbacks(drawTick)
            observeJob?.cancel()
            graceJob?.cancel()
            engineScope.cancel()
            super.onDestroy()
        }

        @RequiresApi(Build.VERSION_CODES.O_MR1)
        override fun onComputeColors(): WallpaperColors? {
            val bmp = currentBitmap?.takeIf { !it.isRecycled } ?: return null
            return runCatching { WallpaperColors.fromBitmap(bmp) }.getOrNull()
        }

        private fun startObserving() {
            observeJob?.cancel()
            val appCtx = applicationContext
            observeJob = engineScope.launch {
                val ecoStore = EcosystemConfigStore.get(appCtx)
                combine(NowPlayingDreamBus.allSources, ecoStore.state, UnifiedWallpaperStore.state) { _, cfg, wall ->
                    cfg to wall
                }.collect { (cfg, wall) ->
                    val policy = cfg.dynamicWallpaper.toPolicyConfig()
                    val nowMs = System.currentTimeMillis()
                    val active = NowPlayingDreamBus.resolveActive(policy, nowMs)
                    if (active == null) {
                        graceJob?.cancel()
                        loadAmbientFallback(wall.currentUrl)
                        return@collect
                    }
                    graceJob?.cancel()
                    val remaining = MediaWallpaperPolicy.remainingGraceMs(active.toCandidate(), policy, nowMs)
                    if (remaining in 1 until Long.MAX_VALUE) {
                        graceJob = engineScope.launch {
                            delay(remaining + 250L)
                            loadAmbientFallback(UnifiedWallpaperStore.get(appCtx).currentUrl)
                        }
                    }
                    val key = active.toCandidate().identityKey
                    if (key == lastMediaKey && currentBitmap != null) return@collect
                    lastMediaKey = key
                    val rendered = MediaAmbientBackdropRenderer.resolveAndRender(
                        context = appCtx,
                        snapshot = active,
                        targetWidth = widthPx.coerceIn(540, 1440),
                        targetHeight = heightPx.coerceIn(720, 2560),
                        isPortrait = heightPx >= widthPx,
                        hermesUrl = cfg.hermesUrl,
                        hermesToken = cfg.hermesToken,
                    )
                    if (rendered != null) setNextBitmap(rendered.bitmap)
                }
            }
        }

        private fun loadAmbientFallback(url: String) {
            lastMediaKey = null
            val bmp = if (url.startsWith("http")) {
                HermesTvDreamConfig.loadBitmapCached(applicationContext, url)
            } else {
                HermesTvDreamConfig.getAnyCachedWallpaperBitmap(applicationContext)
            }
            if (bmp != null) setNextBitmap(bmp)
        }

        private fun setNextBitmap(next: Bitmap) {
            previousBitmap = currentBitmap
            currentBitmap = next
            transitionStartMs = System.currentTimeMillis()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                handler.post { runCatching { notifyColorsChanged() } }
            }
            handler.post { if (isSurfaceVisible) drawFrame() }
        }

        private fun drawFrame() {
            val holder = surfaceHolder ?: return
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas() ?: return
                canvas.drawColor(Color.parseColor("#020617"))
                val elapsed = (System.currentTimeMillis() - transitionStartMs).coerceAtLeast(0L)
                val fadeAlpha = (elapsed / 900f).coerceIn(0f, 1f)
                val kenBurns = 1.0f + (0.03f * ((sin(System.currentTimeMillis() / 9000.0) + 1.0) * 0.5).toFloat())

                previousBitmap?.takeIf { !it.isRecycled && fadeAlpha < 1f }?.let { bmp ->
                    framePaint.alpha = 255
                    drawCenterCrop(canvas, bmp, 1.0f, framePaint)
                }
                currentBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                    framePaint.alpha = (fadeAlpha * 255).toInt()
                    drawCenterCrop(canvas, bmp, kenBurns, framePaint)
                }
                dimPaint.alpha = 56
                canvas.drawRect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat(), dimPaint)
            } finally {
                if (canvas != null) runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, zoom: Float, paint: Paint) {
            val cw = canvas.width.toFloat()
            val ch = canvas.height.toFloat()
            val scale = max(cw / bmp.width, ch / bmp.height) * zoom
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (cw - dw) / 2f
            val top = (ch - dh) / 2f
            canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
        }
    }
}
