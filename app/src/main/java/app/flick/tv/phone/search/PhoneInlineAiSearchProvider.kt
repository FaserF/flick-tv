// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import app.flick.tv.phone.PhoneSystemActions
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Explicit-only Inline AI Quick Answer provider:
 * Activates ONLY when the user types `/ai <question>` or a question ending with `?`
 * (zero token cost for normal app/device/settings searches). Uses configured OmniRoute /
 * Hermes OpenAI-compatible endpoint when available; otherwise offers instant handoff to Gemini.
 */
class PhoneInlineAiSearchProvider(
    private val context: Context,
    private val cfgProvider: () -> FaserfRuntimeConfig,
    private val enabledProvider: () -> Boolean,
) : UniversalSearchProvider {
    override val id: String = "inline_ai_answer"
    override val scope: SearchScope = SearchScope.AI
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = withContext(Dispatchers.IO) {
        if (!enabledProvider() || !query.isAiQuestion) return@withContext emptyList()
        val prompt = query.cleanQuery.trim()
        if (prompt.length < 4) return@withContext emptyList()

        val cfg = cfgProvider()
        val baseUrl = cfg.omniRouteUrl.trim().trimEnd('/')
        val apiKey = cfg.omniRouteApiKey.trim()
        if (baseUrl.isBlank() || apiKey.isBlank()) {
            return@withContext emptyList()
        }

        val answer = runCatching {
            val endpoint = if (baseUrl.endsWith("/v1")) "$baseUrl/chat/completions" else "$baseUrl/v1/chat/completions"
            val payload = JSONObject()
                .put("model", cfg.omniRouteModel.ifBlank { "auto/fast" })
                .put("max_tokens", 160)
                .put("temperature", 0.3)
                .put(
                    "messages",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("role", "system")
                                .put("content", "Antworte extrem prägnant in maximal 2-3 kurzen Sätzen auf Deutsch (ohne Markdown-Überschriften)."),
                        )
                        .put(JSONObject().put("role", "user").put("content", prompt)),
                )
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = JSONObject(resp.body?.string().orEmpty())
                root.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull() ?: return@withContext emptyList()

        listOf(
            UniversalSearchItem(
                id = "ai:answer",
                kind = SearchResultKind.AI_ANSWER,
                scope = SearchScope.AI,
                title = "KI-Antwort",
                subtitle = answer,
                badge = "AI",
                iconKey = "ai",
                baseScore = 100.0,
                onPrimaryAction = { PhoneSystemActions.openAskGemini(context, prompt) },
            ),
        )
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(2_000, TimeUnit.MILLISECONDS)
            .readTimeout(6_000, TimeUnit.MILLISECONDS)
            .build()
    }
}
