package de.faserf.desktop

import de.faserf.desktop.state.DesktopHotkeyConfig
import de.faserf.desktop.state.DesktopMusicApi
import de.faserf.desktop.state.DesktopMusicProvider
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.resolveHotkeyAction
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSuperAppTest {
    @Test
    fun preferencesAndHotkeysRoundTripJson() {
        val initial = DesktopPreferences(
            forceTvMode = true,
            mediaHubBaseUrl = "http://media.local:8080",
            tvCompanionHost = "192.0.2.20",
            hotkeys = DesktopHotkeyConfig().withBinding("toggleTvMode", "CTRL+T"),
            receiverName = "Living Room PC",
        )
        val decoded = DesktopPreferences.importJson(initial.exportJson())
        assertTrue(decoded.forceTvMode)
        assertEquals("http://media.local:8080", decoded.mediaHubBaseUrl)
        assertEquals("192.0.2.20", decoded.tvCompanionHost)
        assertEquals("CTRL+T", decoded.hotkeys.toggleTvMode)
        assertEquals("Living Room PC", decoded.receiverName)
    }

    @Test
    fun hotkeyResolverMatchesConfiguredBindings() {
        val config = DesktopHotkeyConfig().withBinding("playPause", "P")
        assertEquals("playPause", resolveHotkeyAction("p", config))
        assertEquals("toggleTvMode", resolveHotkeyAction("CTRL+SHIFT+T", config))
        assertNull(resolveHotkeyAction("SPACE", config))
    }

    @Test
    fun musicApiParsesAndFiltersAllProviders() {
        val json = JSONObject(
            """
            {
              "items": [
                {"id": "sp1", "title": "Song A", "artist": "Artist 1", "source": "spotify", "duration_ms": 180000},
                {"id": "yt1", "title": "Song B", "artist": "Artist 2", "source": "youtube_music", "duration_ms": 210000},
                {"id": "sc1", "title": "Song C", "artist": "Artist 3", "source": "soundcloud", "duration_ms": 150000}
              ]
            }
            """.trimIndent(),
        )
        val tracks = DesktopMusicApi.parseTracks(json)
        assertEquals(3, tracks.size)
        val api = DesktopMusicApi()
        assertEquals(listOf("sp1"), api.filterByProvider(tracks, DesktopMusicProvider.SPOTIFY).map { it.id })
        assertEquals(listOf("yt1"), api.filterByProvider(tracks, DesktopMusicProvider.YOUTUBE_MUSIC).map { it.id })
        assertEquals(listOf("sc1"), api.filterByProvider(tracks, DesktopMusicProvider.SOUNDCLOUD).map { it.id })

        val url = api.resolveStreamUrl("http://media.local:8080/", tracks.first(), qualityKbps = 320)
        assertEquals("http://media.local:8080/api/v1/playback/stream?id=sp1&source=spotify&quality=320", url)
    }

    @Test
    fun musicApiParsesSyncedLyrics() {
        val lyrics = DesktopMusicApi.parseLyrics(
            JSONObject("""{"lines": [{"time_ms": 1200, "text": "Hello world"}, {"time_ms": 4000, "text": "Second line"}]}"""),
        )
        assertEquals(2, lyrics.size)
        assertEquals(1200L, lyrics.first().timeMs)
        assertEquals("Hello world", lyrics.first().text)
    }
}
