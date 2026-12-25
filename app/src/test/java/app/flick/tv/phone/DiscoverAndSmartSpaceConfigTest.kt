// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import de.faserf.common.intelligence.CustomApiCardSpec
import de.faserf.common.intelligence.FinanceTickerSpec
import de.faserf.common.news.CustomRssFeed
import de.faserf.common.news.NewsArticle
import de.faserf.common.news.NewsTopic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverAndSmartSpaceConfigTest {
    @Test
    fun presetsConfigureExpectedModulesAndDensity() {
        val minimal = DiscoverConfig.forPreset(DiscoverPreset.MINIMAL)
        assertEquals(DiscoverPreset.MINIMAL, minimal.preset)
        assertEquals(3, minimal.enabledModules.size)
        assertTrue(DiscoverModuleId.WEATHER_BENTO in minimal.enabledModules)
        assertFalse(DiscoverModuleId.GOOGLE_NEWS in minimal.enabledModules)

        val news = DiscoverConfig.forPreset(DiscoverPreset.NEWS_FOCUS)
        assertEquals(DiscoverModuleId.GOOGLE_NEWS, news.orderedEnabledModules()[1])
    }

    @Test
    fun jsonRoundTripPreservesDiscoverAndSmartSpaceConfig() {
        val discover = DiscoverConfig(
            preset = DiscoverPreset.SMART_HOME_PRO,
            density = DiscoverDensity.COMPACT,
            pinnedHaEntityIds = listOf("light.kitchen", "climate.living"),
            newsTopics = listOf(NewsTopic.TOP, NewsTopic.SCIENCE),
            newsCustomQueries = listOf("Matter Smart Home"),
            customRssFeeds = listOf(CustomRssFeed("f1", "TechBlog", "https://example.com/rss")),
            mutedNewsSources = setOf("Clickbait Daily"),
            bookmarkedArticles = listOf(NewsArticle("b1", "Saved Story", "Sum", "https://example.com/1")),
            financeTickers = listOf(FinanceTickerSpec("BTC", "Bitcoin", alertAbove = 100000.0)),
            customApiCards = listOf(CustomApiCardSpec("c1", "Status", "https://example.com/api", valuePath = "ok")),
        )
        val smartSpace = SmartSpaceConfig(
            surfaceStyle = SmartSpaceSurfaceStyle.LIQUID_GLASS_PILL,
            alignment = SmartSpaceAlignment.CENTER,
            fontScale = 1.1f,
            maxCards = 6,
            autoRotateSeconds = 15,
            enabledProviders = setOf(SmartSpaceProviderId.WEATHER, SmartSpaceProviderId.SMART_HOME),
            providerPriorities = mapOf(SmartSpaceProviderId.SMART_HOME to 99),
        )
        val encoded = DiscoverAndSmartSpaceCodec.encode(discover, smartSpace)
        val d2 = DiscoverAndSmartSpaceCodec.decodeDiscover(encoded.getJSONObject("discover"))
        val s2 = DiscoverAndSmartSpaceCodec.decodeSmartSpace(encoded.getJSONObject("smart_space"))

        assertEquals(discover.preset, d2.preset)
        assertEquals(discover.pinnedHaEntityIds, d2.pinnedHaEntityIds)
        assertEquals(1, d2.customRssFeeds.size)
        assertEquals(1, d2.bookmarkedArticles.size)
        assertEquals(100000.0, d2.financeTickers.first().alertAbove!!, 0.01)
        assertEquals(SmartSpaceSurfaceStyle.LIQUID_GLASS_PILL, s2.surfaceStyle)
        assertEquals(SmartSpaceAlignment.CENTER, s2.alignment)
        assertEquals(99, s2.priorityOf(SmartSpaceProviderId.SMART_HOME))
    }
}
