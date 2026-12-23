// SPDX-License-Identifier: MIT
package app.flick.tv.cast

import android.app.Activity
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.companion.CastFrameHub
import de.faserf.hamqtt.companion.CastFrameSink
import de.faserf.hamqtt.companion.ReceivedCastFrame

/**
 * Fullscreen landscape TV cast receiver binding `/ws/cast` H.264 frames from [CastFrameHub]
 * directly to a hardware [MediaCodec] [SurfaceView] decoder (zero external app install).
 */
class TvCastReceiverActivity : Activity(), SurfaceHolder.Callback {
    private var statusView: TextView? = null
    private var videoDecoder: MediaCodec? = null
    private var activeSurface: Surface? = null
    private var videoFramesRendered: Long = 0L
    private var audioFramesReceived: Long = 0L
    private val decoderLock = Any()

    private val frameSink = CastFrameSink { frame ->
        if (frame.isAudio) {
            audioFramesReceived += 1L
        } else {
            decodeVideoFrame(frame)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF060A11.toInt()) }
        val surface = SurfaceView(this).also { it.holder.addCallback(this) }
        val label = TextView(this).apply {
            text = "Ready for incoming /ws/cast stream…"
            setTextColor(0xFF9FA9B6.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
        }
        statusView = label
        root.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setContentView(root)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        activeSurface = holder.surface
        initDecoder(holder.surface)
        CastFrameHub.register(frameSink)
        FaserfLogger.i("TvCastReceiver", "Cast receiver surface ready and registered with CastFrameHub")
        statusView?.text = "Waiting for /ws/cast stream (press Back to exit)"
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        CastFrameHub.unregister(frameSink)
        releaseDecoder()
        activeSurface = null
        FaserfLogger.i("TvCastReceiver", "Cast receiver surface destroyed (video=$videoFramesRendered audio=$audioFramesReceived)")
    }

    override fun onDestroy() {
        CastFrameHub.unregister(frameSink)
        releaseDecoder()
        super.onDestroy()
    }

    private fun initDecoder(surface: Surface) {
        synchronized(decoderLock) {
            releaseDecoderLocked()
            runCatching {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, DEFAULT_WIDTH, DEFAULT_HEIGHT)
                val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec.configure(format, surface, null, 0)
                codec.start()
                videoDecoder = codec
            }.onFailure { err ->
                FaserfLogger.w("TvCastReceiver", "Failed to initialize H.264 MediaCodec decoder", err)
                runOnUiThread {
                    statusView?.text = "H.264 decoder unavailable on this device"
                    statusView?.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun decodeVideoFrame(frame: ReceivedCastFrame) {
        synchronized(decoderLock) {
            val codec = videoDecoder ?: return
            runCatching {
                val inputIndex = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val inputBuf = codec.getInputBuffer(inputIndex) ?: return@runCatching
                    inputBuf.clear()
                    inputBuf.put(frame.payload)
                    val flags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    codec.queueInputBuffer(inputIndex, 0, frame.payload.size, frame.timestampUs, flags)
                }
                val bufferInfo = MediaCodec.BufferInfo()
                var outIndex = codec.dequeueOutputBuffer(bufferInfo, 0L)
                while (outIndex >= 0) {
                    codec.releaseOutputBuffer(outIndex, true)
                    videoFramesRendered += 1L
                    if (videoFramesRendered == 1L) {
                        runOnUiThread { statusView?.visibility = View.GONE }
                    }
                    outIndex = codec.dequeueOutputBuffer(bufferInfo, 0L)
                }
            }.onFailure { err ->
                FaserfLogger.w("TvCastReceiver", "Video decode error; resetting decoder on next keyframe", err)
                if (frame.isKeyFrame) {
                    activeSurface?.let { initDecoder(it) }
                }
            }
        }
    }

    private fun releaseDecoder() {
        synchronized(decoderLock) { releaseDecoderLocked() }
    }

    private fun releaseDecoderLocked() {
        val codec = videoDecoder ?: return
        videoDecoder = null
        runCatching { codec.stop() }
            .onFailure { FaserfLogger.w("TvCastReceiver", "MediaCodec stop warning", it) }
        runCatching { codec.release() }
            .onFailure { FaserfLogger.w("TvCastReceiver", "MediaCodec release warning", it) }
    }

    companion object {
        private const val DEFAULT_WIDTH = 1280
        private const val DEFAULT_HEIGHT = 720
        private const val INPUT_TIMEOUT_US = 10_000L
    }
}
