package de.faserf.cinema.engine

import de.faserf.cinema.engine.output.DeviceFormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaEngineConfigTest {
    @Test
    fun passthroughDefaultsOnTvOnlyWhenUnset() {
        val cfg = CinemaEngineConfig()
        assertTrue(cfg.audioPassthroughEnabled(DeviceFormFactor.TV))
        assertFalse(cfg.audioPassthroughEnabled(DeviceFormFactor.PHONE))
        assertFalse(cfg.audioPassthroughEnabled(DeviceFormFactor.TABLET))
        assertFalse(cfg.audioPassthroughEnabled(DeviceFormFactor.DESKTOP))

        val forcedOn = cfg.copy(audioPassthrough = true)
        assertTrue(forcedOn.audioPassthroughEnabled(DeviceFormFactor.PHONE))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeMaxVolume() {
        CinemaEngineConfig(maxVolume = 250)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeDelay() {
        CinemaEngineConfig(displaySwitchDelaySeconds = 11)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeSubtitleScale() {
        CinemaEngineConfig(subtitleRenderScale = 0.1)
    }

    @Test
    fun startupHelpersClampVolumeAndResolveAudioDevice() {
        val cfg = CinemaEngineConfig(
            maxVolume = 150,
            initialVolume = 180.0,
            audioOutputDevice = "alsa/hdmi",
            debugLogging = true,
        )
        assertEquals(150.0, CinemaMpvStartup.openingVolume(cfg), 0.0)
        assertEquals("v", CinemaMpvStartup.logLevel(cfg.debugLogging))
        assertEquals("all=debug,ffmpeg/video=warn", CinemaMpvStartup.msgLevel(cfg.debugLogging))

        val json = """[{"name":"auto","description":"Auto"},{"name":"alsa/hdmi","description":"HDMI"}]"""
        assertEquals("alsa/hdmi", CinemaMpvStartup.preferredAudioDevice(cfg, json))
        assertNull(CinemaMpvStartup.preferredAudioDevice(cfg, """[{"name":"auto","description":"Auto"}]"""))
    }
}
