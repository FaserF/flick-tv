// SPDX-License-Identifier: MIT
package app.flick.tv.cast

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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
 * directly to a hardware [MediaCodec] [SurfaceView] decoder, and decoding incoming PCM audio
 * frames through [AudioTrack] simultaneously.
 */
class TvCastReceiverActivity : Activity(), SurfaceHolder.Callback {
    private var statusView: TextView? = null
    private var videoDecoder: MediaCodec? = null
    private var audioTrack: AudioTrack? = null
    private var activeSurface: Surface? = null
    private var videoFramesRendered: Long = 0L
    private var audioFramesPlayed: Long = 0L
    private var audioEnabled: Boolean = true
    private val decoderLock = Any()
    private val audioLock = Any()

    private val frameSink = CastFrameSink { frame ->
        if (frame.isAudio) {
            if (audioEnabled) playAudioFrame(frame)
        } else {
            decodeVideoFrame(frame)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audioEnabled = intent?.getBooleanExtra("audio_enabled", true) ?: true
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
        if (audioEnabled) initAudioTrack()
        CastFrameHub.register(frameSink)
        FaserfLogger.i(TAG, "Cast receiver surface ready (audio=$audioEnabled)")
        statusView?.text = "Waiting for /ws/cast stream (press Back to exit)"
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        CastFrameHub.unregister(frameSink)
        releaseDecoder()
        releaseAudioTrack()
        activeSurface = null
        FaserfLogger.i(TAG, "Cast receiver destroyed (video=$videoFramesRendered audio=$audioFramesPlayed)")
    }

    override fun onDestroy() {
        CastFrameHub.unregister(frameSink)
        releaseDecoder()
        releaseAudioTrack()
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
                FaserfLogger.w(TAG, "Failed to initialize H.264 MediaCodec decoder", err)
                runOnUiThread {
                    statusView?.text = "H.264 decoder unavailable on this device"
                    statusView?.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun initAudioTrack() {
        synchronized(audioLock) {
            releaseAudioTrackLocked()
            runCatching {
                val minBuf = AudioTrack.getMinBufferSize(
                    AUDIO_SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(MIN_AUDIO_BUFFER_BYTES)
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setSampleRate(AUDIO_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                    .also { it.play() }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Failed initializing PCM AudioTrack", err)
            }
        }
    }

    private fun playAudioFrame(frame: ReceivedCastFrame) {
        if (frame.payload.isEmpty()) return
        synchronized(audioLock) {
            val track = audioTrack ?: return
            runCatching {
                val written = track.write(frame.payload, 0, frame.payload.size, AudioTrack.WRITE_NON_BLOCKING)
                if (written > 0) audioFramesPlayed += 1L
            }.onFailure { err ->
                FaserfLogger.d(TAG, "AudioTrack write skipped: ${err.message}")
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
                FaserfLogger.w(TAG, "Video decode error; resetting decoder on next keyframe", err)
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
            .onFailure { FaserfLogger.w(TAG, "MediaCodec stop warning", it) }
        runCatching { codec.release() }
            .onFailure { FaserfLogger.w(TAG, "MediaCodec release warning", it) }
    }

    private fun releaseAudioTrack() {
        synchronized(audioLock) { releaseAudioTrackLocked() }
    }

    private fun releaseAudioTrackLocked() {
        val track = audioTrack ?: return
        audioTrack = null
        runCatching { track.stop() }
            .onFailure { FaserfLogger.d(TAG, "AudioTrack stop warning: ${it.message}") }
        runCatching { track.release() }
            .onFailure { FaserfLogger.d(TAG, "AudioTrack release warning: ${it.message}") }
    }

    companion object {
        private const val TAG = "TvCastReceiver"
        private const val DEFAULT_WIDTH = 1280
        private const val DEFAULT_HEIGHT = 720
        private const val INPUT_TIMEOUT_US = 10_000L
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val MIN_AUDIO_BUFFER_BYTES = 8_192
    }
}
