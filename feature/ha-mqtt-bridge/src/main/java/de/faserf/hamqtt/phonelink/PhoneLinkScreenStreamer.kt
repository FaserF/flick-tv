// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.AccessibilityRpcHelper
import de.faserf.hamqtt.LauncherAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Hybrid live screen streamer:
 * - High-FPS mode via MediaProjection + VirtualDisplay when consented.
 * - Zero-prompt fallback via AccessibilityService.takeScreenshot (API 30+).
 * - Enforces SensitiveAppShield by emitting a blanked shield frame for banking/password apps.
 */
object PhoneLinkScreenStreamer {
    private const val TAG = "PhoneLinkStreamer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var streamJob: Job? = null
    @Volatile private var mediaProjection: MediaProjection? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var latestFrameBytes: ByteArray? = null
    @Volatile private var latestProtected: Boolean = false
    @Volatile private var activeSessionId: String = ""
    @Volatile private var frameListener: ((sessionId: String, frameB64: String, protected: Boolean) -> Unit)? = null

    fun setFrameListener(listener: ((sessionId: String, frameB64: String, protected: Boolean) -> Unit)?) {
        frameListener = listener
    }

    fun latestFrame(): Pair<ByteArray?, Boolean> = latestFrameBytes to latestProtected

    fun hasMediaProjection(): Boolean = mediaProjection != null

    fun attachProjection(context: Context, resultCode: Int, data: Intent) {
        if (resultCode != Activity.RESULT_OK) return
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        runCatching {
            val proj = mgr.getMediaProjection(resultCode, data) ?: return
            mediaProjection?.stop()
            mediaProjection = proj
            proj.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        releaseProjection()
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            PhoneLinkEventBus.updateStatus { it.copy(streamMode = if (streamJob?.isActive == true) "media_projection" else "ready") }
            if (activeSessionId.isNotBlank()) {
                startVirtualDisplay(context, proj, fps = 12)
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed attaching MediaProjection", err)
        }
    }

    fun start(context: Context, sessionId: String, fps: Int = 10) {
        stop()
        activeSessionId = sessionId.ifBlank { "lan" }
        val proj = mediaProjection
        if (proj != null) {
            PhoneLinkEventBus.updateStatus { it.copy(streamingActive = true, streamMode = "media_projection") }
            startVirtualDisplay(context, proj, fps.coerceIn(2, 24))
            return
        }
        PhoneLinkEventBus.updateStatus { it.copy(streamingActive = true, streamMode = "accessibility_fallback") }
        val intervalMs = (1000L / fps.coerceIn(1, 4)).coerceAtLeast(250L)
        streamJob = scope.launch {
            while (isActive) {
                if (LauncherAccessibilityService.instance?.isProtectedForeground() == true) {
                    emitFrame(renderShieldFrame(), protected = true)
                } else {
                    val svc = LauncherAccessibilityService.instance
                    if (svc != null) {
                        val bytes = AccessibilityRpcHelper.captureScreenshotWebp(svc, quality = 60, maxWidth = 720)
                        if (bytes != null) emitFrame(bytes, protected = false)
                    }
                }
                delay(intervalMs)
            }
        }
    }

    private fun startVirtualDisplay(context: Context, proj: MediaProjection, fps: Int) {
        val dm = context.resources.displayMetrics
        val targetW = 720.coerceAtMost(dm.widthPixels.coerceAtLeast(1))
        val targetH = (dm.heightPixels.toLong() * targetW / dm.widthPixels.coerceAtLeast(1)).toInt().coerceAtLeast(1)
        val reader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = proj.createVirtualDisplay(
            "SmartHomeLauncherLink",
            targetW,
            targetH,
            dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            null,
        )
        val intervalMs = (1000L / fps.coerceIn(2, 24)).coerceAtLeast(45L)
        streamJob = scope.launch {
            while (isActive) {
                if (LauncherAccessibilityService.instance?.isProtectedForeground() == true) {
                    emitFrame(renderShieldFrame(), protected = true)
                } else {
                    val img = runCatching { reader.acquireLatestImage() }.getOrNull()
                    if (img != null) {
                        val bytes = runCatching {
                            val plane = img.planes[0]
                            val rowStride = plane.rowStride
                            val pixelStride = plane.pixelStride
                            val rowPadding = rowStride - pixelStride * targetW
                            val bmp = Bitmap.createBitmap(
                                targetW + rowPadding / pixelStride,
                                targetH,
                                Bitmap.Config.ARGB_8888,
                            )
                            bmp.copyPixelsFromBuffer(plane.buffer)
                            val cropped = if (bmp.width != targetW) Bitmap.createBitmap(bmp, 0, 0, targetW, targetH).also { bmp.recycle() } else bmp
                            val out = ByteArrayOutputStream()
                            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                            cropped.compress(fmt, 65, out)
                            cropped.recycle()
                            out.toByteArray()
                        }.getOrNull()
                        img.close()
                        if (bytes != null) emitFrame(bytes, protected = false)
                    }
                }
                delay(intervalMs)
            }
        }
    }

    private fun emitFrame(bytes: ByteArray, protected: Boolean) {
        latestFrameBytes = bytes
        latestProtected = protected
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        frameListener?.invoke(activeSessionId, b64, protected)
        PhoneLinkEventBus.emit(
            "screen_frame",
            JSONObject()
                .put("session_id", activeSessionId)
                .put("mime", "image/webp")
                .put("protected", protected)
                .put("size", bytes.size),
        )
    }

    private fun renderShieldFrame(): ByteArray {
        val bmp = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.parseColor("#0F172A"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textSize = 24f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("Protected App Shield", 180f, 305f, paint)
        paint.textSize = 15f
        paint.color = Color.parseColor("#94A3B8")
        canvas.drawText("Screen hidden for privacy", 180f, 338f, paint)
        val out = ByteArrayOutputStream()
        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        bmp.compress(fmt, 70, out)
        bmp.recycle()
        return out.toByteArray()
    }

    fun stop() {
        streamJob?.cancel()
        streamJob = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        activeSessionId = ""
        PhoneLinkEventBus.updateStatus { it.copy(streamingActive = false, streamMode = if (mediaProjection != null) "ready" else "idle") }
    }

    private fun releaseProjection() {
        stop()
        mediaProjection = null
        PhoneLinkEventBus.updateStatus { it.copy(streamMode = "idle") }
    }
}
