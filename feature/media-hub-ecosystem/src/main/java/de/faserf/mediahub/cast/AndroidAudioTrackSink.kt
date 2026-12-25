// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.cast

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import xyz.gianlu.librespot.player.mixing.output.OutputAudioFormat
import xyz.gianlu.librespot.player.mixing.output.SinkException
import xyz.gianlu.librespot.player.mixing.output.SinkOutput

/**
 * Native Android [AudioTrack] implementation of librespot-java [SinkOutput].
 * Streams decoded 16-bit PCM directly from Spotify Connect without requiring
 * `javax.sound.sampled` or any external server backend.
 */
class AndroidAudioTrackSink : SinkOutput {
    @Volatile
    private var track: AudioTrack? = null

    @Volatile
    private var currentVolume: Float = 1f

    override fun start(format: OutputAudioFormat): Boolean {
        release()
        val sampleRate = format.sampleRate.toInt().coerceAtLeast(8_000)
        val channelConfig = if (format.channels == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelConfig, encoding)
        if (minBuf <= 0) {
            throw SinkException("Invalid AudioTrack minBufferSize=$minBuf for ${sampleRate}Hz", null)
        }
        val bufferSize = (minBuf * 4).coerceAtLeast(16_384)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val audioFormat = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(channelConfig)
            .setEncoding(encoding)
            .build()
        val created = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        created.setVolume(currentVolume)
        created.play()
        track = created
        return true
    }

    override fun write(buffer: ByteArray, offset: Int, len: Int) {
        val t = track ?: return
        if (t.state != AudioTrack.STATE_INITIALIZED || len <= 0) return
        t.write(buffer, offset, len, AudioTrack.WRITE_BLOCKING)
    }

    override fun setVolume(volume: Float): Boolean {
        val clamped = volume.coerceIn(0f, 1f)
        currentVolume = clamped
        track?.setVolume(clamped)
        return true
    }

    override fun flush() {
        runCatching { track?.flush() }
    }

    override fun drain() {
        runCatching { track?.stop() }
    }

    override fun stop() {
        runCatching {
            track?.pause()
            track?.flush()
        }
    }

    override fun release() {
        val old = track ?: return
        track = null
        runCatching {
            old.stop()
            old.release()
        }
    }

    override fun close() {
        release()
    }
}
