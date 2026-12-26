// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import de.faserf.common.FaserfLogger
import java.util.concurrent.atomic.AtomicBoolean

/**
 * TV-side low-latency receiver for Phone -> TV Screen + Audio casting over `/ws/cast`.
 * Renders H.264 video frames via hardware `MediaCodec` onto a full-screen `SurfaceView`
 * and plays raw 48 kHz stereo PCM audio via `AudioTrack`.
 */
class TvCastReceiverActivity : Activity(), SurfaceHolder.Callback, CastFrameSink {
    private lateinit var surfaceView: SurfaceView
    private var videoDecoder: MediaCodec? = null
    private var audioTrack: AudioTrack? = null
    private val decoderReady = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        setContentView(surfaceView)
        initAudioTrack()
    }

    override fun onResume() {
        super.onResume()
        CastFrameHub.register(this)
    }

    override fun onPause() {
        CastFrameHub.unregister(this)
        super.onPause()
    }

    override fun onDestroy() {
        CastFrameHub.unregister(this)
        releaseVideoDecoder()
        releaseAudioTrack()
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        initVideoDecoder(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        releaseVideoDecoder()
    }

    override fun onFrame(frame: ReceivedCastFrame) {
        if (frame.isAudio) {
            playPcm(frame.payload)
        } else {
            decodeH264(frame)
        }
    }

    private fun initVideoDecoder(holder: SurfaceHolder) {
        releaseVideoDecoder()
        runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1920, 1080)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, holder.surface, null, 0)
            codec.start()
            videoDecoder = codec
            decoderReady.set(true)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Unable to start H.264 receiver decoder: ${err.message}")
        }
    }

    private fun decodeH264(frame: ReceivedCastFrame) {
        val codec = videoDecoder ?: return
        if (!decoderReady.get()) return
        runCatching {
            val inIdx = codec.dequeueInputBuffer(4_000L)
            if (inIdx >= 0) {
                val buf = codec.getInputBuffer(inIdx) ?: return
                buf.clear()
                val copyLen = minOf(buf.remaining(), frame.payload.size)
                buf.put(frame.payload, 0, copyLen)
                val flags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                codec.queueInputBuffer(inIdx, 0, copyLen, frame.timestampUs, flags)
            }
            val info = MediaCodec.BufferInfo()
            while (true) {
                val outIdx = codec.dequeueOutputBuffer(info, 0L)
                if (outIdx >= 0) {
                    codec.releaseOutputBuffer(outIdx, true)
                } else {
                    break
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "H.264 decode drop: ${err.message}")
        }
    }

    private fun initAudioTrack() {
        runCatching {
            val sampleRate = 48_000
            val channelMask = AudioFormat.CHANNEL_OUT_STEREO
            val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
                .coerceAtLeast(8192)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            audioTrack = track
        }.onFailure { err ->
            FaserfLogger.w(TAG, "AudioTrack init failed: ${err.message}")
        }
    }

    private fun playPcm(pcm: ByteArray) {
        val track = audioTrack ?: return
        runCatching {
            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
        }
    }

    private fun releaseVideoDecoder() {
        decoderReady.set(false)
        runCatching {
            videoDecoder?.stop()
            videoDecoder?.release()
        }
        videoDecoder = null
    }

    private fun releaseAudioTrack() {
        runCatching {
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
    }

    companion object {
        private const val TAG = "TvCastReceiverActivity"
    }
}
