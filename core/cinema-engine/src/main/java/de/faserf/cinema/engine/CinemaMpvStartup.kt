package de.faserf.cinema.engine

import de.faserf.cinema.engine.mpv.EngineLog
import de.faserf.cinema.engine.mpv.MpvStateParser
import de.faserf.cinema.engine.mpv.MpvUserConfig

/**
 * Translates [CinemaEngineConfig] into startup properties and validated user `mpv.conf`.
 */
object CinemaMpvStartup {
    val APP_OWNED_SETTINGS: Map<String, String> = listOf("hdr-enabled", "hdr-tone-mapping").associateWith {
        "controlled by Cinema HDR settings, not mpv.conf"
    }

    const val SCREENSHOT_DIRECTORY = "~/Pictures"

    fun userConfig(config: CinemaEngineConfig, log: EngineLog = EngineLog()): MpvUserConfig =
        MpvUserConfig.of(config.mpvConfigText, APP_OWNED_SETTINGS, log)

    fun properties(config: CinemaEngineConfig, desktop: Boolean): List<Pair<String, String>> = buildList {
        add("msg-level" to msgLevel(config.debugLogging))
        if (desktop) add("screenshot-directory" to SCREENSHOT_DIRECTORY)
    }

    fun msgLevel(debugLogging: Boolean): String =
        if (debugLogging) "all=debug,ffmpeg/video=warn" else "all=error"

    fun logLevel(debugLogging: Boolean): String =
        if (debugLogging) "v" else "warn"

    fun preferredAudioDevice(config: CinemaEngineConfig, deviceListJson: String?): String? =
        storedAudioDevice(config)?.takeIf { stored ->
            MpvStateParser.audioDevices(deviceListJson).any { it.name == stored }
        }

    fun storedAudioDevice(config: CinemaEngineConfig): String? =
        config.audioOutputDevice.takeIf { it.isNotEmpty() && it != CinemaEngineConfig.AUTO_AUDIO_DEVICE }

    fun volumeMax(config: CinemaEngineConfig): Double = config.maxVolume.toDouble()

    fun openingVolume(config: CinemaEngineConfig): Double =
        config.initialVolume.coerceIn(0.0, volumeMax(config))
}
