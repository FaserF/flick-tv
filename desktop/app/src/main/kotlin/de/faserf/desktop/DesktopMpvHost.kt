package de.faserf.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import de.faserf.desktop.windows.DisplayOutputSink
import java.nio.file.Path

/**
 * Clean JNA binding to `libmpv-2.dll` (Windows) / `libmpv.so.2` (Linux).
 *
 * Targets JDK 17 and JDK 21 directly without `--enable-preview` foreign-linker flags so both
 * Gradle 8.11.1 and `jpackage` produce clean native Windows images.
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
            // Preload bundled vulkan-1.dll beside libmpv-2.dll so systems without a driver loader succeed.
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

/**
 * Host controller wrapping a libmpv handle for Windows/Linux desktop playback.
 *
 * Implements [DisplayOutputSink] so [de.faserf.desktop.windows.WindowsDisplayMatching] drives
 * HDR colorspace hints, SDR white level, display FPS overrides, audio passthrough, and display hold.
 */
class DesktopMpvHost(
    private val apiProvider: () -> LibMpvApi,
) : DisplayOutputSink, AutoCloseable {
    @Volatile private var handle: Pointer? = null
    @Volatile private var api: LibMpvApi? = null

    val isInitialized: Boolean get() = handle != null

    /** Initializes libmpv, optionally attaching to a Win32 `HWND`, subtitle fonts dir, and log file. */
    fun initialize(
        hwnd: Long = 0L,
        subtitleFontsDir: Path? = null,
        mpvLogFile: Path? = null,
        extraOptions: Map<String, String> = emptyMap(),
    ) {
        check(handle == null) { "DesktopMpvHost is already initialized" }
        val lib = apiProvider()
        val ctx = lib.mpv_create() ?: error("mpv_create() returned null")
        try {
            if (hwnd != 0L) setOption(lib, ctx, "wid", hwnd.toString())
            setOption(lib, ctx, "vo", "gpu-next")
            setOption(lib, ctx, "gpu-api", "vulkan,d3d11,auto")
            setOption(lib, ctx, "hwdec", "auto-safe")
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
        } catch (e: RuntimeException) {
            lib.mpv_terminate_destroy(ctx)
            throw e
        }
    }

    fun loadMedia(url: String, startSeconds: Double? = null) {
        val args = if (startSeconds != null && startSeconds > 0.0) {
            arrayOf<String?>("loadfile", url, "replace", "-1", "start=$startSeconds", null)
        } else {
            arrayOf<String?>("loadfile", url, "replace", null)
        }
        command(args)
    }

    fun setPaused(paused: Boolean) = setProperty("pause", if (paused) "yes" else "no")

    fun seekAbsolute(seconds: Double) = command(arrayOf("seek", seconds.toString(), "absolute", null))

    fun setVolume(percent: Double) = setProperty("volume", percent.coerceIn(0.0, 200.0).toString())

    fun setShaderChain(shaderFiles: List<Path>) {
        val value = shaderFiles.joinToString(";") { it.toAbsolutePath().toString() }
        setProperty("glsl-shaders", value)
    }

    fun setAudioDelaySeconds(seconds: Double) =
        setProperty("audio-delay", seconds.coerceIn(-10.0, 10.0).toString())

    fun setSubtitleDelaySeconds(seconds: Double) =
        setProperty("sub-delay", seconds.coerceIn(-10.0, 10.0).toString())

    fun setSecondarySubtitle(id: Int?) =
        setProperty("secondary-sid", id?.toString() ?: "no")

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
            setProperty("speed", (cur - 0.1).coerceAtLeast(0.25).toString())
        }
        key == "]" -> {
            val cur = getProperty("speed")?.toDoubleOrNull() ?: 1.0
            setProperty("speed", (cur + 0.1).coerceAtMost(3.0).toString())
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

        /** Strips empty lines and forbidden script/shell hooks from custom desktop `mpv.conf` text. */
        fun sanitizeMpvConf(raw: String): String =
            raw.lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !line.startsWith("run", ignoreCase = true) &&
                        !line.startsWith("script=", ignoreCase = true)
                }
                .joinToString("\n")

        fun fromBundledLibrary(): DesktopMpvHost = DesktopMpvHost {
            val resolved = MpvLibrary.resolve()
                ?: error("libmpv native library not found (set -D${MpvLibrary.DIR_PROPERTY})")
            LibMpvApi.load(resolved)
        }
    }
}
