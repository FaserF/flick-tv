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
        assertEquals("paywall_or_thin", res.failureReason)
    }

    @Test
    fun handlesNestedArticleAndWordBoundaryBoilerplate() {
        val html = """
            <html>
              <head><title>Security Report</title></head>
              <body>
                <article>
                  <article class="embed"><p>Embedded highlight card describing the initial patch rollout across affected enterprise browsers.</p></article>
                  <p>Researchers disclosed a critical browser cookie flaw affecting millions of desktop and mobile sessions worldwide.</p>
                  <p>Please enable cookies and subscribe now for more updates.</p>
                  <p>Die Behörden erstatteten nach der Untersuchung eine Strafanzeige gegen den mutmaßlichen Angreifer.</p>
                </article>
              </body>
            </html>
        """.trimIndent()
        val res = ArticleReaderExtractor.extractFromHtml(html, "https://example.com/security")
        assertFalse(res.isFallbackOnly)
        assertEquals(3, res.paragraphs.size)
        assertTrue(res.paragraphs.any { it.contains("Strafanzeige") })
        assertTrue(res.paragraphs.any { it.contains("cookie flaw") })
    }

    @Test
    fun diagnosesConsentWallAndExtractsJsonLdGraph() {
        val consentHtml = "<html><head><title>Before you continue</title></head><body><p>Consent required.</p></body></html>"
        val consentRes = ArticleReaderExtractor.extractFromHtml(consentHtml, "https://example.com/c")
        assertTrue(consentRes.isFallbackOnly)
        assertEquals("consent_wall", consentRes.failureReason)

        val ldHtml = """
            <html><head>
              <script type="application/ld+json">{"@graph":[{"@type":"NewsArticle","articleBody":"First detailed paragraph from structured JSON-LD graph metadata with ample readable length.\nSecond detailed paragraph confirming full body extraction works reliably for dynamic sites."}]}</script>
            </head><body><div id="root"></div></body></html>
        """.trimIndent()
        val ldRes = ArticleReaderExtractor.extractFromHtml(ldHtml, "https://example.com/ld")
        assertFalse(ldRes.isFallbackOnly)
        assertEquals("json_ld", ldRes.extractedVia)
        assertEquals(2, ldRes.paragraphs.size)
    }
}
