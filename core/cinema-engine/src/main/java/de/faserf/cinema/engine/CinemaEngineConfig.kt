package de.faserf.cinema.engine

import de.faserf.cinema.engine.mpv.DolbyVisionConversion
import de.faserf.cinema.engine.mpv.HdrToSdr
import de.faserf.cinema.engine.mpv.ShaderPreset
import de.faserf.cinema.engine.output.DeviceFormFactor

/**
 * Self-contained configuration snapshot consumed by [CinemaMpvEngine] and [CinemaPlaybackOutput].
 * Decouples the engine library from host app preference stores.
 */
data class CinemaEngineConfig(
    val hdrEnabled: Boolean = true,
    val disableDolbyVision: Boolean = false,
    val dolbyVisionConversion: DolbyVisionConversion = DolbyVisionConversion.AUTO,
    val hdrToSdrConversion: HdrToSdr = HdrToSdr.PLAYER,
    val matchFrameRate: Boolean = true,
    val matchResolution: Boolean = false,
    val matchDynamicRange: Boolean = false,
    val displaySwitchDelaySeconds: Int = 0,
    val audioPassthrough: Boolean? = null,
    val audioOutputDevice: String = AUTO_AUDIO_DEVICE,
    val maxVolume: Int = 150,
    val initialVolume: Double = 100.0,
    val subtitleRenderScale: Double = 1.0,
    val shaderPreset: ShaderPreset = ShaderPreset.Off,
    val ambientLightingEnabled: Boolean = false,
    val hwDecodeMode: String? = null,
    val bufferDurationSeconds: Int? = null,
    val bufferMaxSizeMb: Int? = null,
    val deinterlaceMode: String? = null,
    val centerChannelBoostDb: Double = 0.0,
    val mpvConfigText: String = "",
    val debugLogging: Boolean = false,
) {
    init {
        require(displaySwitchDelaySeconds in 0..10) {
            "displaySwitchDelaySeconds must be in 0..10, got $displaySwitchDelaySeconds"
        }
        require(maxVolume in 100..200) {
            "maxVolume must be in 100..200, got $maxVolume"
        }
        require(subtitleRenderScale in 0.25..1.0) {
            "subtitleRenderScale must be in 0.25..1.0, got $subtitleRenderScale"
        }
    }

    /** Resolves audio passthrough default: enabled on TV when unset, disabled on mobile/desktop. */
    fun audioPassthroughEnabled(formFactor: DeviceFormFactor): Boolean =
        audioPassthrough ?: (formFactor == DeviceFormFactor.TV)

    companion object {
        const val AUTO_AUDIO_DEVICE: String = "auto"
    }
}
