package de.faserf.common

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMusicRecommendationEngineTest {
    @Test
    fun omniRouteModelDefaultsAndRoundtripsThroughConfigKeys() {
        val defaults = FaserfRuntimeConfig()
        assertEquals("auto/fast", defaults.omniRouteModel)

        val spec = EcosystemConfigKeys.specFor("omniroute_model")
        assertNotNull(spec)
        assertEquals("auto/fast", spec!!.defaultValue)

        val parsed = SettingParser.parse(spec, "auto/smart").getOrThrow()
        val patch = EcosystemConfigKeys.toPatchJson(spec, parsed)
        val updated = FaserfRuntimeConfig.applyJsonPatch(defaults, patch)
        assertEquals("auto/smart", updated.omniRouteModel)
        assertEquals("auto/smart", EcosystemConfigKeys.getValue(updated, "omniroute_model"))

        val blankPatch = JSONObject().put("omniroute_model", "   ")
        val preserved = FaserfRuntimeConfig.applyJsonPatch(updated, blankPatch)
        assertEquals("auto/smart", preserved.omniRouteModel)

        val withSecret = updated.copy(omniRouteApiKey = "sk-test-redacted")
        assertEquals("[REDACTED]", EcosystemConfigKeys.getRedacted(withSecret, "omniroute_api_key"))
    }

    @Test
    fun upgradeItunesArtworkUrlPromotesResolution() {
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music/600x600bb.jpg",
            SmartMusicRecommendationEngine.upgradeItunesArtworkUrl(
                "https://is1-ssl.mzstatic.com/image/thumb/Music/100x100bb.jpg",
            ),
        )
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music/600x600bb.png",
            SmartMusicRecommendationEngine.upgradeItunesArtworkUrl(
                "https://is1-ssl.mzstatic.com/image/thumb/Music/60x60bb.png",
            ),
        )
        assertEquals("https://cdn.example/cover.jpg", SmartMusicRecommendationEngine.upgradeItunesArtworkUrl("https://cdn.example/cover.jpg"))
        assertEquals("", SmartMusicRecommendationEngine.upgradeItunesArtworkUrl("   "))
    }

    @Test
    fun parseMediaHubResponseSupportsAliasesAndArtworkUpgrade() {
        val raw = """
            {
              "ok": true,
              "source": "media_hub_ai",
              "hero": {
                "id": "t1",
                "title": "Nightcall",
                "artist": "Kavinsky",
                "album": "OutRun",
                "reason": "Matches your synth mood",
                "spotify_uri": "spotify:track:123",
                "artwork_url": "https://is1-ssl.mzstatic.com/image/100x100bb.jpg",
                "stream_url": "http://198.51.100.10:8198/stream/t1"
              },
              "shelves": [
                {
                  "id": "for_you",
                  "title": "For You · AI Picks",
                  "badge": "AI",
                  "items": [
                    {
                      "id": "t1",
                      "title": "Nightcall",
                      "artist": "Kavinsky",
                      "spotify_uri": "spotify:track:123",
                      "artwork_url": "https://is1-ssl.mzstatic.com/image/100x100bb.jpg"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val discovery = SmartMusicRecommendationEngine.parseMediaHubResponse(raw)
        assertNotNull(discovery)
        assertEquals("media_hub_ai", discovery!!.source)
        assertEquals(1, discovery.shelves.size)
        val item = discovery.shelves.first().items.first()
        assertEquals("spotify:track:123", item.spotifyQuery)
        assertEquals("https://is1-ssl.mzstatic.com/image/600x600bb.jpg", item.artworkUrl)
        assertEquals("http://198.51.100.10:8198/stream/t1", discovery.hero!!.streamUrl)

        assertNull(SmartMusicRecommendationEngine.parseMediaHubResponse("""{"ok":false,"shelves":[]}"""))
        assertNull(SmartMusicRecommendationEngine.parseMediaHubResponse("not-json"))
    }

    @Test
    fun parseOmniRouteJsonHandlesFencedEnvelopeAndArrays() {
        val fenced = """
            {
              "choices": [
                {
                  "message": {
                    "content": "```json\n{\"shelves\":[{\"id\":\"ai\",\"title\":\"For You · AI Picks\",\"items\":[{\"title\":\"Resonance\",\"artist\":\"HOME\",\"reason\":\"Synth classic\"}]}]}\n```"
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = SmartMusicRecommendationEngine.parseOmniRouteJson(fenced, fallbackMood = "Late Night Synth", hourOfDay = 23)
        assertNotNull(parsed)
        assertEquals("omniroute", parsed!!.source)
        assertEquals("Resonance", parsed.hero!!.title)
        assertEquals("HOME Resonance", parsed.hero!!.spotifyQuery)

        val arrPayload = """[{"title":"Kiara","artist":"Bonobo"},{"title":"Kiara 2","artist":"Bonobo"},{"title":"Tadow","artist":"FKJ"}]"""
        val arrParsed = SmartMusicRecommendationEngine.parseOmniRouteJson(arrPayload, hourOfDay = 9)
        assertNotNull(arrParsed)
        assertEquals(3, arrParsed!!.shelves.size)
        assertEquals("Morning Focus", arrParsed.shelves.last().title)

        val playlist = SmartMusicRecommendationEngine.parseOmniRoutePlaylistJson(
            """{"title":"Rainy Jazz","items":[{"title":"Blue in Green","artist":"Miles Davis"}]}""",
            moodOrPrompt = "rainy jazz",
        )
        assertNotNull(playlist)
        assertEquals("Rainy Jazz", playlist!!.title)
        assertEquals(1, playlist.items.size)

        assertNull(SmartMusicRecommendationEngine.parseOmniRouteJson("sorry cannot help"))
    }

    @Test
    fun parseOmniRouteJsonStripsThinkBlocksAndFences() {
        val withThinkAndFence = """
            {
              "choices": [
                {
                  "message": {
                    "content": "<think>Let me pick {some} synth tracks first.\nDone.</think>\n```json\n{\"shelves\":[{\"id\":\"ai\",\"title\":\"For You · AI Picks\",\"items\":[{\"title\":\"Sunset\",\"artist\":\"The Midnight\",\"reason\":\"Warm retro synth\"}]}]}\n```"
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = SmartMusicRecommendationEngine.parseOmniRouteJson(withThinkAndFence, fallbackMood = "Night Drive", hourOfDay = 22)
        assertNotNull(parsed)
        assertEquals("Sunset", parsed!!.hero!!.title)

        val unclosedThink = """<think>Analyzing mood... {"draft": true} now final: {"shelves":[{"id":"s1","title":"Focus","items":[{"title":"Time","artist":"Hans Zimmer","reason":"Steady build"}]}]}"""
        val parsedUnclosed = SmartMusicRecommendationEngine.parseOmniRouteJson(unclosedThink, fallbackMood = "Focus", hourOfDay = 10)
        assertNotNull(parsedUnclosed)
        assertEquals("Time", parsedUnclosed!!.hero!!.title)
    }

    @Test
    fun buildTimeOfDayFallbackCoversAllWindowsAndCustomMood() {
        val morning = SmartMusicRecommendationEngine.buildTimeOfDayFallback(8)
        val afternoon = SmartMusicRecommendationEngine.buildTimeOfDayFallback(14)
        val evening = SmartMusicRecommendationEngine.buildTimeOfDayFallback(19)
        val night = SmartMusicRecommendationEngine.buildTimeOfDayFallback(2)
        val custom = SmartMusicRecommendationEngine.buildTimeOfDayFallback(14, mood = "Deep Focus")

        assertEquals("Morning Focus", morning.shelves.last().title)
        assertEquals("Afternoon Flow", afternoon.shelves.last().title)
        assertEquals("Evening Chill", evening.shelves.last().title)
        assertEquals("Late Night Synth", night.shelves.last().title)
        assertEquals("Deep Focus", custom.shelves.last().title)

        for (d in listOf(morning, afternoon, evening, night, custom)) {
            assertEquals("fallback", d.source)
            assertNotNull(d.hero)
            assertEquals(3, d.shelves.size)
            assertTrue(d.shelves.any { it.title.contains("Spotify Discovery") })
            assertTrue(d.shelves.all { shelf -> shelf.items.isNotEmpty() && shelf.items.all { it.spotifyQuery.isNotBlank() } })
        }
    }

    @Test
    fun syncOmniRouteToMediaHubReturnsFalseWhenUnconfigured() = runTest {
        assertFalse(SmartMusicRecommendationEngine.syncOmniRouteToMediaHub(FaserfRuntimeConfig()))
        assertFalse(
            SmartMusicRecommendationEngine.syncOmniRouteToMediaHub(
                FaserfRuntimeConfig(mediaHubUrl = "http://192.0.2.10:8198"),
            ),
        )
        assertFalse(
            SmartMusicRecommendationEngine.syncOmniRouteToMediaHub(
                FaserfRuntimeConfig(omniRouteUrl = "http://203.0.113.20:20128/v1"),
            ),
        )
    }
}
