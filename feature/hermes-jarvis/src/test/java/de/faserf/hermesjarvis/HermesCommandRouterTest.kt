package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesCommandRouterTest {
    private val apps = listOf(
        "YouTube Music" to "com.google.android.youtube.tvmusic",
        "Plezy" to "com.edde746.plezy",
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

        val en = HermesCommandRouter.routeLocalCommand("open plezy", apps, continues, false)
        assertNotNull(en)
        assertEquals("com.edde746.plezy", en!!.actions.first().target)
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
}
