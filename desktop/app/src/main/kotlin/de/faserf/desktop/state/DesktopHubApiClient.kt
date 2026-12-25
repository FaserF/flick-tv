// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path

/**
 * Unified async HTTP client + disk offline cache powering all 14 Jarvis Mini-Apps on Windows Desktop.
 */
class DesktopHubApiClient(
    private val http: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val cacheDir: Path = DesktopCache.dataDirectory().resolve("hub-cache"),
) {
    suspend fun getJson(path: String): JSONObject = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank()) return@withContext readCache(path) ?: JSONObject().put("ok", false).put("offline", true)
        val req = Request.Builder().url("$base$path").get().applyAuth().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use readCache(path) ?: JSONObject().put("ok", false).put("status", resp.code)
                }
                val json = if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
                writeCache(path, json)
                json
            }
        }.getOrElse { err ->
            DesktopLog.d(TAG) { "GET $path failed: ${err.message}" }
            readCache(path) ?: JSONObject().put("ok", false).put("offline", true).put("error", err.message)
        }
    }

    suspend fun postJson(path: String, body: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "Hub URL not configured")
        val req = Request.Builder()
            .url("$base$path")
            .post(body.toString().toRequestBody(JSON_MT))
            .applyAuth()
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (raw.isNotBlank()) runCatching { JSONObject(raw) }.getOrDefault(JSONObject().put("ok", resp.isSuccessful))
                else JSONObject().put("ok", resp.isSuccessful)
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "Request failed")
        }
    }

    suspend fun putJson(path: String, body: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "Hub URL not configured")
        val req = Request.Builder()
            .url("$base$path")
            .put(body.toString().toRequestBody(JSON_MT))
            .applyAuth()
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (raw.isNotBlank()) runCatching { JSONObject(raw) }.getOrDefault(JSONObject().put("ok", resp.isSuccessful))
                else JSONObject().put("ok", resp.isSuccessful)
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "Request failed")
        }
    }

    suspend fun patchJson(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "Hub URL not configured")
        val req = Request.Builder()
            .url("$base$path")
            .patch(body.toString().toRequestBody(JSON_MT))
            .applyAuth()
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (raw.isNotBlank()) runCatching { JSONObject(raw) }.getOrDefault(JSONObject().put("ok", resp.isSuccessful))
                else JSONObject().put("ok", resp.isSuccessful)
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "Request failed")
        }
    }

    suspend fun deleteJson(path: String): JSONObject = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "Hub URL not configured")
        val req = Request.Builder().url("$base$path").delete().applyAuth().build()
        runCatching {
            http.newCall(req).execute().use { resp -> JSONObject().put("ok", resp.isSuccessful) }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "Delete failed")
        }
    }

    private fun Request.Builder.applyAuth(): Request.Builder {
        val tok = tokenProvider().trim()
        if (tok.isNotBlank()) addHeader("Authorization", "Bearer $tok")
        return this
    }

    private fun cacheFile(path: String): Path {
        val safe = path.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)
        return cacheDir.resolve("$safe.json")
    }

    private fun writeCache(path: String, data: JSONObject) {
        runCatching {
            DesktopCache.createPrivateDirectories(cacheDir)
            Files.writeString(cacheFile(path), data.toString())
        }
    }

    private fun readCache(path: String): JSONObject? = runCatching {
        val f = cacheFile(path)
        if (Files.isRegularFile(f)) JSONObject(Files.readString(f)).put("_from_cache", true) else null
    }.getOrNull()

    companion object {
        private const val TAG = "DesktopHubApiClient"
        private val JSON_MT = "application/json".toMediaType()
    }
}
