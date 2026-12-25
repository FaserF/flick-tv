// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * Resolves article URLs (including Google News redirects) and extracts clean reader text
 * with a pure-Kotlin Readability-style heuristic plus optional on-demand AI TL;DR summary.
 */
object ArticleReaderExtractor {
    private const val MAX_HTML_BYTES = 1_500_000
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = 6_000,
        readTimeoutMs = 12_000,
        followRedirects = true,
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
            val (finalUrl, html) = fetchHtmlFollowingMeta(articleUrl, hopsLeft = 2)
            val extracted = extractFromHtml(
                html = html,
                url = finalUrl.ifBlank { articleUrl },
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
        val title = extractMetaContent(html, "og:title")
            .ifBlank { extractMetaContent(html, "twitter:title") }
            .ifBlank { Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.getOrNull(1).orEmpty() }
            .let { cleanText(it) }
            .ifBlank { fallbackTitle }
        val heroImage = extractMetaContent(html, "og:image")
            .ifBlank { extractMetaContent(html, "twitter:image") }
            .trim()
            .takeIf { it.startsWith("http") }
            ?: fallbackImage
        val byline = extractMetaContent(html, "author")
            .ifBlank { extractMetaContent(html, "article:author") }
            .let { cleanText(it) }
        val siteName = extractMetaContent(html, "og:site_name")
            .let { cleanText(it) }
            .ifBlank { fallbackSource }

        val scrubbed = html
            .replace(Regex("(?is)<(script|style|noscript|svg|iframe|form|nav|header|footer|aside)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")

        val scopedHtml = Regex("(?is)<article[^>]*>(.*?)</article>").find(scrubbed)?.groupValues?.getOrNull(1)
            ?: Regex("(?is)<main[^>]*>(.*?)</main>").find(scrubbed)?.groupValues?.getOrNull(1)
            ?: scrubbed

        val paragraphs = extractParagraphs(scopedHtml).ifEmpty {
            if (scopedHtml !== scrubbed) extractParagraphs(scrubbed) else emptyList()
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

    /**
     * On-demand 3-bullet AI summary via configured OmniRoute or Hermes Hub.
     * Never called automatically in the background.
     */
    suspend fun summarizeWithAi(
        cfg: FaserfRuntimeConfig,
        title: String,
        text: String,
        german: Boolean,
    ): String? = withContext(Dispatchers.IO) {
        val body = text.trim().take(3_500)
        if (title.isBlank() || body.length < 60) return@withContext null
        val prompt = if (german) {
            "Fasse diesen Nachrichtenartikel in exakt 3 sehr kurzen, sachlichen Stichpunkten auf Deutsch zusammen:\n\nTitel: $title\n\n$body"
        } else {
            "Summarize this news article in exactly 3 concise factual bullet points:\n\nTitle: $title\n\n$body"
        }
        val omniBase = cfg.omniRouteUrl.trimEnd('/')
        if (omniBase.startsWith("http") && cfg.omniRouteApiKey.isNotBlank()) {
            try {
                val payload = JSONObject()
                    .put("model", cfg.omniRouteModel.ifBlank { "auto/fast" })
                    .put("max_tokens", 220)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                val req = Request.Builder()
                    .url("$omniBase/chat/completions")
                    .header("Authorization", "Bearer ${cfg.omniRouteApiKey}")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val content = JSONObject(resp.body?.string().orEmpty())
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content")
                            ?.trim()
                            .orEmpty()
                        if (content.isNotBlank()) return@withContext content
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                FaserfLogger.d("ArticleReader", "OmniRoute TL;DR skipped: ${err.message}")
            }
        }
        null
    }
}
