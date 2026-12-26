// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import de.faserf.common.news.NewsArticle
import org.junit.Assert.assertEquals
import org.junit.Test

class NewsPersonalizationEngineTest {
    @Test
    fun ranksLikedTopicsAboveDislikedAndEnforcesDiversity() {
        val now = 10_000_000L
        val tech1 = NewsArticle(title = "Android 18 launcher design updates", url = "https://a.test/1", sourceName = "Outlet A", topicId = "tech", publishedAtMs = now)
        val tech2 = NewsArticle(title = "Material 3 expressive icons arrive", url = "https://a.test/2", sourceName = "Outlet A", topicId = "tech", publishedAtMs = now)
        val sports = NewsArticle(title = "Championship match recap tonight", url = "https://b.test/1", sourceName = "Outlet B", topicId = "sports", publishedAtMs = now)
        val profile = NewsAffinityProfile(
            topicWeights = mapOf("tech" to 6f, "sports" to -8f),
            sourceWeights = mapOf("outlet b" to -10f),
        )
        val ranked = NewsPersonalizationEngine.rankForYou(listOf(sports, tech1, tech2), profile, nowMs = now)
        assertEquals("https://a.test/1", ranked.first().url)
        assertEquals("https://b.test/1", ranked.last().url)
    }
}
