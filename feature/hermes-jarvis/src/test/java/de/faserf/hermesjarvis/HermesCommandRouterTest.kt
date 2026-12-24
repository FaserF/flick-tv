package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesCommandRouterTest {
    private val apps = listOf(
        "YouTube Music" to "com.google.android.youtube.tvmusic",
        "Cinema" to "virtual.faserf.cinema",
        "Spotify" to "com.spotify.tv.android",
    )
    private val continues = listOf(
        "Wednesday" to "intent://wednesday",
        "2 Broke Girls" to "intent://2brokegirls",
    )

    @Test
    fun routesGermanAndEnglishAppLaunches() {
        val de = HermesCommandRouter.routeLocalCommand("Öffne Spotify", apps, continues, false)
        assertNotNull(de)
        assertTrue(de!!.autoExecuted)
        assertEquals("com.spotify.tv.android", de.actions.first().target)

        val deAscii = HermesCommandRouter.routeLocalCommand("Oeffne Spotify", apps, continues, false)
        assertNotNull(deAscii)
        assertEquals("com.spotify.tv.android", deAscii!!.actions.first().target)

        val en = HermesCommandRouter.routeLocalCommand("open cinema", apps, continues, false)
        assertNotNull(en)
        assertEquals("virtual.faserf.cinema", en!!.actions.first().target)
    }

    @Test
    fun routesContinuePlaybackAndAmbilight() {
        val play = HermesCommandRouter.routeLocalCommand("Spiele Wednesday", apps, continues, false)
        assertNotNull(play)
        assertEquals("open_continue", play!!.actions.first().type)
        assertEquals("intent://wednesday", play.actions.first().target)

        val ambi = HermesCommandRouter.routeLocalCommand("Ambilight an", apps, continues, false)
        assertNotNull(ambi)
        assertTrue(ambi!!.autoExecuted)
    }

    @Test
    fun delegatesRecommendationsToAsyncRecommender() {
        assertNull(HermesCommandRouter.routeLocalCommand("Was soll ich heute schauen? Empfehlung", apps, continues, false))
    }

    @Test
    fun routesDjPlayQueriesAndPreservesCase() {
        val de = HermesCommandRouter.routeLocalCommand("Spiel Daft Punk", apps, continues, false)
        assertNotNull(de)
        assertTrue(de!!.autoExecuted)
        assertEquals("media_play_query", de.actions.first().type)
        assertEquals("Daft Punk", de.actions.first().target)

        val en = HermesCommandRouter.routeLocalCommand("play synthwave", apps, continues, false)
        assertNotNull(en)
        assertEquals("media_play_query", en!!.actions.first().type)
        assertEquals("synthwave", en.actions.first().target)

        val music = HermesCommandRouter.routeLocalCommand("Musik Lo-Fi Beats", apps, continues, false)
        assertNotNull(music)
        assertEquals("media_play_query", music!!.actions.first().type)
        assertEquals("Lo-Fi Beats", music.actions.first().target)
    }

    @Test
    fun routesNextPauseResumeWithoutAmbiguity() {
        listOf("nächster track", "next song", "skip", "weiter").forEach { cmd ->
            val res = HermesCommandRouter.routeLocalCommand(cmd, apps, continues, false)
            assertNotNull("Expected match for $cmd", res)
            assertEquals(cmd, "media_next", res!!.actions.first().type)
        }
        listOf("pause", "stop musik", "Stop music").forEach { cmd ->
            val res = HermesCommandRouter.routeLocalCommand(cmd, apps, continues, false)
            assertNotNull("Expected match for $cmd", res)
            assertEquals(cmd, "media_pause", res!!.actions.first().type)
        }
        listOf("weiter spielen", "resume").forEach { cmd ->
            val res = HermesCommandRouter.routeLocalCommand(cmd, apps, continues, false)
            assertNotNull("Expected match for $cmd", res)
            assertEquals(cmd, "media_resume", res!!.actions.first().type)
        }
    }

    @Test
    fun routesDjAutoMixAndCinemaModeUnderTenMs() {
        // Warm up routing paths so timing measures routing latency rather than JVM classloading.
        HermesCommandRouter.routeLocalCommand("DJ AutoMix an", apps, continues, false)
        HermesCommandRouter.routeLocalCommand("cinema mode on", apps, continues, false)
        val startNs = System.nanoTime()
        val mixOn = HermesCommandRouter.routeLocalCommand("DJ AutoMix an", apps, continues, false)
        val mixOff = HermesCommandRouter.routeLocalCommand("dj mix aus", apps, continues, false)
        val mixToggle = HermesCommandRouter.routeLocalCommand("dj automix", apps, continues, false)
        val cinemaDe = HermesCommandRouter.routeLocalCommand("Kino Modus", apps, continues, false)
        val cinemaEn = HermesCommandRouter.routeLocalCommand("cinema mode on", apps, continues, false)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        assertEquals("toggle_dj_mix", mixOn!!.actions.first().type)
        assertEquals("on", mixOn.actions.first().target)
        assertEquals("toggle_dj_mix", mixOff!!.actions.first().type)
        assertEquals("off", mixOff.actions.first().target)
        assertEquals("toggle_dj_mix", mixToggle!!.actions.first().type)
        assertEquals("", mixToggle.actions.first().target)
        assertEquals("cinema_mode", cinemaDe!!.actions.first().type)
        assertEquals("", cinemaDe.actions.first().target)
        assertEquals("cinema_mode", cinemaEn!!.actions.first().type)
        assertEquals("on", cinemaEn.actions.first().target)
        assertTrue("Expected < 10ms routing, took ${elapsedMs}ms", elapsedMs < 10.0)
    }

    @Test
    fun routesAiPlaylistAndMusicRecommendationsUnderTenMs() {
        // Warm up playlist & music-rec paths so timing measures routing latency rather than JVM classloading.
        HermesCommandRouter.routeLocalCommand("mach mir eine Focus playlist", apps, continues, false)
        HermesCommandRouter.routeLocalCommand("generate Focus playlist", apps, continues, false)
        HermesCommandRouter.routeLocalCommand("spotify empfehlungen", apps, continues, false)
        val startNs = System.nanoTime()
        val deMake = HermesCommandRouter.routeLocalCommand("mach mir eine Chill playlist", apps, continues, false)
        val deCreate = HermesCommandRouter.routeLocalCommand("erstelle Workout Playlist", apps, continues, false)
        val enGen = HermesCommandRouter.routeLocalCommand("generate Synthwave playlist", apps, continues, false)
        val spotifyDe = HermesCommandRouter.routeLocalCommand("spotify empfehlungen", apps, continues, false)
        val musicSuggest = HermesCommandRouter.routeLocalCommand("musik vorschläge", apps, continues, false)
        val musicRecDe = HermesCommandRouter.routeLocalCommand("musik empfehlungen", apps, continues, false)
        val musicRecEn = HermesCommandRouter.routeLocalCommand("music recommendations", apps, continues, false)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        assertNotNull(deMake)
        assertTrue(deMake!!.autoExecuted)
        assertEquals("media_ai_playlist", deMake.actions.first().type)
        assertEquals("Chill", deMake.actions.first().target)

        assertNotNull(deCreate)
        assertEquals("media_ai_playlist", deCreate!!.actions.first().type)
        assertEquals("Workout", deCreate.actions.first().target)

        assertNotNull(enGen)
        assertEquals("media_ai_playlist", enGen!!.actions.first().type)
        assertEquals("Synthwave", enGen.actions.first().target)

        listOf(spotifyDe, musicSuggest, musicRecDe, musicRecEn).forEach { res ->
            assertNotNull(res)
            assertTrue(res!!.autoExecuted)
            assertEquals("open_music", res.actions.first().type)
            assertEquals("", res.actions.first().target)
        }
        assertTrue("Expected < 10ms routing, took ${elapsedMs}ms", elapsedMs < 10.0)
    }
}
