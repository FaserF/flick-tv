package de.faserf.cinema.engine

import android.content.Context
import de.faserf.cinema.engine.mpv.AndroidEngineOptions
import de.faserf.cinema.engine.mpv.AndroidSubtitleFonts
import de.faserf.cinema.engine.mpv.AudioChannels
import de.faserf.cinema.engine.mpv.AudioState
import de.faserf.cinema.engine.mpv.EngineLog
import de.faserf.cinema.engine.mpv.MpvEngineEvents
import de.faserf.cinema.engine.mpv.MpvPlayerEngine
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.PlayerEngine
import de.faserf.cinema.engine.mpv.PlayerEngineListener

/**
 * Cinema-configured mpv playback engine recording allowlisted runtime diagnostics
 * for exit-report attribution.
 */
class CinemaMpvEngine private constructor(
    val mpv: MpvPlayerEngine,
    private val diagnostics: CinemaPlaybackDiagnostics,
) : PlayerEngine by mpv {

    constructor(
        context: Context,
        config: CinemaEngineConfig,
        tv: Boolean,
        subtitleFonts: AndroidSubtitleFonts? = null,
        extraOptions: Map<String, String> = emptyMap(),
        events: MpvEngineEvents = object : MpvEngineEvents {},
        log: EngineLog = EngineLog(),
    ) : this(context, CinemaPlaybackDiagnostics(context), config, tv, subtitleFonts, extraOptions, events, log)

    private constructor(
        context: Context,
        diagnostics: CinemaPlaybackDiagnostics,
        config: CinemaEngineConfig,
        tv: Boolean,
        subtitleFonts: AndroidSubtitleFonts?,
        extraOptions: Map<String, String>,
        events: MpvEngineEvents,
        log: EngineLog,
    ) : this(
        MpvPlayerEngine(context, engineOptions(config, tv, subtitleFonts, extraOptions, diagnosed(events, diagnostics), log)),
        diagnostics,
    )

    fun attach(view: MpvVideoView) = mpv.attach(view)
    fun detach(view: MpvVideoView) = mpv.detach(view)

    override fun setListener(listener: PlayerEngineListener?) {
        mpv.setListener(
            listener?.let { downstream ->
                PlayerEngineListener { state ->
                    diagnostics.update(state)
                    downstream.onState(state)
                }
            },
        )
    }

    override fun release() {
        mpv.release()
        diagnostics.released()
    }

    internal companion object {
        internal fun diagnosed(events: MpvEngineEvents, diagnostics: CinemaPlaybackDiagnostics): MpvEngineEvents =
            object : MpvEngineEvents by events {
                override fun onLoad() {
                    diagnostics.opened()
                    events.onLoad()
                }

                override fun onAudioState(state: AudioState) {
                    diagnostics.audio(
                        normalization = state.normalization,
                        downmix = state.channels == AudioChannels.STEREO,
                    )
                    events.onAudioState(state)
                }
            }

        private fun engineOptions(
            config: CinemaEngineConfig,
            tv: Boolean,
            subtitleFonts: AndroidSubtitleFonts?,
            extraOptions: Map<String, String>,
            events: MpvEngineEvents,
            log: EngineLog,
        ): AndroidEngineOptions = AndroidEngineOptions {
            this.extraOptions = extraOptions
            this.tv = tv
            this.subtitleFonts = subtitleFonts
            osdRenderScale = config.subtitleRenderScale
            hdrOutput = config.hdrEnabled
            dolbyVisionOutput = !config.disableDolbyVision
            dolbyVisionConversion = config.dolbyVisionConversion
            hdrToSdr = config.hdrToSdrConversion
            volumeMax = CinemaMpvStartup.volumeMax(config)
            logLevel = CinemaMpvStartup.logLevel(config.debugLogging)
            userConfig = CinemaMpvStartup.userConfig(config, log)
            this.log = log
            this.events = events
        }
    }
}
