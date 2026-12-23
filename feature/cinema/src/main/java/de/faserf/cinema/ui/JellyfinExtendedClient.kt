// SPDX-License-Identifier: MIT
package de.faserf.cinema.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class JellyfinLiveChannel(
    val id: String,
    val name: String,
    val number: String,
    val currentProgramTitle: String = "",
)

data class JellyfinCollectionSummary(
    val id: String,
    val name: String,
    val type: String,
    val childCount: Int = 0,
)

/**
 * Extended Jellyfin REST client for full official Jellyfin PWA parity:
 * Live TV channels + current EPG, Next Up, Collections/BoxSets, Playlists, Favorites, and SyncPlay rooms.
 */
class JellyfinExtendedClient(
    private val baseUrlProvider: () -> String,
    private val accessTokenProvider: () -> String,
    private val userIdProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun isConfigured(): Boolean =
        baseUrlProvider().trim().startsWith("http") &&
            accessTokenProvider().trim().isNotEmpty() &&
            userIdProvider().trim().isNotEmpty()

    suspend fun fetchLiveTvChannels(limit: Int = 40): Result<List<JellyfinLiveChannel>> = withContext(Dispatchers.IO) {
        getItems("/LiveTv/Channels?UserId=${userId()}&Limit=$limit&AddCurrentProgram=true").map { arr ->
            arr.map { o ->
                JellyfinLiveChannel(
                    id = o.optString("Id"),
                    name = o.optString("Name"),
                    number = o.optString("ChannelNumber"),
                    currentProgramTitle = o.optJSONObject("CurrentProgram")?.optString("Name").orEmpty(),
                )
            }
        }
    }

    suspend fun fetchNextUp(limit: Int = 20): Result<List<JellyfinCollectionSummary>> = withContext(Dispatchers.IO) {
        getItems("/Shows/NextUp?UserId=${userId()}&Limit=$limit").map { mapSummaries(it) }
    }

    suspend fun fetchCollections(limit: Int = 30): Result<List<JellyfinCollectionSummary>> = withContext(Dispatchers.IO) {
        getItems("/Items?UserId=${userId()}&Recursive=true&IncludeItemTypes=BoxSet&Limit=$limit").map { mapSummaries(it) }
    }

    suspend fun fetchPlaylists(limit: Int = 30): Result<List<JellyfinCollectionSummary>> = withContext(Dispatchers.IO) {
        getItems("/Items?UserId=${userId()}&Recursive=true&IncludeItemTypes=Playlist&Limit=$limit").map { mapSummaries(it) }
    }

    suspend fun fetchFavorites(limit: Int = 30): Result<List<JellyfinCollectionSummary>> = withContext(Dispatchers.IO) {
        getItems("/Items?UserId=${userId()}&Recursive=true&Filters=IsFavorite&Limit=$limit").map { mapSummaries(it) }
    }

    suspend fun fetchSyncPlayGroups(): Result<List<String>> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Jellyfin not configured"))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}/SyncPlay/List")
                .header("X-Emby-Token", accessTokenProvider().trim())
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Jellyfin SyncPlay HTTP ${resp.code}" }
                val arr = org.json.JSONArray(resp.body?.string().orEmpty())
                buildList {
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optString("GroupName").orEmpty()
                        if (name.isNotBlank()) add(name)
                    }
                }
            }
        }
    }

    private fun getItems(pathAndQuery: String): Result<List<JSONObject>> {
        if (!isConfigured()) return Result.failure(IllegalStateException("Jellyfin not configured"))
        return runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}$pathAndQuery")
                .header("X-Emby-Token", accessTokenProvider().trim())
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Jellyfin GET $pathAndQuery HTTP ${resp.code}" }
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: return@use emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let(this::add)
                    }
                }
            }
        }
    }

    private fun mapSummaries(items: List<JSONObject>): List<JellyfinCollectionSummary> = items.map { o ->
        JellyfinCollectionSummary(
            id = o.optString("Id"),
            name = o.optString("Name"),
            type = o.optString("Type"),
            childCount = o.optInt("ChildCount", 0),
        )
    }

    private fun baseUrl(): String = baseUrlProvider().trim().trimEnd('/')
    private fun userId(): String = userIdProvider().trim()

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
