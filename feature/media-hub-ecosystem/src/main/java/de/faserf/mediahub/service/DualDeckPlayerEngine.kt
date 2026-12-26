// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.CrossfadeFilterAudioProcessor
import de.faserf.mediacore.engine.DeckSlot
import de.faserf.mediacore.engine.DspScenePresets
import de.faserf.mediacore.engine.DualDeckStateMachine
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.FftSpectralSnapshot
import de.faserf.mediacore.engine.LufsTarget
import de.faserf.mediacore.engine.TransitionEngine
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.SpectralAndBeatAnalyzer
import de.faserf.mediahub.controller.SpectralReport
import de.faserf.mediahub.controller.SpectralVerdict

/**
 * True Dual-ExoPlayer Deck Engine (Deck A + Deck B) powering zero-glitch gapless handoff
 * and smooth filter/volume crossfades driven by [DualDeckStateMachine] and [TransitionEngine].
 */
@UnstableApi
internal class DualDeckPlayerEngine(
    context: Context,
    mediaSourceFactory: DefaultMediaSourceFactory,
    audioAttributes: AudioAttributes,
) {
    private val dspA = CrossfadeFilterAudioProcessor()
    private val dspB = CrossfadeFilterAudioProcessor()
    private val stateMachine = DualDeckStateMachine()
    private val handler = Handler(Looper.getMainLooper())
    private var crossfadeJob: Runnable? = null

    val playerA: ExoPlayer = buildPlayer(context, dspA, mediaSourceFactory, audioAttributes)
    val playerB: ExoPlayer = buildPlayer(context, dspB, mediaSourceFactory, audioAttributes)

    private var masterVolume: Float = 1.0f
    private var currentActiveSlot: DeckSlot = DeckSlot.A

    val activePlayer: ExoPlayer
        get() = if (currentActiveSlot == DeckSlot.A) playerA else playerB

    val standbyPlayer: ExoPlayer
        get() = if (currentActiveSlot == DeckSlot.A) playerB else playerA

    private val activeDsp: CrossfadeFilterAudioProcessor
        get() = if (currentActiveSlot == DeckSlot.A) dspA else dspB

    private val standbyDsp: CrossfadeFilterAudioProcessor
        get() = if (currentActiveSlot == DeckSlot.A) dspB else dspA

    private fun buildPlayer(
        context: Context,
        dsp: CrossfadeFilterAudioProcessor,
        mediaSourceFactory: DefaultMediaSourceFactory,
        audioAttributes: AudioAttributes,
    ): ExoPlayer {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(ctx)
                .setAudioProcessors(arrayOf(dsp))
                .build()
        }
        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    fun applyDsp(
        preset: EqPreset,
        enabled: Boolean,
        skipSilence: Boolean,
        linearGain: Double = 1.0,
        dspSceneId: String = "",
        karaokeMode: String = "",
        lufsTargetDb: Int = 0,
        hardwareOffload: Boolean = false,
        onLiveSpectral: ((SpectralReport) -> Unit)? = null,
    ) {
        val clampedGain = linearGain.coerceIn(0.0, 2.0)
        val scenePreset = dspSceneId.takeIf { it.isNotBlank() }?.let { DspScenePresets.byId(it) }
        val vocalAmt = if (karaokeMode.isNotBlank() && !karaokeMode.equals("OFF", ignoreCase = true)) 0.92f else 0f
        val lufsEnum = when (lufsTargetDb) {
            -18 -> LufsTarget.QUIET
            -14 -> LufsTarget.NORMAL
            -11 -> LufsTarget.LOUD
            else -> LufsTarget.OFF
        }
        val fftCb: ((FftSpectralSnapshot) -> Unit)? = onLiveSpectral?.let { listener ->
            { snap ->
                val verdict = when {
                    snap.cutoffHz >= 21_500 -> SpectralVerdict.LOSSLESS_VERIFIED
                    snap.isLikelyTranscode -> SpectralVerdict.UPSAMPLED_LOSSY_WARNING
                    snap.cutoffHz > 0 -> SpectralVerdict.LOSSLESS_VERIFIED
                    else -> SpectralVerdict.UNKNOWN
                }
                listener(SpectralReport(cutoffHz = snap.cutoffHz, verdict = verdict))
            }
        }
        listOf(dspA, dspB).forEach { dsp ->
            dsp.eqPreset = preset
            dsp.linearGain = clampedGain
            dsp.dspScenePreset = scenePreset
            dsp.vocalSuppressAmount = vocalAmt
            dsp.lufsTarget = lufsEnum
            dsp.onFftSpectrumSnapshot = fftCb
            dsp.enabled = enabled || scenePreset != null || vocalAmt > 0f || lufsEnum != LufsTarget.OFF ||
                preset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 }
        }
        val offloadPrefs = androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (hardwareOffload) {
                    androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                } else {
                    androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                },
            )
            .build()
        listOf(playerA, playerB).forEach { p ->
            p.skipSilenceEnabled = skipSilence
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setAudioOffloadPreferences(offloadPrefs)
                .build()
        }
    }

    fun resetFilters() {
        listOf(dspA, dspB).forEach { dsp ->
            dsp.dynamicLowPassHz = 20_000.0
            dsp.dynamicHighPassHz = 20.0
        }
    }

    fun setMasterVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, 1f)
        if (crossfadeJob == null) {
            activePlayer.volume = masterVolume
            standbyPlayer.volume = 0f
        }
    }

    fun preloadStandby(mediaItem: MediaItem, speed: Float = 1f, pitch: Float = 1f) {
        val standby = standbyPlayer
        standby.volume = 0f
        standby.playbackParameters = PlaybackParameters(speed.coerceIn(0.5f, 2f), pitch.coerceIn(0.5f, 2f))
        standby.setMediaItem(mediaItem)
        standby.prepare()
        standby.playWhenReady = false
    }

    fun startCrossfade(
        durationMs: Long,
        style: TransitionStyle,
        onComplete: () -> Unit = {},
    ) {
        cancelCrossfade()
        val outgoing = activePlayer
        val incoming = standbyPlayer
        val outDsp = activeDsp
        val inDsp = standbyDsp
        if (incoming.mediaItemCount == 0) return

        val safeDur = durationMs.coerceIn(250L, 12_000L)
        val startedAt = System.currentTimeMillis()
        incoming.volume = 0f
        incoming.playWhenReady = true
        incoming.play()

        val runnable = object : Runnable {
            override fun run() {
                val progress = ((System.currentTimeMillis() - startedAt).toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
                val frame = TransitionEngine.evaluate(style, progress)
                outgoing.volume = (frame.gainOut * masterVolume).coerceIn(0f, 1f)
                incoming.volume = (frame.gainIn * masterVolume).coerceIn(0f, 1f)
                outDsp.dynamicLowPassHz = frame.lowPassOutHz.toDouble()
                inDsp.dynamicHighPassHz = frame.highPassInHz.toDouble()
                if (progress >= 1f) {
                    outgoing.pause()
                    outgoing.volume = 0f
                    incoming.volume = masterVolume
                    resetFilters()
                    stateMachine.commitDeckSwap()
                    currentActiveSlot = if (currentActiveSlot == DeckSlot.A) DeckSlot.B else DeckSlot.A
                    crossfadeJob = null
                    onComplete()
                } else {
                    handler.postDelayed(this, 40L)
                }
            }
        }
        crossfadeJob = runnable
        handler.post(runnable)
    }

    fun cancelCrossfade() {
        crossfadeJob?.let { handler.removeCallbacks(it) }
        crossfadeJob = null
        resetFilters()
    }

    fun initFlatIfNeeded() {
        if (dspA.eqPreset.bands.isEmpty()) dspA.eqPreset = BiquadFilterMath.flat10Band()
        if (dspB.eqPreset.bands.isEmpty()) dspB.eqPreset = BiquadFilterMath.flat10Band()
    }

    fun release() {
        cancelCrossfade()
        playerA.release()
        playerB.release()
    }
}
