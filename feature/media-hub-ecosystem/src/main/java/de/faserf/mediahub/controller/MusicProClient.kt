// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/** Universal Music Pro & Bitwarden-style sync API client for Android & Android TV. */
class MusicProClient(
    private val baseUrl: String,
    private val tokenProvider: () -> String = { "" },
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun req(path: String): Request.Builder {
        val b = Request.Builder().url("${baseUrl.trimEnd('/')}$path")
        val tok = tokenProvider()
        if (tok.isNotBlank()) b.header("Authorization", "Bearer $tok")
        return b
    }

    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8)

    suspend fun fetchSyncRevision(): Long = withContext(Dispatchers.IO) {
        http.newCall(req("/api/v1/sync/revision").build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optLong("revision", 0L)
        }
    }

    suspend fun fetchSyncSnapshot(): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(req("/api/v1/sync/snapshot").build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
        }
    }

    suspend fun pushOutbox(ops: JSONArray): List<String> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("ops", ops).toString().toRequestBody(jsonMedia)
        http.newCall(req("/api/v1/sync/outbox").post(body).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val obj = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
            val out = mutableListOf<String>()
            obj.optJSONArray("accepted")?.let { a -> for (i in 0 until a.length()) out += a.optString(i) }
            obj.optJSONArray("skipped_duplicates")?.let { a -> for (i in 0 until a.length()) out += a.optString(i) }
            out
        }
    }

    suspend fun searchLyrics(query: String): JSONArray = withContext(Dispatchers.IO) {
        http.newCall(req("/api/v1/lyrics/search?q=${enc(query)}").build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext JSONArray()
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("results") ?: JSONArray()
        }
    }

    suspend fun setLyricsOffset(trackId: String, offsetMs: Int): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("track_id", trackId).put("offset_ms", offsetMs).toString().toRequestBody(jsonMedia)
        http.newCall(req("/api/v1/lyrics/offset").post(body).build()).execute().use { it.isSuccessful }
    }

    suspend fun fetchListeningStats(rangeKey: String = "30d"): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(req("/api/v1/stats?range_key=${enc(rangeKey)}").build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext JSONObject()
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
        }
    }

    suspend fun fetchMixes(): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(req("/api/v1/mixes").build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext JSONObject()
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
        }
    }

    suspend fun fetchQueueHistory(): JSONArray = withContext(Dispatchers.IO) {
        http.newCall(req("/api/v1/queue/history").build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext JSONArray()
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("items") ?: JSONArray()
        }
    }

    suspend fun setSleepTimer(mode: String, minutes: Int = 0): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("mode", mode).put("minutes", minutes).toString().toRequestBody(jsonMedia)
        http.newCall(req("/api/v1/sleep-timer").post(body).build()).execute().use { it.isSuccessful }
    }

    suspend fun setContentFilter(pureMusicMode: Boolean, filteredWords: List<String>): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("pure_music_mode", pureMusicMode)
            .put("filtered_words", JSONArray(filteredWords))
            .toString()
            .toRequestBody(jsonMedia)
        http.newCall(req("/api/v1/content-filter").post(body).build()).execute().use { it.isSuccessful }
    }
}
