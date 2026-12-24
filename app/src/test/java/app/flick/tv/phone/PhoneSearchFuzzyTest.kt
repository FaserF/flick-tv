// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSearchFuzzyTest {

    private val apps = listOf(
        AppEntry("com.whatsapp", "WhatsApp"),
        AppEntry("com.spotify.music", "Spotify"),
        AppEntry("org.jellyfin.mobile", "Jellyfin"),
        AppEntry("com.android.settings", "Settings"),
        AppEntry("com.google.android.apps.maps", "Google Maps"),
        AppEntry("com.google.android.youtube", "YouTube"),
    )

    @Test
    fun findsAppsDespiteTranspositionsAndMissingLetters() {
        assertEquals("com.whatsapp", PhoneSearchEngine.search("whtsap", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName)
        assertEquals("com.spotify.music", PhoneSearchEngine.search("spoitfy", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName)
        assertEquals("org.jellyfin.mobile", PhoneSearchEngine.search("jelyfin", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName)
        assertEquals("com.android.settings", PhoneSearchEngine.search("setings", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName)
    }

    @Test
    fun subsequenceMatchesMultiWordApps() {
        val hits = PhoneSearchEngine.search("gmap", apps, emptySet(), emptyList()).apps
        assertTrue(hits.any { it.packageName == "com.google.android.apps.maps" })
    }

    @Test
    fun exactAndPrefixOutrankFuzzyMatches() {
        val pool = listOf(
            AppEntry("a.exact", "Spot"),
            AppEntry("a.prefix", "Spotify"),
            AppEntry("a.fuzzy", "Spost"),
        )
        val res = PhoneSearchEngine.search("spot", pool, emptySet(), emptyList()).apps.map { it.packageName }
        assertEquals("a.exact", res.first())
        assertEquals("a.prefix", res[1])
    }
}
