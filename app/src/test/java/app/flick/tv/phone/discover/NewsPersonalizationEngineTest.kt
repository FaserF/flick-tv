// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import app.flick.tv.phone.DiscoverModuleId
import de.faserf.common.news.NewsArticle
import org.junit.Assert.assertEquals
import org.junit.Test

class NewsPersonalizationEngineTest {
    private fun art(
        id: String,
        title: String,
        source: String,
        topic: String,
        ageHours: Long = 1L,
        breaking: Boolean = false,
    ): NewsArticle = NewsArticle(
        id = id,
        title = title,
        summary = "",
        url = "https://example.com/$id",
        sourceName = source,
        topicId = topic,
        publishedAtMs = 1_766_688_000_000L - ageHours * 3_600_000L,
        isBreaking = breaking,
    )

    @Test
    fun ranksByTopicSourceAndKeywordAffinityWhileSuppressingMutedSource() {
        val now = 1_766_688_000_000L
        val articles = listOf(
            art("1", "Celebrity gossip roundup", "Tabloid", "ENTERTAINMENT", ageHours = 1),
            art("2", "Android kernel update lands", "TechDaily", "TECH", ageHours = 2),
            art("3", "New Android security patch", "MutedWire", "TECH", ageHours = 1),
        )
        val profile = NewsAffinityProfile(
            topicWeights = mapOf("tech" to 8f),
            sourceWeights = mapOf("mutedwire" to -12f, "techdaily" to 4f),
            keywordWeights = mapOf("android" to 5f),
        )
        val ranked = NewsPersonalizationEngine.rankForYou(articles, profile, nowMs = now)
        assertEquals("2", ranked.first().id)
        assertEquals("3", ranked.last().id)
    }

    @Test
    fun appliesSourceDiversityPenalty() {
        val now = 1_766_688_000_000L
        val articles = listOf(
            art("a1", "Story A1", "SameOutlet", "TECH", ageHours = 1),
            art("a2", "Story A2", "SameOutlet", "TECH", ageHours = 1),
            art("b1", "Story B1", "OtherOutlet", "TECH", ageHours = 2),
        )
        val ranked = NewsPersonalizationEngine.rankForYou(articles, NewsAffinityProfile(), nowMs = now)
        assertEquals("SameOutlet", ranked[0].sourceName)
        assertEquals("OtherOutlet", ranked[1].sourceName)
    }

    @Test
    fun mapsModulesToCleanDiscoverTabs() {
        val all = DiscoverModuleId.entries
        assertEquals(
            listOf(DiscoverModuleId.LIVE_UPDATES, DiscoverModuleId.WEATHER_BENTO, DiscoverModuleId.CALENDAR_ALARM, DiscoverModuleId.GOOGLE_NEWS),
            modulesForDiscoverTab(DiscoverHubTab.FOR_YOU, all),
        )
        assertEquals(
            listOf(DiscoverModuleId.SMART_HOME_PRO, DiscoverModuleId.AI_FLEET_HUB, DiscoverModuleId.MEDIA_CONTINUITY),
            modulesForDiscoverTab(DiscoverHubTab.HOME_AI, all),
        )
        assertEquals(
            listOf(DiscoverModuleId.DEVICE_MONITOR, DiscoverModuleId.FINANCE_TRANSIT_PACKAGES, DiscoverModuleId.PLUGINS_CUSTOM_API),
            modulesForDiscoverTab(DiscoverHubTab.TOOLS, all),
        )
    }
}
