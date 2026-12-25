// SPDX-License-Identifier: MIT
package de.faserf.common.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleReaderExtractorTest {
    @Test
    fun extractsArticleParagraphsAndMetadataIgnoringBoilerplate() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Deep Dive Into Adaptive UI" />
                <meta property="og:image" content="https://cdn.example.com/cover.jpg" />
                <meta property="og:site_name" content="Design Weekly" />
                <meta name="author" content="Alex Rivera" />
              </head>
              <body>
                <nav><p>This navigation paragraph should be excluded even though it is fairly long text.</p></nav>
                <article>
                  <p>Modern mobile launchers adapt fluidly to wallpaper luminance, user intent, and live home telemetry across every surface.</p>
                  <p>By unifying local caching with optional AI summarization, readers stay informed without leaving their home context or draining battery.</p>
                  <p>Please enable cookies and subscribe now to our daily newsletter for exclusive offers.</p>
                </article>
                <footer><p>All rights reserved 2026 Example Publishing Corporation.</p></footer>
              </body>
            </html>
        """.trimIndent()
        val res = ArticleReaderExtractor.extractFromHtml(html, "https://example.com/article")
        assertEquals("Deep Dive Into Adaptive UI", res.title)
        assertEquals("https://cdn.example.com/cover.jpg", res.heroImageUrl)
        assertEquals("Design Weekly", res.siteName)
        assertEquals("Alex Rivera", res.byline)
        assertEquals(2, res.paragraphs.size)
        assertFalse(res.isFallbackOnly)
    }

    @Test
    fun marksThinPagesAsFallbackOnly() {
        val html = "<html><head><title>Paywall</title></head><body><p>Short teaser.</p></body></html>"
        val res = ArticleReaderExtractor.extractFromHtml(html, "https://example.com/paywall")
        assertTrue(res.isFallbackOnly)
    }
}
