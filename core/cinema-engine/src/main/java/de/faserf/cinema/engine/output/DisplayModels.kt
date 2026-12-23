package de.faserf.cinema.engine.output

import de.faserf.cinema.engine.mpv.DolbyVisionConversion

/** Device class governing display-switching and passthrough defaults. */
enum class DeviceFormFactor {
    PHONE,
    TABLET,
    TV,
    DESKTOP,
}

/** Hardware video codec identifiers reported by [CinemaDeviceOutput]. */
enum class VideoCodec {
    AVC,
    HEVC,
    AV1,
    VP9,
}

/** One physical display mode reported by the platform. */
data class DisplayMode(
    val id: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Double,
)

/** Capabilities of the active display. */
data class DisplayInfo(
    val modes: List<DisplayMode>,
    val current: DisplayMode?,
    val hdrSupported: Boolean,
    val hdrEnabled: Boolean,
)

/** Display HDR and hardware-decoder capabilities of the device. */
data class VideoCapabilities(
    val hdr: Boolean,
    val dolbyVision: Boolean,
    val hardwareCodecs: Set<VideoCodec>,
)

/** Capability flags exposed to Cinema settings screens. */
data class DeviceFeatures(
    val hdr: Boolean,
    val audioPassthrough: Boolean,
    val memoryBytes: Long,
)

/** Complete platform output decision calculated from video metadata, display state, and settings. */
data class OutputPlan(
    val frameRate: Double?,
    val mode: DisplayMode?,
    val hdr: Boolean,
    val hdrOutput: Boolean,
    val enableHdr: Boolean,
    val switchDelaySeconds: Int,
    val audioPassthrough: Boolean,
    val dolbyVisionConversion: DolbyVisionConversion,
)

/** Host abstraction applying [OutputPlan] decisions to the platform window, audio route, and engine. */
interface PlaybackOutputHost {
    val switchesBeforeOpen: Boolean
    fun holdDecoder(): de.faserf.cinema.engine.mpv.DecoderHold
    suspend fun display(): DisplayInfo
    suspend fun apply(plan: OutputPlan): Boolean
    fun restore()
}

/** Extended [PlaybackOutputHost] that waits for HDMI to exit the playback mode before teardown. */
interface ExitRestoringOutputHost : PlaybackOutputHost {
    val restoresBeforeExit: Boolean
    suspend fun restoreBeforeExit()
}
