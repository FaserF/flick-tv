// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ExtensionSchemaField(
    val key: String,
    val label: String,
    val type: String, // string | boolean | number | select | secret
    val defaultValue: String = "",
    val options: List<String> = emptyList(),
)

data class InstalledExtensionInfo(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val pendingUpdateVersion: String? = null,
    val repoUrl: String = "",
    val settings: Map<String, String> = emptyMap(),
    val schema: List<ExtensionSchemaField> = emptyList(),
)

data class AvailableExtensionInfo(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val repoUrl: String,
)

data class ExtensionRepoInfo(
    val url: String,
    val name: String,
    val count: Int,
)

data class CuratedRepoPreset(
    val id: String,
    val label: String,
    val description: String,
    val url: String,
)

data class ExtensionsStoreSnapshot(
    val installed: List<InstalledExtensionInfo> = emptyList(),
    val available: List<AvailableExtensionInfo> = emptyList(),
    val repos: List<ExtensionRepoInfo> = emptyList(),
    val error: String = "",
)

/**
 * Full REST client for Media Hub `/api/v1/extensions*`:
 * - Browse installed & available QuickJS audio/source/UI extensions
 * - Add/remove community `index.json` repos (with curated 1-click presets)
 * - Install from repo ID or direct `.zip` URL, uninstall, enable/disable
 * - Dynamic manifest `schema` settings editor + update checks & Update All
 */
class MusicExtensionsStoreClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private fun req(path: String): Request.Builder {
        val base = baseUrlProvider().trim().trimEnd('/')
        return Request.Builder().url("$base$path").apply {
            val tok = tokenProvider().trim()
            if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        }
    }

    suspend fun fetchStoreSnapshot(): ExtensionsStoreSnapshot = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim()
        if (base.isBlank()) {
            return@withContext ExtensionsStoreSnapshot(error = "Configure Media Hub URL in Settings first.")
        }
        runCatching {
            http.newCall(req("/api/v1/extensions").get().build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val hint = if (resp.code in 401..403) "Sign in as Owner/Admin in Media Hub to manage plugins." else "HTTP ${resp.code}"
                    return@withContext ExtensionsStoreSnapshot(error = hint)
                }
                parseSnapshot(JSONObject(resp.body?.string().orEmpty()))
            }
        }.onFailure { FaserfLogger.w(TAG, "fetchStoreSnapshot failed", it) }
            .getOrElse { ExtensionsStoreSnapshot(error = it.message ?: "Failed loading plugins") }
    }

    suspend fun addRepository(repoUrl: String): Result<Unit> = postJson("/api/v1/extensions/repos", JSONObject().put("url", repoUrl.trim()))

    suspend fun removeRepository(repoUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val enc = URLEncoder.encode(repoUrl.trim(), "UTF-8")
            http.newCall(req("/api/v1/extensions/repos?url=$enc").delete().build()).execute().use { resp ->
                check(resp.isSuccessful) { "Remove repo HTTP ${resp.code}" }
            }
        }
    }

    suspend fun installById(extId: String): Result<Unit> =
        postJson("/api/v1/extensions/install", JSONObject().put("id", extId).put("approve_escalations", true))

    suspend fun installByZipUrl(zipUrl: String): Result<Unit> =
        postJson("/api/v1/extensions/install", JSONObject().put("url", zipUrl.trim()).put("approve_escalations", true))

    suspend fun toggleEnabled(extId: String, enabled: Boolean): Result<Unit> =
        postJson("/api/v1/extensions/$extId/toggle?enabled=$enabled", JSONObject())

    suspend fun uninstall(extId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(req("/api/v1/extensions/$extId").delete().build()).execute().use { resp ->
                check(resp.isSuccessful) { "Uninstall HTTP ${resp.code}" }
            }
        }
    }

    suspend fun checkUpdates(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(req("/api/v1/extensions/check-updates").post("{}".toRequestBody(JSON_MEDIA)).build()).execute().use { resp ->
                check(resp.isSuccessful) { "Update check HTTP ${resp.code}" }
                JSONObject(resp.body?.string().orEmpty()).optInt("updates_available", 0)
            }
        }
    }

    suspend fun updateAll(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(req("/api/v1/extensions/update-all").post("{}".toRequestBody(JSON_MEDIA)).build()).execute().use { resp ->
                check(resp.isSuccessful) { "Update all HTTP ${resp.code}" }
                JSONObject(resp.body?.string().orEmpty()).optJSONArray("updated")?.length() ?: 0
            }
        }
    }

    suspend fun saveSettings(extId: String, settings: Map<String, String>): Result<Unit> =
        postJson("/api/v1/extensions/$extId/settings", JSONObject().put("settings", JSONObject(settings)))

    private suspend fun postJson(path: String, body: JSONObject): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(req(path).post(body.toString().toRequestBody(JSON_MEDIA)).build()).execute().use { resp ->
                check(resp.isSuccessful) { "HTTP ${resp.code}" }
            }
        }
    }

    companion object {
        private const val TAG = "MusicExtStoreClient"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        val CURATED_REPOS: List<CuratedRepoPreset> = listOf(
            CuratedRepoPreset(
                id = "scadify-soundcloud",
                label = "SoundCloud Resolver",
                description = "Search, stream & download from SoundCloud",
                url = "https://github.com/TScadden/scadify-soundcloud",
            ),
            CuratedRepoPreset(
                id = "lossless-flac",
                label = "Lossless FLAC Source",
                description = "Hi-Res FLAC audio & download resolver",
                url = "https://gitlab.com/solidsnakeater/lossless-flac-myspoti",
            ),
            CuratedRepoPreset(
                id = "ytm-source",
                label = "YouTube Music Source",
                description = "YTM search, radio mixes & playback",
                url = "https://gitlab.com/solidsnakeater/youtubemusic-myspoti",
            ),
            CuratedRepoPreset(
                id = "solid-source",
                label = "Solid Multi-Source",
                description = "Multi-provider fallback audio resolver",
                url = "https://gitlab.com/solidsnakeater/solid-source-myspoti",
            ),
            CuratedRepoPreset(
                id = "melzo",
                label = "Melzo Audio Extension",
                description = "Community audio source & metadata",
                url = "https://github.com/prakha194/Melzo-Extension",
            ),
            CuratedRepoPreset(
                id = "fresh-home",
                label = "Fresh Home Shelves",
                description = "Dynamic Home recommendations & glass shelves",
                url = "https://github.com/VanshBhardwaj24/orpheon-fresh-home",
            ),
        )

        internal fun parseSnapshot(root: JSONObject): ExtensionsStoreSnapshot {
            val installedArr = root.optJSONArray("extensions") ?: JSONArray()
            val installed = buildList {
                for (i in 0 until installedArr.length()) {
                    val o = installedArr.optJSONObject(i) ?: continue
                    val settingsObj = o.optJSONObject("settings") ?: JSONObject()
                    val settingsMap = buildMap {
                        val keys = settingsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            if (!k.startsWith("_")) put(k, settingsObj.optString(k))
                        }
                    }
                    val schemaArr = o.optJSONArray("schema") ?: JSONArray()
                    val schema = buildList {
                        for (j in 0 until schemaArr.length()) {
                            val s = schemaArr.optJSONObject(j) ?: continue
                            val key = s.optString("key").ifBlank { s.optString("name") }
                            if (key.isBlank()) continue
                            val opts = s.optJSONArray("options")?.let { arr ->
                                (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
                            }.orEmpty()
                            add(
                                ExtensionSchemaField(
                                    key = key,
                                    label = s.optString("label", key),
                                    type = s.optString("type", "string").lowercase(),
                                    defaultValue = s.optString("default"),
                                    options = opts,
                                ),
                            )
                        }
                    }
                    add(
                        InstalledExtensionInfo(
                            id = o.optString("id"),
                            name = o.optString("name", o.optString("id")),
                            version = o.optString("version", "1.0.0"),
                            author = o.optString("author", "Community"),
                            description = o.optString("description"),
                            enabled = o.optBoolean("enabled", true),
                            pendingUpdateVersion = o.optJSONObject("pending_update")?.optString("version")?.takeIf { it.isNotBlank() },
                            repoUrl = o.optString("repo_url"),
                            settings = settingsMap,
                            schema = schema,
                        ),
                    )
                }
            }
            val availArr = root.optJSONArray("available_extensions") ?: JSONArray()
            val available = buildList {
                for (i in 0 until availArr.length()) {
                    val o = availArr.optJSONObject(i) ?: continue
                    add(
                        AvailableExtensionInfo(
                            id = o.optString("id"),
                            name = o.optString("name", o.optString("id")),
                            version = o.optString("version", "1.0.0"),
                            author = o.optString("author", "Community"),
                            description = o.optString("description"),
                            repoUrl = o.optString("repo_url"),
                        ),
                    )
                }
            }
            val reposArr = root.optJSONArray("repos") ?: JSONArray()
            val repos = buildList {
                for (i in 0 until reposArr.length()) {
                    val o = reposArr.optJSONObject(i) ?: continue
                    val url = o.optString("url").ifBlank { o.optString("repo_url") }
                    if (url.isBlank()) continue
                    add(
                        ExtensionRepoInfo(
                            url = url,
                            name = o.optString("name", url),
                            count = o.optJSONArray("extensions")?.length() ?: 0,
                        ),
                    )
                }
            }
            return ExtensionsStoreSnapshot(installed = installed, available = available, repos = repos)
        }
    }
}
