// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.PhoneNotificationBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ContextualAppPredictorTest {
    private val spotify = AppEntry("com.spotify.music", "Spotify")
    private val ha = AppEntry("io.homeassistant.companion.android", "Home Assistant")
    private val mail = AppEntry("com.google.android.gm", "Gmail")
    private val hidden = AppEntry("com.example.hidden", "Hidden App")
    private val apps = listOf(spotify, ha, mail, hidden)

    @Test
    fun headphonesBoostAudioAppsToTop() {
        val ranked = ContextualAppPredictor.rankApps(
            allApps = apps,
            systemPredictionPackages = emptyList(),
            badges = emptyMap(),
            signals = PredictionContextSignals(hourOfDay = 10, audioOutputConnected = true),
            history = PredictorHistory(),
            excludedPackages = setOf(hidden.packageName),
        )
        assertEquals(spotify.packageName, ranked.first().packageName)
    }

    @Test
    fun markovTransitionAndHourHistogramPromoteLikelyNextApp() {
        var hist = PredictorHistory()
        repeat(4) {
            hist = ContextualAppPredictor.recordIntoHistory(hist, mail.packageName, hourOfDay = 8, isWeekend = false)
            hist = ContextualAppPredictor.recordIntoHistory(hist, ha.packageName, hourOfDay = 8, isWeekend = false)
        }
        hist = ContextualAppPredictor.recordIntoHistory(hist, mail.packageName, hourOfDay = 8, isWeekend = false)
        val ranked = ContextualAppPredictor.rankApps(
            allApps = apps,
            systemPredictionPackages = emptyList(),
            badges = emptyMap(),
            signals = PredictionContextSignals(hourOfDay = 8, isWeekend = false),
            history = hist,
        )
        assertEquals(ha.packageName, ranked.first().packageName)
    }

    @Test
    fun systemIntelligenceAndUnreadBadgesRankAboveExcluded() {
        val badges = mapOf(
            mail.packageName to PhoneNotificationBadge(mail.packageName, 3, "Inbox", "Hi", "k1", null),
        )
        val ranked = ContextualAppPredictor.rankApps(
            allApps = apps,
            systemPredictionPackages = listOf(hidden.packageName, mail.packageName),
            badges = badges,
            signals = PredictionContextSignals(hourOfDay = 14),
            history = PredictorHistory(),
            excludedPackages = setOf(hidden.packageName),
        )
        assertEquals(mail.packageName, ranked.first().packageName)
        assertFalse(ranked.any { it.packageName == hidden.packageName })
    }
}
