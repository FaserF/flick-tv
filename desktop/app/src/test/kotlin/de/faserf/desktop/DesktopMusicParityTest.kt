package de.faserf.desktop

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.DesktopEqBand
import de.faserf.desktop.audio.MpvAudioLabBuilder
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopMiniBarTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopMusicParityTest {
    @Test
    fun `mpv lavfi builder parses AutoEQ and builds EQ plus loudnorm and A-B loop`() {
        val parsed = MpvAudioLabBuilder.parseAutoEq(
            "Filter 1: ON PK Fc 62 Hz Gain 18.0 dB Q 1.4\nFilter 2: ON PK Fc 1000 Hz Gain -3.0 dB Q 2.0",
        )
        assertEquals(2, parsed.size)
        assertEquals(12f, parsed[0].gainDb, 0.01f)

        val cfg = DesktopAudioLabConfig(
            bands = listOf(DesktopEqBand(100f, 4.0f, 1.4f)),
            vocalSuppress = true,
            lufsTarget = -18,
            abLoopStartSec = 10.0,
            abLoopEndSec = 25.0,
        )
        val props = MpvAudioLabBuilder.buildMpvProperties(cfg)
        assertTrue(props["af"].orEmpty().contains("equalizer=f=100.0"))
        assertTrue(props["af"].orEmpty().contains("pan=stereo"))
        assertTrue(props["af"].orEmpty().contains("loudnorm=I=-18"))
        assertEquals("10.00", props["ab-loop-a"])
        assertEquals("25.00", props["ab-loop-b"])
    }

    @Test
    fun `desktop music controller manages queue likes and audio lab updates`() {
        val ctl = DesktopMusicController()
        val t1 = DesktopMiniBarTrack("1", "Track One", "Artist A")
        val t2 = DesktopMiniBarTrack("2", "Track Two", "Artist B")
        ctl.playTrack(t1, listOf(t1, t2))
        assertTrue(ctl.state.value.isPlaying)
        ctl.next()
        assertEquals("2", ctl.state.value.currentTrack?.id)
        ctl.toggleLike("2")
        assertTrue("2" in ctl.state.value.likedIds)
        ctl.reorderQueue(1, 0)
        assertEquals("2", ctl.state.value.queue.first().id)
        ctl.clearQueue()
        assertEquals(1, ctl.state.value.queue.size)
    }
}
