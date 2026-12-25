// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import de.faserf.automation.ActionSpec
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays unmistakable, non-call/non-alarm chimes (classic harmonic Ding-Dong doorbell,
 * Westminster 4-tone chime, soft ping, alert pulse, or user-picked Android audio URI).
 * Can bypass `RINGER_MODE_SILENT` / DND cleanly via `USAGE_ALARM` + scaled PCM gain.
 */
object DistinctChimePlayer {
    private const val TAG = "DistinctChime"
    private const val SAMPLE_RATE = 44_100
    const val CHANNEL_DOORBELL = "automation_doorbell_chime"

    fun ensureDoorbellChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_DOORBELL) != null) return
        val channel = NotificationChannel(
            CHANNEL_DOORBELL,
            "Doorbell Chime",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Distinct high-priority doorbell alerts"
            setBypassDnd(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 120, 260)
        }
        nm.createNotificationChannel(channel)
    }

    suspend fun play(ctx: Context, spec: ActionSpec.PlayCustomSound): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val vol = (spec.volumePercent.coerceIn(5, 100)) / 100f
                val reps = spec.repeatCount.coerceIn(1, 5)
                if (spec.customUri.isNotBlank()) {
                    playCustomUri(ctx, spec.customUri, spec.bypassSilent, vol)
                    return@runCatching "custom_uri"
                }
                val notes = patternForPreset(spec.soundPreset)
                val pcm = synthesizeChime(notes, vol)
                val attrs = buildAudioAttributes(spec.bypassSilent)
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(pcm.size * 2)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                try {
                    for (i in 0 until reps) {
                        track.stop()
                        track.reloadStaticData()
                        track.write(pcm, 0, pcm.size)
                        track.play()
                        val durationMs = (pcm.size * 1000L) / SAMPLE_RATE
                        delay(durationMs + if (i + 1 < reps) 320L else 80L)
                    }
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
                spec.soundPreset
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Chime playback failed: ${err.message}", err)
            }
        }

    private suspend fun playCustomUri(ctx: Context, uriStr: String, bypassSilent: Boolean, volume: Float) {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(buildAudioAttributes(bypassSilent))
            player.setDataSource(ctx, Uri.parse(uriStr))
            player.setVolume(volume, volume)
            player.prepare()
            player.start()
            val maxWaitMs = player.duration.toLong().coerceIn(500L, 10_000L)
            delay(maxWaitMs)
        } finally {
            runCatching { player.stop() }
            runCatching { player.release() }
        }
    }

    private fun buildAudioAttributes(bypassSilent: Boolean): AudioAttributes = AudioAttributes.Builder()
        .setUsage(if (bypassSilent) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    internal data class BellNote(val freqHz: Double, val startMs: Int, val durationMs: Int, val gain: Double)

    private fun patternForPreset(preset: String): List<BellNote> = when (preset.lowercase()) {
        "doorbell_westminster" -> listOf(
            BellNote(659.25, 0, 520, 0.90),    // E5
            BellNote(523.25, 380, 520, 0.85),  // C5
            BellNote(587.33, 760, 520, 0.85),  // D5
            BellNote(392.00, 1140, 880, 0.95), // G4
        )
        "soft_chime" -> listOf(
            BellNote(880.00, 0, 480, 0.55),    // A5
        )
        "alert_pulse" -> listOf(
            BellNote(783.99, 0, 220, 0.80),    // G5
            BellNote(987.77, 240, 320, 0.85),  // B5
        )
        else -> listOf(
            // Classic unmistakable two-tone Doorbell "Ding-Dong" (E5 -> C5)
            BellNote(659.25, 0, 620, 0.95),
            BellNote(523.25, 420, 880, 0.95),
        )
    }

    /** Synthesizes harmonic bell PCM samples with soft attack & natural exponential decay. */
    internal fun synthesizeChime(notes: List<BellNote>, masterVolume: Float): ShortArray {
        val totalMs = (notes.maxOfOrNull { it.startMs + it.durationMs } ?: 400) + 120
        val totalSamples = (totalMs * SAMPLE_RATE) / 1000
        val mix = DoubleArray(totalSamples)
        for (note in notes) {
            val start = (note.startMs * SAMPLE_RATE) / 1000
            val len = (note.durationMs * SAMPLE_RATE) / 1000
            val end = (start + len).coerceAtMost(totalSamples)
            for (i in start until end) {
                val t = (i - start).toDouble() / SAMPLE_RATE
                val attack = if (t < 0.008) t / 0.008 else 1.0
                val decay = exp(-3.4 * t / (note.durationMs / 1000.0))
                val env = attack * decay * note.gain
                // Fundamental + warm 2nd & subtle metallic 3rd bell partial
                val wave = 0.65 * sin(2.0 * PI * note.freqHz * t) +
                    0.24 * sin(2.0 * PI * note.freqHz * 2.0 * t) +
                    0.11 * sin(2.0 * PI * note.freqHz * 3.01 * t)
                mix[i] += wave * env
            }
        }
        val out = ShortArray(totalSamples)
        val scale = (Short.MAX_VALUE * masterVolume.coerceIn(0.05f, 1f)).toDouble()
        for (i in 0 until totalSamples) {
            val clamped = mix[i].coerceIn(-1.0, 1.0)
            out[i] = (clamped * scale).toInt().toShort()
        }
        return out
    }
}
