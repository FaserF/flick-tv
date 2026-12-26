package app.flick.tv.ambilight

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger

data class CapturedFrame(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val timestampMs: Long,
)

/**
 * Foreground MediaProjection service capturing downscaled 64x36 RGBA frames for Ambilight analysis.
 */
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var lastFrameMs: Long = 0L
    private var reusableBuffer: IntArray = IntArray(CAPTURE_WIDTH * CAPTURE_HEIGHT)
    private var lastLumaSum: Long = 0L
    private var staticFrames: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        startAsForeground()
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            FaserfLogger.w("Ambilight", "Capture service started without valid MediaProjection token")
            stopSelf()
            return START_NOT_STICKY
        }
        startCapture(resultCode, data)
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Ambilight", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Screen color sync for Home Assistant lights"
                    setShowBadge(false)
                },
            )
        }
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val stopPi = android.app.PendingIntent.getService(
            this,
            NOTIFICATION_ID,
            Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val openPi = android.app.PendingIntent.getActivity(
            this,
            NOTIFICATION_ID + 1,
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://settings")).apply {
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(app.flick.tv.R.drawable.flick_notification)
            .setContentTitle(if (isDe) "Ambilight aktiv" else "Ambilight active")
            .setSubText("Ambilight")
            .setContentText(if (isDe) "Bildschirmfarben werden mit Home Assistant synchronisiert" else "Syncing screen colors with Home Assistant")
            .setContentIntent(openPi)
            .addAction(0, if (isDe) "Stoppen" else "Stop", stopPi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        stopCapture()
        val mpm = getSystemService(MediaProjectionManager::class.java) ?: return
        val proj = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrElse { err ->
            FaserfLogger.w("Ambilight", "getMediaProjection failed: ${err.message}")
            stopSelf()
            return
        }
        if (proj == null) {
            FaserfLogger.w("Ambilight", "getMediaProjection returned null")
            stopSelf()
            return
        }
        val thread = HandlerThread("ambilight-capture").apply { start() }
        val h = Handler(thread.looper)
        handlerThread = thread
        handler = h
        projection = proj

        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                FaserfLogger.i("Ambilight", "MediaProjection stopped by system")
                running = false
                stopCapture()
                stopSelf()
            }
        }, h)

        val reader = ImageReader.newInstance(CAPTURE_WIDTH, CAPTURE_HEIGHT, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                val baseFps = targetFps.coerceIn(1, 15)
                // Adaptive pacing: drop to 1 fps when screen luma is unchanged to save CPU/battery across all apps.
                val effectiveFps = if (staticFrames >= 4) 1 else baseFps
                val minGapMs = 1000L / effectiveFps
                if (now - lastFrameMs < minGapMs) return@setOnImageAvailableListener
                lastFrameMs = now

                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                var lumaSum = 0L
                val out = reusableBuffer
                for (y in 0 until CAPTURE_HEIGHT) {
                    val rowBase = y * rowStride
                    val dstBase = y * CAPTURE_WIDTH
                    for (x in 0 until CAPTURE_WIDTH) {
                        val idx = rowBase + x * pixelStride
                        if (idx + 3 < buffer.limit()) {
                            val red = buffer.get(idx).toInt() and 0xFF
                            val green = buffer.get(idx + 1).toInt() and 0xFF
                            val blue = buffer.get(idx + 2).toInt() and 0xFF
                            out[dstBase + x] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
                            lumaSum += (red * 2 + green * 5 + blue) shr 3
                        }
                    }
                }
                val avgDiff = kotlin.math.abs(lumaSum - lastLumaSum) / (CAPTURE_WIDTH * CAPTURE_HEIGHT).toLong()
                lastLumaSum = lumaSum
                staticFrames = if (avgDiff <= 1L) (staticFrames + 1).coerceAtMost(20) else 0
                onFrame?.invoke(CapturedFrame(out.copyOf(), CAPTURE_WIDTH, CAPTURE_HEIGHT, now))
            } finally {
                img.close()
            }
        }, h)

        virtualDisplay = proj.createVirtualDisplay(
            "FlickAmbilight",
            CAPTURE_WIDTH,
            CAPTURE_HEIGHT,
            160,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            h,
        )
        running = true
        FaserfLogger.i("Ambilight", "ScreenCaptureService running ${CAPTURE_WIDTH}x${CAPTURE_HEIGHT}")
    }

    private fun stopCapture() {
        running = false
        val vd = virtualDisplay
        virtualDisplay = null
        val reader = imageReader
        imageReader = null
        val proj = projection
        projection = null
        val thread = handlerThread
        handlerThread = null
        handler = null

        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { vd?.release() }
        runCatching { reader?.close() }
        runCatching { proj?.stop() }
        runCatching { thread?.quitSafely() }
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    companion object {
        const val CAPTURE_WIDTH = 48
        const val CAPTURE_HEIGHT = 27
        const val ACTION_STOP = "app.flick.tv.ambilight.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "ambilight_capture"
        private const val NOTIFICATION_ID = 4401

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var targetFps: Int = 3

        @Volatile
        var onFrame: ((CapturedFrame) -> Unit)? = null

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, ScreenCaptureService::class.java))
            }
            running = false
        }
    }
}
