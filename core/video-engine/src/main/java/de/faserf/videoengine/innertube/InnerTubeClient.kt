// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.common.FaserfLogger
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.config.InnerTubeClientProfile
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Pure-Kotlin InnerTube v1 HTTP client supporting profile rotation and optional Bearer OAuth. */
class InnerTubeClient(
    private val configStore: RuntimeExtractorConfigStore = RuntimeExtractorConfigStore(),
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val accessTokenProvider: () -> String = { "" },
    private val hl: String = "en",
    private val gl: String = "US",
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun browse(
        browseId: String = "FEwhat_to_watch",
        continuation: String = "",
        profileId: String = "WEB",
    ): Pair<List<VideoFeedCard>, String> {
        val profile = resolveProfile(profileId)
        val payload = JSONObject().apply {
            put("context", profile.toContextJson(hl, gl))
            if (continuation.isNotBlank()) {
                put("continuation", continuation)
            } else {
                put("browseId", browseId)
            }
        }
        val json = post("browse", payload, profile) ?: return emptyList<VideoFeedCard>() to ""
        return InnerTubeParsers.parseFeedResponse(json)
    }

    suspend fun search(
        query: String,
        continuation: String = "",
        profileId: String = "WEB",
    ): Pair<List<VideoFeedCard>, String> {
        val profile = resolveProfile(profileId)
        val payload = JSONObject().apply {
            put("context", profile.toContextJson(hl, gl))
            if (continuation.isNotBlank()) {
                put("continuation", continuation)
            } else {
                put("query", query)
            }
        }
        val json = post("search", payload, profile) ?: return emptyList<VideoFeedCard>() to ""
        return InnerTubeParsers.parseFeedResponse(json)
    }

    suspend fun player(
        videoId: String,
        profileOrder: List<String> = DEFAULT_PLAYER_PROFILE_ORDER,
    ): VideoPlaybackBundle? {
        for (profileId in profileOrder) {
            val profile = resolveProfile(profileId)
            val payload = JSONObject().apply {
                put("context", profile.toContextJson(hl, gl))
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            val json = post("player", payload, profile) ?: continue
            val status = json.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
            if (status.isNotEmpty() && !status.equals("OK", ignoreCase = true)) {
                FaserfLogger.d(TAG, "Profile ${profile.id} returned playabilityStatus=$status for $videoId")
                continue
            }
            val parsed = InnerTubeParsers.parsePlayerResponse(json, clientProfile = profile.id)
            if (parsed != null && (parsed.videoStreams.isNotEmpty() || parsed.hlsManifestUrl.isNotBlank())) {
                return enrichWithNextMetadata(parsed, profile)
            }
        }
        return null
    }

    suspend fun next(videoId: String, profileId: String = "WEB"): JSONObject? {
        val profile = resolveProfile(profileId)
        val payload = JSONObject().apply {
            put("context", profile.toContextJson(hl, gl))
            put("videoId", videoId)
        }
        return post("next", payload, profile)
    }

    suspend fun fetchComments(
        continuation: String,
        profileId: String = "WEB",
    ): Pair<List<VideoComment>, String> {
        if (continuation.isBlank()) return emptyList<VideoComment>() to ""
        val profile = resolveProfile(profileId)
        val payload = JSONObject().apply {
            put("context", profile.toContextJson(hl, gl))
            put("continuation", continuation)
        }
        val json = post("next", payload, profile) ?: return emptyList<VideoComment>() to ""
        return InnerTubeParsers.parseCommentsResponse(json)
    }

    suspend fun getLiveChat(
        continuation: String,
        profileId: String = "WEB",
    ): Pair<List<VideoLiveChatMessage>, String> {
        if (continuation.isBlank()) return emptyList<VideoLiveChatMessage>() to ""
        val profile = resolveProfile(profileId)
        val payload = JSONObject().apply {
            put("context", profile.toContextJson(hl, gl))
            put("continuation", continuation)
        }
        val json = post("live_chat/get_live_chat", payload, profile)
            ?: return emptyList<VideoLiveChatMessage>() to ""
        return InnerTubeParsers.parseLiveChatResponse(json)
    }

    private suspend fun enrichWithNextMetadata(
        bundle: VideoPlaybackBundle,
        profile: InnerTubeClientProfile,
    ): VideoPlaybackBundle {
        val nextJson = next(bundle.videoId, profile.id.takeIf { it == "WEB" } ?: "WEB") ?: return bundle
        val chapters = InnerTubeParsers.parseChaptersFromNext(nextJson)
        val (related, _) = InnerTubeParsers.parseFeedResponse(nextJson)
        val (commentsToken, liveChatToken) = InnerTubeParsers.parseNextContinuations(nextJson)
        return bundle.copy(
            chapters = chapters.ifEmpty { bundle.chapters },
            relatedVideos = related.filterNot { it.id == bundle.videoId }.take(24),
            commentsContinuation = commentsToken,
            liveChatContinuation = liveChatToken,
        )
    }

    private fun resolveProfile(profileId: String): InnerTubeClientProfile {
        val cfg = configStore.current()
        return cfg.profileById(profileId) ?: cfg.profiles.first()
    }

    private suspend fun post(
        endpoint: String,
        payload: JSONObject,
        profile: InnerTubeClientProfile,
    ): JSONObject? = withContext(Dispatchers.IO) {
        val baseUrl = configStore.current().innertubeBaseUrl.trimEnd('/')
        val url = "$baseUrl/$endpoint?prettyPrint=false"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("X-YouTube-Client-Name", profile.clientHeaderId)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .post(payload.toString().toRequestBody(jsonMediaType))
        if (profile.userAgent.isNotBlank()) {
            reqBuilder.header("User-Agent", profile.userAgent)
        }
        val token = accessTokenProvider().trim()
        if (token.isNotBlank() && profile.supportsOAuth) {
            reqBuilder.header("Authorization", "Bearer $token")
        }
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "InnerTube $endpoint (${profile.id}) HTTP ${resp.code}")
                    return@withContext null
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) null else JSONObject(raw)
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "InnerTube $endpoint (${profile.id}) error: ${err.message}", err)
        }.getOrNull()
    }

    companion object {
        private const val TAG = "InnerTubeClient"
        val DEFAULT_PLAYER_PROFILE_ORDER: List<String> = listOf("ANDROID_VR", "IOS", "TVHTML5", "WEB_REMIX", "WEB")
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
