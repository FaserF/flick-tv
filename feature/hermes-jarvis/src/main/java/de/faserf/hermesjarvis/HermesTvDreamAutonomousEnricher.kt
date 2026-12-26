// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import de.faserf.common.intelligence.HaEntitySnapshot
import de.faserf.common.intelligence.SmartHomeAlertAnalyzer
import de.faserf.common.news.CustomRssFeed
import de.faserf.common.news.GoogleNewsRssEngine
import de.faserf.common.news.NewsTopic
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * Autonomous enrichment for the integrated native TV fallback screensaver:
 * When HA `ambient_snapshot` or Hermes Hub is unavailable/partial, populates
 * localized Google News / Custom RSS insight cards (with scannable QR URLs)
 * and Smart Home security/window/energy insights from `/api/states` or local cache.
 */
internal object HermesTvDreamAutonomousEnricher {
    private const val NEWS_CACHE_FILE = "dream_news_cache.json"

    fun enrichWithAutonomousFeeds(
        context: Context,
        base: TvDreamIntelligence,
        settings: TvDreamSettings,
        german: Boolean,
        haStatesArr: JSONArray? = null,
    ): TvDreamIntelligence {
        val sp = context.getSharedPreferences("faserf_tv_dream_prefs", Context.MODE_PRIVATE)
        val showNews = sp.getBoolean("screensaver_show_news", false)
        val showAlerts = sp.getBoolean("screensaver_show_smarthome_alerts", true)
        val topicsCsv = sp.getString("screensaver_news_topics", "TOP,TECHNOLOGY,WORLD,BUSINESS").orEmpty()
        val rssCsv = sp.getString("screensaver_custom_rss", "").orEmpty()

        val extraInsights = mutableListOf<TvDreamInsightCard>()
        var warning = base.warning
        var powerWatts = base.powerWatts
        var activeLights = base.activeLights

        // 1. Smart Home security/window/appliance/energy analysis from HA /api/states
        if (showAlerts && haStatesArr != null && haStatesArr.length() > 0) {
            val snaps: List<HaEntitySnapshot> = SmartHomeAlertAnalyzer.fromHaStatesJson(haStatesArr)
            val analysis = SmartHomeAlertAnalyzer.analyze(snaps, Calendar.getInstance().get(Calendar.HOUR_OF_DAY), german = german)
            if (powerWatts == null && analysis.powerWatts != null) powerWatts = analysis.powerWatts
            if (activeLights.isEmpty() && analysis.activeLights.isNotEmpty()) activeLights = analysis.activeLights
            analysis.alerts.take(2).forEach { alert ->
                extraInsights.add(
                    TvDreamInsightCard(
                        category = if (german) "SMART HOME ALERT" else "SMART HOME ALERT",
                        icon = "⚠️",
                        title = alert.title,
                        subtitle = alert.detail,
                        accentHex = "#F87171",
                    ),
                )
            }
            if (warning.isBlank()) {
                analysis.alerts.firstOrNull { it.severity.name == "CRITICAL" }?.let {
                    warning = if (it.detail.isNotBlank()) "${it.title}: ${it.detail}" else it.title
                }
            }
        }

        // 2. Google News & Custom RSS (with scannable QR code per story)
        val alreadyHasNews = base.insights.any { it.category.contains("NEWS", true) }
        if (showNews && !alreadyHasNews) {
            val newsCards = loadOrFetchNewsCards(context, topicsCsv, rssCsv, german)
            extraInsights.addAll(newsCards)
        }

        if (extraInsights.isEmpty() && warning == base.warning && powerWatts == base.powerWatts) return base
        val mergedInsights = (extraInsights + base.insights).distinctBy { "${it.category}:${it.title}".lowercase(Locale.ROOT) }.take(10)
        return base.copy(
            warning = warning,
            powerWatts = powerWatts,
            activeLights = activeLights,
            insights = mergedInsights,
            isFallback = base.isFallback && extraInsights.isEmpty(),
        )
    }

    private fun loadOrFetchNewsCards(
        context: Context,
        topicsCsv: String,
        rssCsv: String,
        german: Boolean,
    ): List<TvDreamInsightCard> {
        val cacheFile = File(context.cacheDir, NEWS_CACHE_FILE)
        val cached = runCatching {
            if (cacheFile.exists()) {
                val (ts, list) = GoogleNewsRssEngine.decodeCacheJson(cacheFile.readText(Charsets.UTF_8))
                ts to list
            } else 0L to emptyList()
        }.getOrDefault(0L to emptyList())

        val articles = if (cached.second.isNotEmpty() && System.currentTimeMillis() - cached.first < GoogleNewsRssEngine.DEFAULT_CACHE_TTL_MS) {
            cached.second
        } else {
            val topics = topicsCsv.split(',').mapNotNull { NewsTopic.fromId(it) }.ifEmpty { listOf(NewsTopic.TOP, NewsTopic.TECHNOLOGY) }
            val feeds = rssCsv.split(',').map { it.trim() }.filter { it.startsWith("http") }.mapIndexed { i, url ->
                CustomRssFeed("tv_rss_$i", "RSS ${i + 1}", url)
            }
            val fetched = runCatching {
                runBlocking {
                    GoogleNewsRssEngine.fetchFeeds(
                        topics = topics.take(3),
                        customFeeds = feeds,
                        locale = Locale.getDefault(),
                        maxPerSource = 5,
                    )
                }
            }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                runCatching { cacheFile.writeText(GoogleNewsRssEngine.encodeCacheJson(fetched), Charsets.UTF_8) }
                fetched
            } else {
                cached.second
            }
        }

        return articles.take(4).map { art ->
            val rel = GoogleNewsRssEngine.formatRelativeTime(art.publishedAtMs, german)
            val sub = listOf(art.sourceName, rel).filter(String::isNotBlank).joinToString(" · ")
            TvDreamInsightCard(
                category = if (art.isBreaking) (if (german) "NEWS • EILMELDUNG" else "NEWS • BREAKING") else "NEWS • ${art.topicId}",
                icon = if (art.isBreaking) "🚨" else "📰",
                title = art.title,
                subtitle = sub,
                accentHex = if (art.isBreaking) "#F87171" else "#38BDF8",
                qrUrl = art.url,
                qrCaption = if (german) "Artikel öffnen" else "Read article",
            )
        }
    }
}
