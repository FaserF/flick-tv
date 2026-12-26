// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Context
import android.content.SharedPreferences
import de.faserf.common.news.NewsArticle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class NewsAffinityProfile(
    val topicWeights: Map<String, Float> = emptyMap(),
    val sourceWeights: Map<String, Float> = emptyMap(),
    val keywordWeights: Map<String, Float> = emptyMap(),
    val likedUrls: Set<String> = emptySet(),
    val dislikedUrls: Set<String> = emptySet(),
)

/**
 * Pure JVM-testable local news personalization ranker.
 * Combines recency decay, breaking news boost, topic/source/keyword affinity weights,
 * and a progressive source-diversity penalty so one outlet never dominates the feed.
 */
object NewsPersonalizationEngine {
    private const val DIVERSITY_PENALTY = 4.0f
    private val WORD_SPLIT = Regex("""[^\p{L}\p{N}]+""")
    private val STOP_WORDS = setOf(
        "this", "that", "with", "from", "have", "were", "been", "into", "over", "about", "after", "before",
        "more", "news", "report", "says", "will", "just", "what", "when", "your", "their", "they", "them",
        "eine", "einer", "eines", "einem", "einen", "nach", "über", "unter", "durch", "gegen", "nicht",
        "auch", "noch", "wird", "werden", "sind", "sein", "dass", "diese", "dieser", "dieses", "mehr",
        "beim", "vom", "zum", "zur", "hier", "jetzt", "heute", "neue", "neuer", "neues",
    )

    fun extractKeywords(title: String): List<String> =
        title.lowercase()
            .split(WORD_SPLIT)
            .filter { it.length >= 4 && it !in STOP_WORDS }
            .distinct()
            .take(6)

    fun rankForYou(
        articles: List<NewsArticle>,
        profile: NewsAffinityProfile,
        nowMs: Long = System.currentTimeMillis(),
    ): List<NewsArticle> {
        if (articles.size <= 1) return articles
        val baseScores = articles.map { art ->
            val ageHours = if (art.publishedAtMs > 0L) {
                ((nowMs - art.publishedAtMs) / 3_600_000f).coerceIn(0f, 48f)
            } else {
                24f
            }
            val freshness = (24f - ageHours * 0.5f).coerceAtLeast(0f)
            val breaking = if (art.isBreaking) 6f else 0f
            val rawSource = profile.sourceWeights[art.sourceName.lowercase()] ?: 0f
            val isSuppressedSource = rawSource <= -8f
            val sourceBoost = rawSource.coerceIn(-24f, 20f)
            val rawTopic = (profile.topicWeights[art.topicId.lowercase()] ?: 0f).coerceIn(-12f, 20f)
            val topicBoost = if (isSuppressedSource) rawTopic.coerceAtMost(0f) else rawTopic
            val rawKw = extractKeywords(art.title)
                .sumOf { (profile.keywordWeights[it] ?: 0f).toDouble() }
                .toFloat()
                .coerceIn(-10f, 15f)
            val kwBoost = if (isSuppressedSource) rawKw.coerceAtMost(0f) else rawKw
            art to (freshness + breaking + topicBoost + sourceBoost + kwBoost)
        }.toMutableList()

        val result = ArrayList<NewsArticle>(baseScores.size)
        val pickedSources = mutableMapOf<String, Int>()
        while (baseScores.isNotEmpty()) {
            var bestIdx = 0
            var bestScore = Float.NEGATIVE_INFINITY
            for (i in baseScores.indices) {
                val (art, base) = baseScores[i]
                val srcKey = art.sourceName.lowercase()
                val penalty = (pickedSources[srcKey] ?: 0) * DIVERSITY_PENALTY
                val effective = base - penalty
                if (effective > bestScore) {
                    bestScore = effective
                    bestIdx = i
                }
            }
            val chosen = baseScores.removeAt(bestIdx).first
            result += chosen
            val srcKey = chosen.sourceName.lowercase()
            pickedSources[srcKey] = (pickedSources[srcKey] ?: 0) + 1
        }
        return result
    }
}

/**
 * SharedPreferences-backed news affinity store for Discover+ `For You`.
 */
class NewsPersonalizationStore private constructor(
    private val prefs: SharedPreferences,
) {
    private val _profile = MutableStateFlow(load())
    val profile: StateFlow<NewsAffinityProfile> = _profile.asStateFlow()

    fun recordRead(article: NewsArticle) = adjust(article, topicDelta = 2f, sourceDelta = 1.5f, keywordDelta = 1f)

    fun recordBookmark(article: NewsArticle) = adjust(article, topicDelta = 5f, sourceDelta = 3f, keywordDelta = 2f)

    fun toggleLike(article: NewsArticle): Boolean {
        val current = _profile.value
        val alreadyLiked = article.url in current.likedUrls
        val sign = if (alreadyLiked) -1f else 1f
        val nextLiked = if (alreadyLiked) current.likedUrls - article.url else (current.likedUrls + article.url).toList().takeLast(200).toSet()
        val nextDisliked = current.dislikedUrls - article.url
        val updated = applyDeltas(
            current.copy(likedUrls = nextLiked, dislikedUrls = nextDisliked),
            article,
            topicDelta = 4f * sign,
            sourceDelta = 2.5f * sign,
            keywordDelta = 1.5f * sign,
        )
        _profile.value = updated
        persist(updated)
        return !alreadyLiked
    }

    fun toggleDislike(article: NewsArticle): Boolean {
        val current = _profile.value
        val alreadyDisliked = article.url in current.dislikedUrls
        val sign = if (alreadyDisliked) 1f else -1f
        val nextDisliked = if (alreadyDisliked) current.dislikedUrls - article.url else (current.dislikedUrls + article.url).toList().takeLast(200).toSet()
        val nextLiked = current.likedUrls - article.url
        val updated = applyDeltas(
            current.copy(likedUrls = nextLiked, dislikedUrls = nextDisliked),
            article,
            topicDelta = 4f * sign,
            sourceDelta = 3f * sign,
            keywordDelta = 2f * sign,
        )
        _profile.value = updated
        persist(updated)
        return !alreadyDisliked
    }

    fun recordMute(sourceName: String) {
        val src = sourceName.trim().lowercase()
        if (src.isBlank()) return
        val current = _profile.value
        val nextSources = current.sourceWeights.toMutableMap()
        nextSources[src] = ((nextSources[src] ?: 0f) - 8f).coerceIn(-20f, 20f)
        val updated = current.copy(sourceWeights = nextSources)
        _profile.value = updated
        persist(updated)
    }

    private fun adjust(article: NewsArticle, topicDelta: Float, sourceDelta: Float, keywordDelta: Float) {
        val updated = applyDeltas(_profile.value, article, topicDelta, sourceDelta, keywordDelta)
        _profile.value = updated
        persist(updated)
    }

    private fun applyDeltas(
        base: NewsAffinityProfile,
        article: NewsArticle,
        topicDelta: Float,
        sourceDelta: Float,
        keywordDelta: Float,
    ): NewsAffinityProfile {
        val nextTopics = base.topicWeights.toMutableMap()
        val topicKey = article.topicId.trim().lowercase()
        if (topicKey.isNotBlank()) {
            nextTopics[topicKey] = ((nextTopics[topicKey] ?: 0f) + topicDelta).coerceIn(-12f, 20f)
        }
        val nextSources = base.sourceWeights.toMutableMap()
        val srcKey = article.sourceName.trim().lowercase()
        if (srcKey.isNotBlank()) {
            nextSources[srcKey] = ((nextSources[srcKey] ?: 0f) + sourceDelta).coerceIn(-20f, 20f)
        }
        val nextKeywords = base.keywordWeights.toMutableMap()
        NewsPersonalizationEngine.extractKeywords(article.title).forEach { kw ->
            nextKeywords[kw] = ((nextKeywords[kw] ?: 0f) + keywordDelta).coerceIn(-10f, 15f)
        }
        val trimmedKeywords = if (nextKeywords.size > 120) {
            nextKeywords.entries.sortedByDescending { kotlin.math.abs(it.value) }.take(120).associate { it.key to it.value }
        } else nextKeywords
        return base.copy(topicWeights = nextTopics, sourceWeights = nextSources, keywordWeights = trimmedKeywords)
    }

    private fun load(): NewsAffinityProfile {
        val raw = prefs.getString(KEY_JSON, null) ?: return NewsAffinityProfile()
        return runCatching {
            val obj = JSONObject(raw)
            val topics = decodeFloatMap(obj.optJSONObject("topics"))
            val sources = decodeFloatMap(obj.optJSONObject("sources"))
            val keywords = decodeFloatMap(obj.optJSONObject("keywords"))
            val liked = mutableSetOf<String>()
            obj.optJSONArray("liked")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(liked::add)
            }
            val disliked = mutableSetOf<String>()
            obj.optJSONArray("disliked")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(disliked::add)
            }
            NewsAffinityProfile(topics, sources, keywords, liked, disliked)
        }.getOrDefault(NewsAffinityProfile())
    }

    private fun persist(profile: NewsAffinityProfile) {
        val root = JSONObject()
            .put("topics", encodeFloatMap(profile.topicWeights))
            .put("sources", encodeFloatMap(profile.sourceWeights))
            .put("keywords", encodeFloatMap(profile.keywordWeights))
            .put("liked", JSONArray(profile.likedUrls.toList()))
            .put("disliked", JSONArray(profile.dislikedUrls.toList()))
        prefs.edit().putString(KEY_JSON, root.toString()).apply()
    }

    private fun encodeFloatMap(map: Map<String, Float>): JSONObject = JSONObject().apply {
        map.forEach { (k, v) -> put(k, v.toDouble()) }
    }

    private fun decodeFloatMap(obj: JSONObject?): Map<String, Float> {
        if (obj == null) return emptyMap()
        val out = mutableMapOf<String, Float>()
        obj.keys().forEach { k -> out[k] = obj.optDouble(k, 0.0).toFloat() }
        return out
    }

    companion object {
        private const val PREFS_NAME = "discover_news_personalization_v1"
        private const val KEY_JSON = "profile_json"

        @Volatile
        private var instance: NewsPersonalizationStore? = null

        fun get(context: Context): NewsPersonalizationStore =
            instance ?: synchronized(this) {
                instance ?: NewsPersonalizationStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                ).also { instance = it }
            }
    }
}
