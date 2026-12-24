// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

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

/** Universal Music Pro & Bitwarden-style sync API client for Windows Desktop. */
class DesktopMusicProApi(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun url(baseUrl: String, path: String): String =
        "${baseUrl.trimEnd('/')}$path"

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun requestBuilder(fullUrl: String, token: String): Request.Builder {
        val b = Request.Builder().url(fullUrl)
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    suspend fun fetchSyncRevision(baseUrl: String, token: String = ""): Long = withContext(Dispatchers.IO) {
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/sync/revision"), token).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optLong("revision", 0L)
        }
    }

    suspend fun fetchSyncSnapshot(baseUrl: String, token: String = ""): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/sync/snapshot"), token).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
        }
    }

    suspend fun pushOutboxBatch(baseUrl: String, ops: JSONArray, token: String = ""): List<String> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("ops", ops).toString().toRequestBody(jsonMedia)
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/sync/outbox"), token).post(body).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val obj = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
            val out = mutableListOf<String>()
            obj.optJSONArray("accepted")?.let { arr -> for (i in 0 until arr.length()) out += arr.optString(i) }
            obj.optJSONArray("skipped_duplicates")?.let { arr -> for (i in 0 until arr.length()) out += arr.optString(i) }
            out
        }
    }

    suspend fun searchLyrics(baseUrl: String, query: String, token: String = ""): JSONArray = withContext(Dispatchers.IO) {
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/lyrics/search?q=${enc(query)}"), token).build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext JSONArray()
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("results") ?: JSONArray()
        }
    }

    suspend fun setLyricsOffset(baseUrl: String, trackId: String, offsetMs: Int, token: String = ""): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("track_id", trackId).put("offset_ms", offsetMs).toString().toRequestBody(jsonMedia)
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/lyrics/offset"), token).post(body).build()).execute().use { it.isSuccessful }
    }

    suspend fun fetchStats(baseUrl: String, rangeKey: String = "30d", token: String = ""): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/stats?range_key=${enc(rangeKey)}"), token).build()).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext JSONObject()
            JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
        }
    }

    suspend fun setSleepTimer(baseUrl: String, mode: String, minutes: Int = 0, token: String = ""): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("mode", mode).put("minutes", minutes).toString().toRequestBody(jsonMedia)
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/sleep-timer"), token).post(body).build()).execute().use { it.isSuccessful }
    }

    suspend fun setContentFilter(baseUrl: String, pureMusicMode: Boolean, filteredWords: List<String>, token: String = ""): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("pure_music_mode", pureMusicMode)
            .put("filtered_words", JSONArray(filteredWords))
            .toString()
            .toRequestBody(jsonMedia)
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/content-filter"), token).post(body).build()).execute().use { it.isSuccessful }
    }

    suspend fun exportM3u(baseUrl: String, name: String, tracks: JSONArray, token: String = ""): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name).put("tracks", tracks).toString().toRequestBody(jsonMedia)
        http.newCall(requestBuilder(url(baseUrl, "/api/v1/playlists/m3u/export"), token).post(body).build()).execute().use { resp ->
            if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
        }
    }
}
