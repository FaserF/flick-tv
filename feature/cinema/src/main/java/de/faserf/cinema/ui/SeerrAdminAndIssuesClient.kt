// SPDX-License-Identifier: MIT
package de.faserf.cinema.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SeerrPendingRequest(
    val id: Int,
    val mediaType: String,
    val tmdbId: Int,
    val title: String,
    val is4k: Boolean,
    val status: Int,
    val requestedBy: String,
)

data class SeerrIssueSummary(
    val id: Int,
    val issueType: Int,
    val status: Int,
    val mediaTitle: String,
    val message: String,
)

/**
 * Full Seerr (Jellyseerr / Overseerr / Seerr) admin, granular request, and issue tracker API client.
 * Complements `SeerrClient` from `cinema-protocol-core` to deliver 100% PWA feature parity natively.
 */
class SeerrAdminAndIssuesClient(
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun isConfigured(): Boolean =
        baseUrlProvider().trim().startsWith("http") && apiKeyProvider().trim().isNotEmpty()

    suspend fun fetchRequests(filter: String = "pending", take: Int = 25): Result<List<SeerrPendingRequest>> =
        withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Seerr not configured"))
            runCatching {
                val req = Request.Builder()
                    .url("${baseUrl()}/api/v1/request?take=$take&skip=0&filter=$filter")
                    .header("X-Api-Key", apiKeyProvider().trim())
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "Seerr requests HTTP ${resp.code}" }
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use emptyList()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val media = o.optJSONObject("media")
                            val user = o.optJSONObject("requestedBy")
                            add(
                                SeerrPendingRequest(
                                    id = o.optInt("id"),
                                    mediaType = o.optString("type", media?.optString("mediaType").orEmpty()),
                                    tmdbId = media?.optInt("tmdbId") ?: 0,
                                    title = media?.optString("title").orEmpty().ifBlank { "#${media?.optInt("tmdbId") ?: o.optInt("id")}" },
                                    is4k = o.optBoolean("is4k", false),
                                    status = o.optInt("status"),
                                    requestedBy = user?.optString("displayName").orEmpty(),
                                ),
                            )
                        }
                    }
                }
            }
        }

    suspend fun decideRequest(requestId: Int, approve: Boolean): Result<Unit> =
        postEmpty("/api/v1/request/$requestId/${if (approve) "approve" else "decline"}")

    suspend fun retryRequest(requestId: Int): Result<Unit> =
        postEmpty("/api/v1/request/$requestId/retry")

    suspend fun deleteRequest(requestId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Seerr not configured"))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}/api/v1/request/$requestId")
                .header("X-Api-Key", apiKeyProvider().trim())
                .delete()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Seerr delete HTTP ${resp.code}" }
            }
        }
    }

    suspend fun submitGranularRequest(
        mediaType: String,
        tmdbId: Int,
        is4k: Boolean = false,
        seasons: List<Int> = emptyList(),
        serverId: Int? = null,
        profileId: Int? = null,
        rootFolder: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Seerr not configured"))
        runCatching {
            val payload = JSONObject()
                .put("mediaType", mediaType)
                .put("mediaId", tmdbId)
                .put("is4k", is4k)
            if (seasons.isNotEmpty()) payload.put("seasons", org.json.JSONArray(seasons))
            if (serverId != null) payload.put("serverId", serverId)
            if (profileId != null) payload.put("profileId", profileId)
            if (!rootFolder.isNullOrBlank()) payload.put("rootFolder", rootFolder)
            val req = Request.Builder()
                .url("${baseUrl()}/api/v1/request")
                .header("X-Api-Key", apiKeyProvider().trim())
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Seerr request HTTP ${resp.code}" }
            }
        }
    }

    suspend fun fetchIssues(take: Int = 20): Result<List<SeerrIssueSummary>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Seerr not configured"))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}/api/v1/issue?take=$take&skip=0&filter=open")
                .header("X-Api-Key", apiKeyProvider().trim())
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Seerr issues HTTP ${resp.code}" }
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val comments = o.optJSONArray("comments")
                        val firstMsg = comments?.optJSONObject(0)?.optString("message").orEmpty()
                        add(
                            SeerrIssueSummary(
                                id = o.optInt("id"),
                                issueType = o.optInt("issueType"),
                                status = o.optInt("status"),
                                mediaTitle = o.optJSONObject("media")?.optString("title").orEmpty(),
                                message = firstMsg,
                            ),
                        )
                    }
                }
            }
        }
    }

    suspend fun createIssue(mediaId: Int, issueType: Int, message: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Seerr not configured"))
        runCatching {
            val payload = JSONObject()
                .put("issueType", issueType)
                .put("message", message)
                .put("mediaId", mediaId)
            val req = Request.Builder()
                .url("${baseUrl()}/api/v1/issue")
                .header("X-Api-Key", apiKeyProvider().trim())
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Seerr issue HTTP ${resp.code}" }
            }
        }
    }

    suspend fun resolveIssue(issueId: Int): Result<Unit> = postEmpty("/api/v1/issue/$issueId/resolved")

    private suspend fun postEmpty(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Seerr not configured"))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}$path")
                .header("X-Api-Key", apiKeyProvider().trim())
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Seerr POST $path HTTP ${resp.code}" }
            }
        }
    }

    private fun baseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
