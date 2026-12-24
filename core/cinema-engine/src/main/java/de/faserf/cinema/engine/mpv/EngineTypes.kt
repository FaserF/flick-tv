package de.faserf.cinema.engine.mpv

/** Default upper bound for mpv volume property (`volume-max`). */
const val MPV_VOLUME_MAX: Double = 100.0

/** Video dynamic range classification reported by mpv or server metadata. */
enum class DynamicRange {
    SDR,
    HDR10,
    HLG,
    DOLBY_VISION,
}

/** How the decoder handles Dolby Vision Profile 7 dual-layer streams. */
enum class DolbyVisionConversion(val engineValue: String, val wire: String) {
    AUTO("auto", "auto"),
    NATIVE("native", "native"),
    CONVERT_TO_81("dv81", "dv81"),
    STRIP_TO_BASE_LAYER("hevc_strip", "hevc_strip"),
    ;

    companion object {
        fun fromWire(value: String?): DolbyVisionConversion =
            entries.firstOrNull { it.wire.equals(value, ignoreCase = true) } ?: AUTO
    }
}

/** Who converts HDR to SDR when the display does not accept the video's HDR format. */
enum class HdrToSdr(val mpv: String) {
    PLAYER("player"),
    DEVICE("device"),
    AUTO("auto"),
    ;

    companion object {
        fun fromWire(value: String?): HdrToSdr =
            entries.firstOrNull { it.mpv.equals(value, ignoreCase = true) } ?: PLAYER
    }
}

/** Channel output limit applied by the audio pipeline. */
enum class AudioChannels(val mpvValue: String) {
    AUTO("auto-safe"),
    SURROUND_51("5.1"),
    STEREO("stereo"),
}

/** Downmix matrix choice when folding surround to stereo. */
enum class Downmix(val id: String) {
    DEFAULT("default"),
    NIGHT("night"),
    CENTER_BOOST("center_boost"),
}

/** Effective audio state applied by mpv. */
data class AudioState(
    val passthrough: Boolean = false,
    val passthroughCodecs: List<String> = emptyList(),
    val normalization: Boolean = false,
    val channels: AudioChannels = AudioChannels.AUTO,
    val downmix: Downmix = Downmix.DEFAULT,
    val speed: Double = 1.0,
)

/** Metadata about the active audio track. */
data class AudioInfo(
    val codec: String? = null,
    val channels: Int? = null,
    val sampleRate: Int? = null,
    val bitrate: Long? = null,
    val language: String? = null,
    val title: String? = null,
)

/** Metadata about a video stream from container probing or server metadata. */
data class VideoInfo(
    val width: Int = 0,
    val height: Int = 0,
    val codec: String? = null,
    val fps: Double? = null,
    val dynamicRange: DynamicRange = DynamicRange.SDR,
    val dolbyVisionProfile: Int? = null,
    val codecProfile: String? = null,
)

/** Pre-open stream description provided by the media server. */
data class ServerStream(
    val frameRate: Double? = null,
    val width: Int? = null,
    val height: Int? = null,
    val dynamicRange: DynamicRange? = null,
    val transcode: Boolean = false,
)

/** A selectable track entry reported by mpv's `track-list`. */
data class TrackInfo(
    val id: Long,
    val type: String,
    val title: String? = null,
    val language: String? = null,
    val codec: String? = null,
    val selected: Boolean = false,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val isExternal: Boolean = false,
    val dolbyVisionProfile: Int? = null,
)

/** An audio output device entry from mpv's `audio-device-list`. */
data class AudioDeviceInfoEntry(
    val name: String,
    val description: String,
)

/** Video aspect/zoom layout modes mapped to mpv properties. */
data class VideoLayout(
    val mode: Mode = Mode.FIT,
    val zoom: Double = 0.0,
    val panX: Double = 0.0,
    val panY: Double = 0.0,
) {
    enum class Mode { FIT, FILL, STRETCH, ORIGINAL }

    fun properties(surfaceAspect: Double? = null): Map<String, String> = when (mode) {
        Mode.FIT -> mapOf(
            "keepaspect" to "yes",
            "panscan" to "0",
            "video-zoom" to zoom.toString(),
            "video-pan-x" to panX.toString(),
            "video-pan-y" to panY.toString(),
        )
        Mode.FILL -> mapOf(
            "keepaspect" to "yes",
            "panscan" to "1",
            "video-zoom" to zoom.toString(),
            "video-pan-x" to panX.toString(),
            "video-pan-y" to panY.toString(),
        )
        Mode.STRETCH -> mapOf(
            "keepaspect" to "no",
            "panscan" to "0",
            "video-aspect-override" to (surfaceAspect?.takeIf { it > 0.0 }?.toString() ?: "-1"),
            "video-zoom" to zoom.toString(),
        )
        Mode.ORIGINAL -> mapOf(
            "keepaspect" to "yes",
            "panscan" to "0",
            "video-unscaled" to "yes",
        )
    }
}

/** Subtitle styling options applied to libass / mpv. */
data class SubtitleStyle(
    val font: String? = null,
    val fontSize: Int = 55,
    val textColor: String = "#FFFFFFFF",
    val borderColor: String = "#FF000000",
    val backgroundColor: String = "#00000000",
    val borderSize: Double = 3.0,
    val pos: Int = 100,
    val marginY: Int = 22,
    val marginX: Int? = null,
    val alignY: String? = null,
    val scale: Double? = null,
    val bold: Boolean = false,
    val overrideAssStyles: Boolean = false,
    val assOverride: String? = null,
)

/** Snapshot of playback state emitted by [PlayerEngine] to listeners. */
data class EngineState(
    val loadId: Long = 0L,
    val loaded: Boolean = false,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val eof: Boolean = false,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val cacheStartSeconds: Double? = null,
    val cacheEndSeconds: Double? = null,
    val speed: Double = 1.0,
    val volume: Double = 100.0,
    val muted: Boolean = false,
    val hwdec: String? = null,
    val currentVo: String? = null,
    val audioPassthrough: Boolean = false,
    val video: VideoInfo? = null,
    val audio: AudioInfo? = null,
    val outputDynamicRange: DynamicRange = DynamicRange.SDR,
    val tracks: List<TrackInfo> = emptyList(),
    val error: String? = null,
)

/** Request to open a media URL or Android `content://` URI in mpv. */
data class LoadRequest(
    val url: String,
    val title: String? = null,
    val startSeconds: Double = 0.0,
    val headers: Map<String, String> = emptyMap(),
    val options: Map<String, String> = emptyMap(),
    val server: ServerStream? = null,
    val hwdecOverride: String? = null,
    val autoPlay: Boolean = true,
)

/** Handle returned by pre-decoder display hold requests. */
interface DecoderHold {
    suspend fun awaitVideo(): VideoInfo?
    fun release()
}
