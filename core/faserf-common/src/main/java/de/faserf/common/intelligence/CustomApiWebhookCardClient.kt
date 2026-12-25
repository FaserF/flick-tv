// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class CustomApiCardSpec(
    val id: String,
    val title: String,
    val url: String,
    val authHeader: String = "",
    val valuePath: String = "",
    val subtitlePath: String = "",
    val unit: String = "",
    val accentHex: String = "#38BDF8",
    val tapUrl: String = "",
    val enabled: Boolean = true,
)

data class CustomApiCardResult(
    val spec: CustomApiCardSpec,
    val value: String = "",
    val subtitle: String = "",
    val ok: Boolean = false,
    val updatedAtMs: Long = 0L,
)

/**
 * Fetches user-defined REST/JSON status cards using a lightweight dot-path evaluator
 * (e.g., `stats.online` or `items.0.name`). Sends 0 requests when no cards are enabled.
 */
object CustomApiWebhookCardClient {
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 8_000)

    suspend fun fetchAll(
        specs: List<CustomApiCardSpec>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<CustomApiCardResult> = withContext(Dispatchers.IO) {
        val active = specs.filter { it.enabled && it.url.startsWith("http") }.take(8)
        if (active.isEmpty()) return@withContext emptyList()
        coroutineScope {
            active.map { spec -> async { fetchSingle(spec, nowMs) } }.awaitAll()
        }
    }

    private fun fetchSingle(spec: CustomApiCardSpec, nowMs: Long): CustomApiCardResult = try {
        val reqBuilder = Request.Builder().url(spec.url.trim())
        val auth = spec.authHeader.trim()
        if (auth.isNotBlank()) {
            val colon = auth.indexOf(':')
            if (colon > 0) reqBuilder.header(auth.substring(0, colon).trim(), auth.substring(colon + 1).trim())
            else reqBuilder.header("Authorization", auth)
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return CustomApiCardResult(spec = spec, subtitle = "HTTP ${resp.code}", ok = false, updatedAtMs = nowMs)
            val body = resp.body?.string().orEmpty()
            val v = evaluateJsonPath(body, spec.valuePath).let { raw ->
                if (raw.isNotBlank() && spec.unit.isNotBlank()) "$raw ${spec.unit}".trim() else raw
            }
            val sub = evaluateJsonPath(body, spec.subtitlePath)
            CustomApiCardResult(spec = spec, value = v.ifBlank { "OK" }, subtitle = sub, ok = true, updatedAtMs = nowMs)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (err: Exception) {
        FaserfLogger.d("CustomApiCard", "Fetch failed (${spec.id}): ${err.message}")
        CustomApiCardResult(spec = spec, subtitle = err.message.orEmpty().take(48), ok = false, updatedAtMs = nowMs)
    }

    /** Evaluates dot-separated paths over JSON objects & arrays (e.g. `data.items.0.count`). */
    fun evaluateJsonPath(rawJson: String, path: String): String {
        val trimmedPath = path.trim()
        if (rawJson.isBlank() || trimmedPath.isBlank()) return ""
        return runCatching {
            val trimmedJson = rawJson.trim()
            var current: Any? = when {
                trimmedJson.startsWith("[") -> JSONArray(trimmedJson)
                trimmedJson.startsWith("{") -> JSONObject(trimmedJson)
                else -> return@runCatching ""
            }
            for (segment in trimmedPath.split('.')) {
                current = when (current) {
                    is JSONObject -> if (current.has(segment)) current.opt(segment) else null
                    is JSONArray -> segment.toIntOrNull()?.let { idx -> current.opt(idx) }
                    else -> null
                } ?: return@runCatching ""
            }
            when (current) {
                JSONObject.NULL, null -> ""
                is JSONObject, is JSONArray -> current.toString().take(80)
                else -> current.toString().trim()
            }
        }.getOrDefault("")
    }
}
