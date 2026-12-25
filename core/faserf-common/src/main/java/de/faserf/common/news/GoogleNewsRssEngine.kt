// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-Kotlin multi-source News engine:
 * - Localized Google News RSS (Top, Topics, Custom Search queries)
 * - Custom RSS 2.0 & Atom 1.0 feeds
 * - Optional Hermes Hub `/api/news` merge
 * - Offline-first JSON cache serialization with 15-minute TTL
 */
object GoogleNewsRssEngine {
    const val DEFAULT_CACHE_TTL_MS = 15 * 60 * 1000L
    private const val BREAKING_WINDOW_MS = 90 * 60 * 1000L
    private const val MAX_XML_BYTES = 1_500_000

    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = 5_000,
        readTimeoutMs = 10_000,
        followRedirects = true,
    )

    data class NewsLocaleParams(val hl: String, val gl: String, val ceid: String)

    fun resolveLocaleParams(locale: Locale = Locale.getDefault(), override: String = ""): NewsLocaleParams {
        val raw = override.trim().replace('_', '-')
        val effective = if (raw.isNotBlank()) {
            val parts = raw.split('-')
            val lang = parts[0].lowercase(Locale.ROOT).ifBlank { "en" }
            val country = parts.getOrNull(1)?.uppercase(Locale.ROOT)?.ifBlank { null }
                ?: if (lang == "de") "DE" else "US"
            lang to country
        } else {
            val lang = locale.language.lowercase(Locale.ROOT).ifBlank { "en" }
            val country = locale.country.uppercase(Locale.ROOT).ifBlank {
                if (lang == "de") "DE" else "US"
            }
            lang to country
        }
        val (lang, country) = effective
        val hl = if (lang == "en" && country == "US") "en-US" else lang
        return NewsLocaleParams(hl = hl, gl = country, ceid = "$country:$lang")
    }

    fun buildGoogleNewsTopicUrl(topic: NewsTopic, localeParams: NewsLocaleParams): String {
        val base = if (topic.googleTopicId == null) {
            "https://news.google.com/rss"
        } else {
            "https://news.google.com/rss/headlines/section/topic/${topic.googleTopicId}"
        }
        return base.toHttpUrl().newBuilder()
            .addQueryParameter("hl", localeParams.hl)
            .addQueryParameter("gl", localeParams.gl)
            .addQueryParameter("ceid", localeParams.ceid)
            .build()
            .toString()
    }

    fun buildGoogleNewsSearchUrl(query: String, localeParams: NewsLocaleParams): String =
        "https://news.google.com/rss/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query.trim())
            .addQueryParameter("hl", localeParams.hl)
            .addQueryParameter("gl", localeParams.gl)
            .addQueryParameter("ceid", localeParams.ceid)
            .build()
            .toString()

    suspend fun fetchFeeds(
        topics: List<NewsTopic>,
        customQueries: List<String> = emptyList(),
        customFeeds: List<CustomRssFeed> = emptyList(),
        mutedSources: Set<String> = emptySet(),
        locale: Locale = Locale.getDefault(),
        languageOverride: String = "",
        ecoConfig: FaserfRuntimeConfig? = null,
        maxPerSource: Int = 12,
        nowMs: Long = System.currentTimeMillis(),
    ): List<NewsArticle> = withContext(Dispatchers.IO) {
        val activeFeeds = customFeeds.filter { it.enabled && it.url.startsWith("http") }
        val activeQueries = customQueries.map { it.trim() }.filter { it.isNotBlank() }
        if (topics.isEmpty() && activeQueries.isEmpty() && activeFeeds.isEmpty()) {
            return@withContext emptyList()
        }
        val lp = resolveLocaleParams(locale, languageOverride)
        val tasks = mutableListOf<Triple<String, String, String>>() // (topicId, url, fallbackSource)
        topics.distinct().forEach { topic ->
            tasks.add(Triple(topic.id, buildGoogleNewsTopicUrl(topic, lp), "Google News"))
        }
        activeQueries.take(6).forEach { q ->
            tasks.add(Triple("QUERY:${q.lowercase(Locale.ROOT)}", buildGoogleNewsSearchUrl(q, lp), "Google News"))
        }
        activeFeeds.take(8).forEach { feed ->
            tasks.add(Triple("RSS:${feed.id}", feed.url.trim(), feed.name.ifBlank { "RSS" }))
        }
        val fetched = coroutineScope {
            val rssJobs = tasks.map { (topicId, url, srcFallback) ->
                async { fetchSingleRss(url, topicId, srcFallback, maxPerSource, nowMs) }
            }
            val hermesJob = if (ecoConfig?.hermesHubEnabled == true && ecoConfig.hermesHubUrl.startsWith("http")) {
                async { fetchHermesNews(ecoConfig, nowMs) }
            } else null
            rssJobs.awaitAll().flatten() + (hermesJob?.await().orEmpty())
        }
        filterAndDedupe(fetched, mutedSources = mutedSources, maxTotal = 80)
    }

    fun filterAndDedupe(
        articles: List<NewsArticle>,
        mutedSources: Set<String> = emptySet(),
        maxTotal: Int = 80,
    ): List<NewsArticle> {
        val mutedNorm = mutedSources.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.toSet()
        val seenTitles = mutableSetOf<String>()
        val seenUrls = mutableSetOf<String>()
        return articles
            .filter { art ->
                val src = art.sourceName.trim().lowercase(Locale.ROOT)
                art.title.isNotBlank() &&
                    art.url.startsWith("http") &&
                    (mutedNorm.isEmpty() || mutedNorm.none { m -> src == m || src.contains(m) })
            }
            .sortedWith(compareByDescending<NewsArticle> { it.isBreaking }.thenByDescending { it.publishedAtMs })
            .filter { art ->
                val normTitle = art.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9äöüß]+"), " ").trim().take(72)
                val normUrl = art.url.substringBefore('#').trim()
                seenTitles.add(normTitle) && seenUrls.add(normUrl)
            }
            .take(maxTotal)
    }

    fun parseXml(
        xml: String,
        topicId: String = "TOP",
        fallbackSource: String = "Google News",
        maxItems: Int = 15,
        nowMs: Long = System.currentTimeMillis(),
    ): List<NewsArticle> {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(trimmed.toByteArray(StandardCharsets.UTF_8)))
            val items = doc.getElementsByTagName("item")
            val entries = if (items.length > 0) items else doc.getElementsByTagName("entry")
            val isAtom = items.length == 0
            buildList {
                for (i in 0 until minOf(entries.length, maxItems)) {
                    val el = entries.item(i) as? Element ?: continue
                    val parsed = if (isAtom) parseAtomEntry(el, topicId, fallbackSource, nowMs)
                    else parseRssItem(el, topicId, fallbackSource, nowMs)
                    if (parsed != null) add(parsed)
                }
            }
        }.onFailure { err ->
            FaserfLogger.d("GoogleNewsRss", "XML parse skipped for $topicId: ${err.message}")
        }.getOrDefault(emptyList())
    }

    private fun parseRssItem(el: Element, topicId: String, fallbackSource: String, nowMs: Long): NewsArticle? {
        val rawTitle = decodeEntities(childText(el, "title")).trim()
        val link = childText(el, "link").trim().ifBlank { childText(el, "guid").trim() }
        if (rawTitle.isBlank() || !link.startsWith("http")) return null
        val sourceElText = decodeEntities(childText(el, "source")).trim()
        val (cleanTitle, suffixSource) = splitGoogleNewsTitle(rawTitle, sourceElText)
        val sourceName = sourceElText.ifBlank { suffixSource }.ifBlank { fallbackSource }
        val rawDesc = childText(el, "description")
        val imageUrl = extractImageUrl(el, rawDesc)
        val summary = cleanSummaryText(rawDesc, cleanTitle, sourceName)
        val pubMs = parseDateMs(childText(el, "pubDate")).takeIf { it > 0L } ?: nowMs
        val isBreaking = topicId == NewsTopic.TOP.id && (nowMs - pubMs) in 0L..BREAKING_WINDOW_MS
        return NewsArticle(
            id = stableId(link, cleanTitle),
            title = cleanTitle,
            summary = summary,
            url = link,
            imageUrl = imageUrl,
            sourceName = sourceName,
            topicId = topicId,
            publishedAtMs = pubMs,
            isBreaking = isBreaking,
        )
    }

    private fun parseAtomEntry(el: Element, topicId: String, fallbackSource: String, nowMs: Long): NewsArticle? {
        val rawTitle = decodeEntities(childText(el, "title")).trim()
        val link = findAtomLink(el)
        if (rawTitle.isBlank() || !link.startsWith("http")) return null
        val author = decodeEntities(childText(el, "author")).trim().lineSequence().firstOrNull()?.trim().orEmpty()
        val sourceName = author.ifBlank { fallbackSource }
        val rawBody = childText(el, "summary").ifBlank { childText(el, "content") }
        val imageUrl = extractImageUrl(el, rawBody)
        val summary = cleanSummaryText(rawBody, rawTitle, sourceName)
        val pubMs = parseDateMs(childText(el, "updated").ifBlank { childText(el, "published") }).takeIf { it > 0L } ?: nowMs
        return NewsArticle(
            id = stableId(link, rawTitle),
            title = rawTitle,
            summary = summary,
            url = link,
            imageUrl = imageUrl,
            sourceName = sourceName,
            topicId = topicId,
            publishedAtMs = pubMs,
        )
    }

    private fun fetchSingleRss(
        url: String,
        topicId: String,
        fallbackSource: String,
        maxItems: Int,
        nowMs: Long,
    ): List<NewsArticle> = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) SmartHomeLauncher/1.0")
            .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val bytes = resp.body?.bytes() ?: return emptyList()
            if (bytes.size > MAX_XML_BYTES) return emptyList()
            parseXml(String(bytes, StandardCharsets.UTF_8), topicId, fallbackSource, maxItems, nowMs)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (err: Exception) {
        FaserfLogger.d("GoogleNewsRss", "Fetch failed ($topicId): ${err.message}")
        emptyList()
    }

    private fun fetchHermesNews(cfg: FaserfRuntimeConfig, nowMs: Long): List<NewsArticle> = try {
        val base = cfg.hermesHubUrl.trimEnd('/')
        val req = Request.Builder().url("$base/api/news").apply {
            if (cfg.hermesToken.isNotBlank()) header("Authorization", "Bearer ${cfg.hermesToken}")
        }.build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = JSONObject(resp.body?.string().orEmpty())
            val arr = root.optJSONArray("articles") ?: root.optJSONArray("items") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url").ifBlank { o.optString("link") }.trim()
                    val title = o.optString("title").trim()
                    if (title.isBlank() || !url.startsWith("http")) continue
                    add(
                        NewsArticle(
                            id = stableId(url, title),
                            title = title,
                            summary = o.optString("summary").ifBlank { o.optString("description") }.trim().take(280),
                            url = url,
                            imageUrl = o.optString("image_url").ifBlank { o.optString("image") }.trim(),
                            sourceName = o.optString("source", "Hermes").trim(),
                            topicId = o.optString("topic", NewsTopic.TOP.id).uppercase(Locale.ROOT),
                            publishedAtMs = o.optLong("published_at_ms", nowMs),
                        ),
                    )
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (err: Exception) {
        FaserfLogger.d("GoogleNewsRss", "Hermes /api/news skipped: ${err.message}")
        emptyList()
    }

    fun encodeCacheJson(articles: List<NewsArticle>, cachedAtMs: Long = System.currentTimeMillis()): String {
        val arr = JSONArray()
        articles.forEach { a ->
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("title", a.title)
                    .put("summary", a.summary)
                    .put("url", a.url)
                    .put("resolvedUrl", a.resolvedUrl)
                    .put("imageUrl", a.imageUrl)
                    .put("sourceName", a.sourceName)
                    .put("topicId", a.topicId)
                    .put("publishedAtMs", a.publishedAtMs)
                    .put("isBreaking", a.isBreaking)
                    .put("aiTldr", a.aiTldr),
            )
        }
        return JSONObject().put("cachedAtMs", cachedAtMs).put("articles", arr).toString()
    }

    fun decodeCacheJson(raw: String, maxAgeMs: Long = Long.MAX_VALUE, nowMs: Long = System.currentTimeMillis()): Pair<Long, List<NewsArticle>> =
        runCatching {
            val obj = JSONObject(raw)
            val ts = obj.optLong("cachedAtMs", 0L)
            if (maxAgeMs < Long.MAX_VALUE && nowMs - ts > maxAgeMs) return@runCatching ts to emptyList()
            val arr = obj.optJSONArray("articles") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title")
                    val url = o.optString("url")
                    if (title.isBlank() || url.isBlank()) continue
                    add(
                        NewsArticle(
                            id = o.optString("id").ifBlank { stableId(url, title) },
                            title = title,
                            summary = o.optString("summary"),
                            url = url,
                            resolvedUrl = o.optString("resolvedUrl"),
                            imageUrl = o.optString("imageUrl"),
                            sourceName = o.optString("sourceName"),
                            topicId = o.optString("topicId", "TOP"),
                            publishedAtMs = o.optLong("publishedAtMs", 0L),
                            isBreaking = o.optBoolean("isBreaking", false),
                            aiTldr = o.optString("aiTldr"),
                        ),
                    )
                }
            }
            ts to list
        }.getOrDefault(0L to emptyList())

    internal fun splitGoogleNewsTitle(rawTitle: String, explicitSource: String): Pair<String, String> {
        val sepIdx = rawTitle.lastIndexOf(" - ")
        if (sepIdx <= 10) return rawTitle to ""
        val candidateSource = rawTitle.substring(sepIdx + 3).trim()
        val head = rawTitle.substring(0, sepIdx).trim()
        return if (candidateSource.length in 2..60 && (explicitSource.isBlank() || candidateSource.equals(explicitSource, true))) {
            head to candidateSource
        } else {
            rawTitle to ""
        }
    }

    private fun extractImageUrl(el: Element, rawHtml: String): String {
        for (tag in listOf("media:content", "media:thumbnail", "enclosure")) {
            val nodes = el.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val n = nodes.item(i) as? Element ?: continue
                val type = n.getAttribute("type").lowercase(Locale.ROOT)
                val url = n.getAttribute("url").trim()
                if (url.startsWith("http") && (tag != "enclosure" || type.isBlank() || type.startsWith("image/"))) {
                    return url
                }
            }
        }
        val imgMatch = Regex("""<img[^>]+src=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(rawHtml)
        return imgMatch?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun cleanSummaryText(rawHtml: String, title: String, source: String): String {
        if (rawHtml.isBlank()) return ""
        val stripped = decodeEntities(
            rawHtml
                .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(),
        )
        if (stripped.equals(title, ignoreCase = true)) return ""
        val cleaned = if (source.isNotBlank()) stripped.removeSuffix(source).trim() else stripped
        return if (cleaned.length < 18 || cleaned.startsWith(title.take(40), ignoreCase = true)) "" else cleaned.take(260)
    }

    private fun findAtomLink(el: Element): String {
        val nodes = el.getElementsByTagName("link")
        var fallback = ""
        for (i in 0 until nodes.length) {
            val linkEl = nodes.item(i) as? Element ?: continue
            val href = linkEl.getAttribute("href").trim().ifBlank { linkEl.textContent.orEmpty().trim() }
            if (!href.startsWith("http")) continue
            val rel = linkEl.getAttribute("rel").trim().lowercase(Locale.ROOT)
            if (rel == "alternate" || rel.isBlank()) return href
            if (fallback.isBlank()) fallback = href
        }
        return fallback
    }

    private fun childText(parent: Element, tagName: String): String {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == tagName) {
                return node.textContent.orEmpty()
            }
        }
        return ""
    }

    internal fun parseDateMs(raw: String): Long {
        val s = raw.trim()
        if (s.isEmpty()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd HH:mm:ss",
        )
        for (pattern in patterns) {
            runCatching {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                val parsed = fmt.parse(s)
                if (parsed != null) return parsed.time
            }
        }
        return 0L
    }

    internal fun decodeEntities(input: String): String {
        var out = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&hellip;", "…")
        out = Regex("&#(\\d+);").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        return out
    }

    private fun stableId(url: String, title: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$url|$title".toByteArray(StandardCharsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    fun formatRelativeTime(publishedAtMs: Long, german: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        if (publishedAtMs <= 0L) return ""
        val diffMin = ((nowMs - publishedAtMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 2L -> if (german) "Gerade eben" else "Just now"
            diffMin < 60L -> if (german) "vor $diffMin Min." else "${diffMin}m ago"
            diffMin < 24 * 60L -> {
                val h = diffMin / 60L
                if (german) "vor $h Std." else "${h}h ago"
            }
            else -> {
                val d = diffMin / (24 * 60L)
                if (german) "vor $d T." else "${d}d ago"
            }
        }
    }

    @Suppress("unused")
    private fun encodeQuery(q: String): String = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
}
