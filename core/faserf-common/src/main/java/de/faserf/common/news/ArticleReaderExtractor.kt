// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * Resolves article URLs (including Google News redirects) and extracts clean reader text
 * with a pure-Kotlin Readability-style heuristic plus JSON-LD fallback and 3-tier AI TL;DR.
 */
object ArticleReaderExtractor {
    private const val MAX_HTML_BYTES = 1_500_000
    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = 6_000,
        readTimeoutMs = 12_000,
        followRedirects = true,
    )
    private val JSON_LD_REGEX = Regex(
        """(?is)<script[^>]+type=["']application/ld\+json["'][^>]*>(.*?)</script>""",
    )

    private val BOILERPLATE_HINTS = listOf(
        "cookie", "datenschutz", "privacy policy", "subscribe now", "sign up for",
        "newsletter", "all rights reserved", "alle rechte vorbehalten", "javascript",
        "enable cookies", "jetzt abonnieren", "weiterlesen mit", "anzeige",
    )

    suspend fun fetchAndExtract(
        articleUrl: String,
        fallbackTitle: String = "",
        fallbackSummary: String = "",
        fallbackImage: String = "",
        fallbackSource: String = "",
    ): ExtractedArticleContent = withContext(Dispatchers.IO) {
        if (!articleUrl.startsWith("http")) {
            return@withContext fallbackContent(articleUrl, fallbackTitle, fallbackSummary, fallbackImage, fallbackSource)
        }
        try {
            val resolvedUrl = GoogleNewsUrlResolver.resolvePublisherUrl(articleUrl, httpClient)
            val (finalUrl, html) = fetchHtmlFollowingMeta(resolvedUrl, hopsLeft = 2)
            val extracted = extractFromHtml(
                html = html,
                url = finalUrl.ifBlank { resolvedUrl },
                fallbackTitle = fallbackTitle,
                fallbackImage = fallbackImage,
                fallbackSource = fallbackSource,
            )
            if (extracted.isFallbackOnly && fallbackSummary.isNotBlank() && extracted.paragraphs.isEmpty()) {
                extracted.copy(paragraphs = listOf(fallbackSummary))
            } else {
                extracted
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            FaserfLogger.d("ArticleReader", "Extract failed for $articleUrl: ${err.message}")
            fallbackContent(articleUrl, fallbackTitle, fallbackSummary, fallbackImage, fallbackSource)
        }
    }

    private fun fetchHtmlFollowingMeta(url: String, hopsLeft: Int): Pair<String, String> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15; Pixel) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            if (!resp.isSuccessful) return finalUrl to ""
            val bytes = resp.body?.bytes() ?: return finalUrl to ""
            val html = String(bytes.copyOf(minOf(bytes.size, MAX_HTML_BYTES)), StandardCharsets.UTF_8)
            if (hopsLeft > 0) {
                val metaRefresh = Regex(
                    """(?is)<meta[^>]+http-equiv=["']refresh["'][^>]+content=["'][^"']*url=([^"'>\s]+)""",
                ).find(html)?.groupValues?.getOrNull(1)?.trim()
                if (!metaRefresh.isNullOrBlank() && metaRefresh.startsWith("http") && metaRefresh != finalUrl) {
                    return fetchHtmlFollowingMeta(metaRefresh, hopsLeft - 1)
                }
            }
            return finalUrl to html
        }
    }

    fun extractFromHtml(
        html: String,
        url: String,
        fallbackTitle: String = "",
        fallbackImage: String = "",
        fallbackSource: String = "",
    ): ExtractedArticleContent {
        if (html.isBlank()) {
            return fallbackContent(url, fallbackTitle, "", fallbackImage, fallbackSource)
        }
        val rawTitle = extractMetaContent(html, "og:title")
            .ifBlank { extractMetaContent(html, "twitter:title") }
            .ifBlank { Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.getOrNull(1).orEmpty() }
            .let { cleanText(it) }
        val title = if (GoogleNewsUrlResolver.isPlaceholderTitle(rawTitle)) fallbackTitle else rawTitle
        val rawHero = extractMetaContent(html, "og:image")
            .ifBlank { extractMetaContent(html, "twitter:image") }
            .trim()
        val heroImage = rawHero
            .takeIf { it.startsWith("http") && !GoogleNewsUrlResolver.isPlaceholderImage(it) }
            ?: fallbackImage
        val byline = extractMetaContent(html, "author")
            .ifBlank { extractMetaContent(html, "article:author") }
            .let { cleanText(it) }
        val siteName = extractMetaContent(html, "og:site_name")
            .let { cleanText(it) }
            .takeUnless { GoogleNewsUrlResolver.isPlaceholderTitle(it) }
            .orEmpty()
            .ifBlank { fallbackSource }

        val scrubbed = html
            .replace(Regex("(?is)<(script|style|noscript|svg|iframe|form|nav|header|footer|aside)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")

        val scopedHtml = Regex("(?is)<article[^>]*>(.*?)</article>").find(scrubbed)?.groupValues?.getOrNull(1)
            ?: Regex("(?is)<main[^>]*>(.*?)</main>").find(scrubbed)?.groupValues?.getOrNull(1)
            ?: scrubbed

        var paragraphs = extractParagraphs(scopedHtml).ifEmpty {
            if (scopedHtml !== scrubbed) extractParagraphs(scrubbed) else emptyList()
        }
        if (paragraphs.size < 2) {
            val jsonLdParagraphs = extractJsonLdArticleBody(html)
            if (jsonLdParagraphs.size > paragraphs.size) {
                paragraphs = jsonLdParagraphs
            }
        }
        val wordCount = paragraphs.sumOf { it.split(Regex("\\s+")).size }
        val readingMin = (wordCount / 200).coerceAtLeast(1)
        val isFallback = paragraphs.size < 2 || wordCount < 30
        return ExtractedArticleContent(
            title = title,
            byline = byline,
            siteName = siteName,
            heroImageUrl = heroImage,
            paragraphs = paragraphs.take(40),
            readingMinutes = readingMin,
            sourceUrl = url,
            isFallbackOnly = isFallback,
        )
    }

    private fun extractParagraphs(html: String): List<String> {
        val seen = mutableSetOf<String>()
        return Regex("(?is)<p[^>]*>(.*?)</p>").findAll(html).mapNotNull { match ->
            val text = cleanText(match.groupValues[1])
            val lower = text.lowercase()
            when {
                text.length < 48 -> null
                BOILERPLATE_HINTS.any { lower.contains(it) } -> null
                !seen.add(lower.take(80)) -> null
                else -> text
            }
        }.toList()
    }

    private fun extractMetaContent(html: String, key: String): String {
        val escaped = Regex.escape(key)
        val p1 = Regex("""(?is)<meta[^>]+(?:property|name)=["']$escaped["'][^>]+content=["']([^"']+)["']""")
        val p2 = Regex("""(?is)<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$escaped["']""")
        return p1.find(html)?.groupValues?.getOrNull(1)
            ?: p2.find(html)?.groupValues?.getOrNull(1)
            ?: ""
    }

    private fun cleanText(raw: String): String =
        GoogleNewsRssEngine.decodeEntities(
            raw.replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(),
        )

    private fun fallbackContent(
        url: String,
        title: String,
        summary: String,
        image: String,
        source: String,
    ): ExtractedArticleContent = ExtractedArticleContent(
        title = title,
        siteName = source,
        heroImageUrl = image,
        paragraphs = listOfNotNull(summary.takeIf { it.isNotBlank() }),
        readingMinutes = 1,
        sourceUrl = url,
        isFallbackOnly = true,
    )

    /** Extracts `articleBody` paragraphs from JSON-LD `<script type="application/ld+json">` blocks. */
    internal fun extractJsonLdArticleBody(html: String): List<String> {
        for (match in JSON_LD_REGEX.findAll(html)) {
            val rawJson = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (rawJson.isBlank() || !rawJson.contains("articleBody")) continue
            val bodyText = findArticleBodyInJson(rawJson) ?: continue
            val cleaned = bodyText
                .split(Regex("""\n+"""))
                .map { cleanText(it) }
                .filter { it.length >= 40 }
            if (cleaned.isNotEmpty()) return cleaned.take(40)
            val fallbackSingle = cleanText(bodyText)
            if (fallbackSingle.length >= 40) return listOf(fallbackSingle)
        }
        return emptyList()
    }

    private fun findArticleBodyInJson(rawJson: String): String? = runCatching {
        val trimmed = rawJson.trim()
        when {
            trimmed.startsWith("{") -> extractArticleBodyFromObject(JSONObject(trimmed))
            trimmed.startsWith("[") -> {
                val arr = JSONArray(trimmed)
                (0 until arr.length()).firstNotNullOfOrNull { idx ->
                    arr.optJSONObject(idx)?.let(::extractArticleBodyFromObject)
                }
            }
            else -> null
        }
    }.getOrNull()

    private fun extractArticleBodyFromObject(obj: JSONObject): String? {
        obj.optString("articleBody").takeIf { it.isNotBlank() }?.let { return it }
        obj.optJSONArray("@graph")?.let { graph ->
            for (i in 0 until graph.length()) {
                graph.optJSONObject(i)?.let(::extractArticleBodyFromObject)?.let { return it }
            }
        }
        return null
    }

    /**
     * On-demand 3-bullet AI summary delegating to the 3-tier [ArticleSummaryEngine].
     */
    suspend fun summarizeWithAi(
        cfg: FaserfRuntimeConfig,
        title: String,
        text: String,
        german: Boolean,
    ): String? {
        val paragraphs = text.split(Regex("""\n+""")).map(String::trim).filter(String::isNotBlank)
        val result = ArticleSummaryEngine.summarize(
            cfg = cfg,
            title = title,
            paragraphs = paragraphs,
            fallbackSummary = text,
            german = german,
        )
        return result.text.takeIf { it.isNotBlank() }
    }
}
