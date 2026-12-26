// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import de.faserf.desktop.windows.DisplayOutputSink
import org.json.JSONArray
import java.nio.file.Path
import java.util.Locale

/**
 * Clean JNA binding to `libmpv-2.dll` (Windows) / `libmpv.so.2` (Linux).
 */
interface LibMpvApi : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer?
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_free(data: Pointer)
    fun mpv_error_string(error: Int): String

    companion object {
        const val MPV_FORMAT_STRING = 1
        const val MPV_FORMAT_FLAG = 3
        const val MPV_FORMAT_INT64 = 4
        const val MPV_FORMAT_DOUBLE = 5

        fun load(paths: MpvLibrary.ResolvedPaths): LibMpvApi {
            paths.vulkanLoader?.let { System.load(it.toAbsolutePath().toString()) }
            return Native.load(paths.libraryFile.toAbsolutePath().toString(), LibMpvApi::class.java)
        }
    }
}

/** Minimal `mpv_event` structure mapping for event loop polling. */
@Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
class MpvEvent : Structure() {
    @JvmField var event_id: Int = 0
    @JvmField var error: Int = 0
    @JvmField var reply_userdata: Long = 0L
    @JvmField var data: Pointer? = null
}

data class MpvTrackInfo(
    val id: Int,
    val type: String,
    val title: String = "",
    val lang: String = "",
    val codec: String = "",
    val selected: Boolean = false,
) {
    val displayLabel: String
        get() = listOfNotNull(
            title.takeIf { it.isNotBlank() },
            lang.takeIf { it.isNotBlank() }?.uppercase(Locale.US),
            codec.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifBlank { "Track #$id" }
}

data class MpvChapterInfo(
    val title: String,
    val timeSeconds: Double,
)

data class MpvObservedState(
    val timePosSeconds: Double? = null,
    val durationSeconds: Double? = null,
    val paused: Boolean? = null,
    val eofReached: Boolean = false,
    val audioTracks: List<MpvTrackInfo> = emptyList(),
    val subtitleTracks: List<MpvTrackInfo> = emptyList(),
    val chapters: List<MpvChapterInfo> = emptyList(),
)

/**
 * Host controller wrapping a libmpv handle for Windows/Linux desktop playback.
 *
 * Supports embedded Win32 `HWND` (`wid`), live property observation (`time-pos`, `duration`,
 * `pause`, `track-list`, `chapter-list`, `eof-reached`), dual adaptive `--audio-files` streams,
 * and [DisplayOutputSink] HDR/FPS/WASAPI passthrough integration.
 */
class DesktopMpvHost(
    private val apiProvider: () -> LibMpvApi,
) : DisplayOutputSink, AutoCloseable {
    @Volatile private var handle: Pointer? = null
    @Volatile private var api: LibMpvApi? = null
    @Volatile var attachedHwnd: Long = 0L
        private set
    @Volatile var audioOnlyMode: Boolean = false
        private set

    val isInitialized: Boolean get() = handle != null

    /** Initializes libmpv, optionally attaching to a Win32 `HWND`, subtitle fonts dir, and log file. */
    fun initialize(
        hwnd: Long = 0L,
        subtitleFontsDir: Path? = null,
        mpvLogFile: Path? = null,
        extraOptions: Map<String, String> = emptyMap(),
        audioOnly: Boolean = false,
    ) {
        check(handle == null) { "DesktopMpvHost is already initialized" }
        val lib = apiProvider()
        val ctx = lib.mpv_create() ?: error("mpv_create() returned null")
        try {
            if (audioOnly) {
                setOption(lib, ctx, "vid", "no")
                setOption(lib, ctx, "vo", "null")
            } else {
                if (hwnd != 0L) setOption(lib, ctx, "wid", hwnd.toString())
                setOption(lib, ctx, "vo", "gpu-next")
                setOption(lib, ctx, "gpu-api", "vulkan,d3d11,auto")
                setOption(lib, ctx, "hwdec", "auto-safe")
            }
            setOption(lib, ctx, "keep-open", "yes")
            if (subtitleFontsDir != null) {
                setOption(lib, ctx, "sub-fonts-dir", subtitleFontsDir.toAbsolutePath().toString())
            }
            if (mpvLogFile != null) {
                setOption(lib, ctx, "log-file", mpvLogFile.toAbsolutePath().toString())
            }
            for ((k, v) in extraOptions) {
                setOption(lib, ctx, k, v)
            }
            val rc = lib.mpv_initialize(ctx)
            check(rc >= 0) { "mpv_initialize failed: ${lib.mpv_error_string(rc)} ($rc)" }
            api = lib
            handle = ctx
            attachedHwnd = hwnd
            audioOnlyMode = audioOnly
            observePlaybackProperties()
        } catch (e: RuntimeException) {
            lib.mpv_terminate_destroy(ctx)
            throw e
        }
    }

    /** Registers libmpv observers for live playback telemetry, tracks, chapters, and EOF. */
    fun observePlaybackProperties() {
        val lib = api ?: return
        val ctx = handle ?: return
        lib.mpv_observe_property(ctx, OBS_TIME_POS, "time-pos", LibMpvApi.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, OBS_DURATION, "duration", LibMpvApi.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, OBS_PAUSE, "pause", LibMpvApi.MPV_FORMAT_FLAG)
        lib.mpv_observe_property(ctx, OBS_TRACK_LIST, "track-list", LibMpvApi.MPV_FORMAT_STRING)
        lib.mpv_observe_property(ctx, OBS_CHAPTER_LIST, "chapter-list", LibMpvApi.MPV_FORMAT_STRING)
        lib.mpv_observe_property(ctx, OBS_EOF, "eof-reached", LibMpvApi.MPV_FORMAT_FLAG)
    }

    /** Reads the latest observed properties snapshot safely from libmpv. */
    fun pollObservedState(): MpvObservedState {
        if (!isInitialized) return MpvObservedState()
        val timePos = getProperty("time-pos")?.toDoubleOrNull()
        val duration = getProperty("duration")?.toDoubleOrNull()
        val paused = getProperty("pause")?.let { it.equals("yes", true) || it == "1" || it.equals("true", true) }
        val eof = getProperty("eof-reached")?.let { it.equals("yes", true) || it == "1" } ?: false
        val tracks = parseTrackListJson(getProperty("track-list").orEmpty())
        val chapters = parseChapterListJson(getProperty("chapter-list").orEmpty())
        return MpvObservedState(
            timePosSeconds = timePos,
            durationSeconds = duration,
            paused = paused,
            eofReached = eof,
            audioTracks = tracks.filter { it.type == "audio" },
            subtitleTracks = tracks.filter { it.type == "sub" },
            chapters = chapters,
        )
    }

    fun loadMedia(url: String, startSeconds: Double? = null, audioUrl: String? = null) {
        if (!audioUrl.isNullOrBlank()) {
            setProperty("audio-files", audioUrl)
        } else {
            setProperty("audio-files", "")
        }
        val args = if (startSeconds != null && startSeconds > 0.0) {
            arrayOf<String?>("loadfile", url, "replace", "-1", "start=$startSeconds", null)
        } else {
            arrayOf<String?>("loadfile", url, "replace", null)
        }
        command(args)
    }

    fun setPaused(paused: Boolean) = setProperty("pause", if (paused) "yes" else "no")

    fun seekAbsolute(seconds: Double) = command(arrayOf("seek", seconds.toString(), "absolute", null))

    fun frameStep(forward: Boolean) =
        command(arrayOf(if (forward) "frame-step" else "frame-back-step", null))

    fun setVolume(percent: Double) = setProperty("volume", percent.coerceIn(0.0, 200.0).toString())

    fun setSpeed(speed: Double) = setProperty("speed", String.format(Locale.US, "%.2f", speed.coerceIn(0.25, 3.0)))

    fun setAudioTrack(id: Int?) = setProperty("aid", id?.takeIf { it > 0 }?.toString() ?: "auto")

    fun setSubtitleTrack(id: Int?) = setProperty("sid", if (id == null || id <= 0) "no" else id.toString())

    fun setAbLoop(startSeconds: Double?, endSeconds: Double?) {
        setProperty("ab-loop-a", startSeconds?.takeIf { it >= 0.0 }?.let { String.format(Locale.US, "%.2f", it) } ?: "no")
        val validEnd = endSeconds?.takeIf { startSeconds != null && it > startSeconds }
        setProperty("ab-loop-b", validEnd?.let { String.format(Locale.US, "%.2f", it) } ?: "no")
    }

    /** Applies sanitized key=value lines from a live `mpv.conf` editor, returning applied property count. */
    fun applyMpvConf(raw: String): Int {
        var applied = 0
        for (line in sanitizeMpvConf(raw).lineSequence()) {
            if (line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            if (key.isNotEmpty() && setProperty(key, value)) applied++
        }
        return applied
    }

    fun setShaderChain(shaderFiles: List<Path>) {
        val value = shaderFiles.joinToString(";") { it.toAbsolutePath().toString() }
        setProperty("glsl-shaders", value)
    }

    fun setAudioDelaySeconds(seconds: Double) =
        setProperty("audio-delay", seconds.coerceIn(-10.0, 10.0).toString())

    fun setSubtitleDelaySeconds(seconds: Double) =
        setProperty("sub-delay", seconds.coerceIn(-10.0, 10.0).toString())

    fun setSecondarySubtitle(id: Int?) =
        setProperty("secondary-sid", id?.takeIf { it > 0 }?.toString() ?: "no")

    fun setDeinterlace(enabled: Boolean) =
        setProperty("deinterlace", if (enabled) "yes" else "no")

    fun readStatsSummary(): String {
        val vCodec = getProperty("video-codec") ?: "-"
        val w = getProperty("width") ?: "-"
        val h = getProperty("height") ?: "-"
        val hw = getProperty("hwdec-current") ?: "sw"
        val fps = getProperty("estimated-vf-fps") ?: "-"
        val drops = getProperty("decoder-frame-drop-count") ?: "0"
        val aCodec = getProperty("audio-codec-name") ?: "-"
        return "Video: $vCodec ${w}x${h} ($hw) · FPS: $fps · Drop: $drops · Audio: $aCodec"
    }

    /** Handles desktop playback hotkeys (`[`/`]` speed, `z`/`x` sub delay, `Ctrl+z`/`Ctrl+x` audio delay, `i` stats). */
    fun handleShortcut(key: String, ctrl: Boolean, onStatsToggle: () -> Unit = {}): Boolean = when {
        key == "[" -> {
            val cur = getProperty("speed")?.toDoubleOrNull() ?: 1.0
            setSpeed(cur - 0.1)
        }
        key == "]" -> {
            val cur = getProperty("speed")?.toDoubleOrNull() ?: 1.0
            setSpeed(cur + 0.1)
        }
        key.equals("z", ignoreCase = true) && ctrl -> {
            val cur = getProperty("audio-delay")?.toDoubleOrNull() ?: 0.0
            setAudioDelaySeconds(cur - 0.010)
        }
        key.equals("x", ignoreCase = true) && ctrl -> {
            val cur = getProperty("audio-delay")?.toDoubleOrNull() ?: 0.0
            setAudioDelaySeconds(cur + 0.010)
        }
        key.equals("z", ignoreCase = true) -> {
            val cur = getProperty("sub-delay")?.toDoubleOrNull() ?: 0.0
            setSubtitleDelaySeconds(cur - 0.050)
        }
        key.equals("x", ignoreCase = true) -> {
            val cur = getProperty("sub-delay")?.toDoubleOrNull() ?: 0.0
            setSubtitleDelaySeconds(cur + 0.050)
        }
        key.equals("i", ignoreCase = true) -> {
            onStatsToggle()
            true
        }
        else -> false
    }

    fun setProperty(name: String, value: String): Boolean {
        val lib = api ?: return false
        val ctx = handle ?: return false
        val rc = lib.mpv_set_property_string(ctx, name, value)
        if (rc < 0) DesktopLog.w(TAG) { "mpv_set_property_string($name) failed: ${lib.mpv_error_string(rc)}" }
        return rc >= 0
    }

    fun getProperty(name: String): String? {
        val lib = api ?: return null
        val ctx = handle ?: return null
        val ptr = lib.mpv_get_property_string(ctx, name) ?: return null
        return try {
            ptr.getString(0, "UTF-8")
        } finally {
            lib.mpv_free(ptr)
        }
    }

    override fun holdForDisplay(hold: Boolean) {
        setProperty("pause", if (hold) "yes" else "no")
    }

    override fun setDisplayFps(fps: Double?) {
        setProperty("display-fps-override", fps?.toString() ?: "0")
    }

    override fun setHdrOutput(enabled: Boolean, done: (Boolean) -> Unit) {
        val ok = setProperty("target-colorspace-hint", if (enabled) "yes" else "no")
        done(ok)
    }

    override fun setSdrWhite(nits: Double?) {
        if (nits != null && nits > 0.0) {
            setProperty("target-peak", nits.toInt().toString())
        } else {
            setProperty("target-peak", "auto")
        }
    }

    override fun setAudioPassthrough(enabled: Boolean) {
        val codecs = if (enabled) "ac3,eac3,dts,dts-hd,truehd" else ""
        setProperty("audio-spdif", codecs)
    }

    override fun close() {
        val ctx = handle ?: return
        val lib = api ?: return
        handle = null
        api = null
        attachedHwnd = 0L
        audioOnlyMode = false
        lib.mpv_terminate_destroy(ctx)
    }

    private fun command(args: Array<String?>) {
        val lib = api ?: return
        val ctx = handle ?: return
        val rc = lib.mpv_command(ctx, args)
        if (rc < 0) DesktopLog.w(TAG) { "mpv_command failed: ${lib.mpv_error_string(rc)}" }
    }

    private fun setOption(lib: LibMpvApi, ctx: Pointer, name: String, value: String) {
        val rc = lib.mpv_set_option_string(ctx, name, value)
        if (rc < 0) DesktopLog.w(TAG) { "mpv_set_option_string($name) failed: ${lib.mpv_error_string(rc)}" }
    }

    companion object {
        private const val TAG = "DesktopMpvHost"
        const val OBS_TIME_POS = 1L
        const val OBS_DURATION = 2L
        const val OBS_PAUSE = 3L
        const val OBS_TRACK_LIST = 4L
        const val OBS_CHAPTER_LIST = 5L
        const val OBS_EOF = 6L

        private val SAFE_MPV_PROPERTIES: Set<String> = setOf(
            "vo", "gpu-api", "gpu-context", "hwdec", "hwdec-codecs",
            "profile", "scale", "cscale", "dscale", "correct-downscaling", "linear-downscaling",
            "sigmoid-upscaling", "deband", "deband-iterations", "deband-threshold",
            "deband-range", "deband-grain", "dither-depth", "temporal-dither",
            "target-peak", "target-prim", "target-trc", "target-colorspace-hint",
            "tone-mapping", "tone-mapping-param", "hdr-compute-peak", "gamut-mapping-mode",
            "interpolation", "tscale", "video-sync", "display-fps-override",
            "deinterlace", "brightness", "contrast", "gamma", "saturation", "hue",
            "speed", "volume", "volume-max", "mute", "audio-delay", "audio-pitch-correction",
            "audio-channels", "audio-spdif", "audio-exclusive", "af", "vf",
            "sub-delay", "sub-scale", "sub-pos", "sub-font", "sub-font-size",
            "sub-color", "sub-border-color", "sub-border-size", "sub-shadow-offset",
            "sub-auto", "slang", "alang", "vlang", "secondary-sid",
            "cache", "demuxer-max-bytes", "demuxer-max-back-bytes", "demuxer-readahead-secs",
            "keep-open", "loop-file", "loop-playlist", "hr-seek",
        )

        /** Keeps only comment lines and strict safe-property allowlist entries from `mpv.conf`. */
        fun sanitizeMpvConf(raw: String): String =
            raw.lineSequence()
                .map { it.trim() }
                .filter { line ->
                    if (line.isEmpty()) return@filter false
                    if (line.startsWith("#")) return@filter true
                    val eq = line.indexOf('=')
                    if (eq <= 0) return@filter false
                    val key = line.substring(0, eq).trim().lowercase(Locale.US)
                    key in SAFE_MPV_PROPERTIES
                }
                .joinToString("\n")

        fun parseTrackListJson(raw: String): List<MpvTrackInfo> {
            if (raw.isBlank() || !raw.trimStart().startsWith("[")) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optInt("id", -1)
                        val type = o.optString("type").trim().lowercase(Locale.US)
                        if (id <= 0 || type.isEmpty()) continue
                        add(
                            MpvTrackInfo(
                                id = id,
                                type = type,
                                title = o.optString("title", ""),
                                lang = o.optString("lang", ""),
                                codec = o.optString("codec", ""),
                                selected = o.optBoolean("selected", false),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun parseChapterListJson(raw: String): List<MpvChapterInfo> {
            if (raw.isBlank() || !raw.trimStart().startsWith("[")) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val time = o.optDouble("time", -1.0)
                        if (time < 0.0 || time.isNaN()) continue
                        add(MpvChapterInfo(title = o.optString("title", "Chapter ${i + 1}").ifBlank { "Chapter ${i + 1}" }, timeSeconds = time))
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun fromBundledLibrary(): DesktopMpvHost = DesktopMpvHost {
            val resolved = MpvLibrary.resolve()
                ?: error("libmpv native library not found (set -D${MpvLibrary.DIR_PROPERTY})")
            LibMpvApi.load(resolved)
        }
    }
}
