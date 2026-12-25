// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.Surface
import com.edde746.mpv.MpvPlayer
import java.io.File
import java.util.Locale
import kotlin.math.pow

/**
 * Helper encapsulating track selection, subtitle styling, video layout, audio filter graph,
 * startup option assembly, and seamless Android surface frame-rate hints for [MpvPlayerEngine].
 */
internal class MpvTrackAndAudioOps(
    private val events: MpvEngineEvents?,
) {
    private var audioState = AudioState()
    private var centerChannelBoostDb: Double = 0.0

    fun setSpeed(player: MpvPlayer, speed: Double) {
        val clamped = speed.coerceIn(0.25, 4.0)
        player.setProperty("speed", clamped.toString())
        audioState = audioState.copy(speed = clamped)
        events?.onAudioState(audioState)
    }

    fun setSubtitleLift(player: MpvPlayer, fraction: Double) {
        player.setProperty("sub-pos", subtitleLiftPosition(fraction).toString())
    }

    fun setSubtitleStyle(player: MpvPlayer, style: SubtitleStyle) {
        subtitleStyleProperties(style).forEach { (key, value) -> player.setProperty(key, value) }
    }

    fun setVideoLayout(player: MpvPlayer, layout: VideoLayout, view: MpvVideoView?) {
        val aspect = if (view != null && view.height > 0) view.width.toDouble() / view.height else null
        layout.properties(aspect).forEach { (key, value) -> player.setProperty(key, value) }
    }

    fun selectAudioTrack(player: MpvPlayer, id: Long) {
        player.setProperty("aid", id.toString())
    }

    fun selectSubtitleTrack(player: MpvPlayer, id: Long?) {
        player.setProperty("sid", id?.toString() ?: "no")
    }

    fun selectSecondarySubtitleTrack(player: MpvPlayer, id: Long?) {
        player.setProperty("secondary-sid", id?.toString() ?: "no")
    }

    fun setDeinterlace(player: MpvPlayer, enabled: Boolean) {
        player.setProperty("deinterlace", if (enabled) "yes" else "no")
    }

    fun addExternalSubtitle(
        player: MpvPlayer,
        url: String,
        title: String?,
        language: String?,
        select: Boolean,
    ) {
        player.command("sub-add", url, if (select) "select" else "auto", title.orEmpty(), language.orEmpty())
    }

    fun setAudioNormalization(player: MpvPlayer, enabled: Boolean) {
        audioState = audioState.copy(normalization = enabled)
        applyAudioFilters(player)
        events?.onAudioState(audioState)
    }

    fun setCenterChannelBoost(player: MpvPlayer, boostDb: Double) {
        centerChannelBoostDb = boostDb.coerceIn(0.0, 12.0)
        applyAudioFilters(player)
    }

    fun setAudioChannels(player: MpvPlayer, channels: AudioChannels, downmix: Downmix) {
        player.setProperty("audio-channels", channels.mpvValue)
        audioState = audioState.copy(channels = channels, downmix = downmix)
        events?.onAudioState(audioState)
    }

    fun setAudioPassthrough(
        player: MpvPlayer,
        codecs: List<String>,
        observer: MpvPropertyObserver,
    ) {
        val value = codecs.filter(String::isNotBlank).joinToString(",")
        player.setProperty("audio-spdif", value)
        val active = value.isNotEmpty()
        audioState = audioState.copy(passthrough = active, passthroughCodecs = codecs)
        observer.update { it.copy(audioPassthrough = active) }
        events?.onAudioState(audioState)
    }

    fun setAudioDevice(player: MpvPlayer, name: String) {
        player.setProperty("audio-device", name)
    }

    fun applyLoadRequest(
        player: MpvPlayer,
        request: LoadRequest,
        activeUserConfig: MpvUserConfig,
        heldForDisplay: Boolean,
        voController: MpvVoController,
    ) {
        voController.resetForNewFile()
        player.setProperty("start", if (request.startSeconds > 0.0) request.startSeconds.toString() else "none")
        if (request.headers.isNotEmpty()) {
            player.setProperty("http-header-fields", MpvOptions.formatHeaders(request.headers))
        }
        request.hwdecOverride?.let { player.setProperty("hwdec", it) }
        request.options.forEach { (k, v) -> if (!activeUserConfig.overrides(k)) player.setProperty(k, v) }
        player.setProperty("pause", if (request.autoPlay && !heldForDisplay) "no" else "yes")
        events?.onLoadfile()
        player.command("loadfile", request.url, "replace")
        voController.applyShaderChain(player)
    }

    fun applyHdrState(
        player: MpvPlayer,
        voController: MpvVoController,
        state: EngineState,
    ) {
        val video = state.video
        val gamma = if (video?.dynamicRange == DynamicRange.HLG) "hlg" else "pq"
        val isHdr = video?.dynamicRange != null && video.dynamicRange != DynamicRange.SDR
        voController.updateToneMappingReason(if (isHdr) gamma else null, video?.dolbyVisionProfile != null)
        voController.applyVoTarget(player, video?.codec, state.hwdec)
    }

    private fun applyAudioFilters(player: MpvPlayer) {
        val afValue = buildAudioFilterGraph(
            normalization = audioState.normalization,
            centerChannelBoostDb = centerChannelBoostDb,
        )
        player.setProperty("af", afValue)
    }

    companion object {
        /** Builds the ffmpeg lavfi audio filter graph for center-channel boost and loudness normalization. */
        fun buildAudioFilterGraph(normalization: Boolean, centerChannelBoostDb: Double): String {
            val filters = buildList {
                if (centerChannelBoostDb > 0.0) {
                    val linear = 10.0.pow(centerChannelBoostDb.coerceIn(0.0, 12.0) / 20.0)
                    val gain = "%.3f".format(Locale.US, linear)
                    add("pan=stereo|FL=0.5*FL+0.5*SL+0.5*BL+${gain}*FC|FR=0.5*FR+0.5*SR+0.5*BR+${gain}*FC")
                }
                if (normalization) {
                    add("dynaudnorm=f=150:g=15")
                }
            }
            return if (filters.isEmpty()) "" else "lavfi=[${filters.joinToString(",")}]"
        }

        /** Maps a [SubtitleStyle] into mpv property key/value pairs for libass rendering. */
        fun subtitleStyleProperties(style: SubtitleStyle): Map<String, String> = buildMap {
            style.font?.takeIf(String::isNotBlank)?.let { put("sub-font", it) }
            put("sub-font-size", style.fontSize.toString())
            put("sub-color", style.textColor)
            put("sub-border-color", style.borderColor)
            put("sub-back-color", style.backgroundColor)
            put("sub-border-size", style.borderSize.toString())
            put("sub-pos", style.pos.toString())
            put("sub-margin-y", style.marginY.toString())
            style.marginX?.let { put("sub-margin-x", it.toString()) }
            style.alignY?.takeIf(String::isNotBlank)?.let { put("sub-align-y", it) }
            style.scale?.let { put("sub-scale", it.coerceIn(0.25, 3.0).toString()) }
            put("sub-bold", if (style.bold) "yes" else "no")
            put(
                "sub-ass-override",
                style.assOverride?.takeIf(String::isNotBlank)
                    ?: if (style.overrideAssStyles) "force" else "no",
            )
        }

        /** Computes mpv `sub-pos` percentage (50..100) from a bottom lift fraction (0.0..0.5). */
        fun subtitleLiftPosition(fraction: Double): Int =
            ((1.0 - fraction.coerceIn(0.0, 0.5)) * 100.0).toInt().coerceIn(50, 100)

        /** Applies seamless Android surface frame-rate hints where supported by the OS. */
        fun applySurfaceFrameRate(surface: Surface, rate: Float) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && surface.isValid) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    surface.setFrameRate(
                        rate,
                        Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                        Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                    )
                } else {
                    surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                }
            }
        }

        /** Assembles startup mpv options, syncing user custom subtitle fonts into `sub-fonts-dir`. */
        fun buildStartupOptions(
            appContext: Context,
            options: AndroidEngineOptions,
            activeUserConfig: MpvUserConfig,
            userSubtitleFontStore: MpvSubtitleFontStore,
        ): StartupOptionsResult {
            val tlsFile = options.tlsCaFile ?: runCatching {
                TrustedRoots.pemFile(File(appContext.cacheDir, "cinema-tls")).absolutePath
            }.getOrNull()
            val startup = linkedMapOf<String, String>()
            MpvOptions.applyAndroidStartupDefaults(
                options = startup,
                tv = options.tv,
                tlsCaFile = tlsFile,
                shaderCacheDir = File(appContext.cacheDir, "cinema-shaders").apply { mkdirs() }.absolutePath,
            )
            val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null
            startup.putAll(osdPlaneOptions(soc, Build.HARDWARE.orEmpty(), Build.MANUFACTURER.orEmpty(), options.tv))
            startup["volume-max"] = options.volumeMax.toString()

            val subFontsDir = resolveActiveSubFontsDir(options.subtitleFonts, userSubtitleFontStore)
            if (subFontsDir != null) {
                startup["sub-fonts-dir"] = subFontsDir.absolutePath
            }
            options.subtitleFonts?.fallbackFamily?.let { startup["sub-font"] = it }

            val memInfo = ActivityManager.MemoryInfo()
            appContext.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memInfo)
            val budget = DemuxerBudget.forDeviceMemory(memInfo.totalMem)
            budget?.let { startup.putAll(MpvOptions.cacheOptions(it)) }
            startup.putAll(activeUserConfig.entries)
            startup.putAll(options.extraOptions)
            return StartupOptionsResult(startup = startup, steadyBudget = budget, subFontsDir = subFontsDir)
        }

        private fun resolveActiveSubFontsDir(
            configured: AndroidSubtitleFonts?,
            userStore: MpvSubtitleFontStore,
        ): File? {
            if (configured != null) {
                val targetDir = File(configured.directoryPath).apply { mkdirs() }
                runCatching { userStore.syncInto(targetDir) }
                return targetDir
            }
            return if (userStore.listFonts().isNotEmpty()) userStore.ensureDir() else null
        }
    }

    internal data class StartupOptionsResult(
        val startup: LinkedHashMap<String, String>,
        val steadyBudget: DemuxerBudget?,
        val subFontsDir: File?,
    )
}
