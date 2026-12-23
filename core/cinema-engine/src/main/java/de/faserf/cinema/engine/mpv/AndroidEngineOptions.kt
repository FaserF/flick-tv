package de.faserf.cinema.engine.mpv

/** Optional custom subtitle font provider passed to [MpvPlayerEngine]. */
data class AndroidSubtitleFonts(
    val directoryPath: String,
    val fallbackFamily: String? = null,
)

/** Fixed startup configuration for [MpvPlayerEngine]. */
class AndroidEngineOptions private constructor(builder: Builder) {
    val extraOptions: Map<String, String> = builder.extraOptions.toMap()
    val tv: Boolean = builder.tv
    val tlsCaFile: String? = builder.tlsCaFile
    val subtitleFonts: AndroidSubtitleFonts? = builder.subtitleFonts
    val osdRenderScale: Double = builder.osdRenderScale
    val hdrOutput: Boolean = builder.hdrOutput
    val dolbyVisionOutput: Boolean = builder.dolbyVisionOutput
    val dolbyVisionConversion: DolbyVisionConversion = builder.dolbyVisionConversion
    val hdrToSdr: HdrToSdr = builder.hdrToSdr
    val volumeMax: Double = builder.volumeMax
    val logLevel: String? = builder.logLevel
    val userConfig: MpvUserConfig = builder.userConfig
    val log: EngineLog = builder.log
    val events: MpvEngineEvents? = builder.events

    init {
        require(osdRenderScale > 0.0 && osdRenderScale <= 1.0) {
            "osdRenderScale must be in (0, 1], not $osdRenderScale"
        }
        require(volumeMax in 100.0..1000.0) {
            "volumeMax must be in [100, 1000], not $volumeMax"
        }
    }

    class Builder {
        var extraOptions: Map<String, String> = emptyMap()
        var tv: Boolean = false
        var tlsCaFile: String? = null
        var subtitleFonts: AndroidSubtitleFonts? = null
        var osdRenderScale: Double = 1.0
        var hdrOutput: Boolean = true
        var dolbyVisionOutput: Boolean = true
        var dolbyVisionConversion: DolbyVisionConversion = DolbyVisionConversion.AUTO
        var hdrToSdr: HdrToSdr = HdrToSdr.PLAYER
        var volumeMax: Double = MPV_VOLUME_MAX
        var logLevel: String? = null
        var userConfig: MpvUserConfig = MpvUserConfig.EMPTY
        var log: EngineLog = EngineLog()
        var events: MpvEngineEvents? = null

        fun build(): AndroidEngineOptions = AndroidEngineOptions(this)
    }

    companion object {
        val DEFAULT: AndroidEngineOptions = Builder().build()
    }
}

fun AndroidEngineOptions(configure: AndroidEngineOptions.Builder.() -> Unit): AndroidEngineOptions =
    AndroidEngineOptions.Builder().apply(configure).build()
