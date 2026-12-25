// SPDX-License-Identifier: MIT
package de.faserf.common.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class GoogleNewsRssEngineTest {
    @Test
    fun localeParamsMapGermanAndUsCorrectly() {
        val de = GoogleNewsRssEngine.resolveLocaleParams(Locale.GERMANY)
        assertEquals("de", de.hl)
        assertEquals("DE", de.gl)
        assertEquals("DE:de", de.ceid)

        val us = GoogleNewsRssEngine.resolveLocaleParams(Locale.US, override = "en-US")
        assertEquals("en-US", us.hl)
        assertEquals("US", us.gl)
        assertEquals("US:en", us.ceid)
    }

    @Test
    fun parsesGoogleNewsRssAndStripsSourceSuffix() {
        val now = 1_766_675_000_000L
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/">
              <channel>
                <item>
                  <title>New Android Release Lands - TechDaily</title>
                  <link>https://news.google.com/rss/articles/abc123</link>
                  <description><![CDATA[<a href="https://example.com">New Android Release Lands</a>&nbsp;Exciting updates arrive today for devices worldwide.]]></description>
                  <source url="https://techdaily.example">TechDaily</source>
                  <media:content url="https://cdn.example.com/hero.jpg" type="image/jpeg"/>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val parsed = GoogleNewsRssEngine.parseXml(xml, topicId = "TOP", nowMs = now)
        assertEquals(1, parsed.size)
        assertEquals("New Android Release Lands", parsed[0].title)
        assertEquals("TechDaily", parsed[0].sourceName)
        assertEquals("https://cdn.example.com/hero.jpg", parsed[0].imageUrl)
        assertTrue(parsed[0].isBreaking)
    }

    @Test
    fun parsesAtomFeedAndFiltersMutedSources() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>Keep Me</title>
                <link rel="alternate" href="https://good.example/1"/>
                <author><name>GoodNews</name></author>
                <summary>This is a useful summary of the first story with details.</summary>
              </entry>
              <entry>
                <title>Mute Me</title>
                <link rel="alternate" href="https://spam.example/2"/>
                <author><name>NoisyTabloid</name></author>
                <summary>Ignored content.</summary>
              </entry>
            </feed>
        """.trimIndent()
        val parsed = GoogleNewsRssEngine.parseXml(atom, topicId = "RSS:custom")
        assertEquals(2, parsed.size)
        val filtered = GoogleNewsRssEngine.filterAndDedupe(parsed, mutedSources = setOf("NoisyTabloid"))
        assertEquals(1, filtered.size)
        assertEquals("Keep Me", filtered[0].title)
        assertFalse(filtered[0].isBreaking)
    }

    @Test
    fun cacheRoundTripPreservesArticlesAndEnforcesTtl() {
        val now = 100_000L
        val original = listOf(
            NewsArticle(
                id = "a1",
                title = "Headline",
                summary = "Summary text",
                url = "https://example.com/a1",
                imageUrl = "https://example.com/img.png",
                sourceName = "Example",
                topicId = "TECHNOLOGY",
                publishedAtMs = now - 5_000L,
                isBreaking = true,
            ),
        )
        val json = GoogleNewsRssEngine.encodeCacheJson(original, cachedAtMs = now)
        val (_, loaded) = GoogleNewsRssEngine.decodeCacheJson(json, maxAgeMs = 60_000L, nowMs = now + 30_000L)
        assertEquals(1, loaded.size)
        assertEquals("Headline", loaded[0].title)
        val (_, expired) = GoogleNewsRssEngine.decodeCacheJson(json, maxAgeMs = 10_000L, nowMs = now + 30_000L)
        assertTrue(expired.isEmpty())
    }
}
