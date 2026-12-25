// SPDX-License-Identifier: MIT
package de.faserf.common.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class GoogleNewsUrlResolverTest {
    @Test
    fun detectsGoogleNewsWrapperUrls() {
        assertTrue(GoogleNewsUrlResolver.isGoogleNewsWrapperUrl("https://news.google.com/rss/articles/CBMiTest"))
        assertTrue(GoogleNewsUrlResolver.isGoogleNewsWrapperUrl("https://news.google.com/read/AU_yqLTest?oc=5"))
        assertFalse(GoogleNewsUrlResolver.isGoogleNewsWrapperUrl("https://example.com/news/story"))
    }

    @Test
    fun decodesLegacyBase64ProtobufArticleToken() {
        val publisherUrl = "https://www.theverge.com/2026/12/25/launcher-update"
        val payload = byteArrayOf(0x08, 0x13, 0x22, publisherUrl.length.toByte()) + publisherUrl.toByteArray(Charsets.UTF_8)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
        val wrapper = "https://news.google.com/rss/articles/$token?oc=5"

        assertEquals(publisherUrl, GoogleNewsUrlResolver.decodeLegacyArticleToken(wrapper))
    }

    @Test
    fun returnsNullForMalformedOrNonUrlTokens() {
        assertNull(GoogleNewsUrlResolver.decodeLegacyArticleToken("https://news.google.com/rss/articles/%%%invalid%%%"))
        assertNull(GoogleNewsUrlResolver.decodeLegacyArticleToken("https://example.com/article"))
    }

    @Test
    fun guardsPlaceholderTitlesAndImages() {
        assertTrue(GoogleNewsUrlResolver.isPlaceholderTitle("Google News"))
        assertTrue(GoogleNewsUrlResolver.isPlaceholderTitle("Before you continue"))
        assertFalse(GoogleNewsUrlResolver.isPlaceholderTitle("New Android 17 Transitions Explained"))
        assertTrue(GoogleNewsUrlResolver.isPlaceholderImage("https://lh3.googleusercontent.com/J6_coFbogxhRI9iM864NL_liGXvsQp2AupsKei7z0cNNfDvGUmWUy20nuUhkREQyrpY4bEeIBuc"))
        assertFalse(GoogleNewsUrlResolver.isPlaceholderImage("https://cdn.example.com/photo.jpg"))
    }

    @Test
    fun extractsJsonLdArticleBodyWhenParagraphsAreMissing() {
        val html = """
            <html>
              <head>
                <title>Google News</title>
                <script type="application/ld+json">
                  {"@context":"https://schema.org","@type":"NewsArticle","articleBody":"First detailed paragraph extracted directly from structured metadata for reliable reading when dynamic publisher scripts hide the main article body from simple HTML scrapers.\nSecond detailed paragraph confirms that our JSON-LD fallback works cleanly across news publishers and delivers complete readable sentences for offline summaries."}
                </script>
              </head>
              <body></body>
            </html>
        """.trimIndent()
        val res = ArticleReaderExtractor.extractFromHtml(
            html = html,
            url = "https://publisher.example.com/story",
            fallbackTitle = "Real Headline From RSS",
            fallbackImage = "https://cdn.example.com/real.jpg",
        )
        assertEquals("Real Headline From RSS", res.title)
        assertEquals("https://cdn.example.com/real.jpg", res.heroImageUrl)
        assertEquals(2, res.paragraphs.size)
        assertFalse(res.isFallbackOnly)
    }
}
