// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.aitransport.DiskCoalescingAiCache
import de.faserf.aitransport.OmniRouteCascadeRole
import de.faserf.aitransport.OmniRouteChatRequest
import de.faserf.aitransport.OmniRouteClient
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

enum class SummarySource {
    OMNIROUTE_AI,
    HERMES_AI,
    EXTRACTIVE_LOCAL,
    FAILED,
}

data class ArticleSummaryResult(
    val text: String,
    val source: SummarySource,
    val errorMessage: String? = null,
)

/**
 * 3-tier resilient article summarization engine:
 * 1. OmniRoute (`auto/fast`, cached 24h)
 * 2. Hermes Hub (`/v1/chat/completions`)
 * 3. Fast on-device extractive 3-bullet fallback (works offline & unconfigured)
 */
object ArticleSummaryEngine {
    private const val TAG = "ArticleSummary"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val SENTENCE_SPLIT = Regex("""(?<=[.!?])\s+""")
    private val WORD_SPLIT = Regex("""[^\p{L}\p{N}]+""")
    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "with", "from", "this", "have", "were", "been", "into", "over", "about",
        "und", "der", "die", "das", "ein", "eine", "einer", "eines", "für", "mit", "von", "auf", "ist", "sind",
        "wird", "werden", "nicht", "auch", "nach", "bei", "aus", "über", "mehr", "noch", "wie", "zum", "zur",
    )

    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = 6_000,
        readTimeoutMs = 15_000,
        followRedirects = true,
    )
    private val omniClient = OmniRouteClient(
        httpClient = httpClient,
        cache = DiskCoalescingAiCache(defaultTtlSeconds = 86_400L, maxEntries = 32),
    )

    suspend fun summarize(
        cfg: FaserfRuntimeConfig?,
        title: String,
        paragraphs: List<String>,
        fallbackSummary: String,
        german: Boolean,
    ): ArticleSummaryResult = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val bodyText = paragraphs.joinToString("\n\n").trim().ifBlank { fallbackSummary.trim() }
        if (cleanTitle.isBlank() && bodyText.isBlank()) {
            return@withContext ArticleSummaryResult(
                text = "",
                source = SummarySource.FAILED,
                errorMessage = if (german) "Kein Artikeltext zum Zusammenfassen verfügbar." else "No article text available to summarize.",
            )
        }

        val prompt = buildPrompt(cleanTitle, bodyText.take(3_500), german)

        // Tier 1: OmniRoute
        val omniBase = cfg?.omniRouteUrl?.trim()?.trimEnd('/').orEmpty()
        if (cfg != null && omniBase.startsWith("http") && cfg.omniRouteApiKey.isNotBlank()) {
            try {
                val model = cfg.omniRouteModel.trim().ifBlank { "auto/fast" }
                val req = OmniRouteChatRequest(
                    endpointUrl = omniBase,
                    apiKey = cfg.omniRouteApiKey.trim(),
                    role = OmniRouteCascadeRole.FAST,
                    modelOverride = listOf(model),
                    userPrompt = prompt,
                    maxTokens = 240,
                    sessionSource = "article_reader",
                    stripThinkTags = true,
                    cacheTtlSeconds = 86_400L,
                )
                val content = omniClient.complete(req).getOrNull()?.content?.trim().orEmpty()
                if (content.isNotBlank()) {
                    return@withContext ArticleSummaryResult(content, SummarySource.OMNIROUTE_AI)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                FaserfLogger.d(TAG, "OmniRoute summary failed: ${err.message}")
            }
        }

        // Tier 2: Hermes Hub
        val hermesBase = cfg?.hermesUrl?.trim()?.trimEnd('/').orEmpty()
        if (cfg != null && hermesBase.startsWith("http")) {
            val hermesText = runHermesSummary(hermesBase, cfg.hermesToken.trim(), prompt)
            if (!hermesText.isNullOrBlank()) {
                return@withContext ArticleSummaryResult(hermesText, SummarySource.HERMES_AI)
            }
        }

        // Tier 3: On-device extractive fallback
        val local = buildExtractiveBullets(cleanTitle, paragraphs, fallbackSummary, german)
        if (local.isNotBlank()) {
            return@withContext ArticleSummaryResult(local, SummarySource.EXTRACTIVE_LOCAL)
        }

        ArticleSummaryResult(
            text = "",
            source = SummarySource.FAILED,
            errorMessage = if (german) "Zusammenfassung derzeit nicht verfügbar." else "Summary currently unavailable.",
        )
    }

    /**
     * Pure Kotlin extractive 3-bullet summarizer.
     * Scores distinct sentences by title-keyword overlap, position, and optimal length.
     */
    fun buildExtractiveBullets(
        title: String,
        paragraphs: List<String>,
        fallbackSummary: String = "",
        german: Boolean = false,
    ): String {
        val sourceText = paragraphs.joinToString(" ").trim().ifBlank { fallbackSummary.trim() }
        val titleKeywords = tokenize(title)
        val rawSentences = sourceText.split(SENTENCE_SPLIT)
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.length >= 35 }

        if (rawSentences.isNotEmpty()) {
            val seen = mutableSetOf<String>()
            val unique = rawSentences.filter { sent ->
                seen.add(sent.lowercase().take(60))
            }
            val scored = unique.mapIndexed { idx, sent ->
                val words = tokenize(sent)
                val overlap = if (titleKeywords.isEmpty()) 0 else words.count { it in titleKeywords }
                val posBonus = when {
                    idx == 0 -> 3.0
                    idx <= 2 -> 2.0
                    idx <= 5 -> 1.0
                    else -> 0.0
                }
                val lenBonus = when (sent.length) {
                    in 60..220 -> 2.0
                    in 221..320 -> 1.0
                    else -> 0.0
                }
                Triple(idx, sent, overlap * 1.8 + posBonus + lenBonus)
            }
            val top = scored.sortedByDescending { it.third }
                .take(3)
                .sortedBy { it.first }
                .map { "• ${it.second}" }
            if (top.isNotEmpty()) return top.joinToString("\n")
        }

        val fallback = fallbackSummary.trim().ifBlank { title.trim() }
        return if (fallback.length >= 25) "• $fallback" else ""
    }

    private fun buildPrompt(title: String, body: String, german: Boolean): String = if (german) {
        if (body.length >= 40) {
            "Fasse diesen Nachrichtenartikel in exakt 3 sehr kurzen, sachlichen Stichpunkten auf Deutsch zusammen:\n\nTitel: $title\n\n$body"
        } else {
            "Gib eine kurze, sachliche 3-Punkt-Einordnung zu dieser Schlagzeile auf Deutsch:\n\nTitel: $title"
        }
    } else {
        if (body.length >= 40) {
            "Summarize this news article in exactly 3 concise factual bullet points:\n\nTitle: $title\n\n$body"
        } else {
            "Give a concise 3-bullet factual overview for this headline:\n\nTitle: $title"
        }
    }

    private fun runHermesSummary(baseUrl: String, token: String, prompt: String): String? = try {
        val bodyJson = JSONObject()
            .put("model", "auto/fast")
            .put("max_tokens", 240)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val reqBuilder = Request.Builder()
            .url("$baseUrl/v1/chat/completions")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            val root = JSONObject(raw)
            root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (err: Exception) {
        FaserfLogger.d(TAG, "Hermes summary failed: ${err.message}")
        null
    }

    private fun tokenize(text: String): Set<String> =
        text.lowercase()
            .split(WORD_SPLIT)
            .filter { it.length >= 4 && it !in STOP_WORDS }
            .toSet()
}
