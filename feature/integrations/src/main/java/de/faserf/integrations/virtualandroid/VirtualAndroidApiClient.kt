// SPDX-License-Identifier: MIT
package de.faserf.integrations.virtualandroid

import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Token-authenticated REST client for the Virtual Android PWA backend (`/api/v1/`).
 * Always uses Bearer auth (`ANDROID_PWA_API_TOKEN`) so background polling works independently
 * of interactive WebView OIDC cookies.
 */
class VirtualAndroidApiClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun baseUrl(): String = VirtualAndroidFilters.normalizeBaseUrl(baseUrlProvider())

    fun isConfigured(): Boolean = baseUrl().isNotEmpty() && tokenProvider().trim().isNotEmpty()

    fun hasUrl(): Boolean = baseUrl().isNotEmpty()

    suspend fun fetchStatus(): Result<VirtualAndroidStatus> = withContext(Dispatchers.IO) {
        executeJsonGet("/api/v1/status").mapCatching { root ->
            VirtualAndroidStatus(
                ok = root.optBoolean("ok", false),
                adbConnected = root.optBoolean("adb_connected", false),
                width = root.optInt("width", 1080),
                height = root.optInt("height", 2400),
                foregroundPackage = root.optString("foreground_package"),
                foregroundActivity = root.optString("foreground_activity"),
                foregroundLabel = root.optString("foreground_label"),
                awake = root.optBoolean("awake", true),
                notificationCount = root.optInt("notification_count", 0),
            )
        }
    }

    suspend fun fetchApps(): Result<List<VirtualAndroidApp>> = withContext(Dispatchers.IO) {
        executeJsonGet("/api/v1/apps").mapCatching { root ->
            val arr = root.optJSONArray("apps") ?: return@mapCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pkg = obj.optString("package").trim()
                    if (pkg.isEmpty()) continue
                    add(VirtualAndroidApp(pkg, obj.optString("label").ifBlank { pkg }))
                }
            }
        }
    }

    suspend fun launchApp(packageName: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val pkg = packageName.trim()
        if (!VirtualAndroidFilters.isValidPackage(pkg)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid package name"))
        }
        val body = JSONObject().put("package", pkg)
        executeJsonPost("/api/v1/launch", body).map { it.optBoolean("ok", false) }
    }

    suspend fun fetchNotifications(allowlist: Set<String>? = null): Result<List<VirtualAndroidNotification>> =
        withContext(Dispatchers.IO) {
            val query = if (allowlist != null && allowlist.isNotEmpty()) {
                val enc = URLEncoder.encode(allowlist.joinToString(","), Charsets.UTF_8.name())
                "?allowlist=$enc"
            } else {
                ""
            }
            executeJsonGet("/api/v1/notifications$query").mapCatching { root ->
                val arr = root.optJSONArray("notifications") ?: return@mapCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val key = o.optString("key").trim().trimEnd(':')
                        val pkg = o.optString("package").trim()
                        if (key.isEmpty() || pkg.isEmpty()) continue
                        add(
                            VirtualAndroidNotification(
                                key = key,
                                packageName = pkg,
                                appLabel = o.optString("app_label").ifBlank { pkg },
                                title = o.optString("title"),
                                text = o.optString("text"),
                                postTime = o.optLong("post_time", 0L),
                                ongoing = o.optBoolean("ongoing", false),
                                clearable = o.optBoolean("clearable", true),
                            ),
                        )
                    }
                }
            }
        }

    suspend fun dismissNotification(key: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val clean = key.trim().trimEnd(':')
        if (clean.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Empty notification key"))
        executeJsonPost("/api/v1/notifications/dismiss", JSONObject().put("key", clean))
            .map { it.optBoolean("ok", false) }
    }

    suspend fun sendAction(action: VirtualAndroidAction): Result<Boolean> = withContext(Dispatchers.IO) {
        executeJsonPost("/api/v1/action", JSONObject().put("action", action.wireName))
            .map { it.optBoolean("ok", false) }
    }

    suspend fun getClipboard(): Result<String> = withContext(Dispatchers.IO) {
        executeJsonGet("/api/v1/clipboard").map { it.optString("text") }
    }

    suspend fun setClipboard(text: String): Result<Boolean> = withContext(Dispatchers.IO) {
        executeJsonPost("/api/v1/clipboard", JSONObject().put("text", text.take(4000)))
            .map { it.optBoolean("ok", false) }
    }

    private fun executeJsonGet(path: String): Result<JSONObject> = runCatching {
        check(isConfigured()) { "Virtual Android URL or API token not configured" }
        val req = requestBuilder(path).get().build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            check(resp.isSuccessful) { "Virtual Android HTTP ${resp.code}" }
            JSONObject(raw.ifBlank { "{}" })
        }
    }

    private fun executeJsonPost(path: String, payload: JSONObject): Result<JSONObject> = runCatching {
        check(isConfigured()) { "Virtual Android URL or API token not configured" }
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = requestBuilder(path).post(body).build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            check(resp.isSuccessful) { "Virtual Android HTTP ${resp.code}" }
            JSONObject(raw.ifBlank { "{}" })
        }
    }

    private fun requestBuilder(path: String): Request.Builder {
        val token = tokenProvider().trim()
        return Request.Builder()
            .url("${baseUrl()}$path")
            .header("Authorization", "Bearer $token")
            .header("X-API-Token", token)
            .header("Accept", "application/json")
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val defaultClient: OkHttpClient by lazy {
            FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 10_000)
        }
    }
}
