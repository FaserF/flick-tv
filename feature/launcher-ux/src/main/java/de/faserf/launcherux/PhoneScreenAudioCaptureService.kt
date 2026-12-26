// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.view.Surface
import de.faserf.common.FaserfLogger
import de.faserf.tvremote.cast.ScreenAudioCastController
import de.faserf.tvremote.transport.TvTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service running `MediaProjection` H.264 encoding + Android 10+
 * `AudioPlaybackCapture` PCM streaming over dual-path transport:
 * - Path A: Companion `:8765/ws/cast` (preferred low-latency WebSocket binary frames)
 * - Path B: Direct ADB stream fallback when Companion WS is unavailable.
 */
class PhoneScreenAudioCaptureService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var projection: MediaProjection? = null
    private var encoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var videoJob: Job? = null
    private var audioJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val captureAudio = intent?.getBooleanExtra(EXTRA_ENABLE_AUDIO, true) ?: true
        if (resultCode != 0 && data != null) {
            startCapture(resultCode, data, captureAudio)
        } else if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCapture()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startCapture(resultCode: Int, data: Intent, enableAudio: Boolean) {
        stopCapture()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        val mp = mgr.getMediaProjection(resultCode, data) ?: return
        projection = mp
        val transport = activeTransportProvider?.invoke()
        val controller = activeControllerProvider?.invoke()

        runCatching {
            val width = 1280
            val height = 720
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface: Surface = codec.createInputSurface()
            codec.start()
            encoder = codec

            mp.createVirtualDisplay(
                "SmartHomeCast",
                width,
                height,
                resources.displayMetrics.densityDpi,
                0,
                surface,
                null,
                null,
            )

            videoJob = serviceScope.launch {
                val info = MediaCodec.BufferInfo()
                while (isActive) {
                    val idx = codec.dequeueOutputBuffer(info, 10_000L)
                    if (idx >= 0) {
                        val outBuf = codec.getOutputBuffer(idx)
                        if (outBuf != null && info.size > 0 && transport != null && controller != null) {
                            val chunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(chunk)
                            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            controller.pushEncodedVideoFrame(transport, chunk, info.presentationTimeUs, isKey)
                        }
                        codec.releaseOutputBuffer(idx, false)
                    }
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Video capture setup failed: ${err.message}")
        }

        if (enableAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val config = AudioPlaybackCaptureConfiguration.Builder(mp)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .build()
                val sampleRate = 48_000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(8192)
                val record = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .build()
                record.startRecording()
                audioRecord = record
                audioJob = serviceScope.launch {
                    val pcmBuf = ByteArray(minBuf)
                    while (isActive) {
                        val read = record.read(pcmBuf, 0, pcmBuf.size)
                        if (read > 0 && transport != null && controller != null) {
                            controller.pushCapturedAudioPcm(
                                transport,
                                pcmBuf.copyOf(read),
                                System.nanoTime() / 1_000L,
                            )
                        }
                    }
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Audio capture unavailable: ${err.message}")
            }
        }
    }

    private fun stopCapture() {
        videoJob?.cancel()
        audioJob?.cancel()
        videoJob = null
        audioJob = null
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { encoder?.stop(); encoder?.release() }
        encoder = null
        runCatching { projection?.stop() }
        projection = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(CHANNEL_ID, "TV Screen Cast", NotificationManager.IMPORTANCE_LOW)
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Casting to TV")
                .setContentText("Streaming screen & audio to connected TV")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Casting to TV")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .build()
        }

    companion object {
        private const val TAG = "PhoneCastService"
        private const val CHANNEL_ID = "faserf_tv_cast"
        private const val NOTIFICATION_ID = 48640
        const val ACTION_STOP = "de.faserf.launcherux.CAST_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_ENABLE_AUDIO = "enable_audio"

        @Volatile var activeTransportProvider: (() -> TvTransport?)? = null
        @Volatile var activeControllerProvider: (() -> ScreenAudioCastController?)? = null
    }
}
