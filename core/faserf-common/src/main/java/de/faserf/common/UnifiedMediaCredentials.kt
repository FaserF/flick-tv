// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Bidirectional zero-duplicate credential synchronizer bridging `EcosystemConfigStore`
 * and Media Hub `/api/v1/ecosystem/bootstrap`.
 *
 * When a user pairs Media Hub once (QR SSO or URL+token), missing Jellyfin, Seerr, and YouTube
 * endpoints/credentials are automatically hydrated into `EcosystemConfigStore` so
 * Cinema, Seerr, Video, and Music work immediately with zero manual duplication.
 */
object UnifiedMediaCredentials {
    private const val TAG = "UnifiedMediaCredentials"
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val defaultHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    data class SyncResult(
        val updated: Boolean,
        val jellyfinHydrated: Boolean = false,
        val seerrHydrated: Boolean = false,
        val youtubeHydrated: Boolean = false,
        val message: String = "",
    )

    /**
     * Pure JSON merger used by unit tests. Never overwrites non-blank local values
     * unless [overwriteExisting] is `true`.
     */
    fun applyBootstrapJson(
        current: FaserfRuntimeConfig,
        bootstrap: JSONObject,
        overwriteExisting: Boolean = false,
    ): FaserfRuntimeConfig {
        val jf = bootstrap.optJSONObject("jellyfin")
        val sr = bootstrap.optJSONObject("seerr")
        val yt = bootstrap.optJSONObject("youtube")
        val jfUrl = jf?.optString("base_url").orEmpty().trim().trimEnd('/')
        val jfKey = jf?.optString("api_key").orEmpty().trim()
        val seerrUrl = sr?.optString("base_url").orEmpty().trim().trimEnd('/')
        val seerrKey = sr?.optString("api_key").orEmpty().trim()
        val ytJson = extractYoutubeAuthJson(yt)

        val nextJfUrl = when {
            jfUrl.isBlank() -> current.jellyfinUrl
            overwriteExisting || current.jellyfinUrl.isBlank() -> jfUrl
            else -> current.jellyfinUrl
        }
        val nextJfKey = when {
            jfKey.isBlank() -> current.jellyfinApiKey
            overwriteExisting || current.jellyfinApiKey.isBlank() -> jfKey
            else -> current.jellyfinApiKey
        }
        val nextSeerrUrl = when {
            seerrUrl.isBlank() -> current.seerrUrl
            overwriteExisting || current.seerrUrl.isBlank() -> seerrUrl
            else -> current.seerrUrl
        }
        val nextSeerrKey = when {
            seerrKey.isBlank() -> current.seerrApiKey
            overwriteExisting || current.seerrApiKey.isBlank() -> seerrKey
            else -> current.seerrApiKey
        }
        val nextYoutubeOAuth = when {
            ytJson.isBlank() -> current.youtubeOAuthJson
            overwriteExisting || current.youtubeOAuthJson.isBlank() -> ytJson
            else -> current.youtubeOAuthJson
        }

        return current.copy(
            jellyfinUrl = nextJfUrl,
            jellyfinApiKey = nextJfKey,
            seerrUrl = nextSeerrUrl,
            seerrApiKey = nextSeerrKey,
            youtubeOAuthJson = nextYoutubeOAuth,
        )
    }

    private fun extractYoutubeAuthJson(yt: JSONObject?): String {
        if (yt == null) return ""
        val accessToken = yt.optString("access_token").trim()
        val refreshToken = yt.optString("refresh_token").trim()
        if (accessToken.isBlank() && refreshToken.isBlank()) return ""
        return JSONObject().apply {
            put("access_token", accessToken)
            put("refresh_token", refreshToken)
            put("expires_at", yt.optLong("expires_at", 0L))
            put("account_name", yt.optString("account_name", ""))
            put("account_email", yt.optString("account_email", ""))
            put("client_id", yt.optString("client_id", ""))
            put("updated_at", yt.optLong("updated_at", 0L))
        }.toString()
    }

    /**
     * Pulls server-side Jellyfin/Seerr/YouTube configuration from Media Hub when missing locally.
     * Strictly scoped to the configured `mediaHubUrl` origin.
     */
    suspend fun syncFromMediaHub(
        configStore: EcosystemConfigStore,
        overwriteExisting: Boolean = false,
        httpClient: OkHttpClient = defaultHttp,
    ): SyncResult = withContext(Dispatchers.IO) {
        val cur = configStore.current
        val hubBase = cur.mediaHubUrl.trim().trimEnd('/')
        val token = cur.mediaHubToken.trim()
        if (hubBase.isBlank() || token.isBlank()) {
            return@withContext SyncResult(updated = false, message = "Media Hub not configured")
        }
        val needJf = overwriteExisting || cur.jellyfinUrl.isBlank() || cur.jellyfinApiKey.isBlank()
        val needSeerr = overwriteExisting || cur.seerrUrl.isBlank() || cur.seerrApiKey.isBlank()
        val needYoutube = overwriteExisting || cur.youtubeOAuthJson.isBlank()
        if (!needJf && !needSeerr && !needYoutube) {
            return@withContext SyncResult(updated = false, message = "Already synchronized")
        }
        val req = Request.Builder()
            .url("$hubBase/api/v1/ecosystem/bootstrap?include_secrets=true")
            .header("Authorization", "Bearer $token")
            .build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext SyncResult(
                        updated = false,
                        message = "Hub bootstrap HTTP ${resp.code}",
                    )
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val merged = applyBootstrapJson(cur, json, overwriteExisting = overwriteExisting)
                val changed = merged != cur
                if (changed) {
                    configStore.update { merged }
                }
                SyncResult(
                    updated = changed,
                    jellyfinHydrated = merged.jellyfinUrl.isNotBlank() && merged.jellyfinUrl != cur.jellyfinUrl ||
                        merged.jellyfinApiKey.isNotBlank() && merged.jellyfinApiKey != cur.jellyfinApiKey,
                    seerrHydrated = merged.seerrUrl.isNotBlank() && merged.seerrUrl != cur.seerrUrl ||
                        merged.seerrApiKey.isNotBlank() && merged.seerrApiKey != cur.seerrApiKey,
                    youtubeHydrated = merged.youtubeOAuthJson.isNotBlank() && merged.youtubeOAuthJson != cur.youtubeOAuthJson,
                    message = if (changed) "Credentials synced from Media Hub" else "No new credentials",
                )
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Unified media credential sync failed: ${err.message}", err)
        }.getOrElse { err ->
            SyncResult(updated = false, message = err.message ?: "Sync failed")
        }
    }

    /** Pushes the local YouTube OAuth JSON payload to Media Hub for cross-device sync. */
    suspend fun pushYouTubeAuthToMediaHub(
        configStore: EcosystemConfigStore,
        authJson: String,
        httpClient: OkHttpClient = defaultHttp,
    ): Boolean = withContext(Dispatchers.IO) {
        val cur = configStore.current
        val hubBase = cur.mediaHubUrl.trim().trimEnd('/')
        val token = cur.mediaHubToken.trim()
        if (hubBase.isBlank() || token.isBlank() || authJson.isBlank()) return@withContext false
        val req = buildYouTubeAuthPushRequest(hubBase, token, authJson)
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "YouTube auth push HTTP ${resp.code}")
                    return@withContext false
                }
                true
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "YouTube auth push failed: ${err.message}", err)
        }.getOrDefault(false)
    }

    /** Deletes synced YouTube OAuth credentials from Media Hub. */
    suspend fun deleteYouTubeAuthFromMediaHub(
        configStore: EcosystemConfigStore,
        httpClient: OkHttpClient = defaultHttp,
    ): Boolean = withContext(Dispatchers.IO) {
        val cur = configStore.current
        val hubBase = cur.mediaHubUrl.trim().trimEnd('/')
        val token = cur.mediaHubToken.trim()
        if (hubBase.isBlank() || token.isBlank()) return@withContext false
        val req = buildYouTubeAuthDeleteRequest(hubBase, token)
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "YouTube auth delete HTTP ${resp.code}")
                    return@withContext false
                }
                true
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "YouTube auth delete failed: ${err.message}", err)
        }.getOrDefault(false)
    }

    internal fun buildYouTubeAuthPushRequest(hubBase: String, bearerToken: String, authJson: String): Request =
        Request.Builder()
            .url("${hubBase.trimEnd('/')}/api/v1/video/auth/sync")
            .header("Authorization", "Bearer $bearerToken")
            .post(authJson.toRequestBody(jsonMediaType))
            .build()

    internal fun buildYouTubeAuthDeleteRequest(hubBase: String, bearerToken: String): Request =
        Request.Builder()
            .url("${hubBase.trimEnd('/')}/api/v1/video/auth/sync")
            .header("Authorization", "Bearer $bearerToken")
            .delete()
            .build()
}
