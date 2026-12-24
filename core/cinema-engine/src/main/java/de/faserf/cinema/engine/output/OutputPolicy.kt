package de.faserf.cinema.engine.output

import de.faserf.cinema.engine.CinemaEngineConfig
import de.faserf.cinema.engine.mpv.DynamicRange
import de.faserf.cinema.engine.mpv.ServerStream
import de.faserf.cinema.engine.mpv.VideoInfo
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure policy computing [OutputPlan] decisions for Android phones, tablets, TVs, and desktops.
 */
object OutputPolicy {
    const val DESKTOP_TOLERANCE = 0.005
    private const val PRECISE_DEVIATION = 0.0002

    fun preOpenVideo(server: ServerStream?, config: CinemaEngineConfig, formFactor: DeviceFormFactor): VideoInfo? {
        if (server == null || server.transcode) return null
        return switchVideo(
            frameRate = server.frameRate,
            width = server.width ?: 0,
            height = server.height ?: 0,
            dynamicRange = server.dynamicRange ?: DynamicRange.SDR,
            config = config,
            formFactor = formFactor,
        )
    }

    fun switchesBeforeDecoder(config: CinemaEngineConfig, formFactor: DeviceFormFactor): Boolean =
        formFactor != DeviceFormFactor.DESKTOP &&
            (config.matchFrameRate || (config.matchResolution && formFactor == DeviceFormFactor.TV))

    fun preDecoderVideo(declared: VideoInfo, config: CinemaEngineConfig, formFactor: DeviceFormFactor): VideoInfo? =
        switchVideo(
            frameRate = declared.fps,
            width = declared.width,
            height = declared.height,
            dynamicRange = declared.dynamicRange,
            config = config,
            formFactor = formFactor,
        )

    private fun switchVideo(
        frameRate: Double?,
        width: Int,
        height: Int,
        dynamicRange: DynamicRange = DynamicRange.SDR,
        config: CinemaEngineConfig,
        formFactor: DeviceFormFactor,
    ): VideoInfo? {
        if (formFactor == DeviceFormFactor.DESKTOP) return null
        val fps = frameRate?.takeIf { it.isFinite() && it > 0.0 && config.matchFrameRate }
        val size = config.matchResolution && formFactor == DeviceFormFactor.TV && width > 0 && height > 0
        if (fps == null && !size) return null
        return VideoInfo(width = width, height = height, codec = null, fps = fps, dynamicRange = dynamicRange)
    }

    fun plan(
        video: VideoInfo?,
        display: DisplayInfo?,
        config: CinemaEngineConfig,
        formFactor: DeviceFormFactor,
        fullscreen: Boolean,
    ): OutputPlan {
        val rate = video?.fps?.takeIf { it.isFinite() && it > 0.0 }
        val videoHdr = video != null && video.dynamicRange != DynamicRange.SDR
        val hdrOutput = config.hdrEnabled && display?.hdrSupported == true
        val current = display?.current
        val mode = when {
            video == null || display == null || current == null -> null
            formFactor == DeviceFormFactor.DESKTOP ->
                rate?.takeIf { fullscreen && config.matchFrameRate }?.let { bestRefreshRate(it, current, display.modes) }
            else -> {
                val fps = rate.takeIf { config.matchFrameRate } ?: 0.0
                val matchRes = config.matchResolution && formFactor == DeviceFormFactor.TV
                val width = if (matchRes) video.width else 0
                val height = if (matchRes) video.height else 0
                DisplayModeSelector.findBestMode(fps, current, display.modes, width, height, matchRes)?.mode
            }
        }
        return OutputPlan(
            frameRate = rate,
            mode = mode,
            hdr = hdrOutput && videoHdr,
            hdrOutput = hdrOutput,
            enableHdr = formFactor == DeviceFormFactor.DESKTOP && fullscreen && config.matchDynamicRange &&
                videoHdr && display?.hdrSupported == true && !display.hdrEnabled,
            switchDelaySeconds = config.displaySwitchDelaySeconds,
            audioPassthrough = config.audioPassthroughEnabled(formFactor),
            dolbyVisionConversion = config.dolbyVisionConversion,
        )
    }

    fun bestRefreshRate(fps: Double, current: DisplayMode, modes: List<DisplayMode>): DisplayMode? {
        if (fps <= 0.0) return null
        val sameResolution = modes.filter { it.width == current.width && it.height == current.height }
        val own = lowestMultiple(fps, sameResolution)
        val doubled = if (fps in DisplayModeSelector.HALF_RATE_FPS) lowestMultiple(fps * 2, sameResolution) else null
        val best = if (doubled != null && (own == null || doubled.second - own.second < PRECISE_DEVIATION)) doubled else own
        return best?.first?.takeIf { it.refreshRate != current.refreshRate }
    }

    private fun lowestMultiple(fps: Double, modes: List<DisplayMode>): Pair<DisplayMode, Double>? {
        var best: DisplayMode? = null
        var bestMultiplier = 0
        var bestDeviation = 0.0
        for (mode in modes) {
            val ratio = mode.refreshRate / fps
            val multiplier = ratio.roundToInt()
            if (multiplier < 1) continue
            val deviation = abs(ratio - multiplier) / multiplier
            if (deviation > DESKTOP_TOLERANCE) continue
            val better = best == null || multiplier < bestMultiplier ||
                (multiplier == bestMultiplier && (deviation < bestDeviation || (deviation == bestDeviation && mode.refreshRate > best.refreshRate)))
            if (better) {
                best = mode
                bestMultiplier = multiplier
                bestDeviation = deviation
            }
        }
        return best?.let { it to bestDeviation }
    }

    fun windowsRefreshRate(hertz: Int): Double {
        val nominal = hertz + 1
        return if (nominal % 24 == 0 || nominal % 30 == 0) nominal * 1000.0 / 1001 else hertz.toDouble()
    }
}
