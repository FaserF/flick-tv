// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class EnhancedSection(
    val id: String,
    val title: String,
    val items: List<MediaItem>,
)

data class MediaSegmentMarker(
    val type: String, // Intro | Outro | Recap | Preview | Commercial
    val startMs: Long,
    val endMs: Long,
)

data class SyncPlayGroupInfo(
    val groupId: String,
    val groupName: String,
    val state: String,
    val participants: List<String>,
)

data class ElsewhereProvider(
    val name: String,
    val logoUrl: String = "",
    val kind: String = "flatrate", // flatrate | rent | buy
)

data class EnhancedCapabilities(
    val homeScreenSections: Boolean = false,
    val jellyfinEnhanced: Boolean = false,
    val aiSearch: Boolean = false,
    val streamHub: Boolean = false,
    val issueReporter: Boolean = false,
    val mediaSegments: Boolean = false,
)

/**
 * Native client for Jellyfin Enhanced & companion server plugins:
 * - `HomeScreenSections` (`/HomeScreen/Sections`)
 * - `JellyfinEnhanced` (`/JellyfinEnhanced/public-config`, Random pick, Watchlist, Upcoming)
 * - `AiSearch` (`/AiSearch/Search` with standard `/Search/Hints` fallback)
 * - `MediaSegments` / IntroSkipper / AniSkip
 * - `StreamHub` on-demand resolution for unfulfilled titles
 * - `IssueReporter`
 * - `SyncPlay` (`List`, `New`, `Join`, `Leave`)
 */
class JellyfinEnhancedClient(
    private val serverProvider: () -> MediaServerConfig?,
    private val http: OkHttpClient = CinemaHttpClients.base,
) {
    private fun authRequest(url: String, server: MediaServerConfig): Request.Builder =
        Request.Builder().url(url).apply {
            server.token?.takeIf { it.isNotBlank() }?.let { header("X-Emby-Token", it) }
            header("Authorization", "MediaBrowser Client=\"SmartHome Cinema\", Device=\"Android\", DeviceId=\"${server.deviceId}\", Version=\"8.10.0\"")
        }

    suspend fun detectCapabilities(): EnhancedCapabilities = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext EnhancedCapabilities()
        val base = srv.primaryBaseUrl.trimEnd('/')
        EnhancedCapabilities(
            homeScreenSections = probeOk("$base/HomeScreen/Sections", srv),
            jellyfinEnhanced = probeOk("$base/JellyfinEnhanced/public-config", srv),
            aiSearch = probeOk("$base/AiSearch/status", srv) || probeOk("$base/AiSearch/ClientScript", srv),
            streamHub = probeOk("$base/StreamHub/status", srv) || probeOk("$base/StreamHub/config", srv),
            issueReporter = probeOk("$base/IssueReporter/status", srv),
            mediaSegments = true,
        )
    }

    suspend fun fetchHomeScreenSections(maxSections: Int = 8): List<EnhancedSection> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext emptyList()
        val base = srv.primaryBaseUrl.trimEnd('/')
        val uid = srv.userId.orEmpty()
        if (uid.isBlank()) return@withContext emptyList()
        runCatching {
            val req = authRequest("$base/HomeScreen/Sections?UserId=$uid", srv).get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val raw = resp.body?.string().orEmpty()
                val root = if (raw.trimStart().startsWith("[")) JSONArray(raw)
                else JSONObject(raw).optJSONArray("Sections") ?: JSONArray()
                buildList {
                    for (i in 0 until minOf(root.length(), maxSections)) {
                        val sec = root.optJSONObject(i) ?: continue
                        val sid = sec.optString("Section").ifBlank { sec.optString("Id") }
                        val title = sec.optString("DisplayText").ifBlank { sec.optString("Title").ifBlank { sid } }
                        val arr = sec.optJSONArray("Results") ?: sec.optJSONArray("Items") ?: continue
                        val parsed = parseMediaItems(arr, srv, base)
                        if (parsed.isNotEmpty()) add(EnhancedSection(id = sid, title = title, items = parsed))
                    }
                }
            }
        }.onFailure { if (it is CancellationException) throw it; FaserfLogger.d(TAG, "HomeScreenSections unavailable: ${it.message}") }
            .getOrDefault(emptyList())
    }

    suspend fun fetchRandomItem(
        includeTypes: List<String> = listOf("Movie", "Series"),
        unplayedOnly: Boolean = false,
    ): MediaItem? = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext null
        val uid = srv.userId.orEmpty().ifBlank { return@withContext null }
        val base = srv.primaryBaseUrl.trimEnd('/')
        val typesParam = includeTypes.joinToString(",")
        val filterParam = if (unplayedOnly) "&Filters=IsUnplayed" else ""
        val url = "$base/Users/$uid/Items?IncludeItemTypes=$typesParam&Recursive=true&SortBy=Random&Limit=1&Fields=Overview,Genres,CommunityRating,CriticRating,MediaSources,ProductionYear,PremiereDate,ProviderIds$filterParam"
        runCatching {
            http.newCall(authRequest(url, srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: return@use null
                parseMediaItems(arr, srv, base).firstOrNull()
            }
        }.onFailure { if (it is CancellationException) throw it; FaserfLogger.w(TAG, "Random pick failed", it) }.getOrNull()
    }

    suspend fun fetchWatchlist(limit: Int = 30): List<MediaItem> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext emptyList()
        val uid = srv.userId.orEmpty().ifBlank { return@withContext emptyList() }
        val base = srv.primaryBaseUrl.trimEnd('/')
        val url = "$base/Users/$uid/Items?IncludeItemTypes=Movie,Series&Recursive=true&Filters=IsFavoriteOrLikes&Limit=$limit&Fields=Overview,Genres,CommunityRating,CriticRating,ProductionYear,PremiereDate,ProviderIds"
        runCatching {
            http.newCall(authRequest(url, srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: return@use emptyList()
                parseMediaItems(arr, srv, base)
            }
        }.onFailure { if (it is CancellationException) throw it; FaserfLogger.d(TAG, "Watchlist fetch failed: ${it.message}") }
            .getOrDefault(emptyList())
    }

    suspend fun fetchUpcomingEpisodes(limit: Int = 24): List<MediaItem> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext emptyList()
        val uid = srv.userId.orEmpty().ifBlank { return@withContext emptyList() }
        val base = srv.primaryBaseUrl.trimEnd('/')
        val url = "$base/Shows/Upcoming?UserId=$uid&Limit=$limit&Fields=Overview,SeriesName,ParentIndexNumber,IndexNumber,CommunityRating,CriticRating,ProductionYear,PremiereDate,ProviderIds"
        runCatching {
            http.newCall(authRequest(url, srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: return@use emptyList()
                parseMediaItems(arr, srv, base)
            }
        }.onFailure { if (it is CancellationException) throw it; FaserfLogger.d(TAG, "Upcoming fetch failed: ${it.message}") }
            .getOrDefault(emptyList())
    }

    suspend fun aiSearch(query: String, limit: Int = 24): List<MediaItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext emptyList()
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext emptyList()
        val uid = srv.userId.orEmpty().ifBlank { return@withContext emptyList() }
        val base = srv.primaryBaseUrl.trimEnd('/')
        val enc = URLEncoder.encode(q, "UTF-8")
        val aiUrl = "$base/AiSearch/Search?query=$enc&userId=$uid&limit=$limit"
        val aiHits = runCatching {
            http.newCall(authRequest(aiUrl, srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val raw = resp.body?.string().orEmpty()
                val arr = if (raw.trimStart().startsWith("[")) JSONArray(raw)
                else JSONObject(raw).optJSONArray("Items") ?: JSONObject(raw).optJSONArray("results") ?: JSONArray()
                parseMediaItems(arr, srv, base)
            }
        }.getOrDefault(emptyList())
        if (aiHits.isNotEmpty()) return@withContext aiHits
        val stdUrl = "$base/Users/$uid/Items?SearchTerm=$enc&Recursive=true&IncludeItemTypes=Movie,Series,Episode,BoxSet&Limit=$limit&Fields=Overview,Genres,CommunityRating,CriticRating,ProductionYear,PremiereDate,ProviderIds"
        runCatching {
            http.newCall(authRequest(stdUrl, srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseMediaItems(JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: JSONArray(), srv, base)
            }
        }.onFailure { if (it is CancellationException) throw it; FaserfLogger.d(TAG, "Standard search fallback failed: ${it.message}") }
            .getOrDefault(emptyList())
    }

    suspend fun fetchMediaSegments(itemId: String): List<MediaSegmentMarker> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext emptyList()
        val base = srv.primaryBaseUrl.trimEnd('/')
        val modern = runCatching {
            http.newCall(authRequest("$base/MediaSegments/$itemId", srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: return@use emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            MediaSegmentMarker(
                                type = o.optString("Type", "Intro"),
                                startMs = o.optLong("StartTicks", 0L) / 10_000L,
                                endMs = o.optLong("EndTicks", 0L) / 10_000L,
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
        if (modern.isNotEmpty()) return@withContext modern
        runCatching {
            http.newCall(authRequest("$base/Episode/$itemId/IntroTimestamps", srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val o = JSONObject(resp.body?.string().orEmpty())
                val startS = o.optDouble("IntroStart", -1.0)
                val endS = o.optDouble("IntroEnd", -1.0)
                if (startS >= 0.0 && endS > startS) {
                    listOf(MediaSegmentMarker("Intro", (startS * 1000).toLong(), (endS * 1000).toLong()))
                } else emptyList()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun resolveStreamHubUrl(tmdbId: Int, mediaType: String, title: String = ""): String? = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext null
        val base = srv.primaryBaseUrl.trimEnd('/')
        val q = URLEncoder.encode(title, "UTF-8")
        runCatching {
            http.newCall(authRequest("$base/StreamHub/resolve?tmdbId=$tmdbId&type=$mediaType&title=$q", srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val o = JSONObject(resp.body?.string().orEmpty())
                o.optString("streamUrl").ifBlank { o.optString("url") }.takeIf { it.startsWith("http") }
            }
        }.getOrNull()
    }

    suspend fun reportIssue(itemId: String, category: String, message: String): Result<Unit> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext Result.failure(IllegalStateException("Jellyfin not connected"))
        val base = srv.primaryBaseUrl.trimEnd('/')
        runCatching {
            val body = JSONObject()
                .put("itemId", itemId)
                .put("category", category)
                .put("message", message)
                .toString()
                .toRequestBody(JSON_MEDIA)
            http.newCall(authRequest("$base/IssueReporter/Report", srv).post(body).build()).execute().use { resp ->
                check(resp.isSuccessful) { "IssueReporter HTTP ${resp.code}" }
            }
        }
    }

    suspend fun listSyncPlayGroups(): List<SyncPlayGroupInfo> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext emptyList()
        val base = srv.primaryBaseUrl.trimEnd('/')
        runCatching {
            http.newCall(authRequest("$base/SyncPlay/List", srv).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val parts = o.optJSONArray("Participants") ?: JSONArray()
                        add(
                            SyncPlayGroupInfo(
                                groupId = o.optString("GroupId"),
                                groupName = o.optString("GroupName", "Watch Party"),
                                state = o.optString("State", "Idle"),
                                participants = (0 until parts.length()).mapNotNull { parts.optString(it).ifBlank { null } },
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun createSyncPlayGroup(name: String): Result<String> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext Result.failure(IllegalStateException("Not connected"))
        val base = srv.primaryBaseUrl.trimEnd('/')
        runCatching {
            val body = JSONObject().put("GroupName", name).toString().toRequestBody(JSON_MEDIA)
            http.newCall(authRequest("$base/SyncPlay/New", srv).post(body).build()).execute().use { resp ->
                check(resp.isSuccessful) { "SyncPlay HTTP ${resp.code}" }
                name
            }
        }
    }

    suspend fun joinSyncPlayGroup(groupId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val srv = serverProvider()?.takeIf { it.isAuthenticated } ?: return@withContext Result.failure(IllegalStateException("Not connected"))
        val base = srv.primaryBaseUrl.trimEnd('/')
        runCatching {
            val body = JSONObject().put("GroupId", groupId).toString().toRequestBody(JSON_MEDIA)
            http.newCall(authRequest("$base/SyncPlay/Join", srv).post(body).build()).execute().use { resp ->
                check(resp.isSuccessful) { "SyncPlay Join HTTP ${resp.code}" }
            }
        }
    }

    private fun probeOk(url: String, srv: MediaServerConfig): Boolean = runCatching {
        http.newCall(authRequest(url, srv).get().build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun parseMediaItems(arr: JSONArray, srv: MediaServerConfig, base: String): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        val tokenQs = srv.token?.takeIf { it.isNotBlank() }?.let { "?api_key=$it" }.orEmpty()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("Id").ifBlank { o.optString("ItemId") }
            if (id.isBlank()) continue
            val name = o.optString("Name")
            if (name.isBlank()) continue
            val genres = o.optJSONArray("Genres")?.let { g -> (0 until g.length()).mapNotNull { g.optString(it).ifBlank { null } } }.orEmpty()
            val runtimeTicks = o.optLong("RunTimeTicks", 0L)
            val ud = o.optJSONObject("UserData")
            val posTicks = ud?.optLong("PlaybackPositionTicks", 0L) ?: 0L
            out.add(
                MediaItem(
                    id = id,
                    serverId = srv.id,
                    serverKind = srv.kind,
                    name = name,
                    type = o.optString("Type", "Movie"),
                    overview = o.optString("Overview").takeIf { it.isNotBlank() },
                    productionYear = de.faserf.cinema.ui.resolveDisplayYear(
                        o.optInt("ProductionYear", 0).takeIf { it in 1900..2100 },
                        o.optString("PremiereDate").takeIf { it.isNotBlank() },
                    ),
                    seriesName = o.optString("SeriesName").takeIf { it.isNotBlank() },
                    parentIndexNumber = o.optInt("ParentIndexNumber", -1).takeIf { it >= 0 },
                    indexNumber = o.optInt("IndexNumber", -1).takeIf { it >= 0 },
                    runTimeMs = if (runtimeTicks > 0L) runtimeTicks / 10_000L else null,
                    playbackPositionMs = posTicks / 10_000L,
                    played = ud?.optBoolean("Played", false) ?: false,
                    playedPercentage = ud?.optDouble("PlayedPercentage", Double.NaN)?.takeIf { !it.isNaN() },
                    isFavorite = ud?.optBoolean("IsFavorite", false) ?: false,
                    communityRating = o.optDouble("CommunityRating", Double.NaN).takeIf { !it.isNaN() && it > 0.0 },
                    criticRating = o.optDouble("CriticRating", Double.NaN).takeIf { !it.isNaN() && it > 0.0 },
                    genres = genres,
                    primaryImageUrl = "$base/Items/$id/Images/Primary$tokenQs",
                    backdropImageUrl = "$base/Items/$id/Images/Backdrop$tokenQs",
                ),
            )
        }
        return out
    }

    companion object {
        private const val TAG = "JellyfinEnhanced"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
