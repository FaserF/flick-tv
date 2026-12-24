// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.desktop.state.DesktopDownloadQueue
import de.faserf.desktop.state.DesktopLyricsLine
import de.faserf.desktop.state.DesktopMusicApi
import de.faserf.desktop.state.DesktopSkipSegment
import de.faserf.desktop.state.buildAuthenticatedStreamUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopCinemaSearchTest {
    @Test
    fun authenticatedStreamUrlIncludesTokenAndDeviceIdForEmbyAndJellyfin() {
        val emby = MediaServerConfig(
            id = "e1",
            name = "Emby",
            kind = MediaServerKind.EMBY,
            baseUrls = listOf("https://emby.example.com/"),
            token = "tok+123",
            deviceId = "dev-win",
        )
        val url = buildAuthenticatedStreamUrl(emby, "item42")
        assertTrue(url.startsWith("https://emby.example.com/Videos/item42/stream?"))
        assertTrue(url.contains("api_key=tok%2B123"))
        assertTrue(url.contains("X-Emby-Token=tok%2B123"))
        assertTrue(url.contains("DeviceId=dev-win"))
    }

    @Test
    fun sponsorBlockAndSyncedLyricsHelpersWorkAccurately() {
        val segments = listOf(
            DesktopSkipSegment(10_000L, 25_000L, "sponsor"),
            DesktopSkipSegment(60_000L, 70_000L, "intro"),
        )
        assertNull(DesktopMusicApi.findSkipTarget(5_000L, segments))
        assertEquals(25_000L, DesktopMusicApi.findSkipTarget(12_000L, segments)?.endMs)
        assertNull(DesktopMusicApi.findSkipTarget(24_800L, segments))

        val lyrics = listOf(
            DesktopLyricsLine(0L, "First"),
            DesktopLyricsLine(5_000L, "Second"),
            DesktopLyricsLine(12_000L, "Third"),
        )
        assertEquals(0, DesktopMusicApi.activeLyricIndex(1_000L, lyrics))
        assertEquals(1, DesktopMusicApi.activeLyricIndex(5_000L, lyrics))
        assertEquals(2, DesktopMusicApi.activeLyricIndex(99_000L, lyrics))
    }

    @Test
    fun downloadQueueSanitizesFilenames() {
        assertEquals("My_Movie_2026_.mp4", DesktopDownloadQueue.sanitizeFileName("My Movie (2026).mp4"))
        assertTrue(!DesktopDownloadQueue.sanitizeFileName("../../evil/file name").contains("/"))
    }
}
