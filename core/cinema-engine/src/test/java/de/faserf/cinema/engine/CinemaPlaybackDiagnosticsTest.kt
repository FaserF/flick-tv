package de.faserf.cinema.engine

import de.faserf.cinema.engine.mpv.AudioInfo
import de.faserf.cinema.engine.mpv.EngineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CinemaPlaybackDiagnosticsTest {
    @Test
    fun mapsCodecsToAllowlistedCategories() {
        assertEquals("audio:aac", CinemaPlaybackDiagnostics.Snapshot.codecContext("aac"))
        assertEquals("audio:eac3", CinemaPlaybackDiagnostics.Snapshot.codecContext("eac3"))
        assertEquals("audio:truehd", CinemaPlaybackDiagnostics.Snapshot.codecContext("mlp"))
        assertEquals("audio:dts", CinemaPlaybackDiagnostics.Snapshot.codecContext("dca"))
        assertEquals("audio:pcm", CinemaPlaybackDiagnostics.Snapshot.codecContext("pcm_s24le"))
        assertEquals("audio:other", CinemaPlaybackDiagnostics.Snapshot.codecContext("opus"))
    }

    @Test
    fun sanitizesOutOfRangeFieldsAndUnsafeDecoderNames() {
        val state = EngineState(
            loaded = true,
            audio = AudioInfo(codec = "truehd", channels = 99, sampleRate = 48_000),
            hwdec = "bad decoder / name!",
            audioPassthrough = true,
        )
        val snap = CinemaPlaybackDiagnostics.Snapshot.of(state, normalization = true, downmix = false)
        assertEquals("audio:truehd", snap.codecContext)
        assertNull(snap.channelCount)
        assertEquals(48_000, snap.sampleRate)
        assertEquals("unknown", snap.decoder)
        assertEquals(true, snap.passthrough)
        assertEquals(true, snap.normalization)
        assertEquals(false, snap.downmix)
    }
}
