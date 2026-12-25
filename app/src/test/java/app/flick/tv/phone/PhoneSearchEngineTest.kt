// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSearchEngineTest {

    private val apps = listOf(
        AppEntry("com.android.chrome", "Chrome", null),
        AppEntry("com.android.calculator2", "Calculator", null),
        AppEntry("com.google.android.calendar", "Calendar", null),
        AppEntry("com.google.android.apps.maps", "Google Maps", null),
        AppEntry("com.google.android.youtube", "YouTube", null),
        AppEntry("com.spotify.music", "Spotify", null),
        AppEntry("com.whatsapp", "WhatsApp", null),
        AppEntry("com.android.settings", "Settings", null),
        AppEntry("com.example.secret", "Secret Vault", null),
        AppEntry("io.homeassistant.companion.android", "Home Assistant", null),
    )

    @Test
    fun exactPrefixAndAcronymRankCorrectly() {
        val exactPool = listOf(
            AppEntry("a.sub", "MySpot App", null),
            AppEntry("a.prefix", "Spotify", null),
            AppEntry("a.exact", "Spot", null),
        )
        val exactRes = PhoneSearchEngine.search("spot", exactPool, emptySet(), emptyList()).apps
        assertEquals(listOf("a.exact", "a.prefix", "a.sub"), exactRes.map { it.packageName })

        val acronymRes = PhoneSearchEngine.search("ha", apps, emptySet(), emptyList()).apps
        assertEquals("io.homeassistant.companion.android", acronymRes.firstOrNull()?.packageName)

        val gmRes = PhoneSearchEngine.search("gm", apps, emptySet(), emptyList()).apps
        assertEquals("com.google.android.apps.maps", gmRes.firstOrNull()?.packageName)
    }

    @Test
    fun frequencyAndRecencyBoostPrioritizeUsedApps() {
        // Without boosts, shorter prefix "Calendar" (115) outranks "Calculator" (113) for "cal".
        val baseline = PhoneSearchEngine.search("cal", apps, emptySet(), emptyList()).apps
        assertEquals("com.google.android.calendar", baseline.first().packageName)

        // Recency boost moves Calculator ahead of Calendar.
        val byRecency = PhoneSearchEngine.search(
            query = "cal",
            apps = apps,
            hiddenPackages = emptySet(),
            homeControls = emptyList(),
            recentPackages = listOf("com.android.calculator2"),
        ).apps
        assertEquals("com.android.calculator2", byRecency.first().packageName)

        // Frequency boost moves Calculator ahead of Calendar.
        val byFreq = PhoneSearchEngine.search(
            query = "cal",
            apps = apps,
            hiddenPackages = emptySet(),
            homeControls = emptyList(),
            launchCounts = mapOf("com.android.calculator2" to 12, "com.google.android.calendar" to 1),
        ).apps
        assertEquals("com.android.calculator2", byFreq.first().packageName)

        // Strong exact match still outranks a heavily used substring match.
        val pool = listOf(
            AppEntry("com.exact", "Cal", null),
            AppEntry("com.sub", "My Cal Tool", null),
        )
        val ranked = PhoneSearchEngine.search(
            query = "cal",
            apps = pool,
            hiddenPackages = emptySet(),
            homeControls = emptyList(),
            launchCounts = mapOf("com.sub" to 50),
            recentPackages = listOf("com.sub"),
        ).apps
        assertEquals("com.exact", ranked.first().packageName)
    }

    @Test
    fun typoTolerantDamerauLevenshteinFindsIntendedApp() {
        assertEquals(
            "com.spotify.music",
            PhoneSearchEngine.search("spoitfy", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName,
        )
        assertEquals(
            "com.whatsapp",
            PhoneSearchEngine.search("whatsap", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName,
        )
        assertEquals(
            "com.android.settings",
            PhoneSearchEngine.search("setings", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName,
        )
        assertEquals(
            "com.android.chrome",
            PhoneSearchEngine.search("chorme", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName,
        )
        assertEquals(
            "com.google.android.apps.maps",
            PhoneSearchEngine.search("mops", apps, emptySet(), emptyList()).apps.firstOrNull()?.packageName,
        )
    }

    @Test
    fun inlineMathEvaluatesSafely() {
        assertEquals("42", PhoneSearchEngine.evaluateMath("40 + 2"))
        assertEquals("14", PhoneSearchEngine.evaluateMath("2 + 3 * 4"))
        assertEquals("20", PhoneSearchEngine.evaluateMath("(2 + 3) * 4"))
        assertEquals("49.98", PhoneSearchEngine.evaluateMath("42 * 1,19"))
        assertEquals("8", PhoneSearchEngine.evaluateMath("2 ^ 3"))
        assertEquals("5", PhoneSearchEngine.evaluateMath("15 ÷ 3"))
        assertNull(PhoneSearchEngine.evaluateMath("hello world"))
        assertNull(PhoneSearchEngine.evaluateMath("1/0"))

        val searchRes = PhoneSearchEngine.search("12 * 12", apps, emptySet(), emptyList())
        assertEquals("144", searchRes.mathResult)
        assertEquals("12 * 12", searchRes.mathExpression)
    }

    @Test
    fun hiddenAppsAreAlwaysFilteredEvenWithBoosts() {
        val hidden = setOf("com.example.secret")
        val res = PhoneSearchEngine.search(
            query = "secret",
            apps = apps,
            hiddenPackages = hidden,
            homeControls = listOf(HaControl("light.secret", "Secret Light", "light", "on")),
            launchCounts = mapOf("com.example.secret" to 99),
            recentPackages = listOf("com.example.secret"),
        )
        assertTrue(res.apps.isEmpty())
        assertEquals(1, res.haControls.size)
    }

    @Test
    fun strongAppMatchHelperIdentifiesIntentionalLaunches() {
        val spotify = AppEntry("com.spotify.music", "Spotify", null)
        val ha = AppEntry("io.homeassistant.companion.android", "Home Assistant", null)
        assertTrue(PhoneSearchEngine.isStrongAppMatch("spot", spotify))
        assertTrue(PhoneSearchEngine.isStrongAppMatch("ha", ha))
        assertFalse(PhoneSearchEngine.isStrongAppMatch("spoitfy", spotify))
        assertFalse(PhoneSearchEngine.isStrongAppMatch("best coffee near me", spotify))
    }
}
