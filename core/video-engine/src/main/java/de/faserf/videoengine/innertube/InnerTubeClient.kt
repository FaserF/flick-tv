// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.common.FaserfLogger
import de.faserf.videobridge.innertube.InnerTubeSessionState
import de.faserf.videobridge.innertube.YouTubeClientProfiles
import de.faserf.videobridge.manifest.StoryboardSpriteParser
import de.faserf.videoengine.VideoChapter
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

/**
 * Pure-Kotlin InnerTube v1 HTTP client supporting 24-profile rotation, OAuth-aware
 * routing (`TVHTML5` when Bearer token is present), `visitorData` + `poToken`,
 * `JsChallengeSolver` deciphering, and watch-time pingbacks.
 */
class InnerTubeClient(
    private val configStore: RuntimeExtractorConfigStore = RuntimeExtractorConfigStore(),
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val accessTokenProvider: () -> String = { "" },
    private val hl: String = "en",
    private val gl: String = "US",
    private val sessionState: InnerTubeSessionState = InnerTubeSessionState(gl = gl, hl = hl),
    private val challengeSolver: JsChallengeSolver? = null,
    private val poTokenProvider: WebPoTokenProvider? = null,
    private val poTokenMinter: PoTokenMinter? = poTokenProvider?.minter,
    private val trackingPingClient: TrackingPingClient = TrackingPingClient(
        httpClient = httpClient,
        accessTokenProvider = accessTokenProvider,
    ),
    private val playerJsUrlProvider: suspend () -> String = { "" },
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun browse(
        browseId: String = "FEwhat_to_watch",
        continuation: String = "",
        profileId: String = "",
        anonymousOverride: Boolean = false,
    ): Pair<List<VideoFeedCard>, String> {
        val profile = resolveProfile(resolvePreferredProfileId(profileId, anonymousOverride))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            if (continuation.isNotBlank()) put("continuation", continuation) else put("browseId", browseId)
        }
        val json = post("browse", payload, profile, anonymousOverride) ?: return emptyList<VideoFeedCard>() to ""
        return InnerTubeParsers.parseFeedResponse(json)
    }

    /** Fetches the YouTube Shorts browse feed (`FEshorts`) with a `#shorts` search seed fallback. */
    suspend fun browseShortsFeed(
        continuation: String = "",
        anonymousOverride: Boolean = false,
    ): Pair<List<VideoFeedCard>, String> {
        val (cards, next) = browse("FEshorts", continuation = continuation, anonymousOverride = anonymousOverride)
        if (cards.isNotEmpty() || continuation.isNotBlank()) return cards to next
        return search("#shorts", anonymousOverride = anonymousOverride)
    }

    /** Fetches YouTube's `reel/reel_watch_sequence` queue for seamless vertical swiping. */
    suspend fun reelWatchSequence(
        sequenceParams: String = "",
        continuation: String = "",
        anonymousOverride: Boolean = false,
    ): Pair<List<VideoFeedCard>, String> {
        val profile = resolveProfile(if (anonymousOverride) "WEB" else resolvePreferredProfileId("", false))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            if (sequenceParams.isNotBlank()) put("sequenceParams", sequenceParams)
            if (continuation.isNotBlank()) put("continuation", continuation)
        }
        val json = post("reel/reel_watch_sequence", payload, profile, anonymousOverride)
            ?: return browseShortsFeed(continuation, anonymousOverride)
        val parsed = InnerTubeParsers.parseReelWatchSequence(json)
        return if (parsed.first.isNotEmpty()) parsed else browseShortsFeed(continuation, anonymousOverride)
    }

    /** Resolves a single YouTube Short via `reel/reel_item_watch` with fallback to [player]. */
    suspend fun reelItemWatch(
        videoId: String,
        params: String = "",
        anonymousOverride: Boolean = false,
    ): VideoPlaybackBundle? {
        val profile = resolveProfile(if (anonymousOverride) "ANDROID_VR" else resolvePreferredProfileId("ANDROID_VR", false))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            put(
                "playerRequest",
                JSONObject().apply {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                },
            )
            if (params.isNotBlank()) put("params", params)
        }
        val json = post("reel/reel_item_watch", payload, profile, anonymousOverride)
        val playerObj = json?.optJSONObject("playerResponse") ?: json
        if (playerObj != null) {
            val parsed = InnerTubeParsers.parsePlayerResponse(playerObj, clientProfile = profile.id)
            if (parsed != null && (parsed.videoStreams.any { it.url.isNotBlank() } || parsed.hlsManifestUrl.isNotBlank())) {
                return solveBundleChallenges(parsed)
            }
        }
        return player(videoId, anonymousOverride = anonymousOverride)
    }

    suspend fun search(
        query: String,
        continuation: String = "",
        profileId: String = "",
        anonymousOverride: Boolean = false,
    ): Pair<List<VideoFeedCard>, String> {
        val profile = resolveProfile(resolvePreferredProfileId(profileId, anonymousOverride))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            if (continuation.isNotBlank()) put("continuation", continuation) else put("query", query)
        }
        val json = post("search", payload, profile, anonymousOverride) ?: return emptyList<VideoFeedCard>() to ""
        return InnerTubeParsers.parseFeedResponse(json)
    }

    suspend fun player(
        videoId: String,
        profileOrder: List<String> = emptyList(),
        anonymousOverride: Boolean = false,
    ): VideoPlaybackBundle? {
        val hasToken = !anonymousOverride && accessTokenProvider().isNotBlank()
        val effectiveOrder = profileOrder.ifEmpty {
            YouTubeClientProfiles.playbackFallbackOrder(authenticated = hasToken).map { it.id }
        }
        val poBundle = poTokenMinter?.getPoToken(videoId) ?: poTokenProvider?.getPoToken(videoId)
        val poToken = poBundle?.poToken?.ifBlank { sessionState.current().poToken.orEmpty() }
            ?: sessionState.current().poToken.orEmpty()
        val mintedSts = poBundle?.signatureTimestamp ?: poTokenMinter?.currentSignatureTimestamp()
        for (profileId in effectiveOrder) {
            val profile = resolveProfile(profileId)
            val effectiveSts = mintedSts ?: profile.signatureTimestamp
            val payload = JSONObject().apply {
                put("context", buildContextJson(profile, poBundle?.visitorData.orEmpty()))
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put(
                    "playbackContext",
                    JSONObject().put(
                        "contentPlaybackContext",
                        JSONObject().put("signatureTimestamp", effectiveSts),
                    ),
                )
                if (poToken.isNotBlank()) {
                    put("serviceIntegrityDimensions", JSONObject().put("poToken", poToken))
                }
            }
            val json = post("player", payload, profile, anonymousOverride) ?: continue
            val status = json.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
            if (status.isNotEmpty() && !status.equals("OK", ignoreCase = true)) {
                FaserfLogger.d(TAG, "Profile ${profile.id} returned playabilityStatus=$status for $videoId")
                continue
            }
            val parsed = InnerTubeParsers.parsePlayerResponse(json, clientProfile = profile.id) ?: continue
            val solved = solveBundleChallenges(parsed)
            if (solved.videoStreams.any { it.url.isNotBlank() } || solved.hlsManifestUrl.isNotBlank()) {
                return enrichWithNextMetadata(solved, profile)
            }
        }
        return null
    }

    suspend fun next(videoId: String, profileId: String = ""): JSONObject? {
        val profile = resolveProfile(resolvePreferredProfileId(profileId))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            put("videoId", videoId)
        }
        return post("next", payload, profile)
    }

    suspend fun fetchComments(
        continuation: String,
        profileId: String = "",
    ): Pair<List<VideoComment>, String> {
        if (continuation.isBlank()) return emptyList<VideoComment>() to ""
        val profile = resolveProfile(resolvePreferredProfileId(profileId))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            put("continuation", continuation)
        }
        val json = post("next", payload, profile) ?: return emptyList<VideoComment>() to ""
        return InnerTubeParsers.parseCommentsResponse(json)
    }

    suspend fun getLiveChat(
        continuation: String,
        profileId: String = "",
    ): Pair<List<VideoLiveChatMessage>, String> {
        if (continuation.isBlank()) return emptyList<VideoLiveChatMessage>() to ""
        val profile = resolveProfile(resolvePreferredProfileId(profileId))
        val payload = JSONObject().apply {
            put("context", buildContextJson(profile))
            put("continuation", continuation)
        }
        val json = post("live_chat/get_live_chat", payload, profile)
            ?: return emptyList<VideoLiveChatMessage>() to ""
        return InnerTubeParsers.parseLiveChatResponse(json)
    }

    /** Sends an optional watch-time playback pingback via [TrackingPingClient] for history sync. */
    suspend fun reportWatchTime(
        videoId: String,
        playbackTrackingUrl: String,
        positionSec: Long,
        totalDurationSec: Long = 0L,
        cpn: String = TrackingPingClient.newCpn(),
        incognito: Boolean = false,
    ): Boolean = trackingPingClient.reportWatchTime(
        videoId = videoId,
        playbackTrackingUrl = playbackTrackingUrl,
        positionSec = positionSec,
        totalDurationSec = totalDurationSec,
        cpn = cpn,
        incognito = incognito,
    )

    internal fun resolvePreferredProfileId(requestedProfileId: String, anonymousOverride: Boolean = false): String {
        val trimmed = requestedProfileId.trim()
        if (trimmed.isNotEmpty()) return trimmed
        if (!anonymousOverride && accessTokenProvider().isNotBlank()) {
            return configStore.current().highestPriorityOAuthProfile()?.id ?: "TVHTML5"
        }
        return "WEB"
    }

    private suspend fun solveBundleChallenges(bundle: VideoPlaybackBundle): VideoPlaybackBundle {
        val solver = challengeSolver ?: return bundle
        val needsSolving = bundle.videoStreams.any { it.url.isBlank() && it.signatureCipher.isNotBlank() || it.url.contains("n=") } ||
            bundle.audioTracks.any { it.url.isBlank() && it.signatureCipher.isNotBlank() || it.url.contains("n=") }
        if (!needsSolving) return bundle
        val jsUrl = runCatching { playerJsUrlProvider() }.getOrDefault("")
        val solvedVideos = bundle.videoStreams.mapNotNull { stream ->
            if (stream.isHls) return@mapNotNull stream
            val url = solver.solveFormatUrl(stream.url, stream.signatureCipher.ifBlank { null }, jsUrl)
                ?: return@mapNotNull if (stream.url.isNotBlank()) stream else null
            stream.copy(url = url, signatureCipher = "")
        }
        val solvedAudio = bundle.audioTracks.mapNotNull { track ->
            val url = solver.solveFormatUrl(track.url, track.signatureCipher.ifBlank { null }, jsUrl)
                ?: return@mapNotNull if (track.url.isNotBlank()) track else null
            track.copy(url = url, signatureCipher = "")
        }
        val updated = bundle.copy(videoStreams = solvedVideos, audioTracks = solvedAudio)
        return InnerTubeParsers.attachSelectedTracksAndDash(updated)
    }

    private suspend fun enrichWithNextMetadata(
        bundle: VideoPlaybackBundle,
        profile: InnerTubeClientProfile,
    ): VideoPlaybackBundle {
        val nextProfile = if (accessTokenProvider().isNotBlank() && profile.supportsOAuth) profile.id else ""
        val nextJson = next(bundle.videoId, nextProfile) ?: return bundle
        val durationMs = (bundle.durationSec * 1_000L).takeIf { it > 0L }
        val chapters = InnerTubeParsers.parseChaptersFromNext(nextJson, videoDurationMs = durationMs)
            .ifEmpty { bundle.chapters }
            .ifEmpty {
                StoryboardSpriteParser.parseDescriptionChapters(bundle.description, durationMs)
                    .map { ch -> VideoChapter(ch.title, ch.startMs, ch.thumbnailUrl.orEmpty()) }
            }
        val heatmap = bundle.heatmap ?: InnerTubeParsers.parseHeatmap(
            nextJson,
            videoDurationMs = durationMs ?: 0L,
        )
        val (related, _) = InnerTubeParsers.parseFeedResponse(nextJson)
        val (commentsToken, liveChatToken) = InnerTubeParsers.parseNextContinuations(nextJson)
        return bundle.copy(
            chapters = chapters,
            heatmap = heatmap,
            relatedVideos = related.filterNot { it.id == bundle.videoId }.take(24),
            commentsContinuation = commentsToken,
            liveChatContinuation = liveChatToken,
        )
    }

    private fun buildContextJson(profile: InnerTubeClientProfile, visitorOverride: String = ""): JSONObject {
        val visitor = visitorOverride.ifBlank {
            poTokenMinter?.currentVisitorData().orEmpty()
                .ifBlank { poTokenProvider?.currentVisitorData().orEmpty() }
                .ifBlank { sessionState.current().visitorData.orEmpty() }
        }
        return profile.toContextJson(hl, gl, visitorData = visitor)
    }

    private fun resolveProfile(profileId: String): InnerTubeClientProfile {
        val cfg = configStore.current()
        return cfg.profileById(profileId) ?: cfg.profiles.first()
    }

    private suspend fun post(
        endpoint: String,
        payload: JSONObject,
        profile: InnerTubeClientProfile,
        anonymousOverride: Boolean = false,
    ): JSONObject? = withContext(Dispatchers.IO) {
        val baseUrl = configStore.current().innertubeBaseUrl.trimEnd('/')
        val url = "$baseUrl/$endpoint?prettyPrint=false"
        val visitor = poTokenMinter?.currentVisitorData().orEmpty()
            .ifBlank { poTokenProvider?.currentVisitorData().orEmpty() }
            .ifBlank { sessionState.current().visitorData.orEmpty() }
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("X-YouTube-Client-Name", profile.clientHeaderId)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .header("Origin", profile.origin)
            .header("Referer", profile.referer)
            .post(payload.toString().toRequestBody(jsonMediaType))
        if (profile.userAgent.isNotBlank()) reqBuilder.header("User-Agent", profile.userAgent)
        if (visitor.isNotBlank()) reqBuilder.header("X-Goog-Visitor-Id", visitor)
        val token = if (anonymousOverride) "" else accessTokenProvider().trim()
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
                if (raw.isBlank()) return@withContext null
                val json = JSONObject(raw)
                val returnedVisitor = json.optJSONObject("responseContext")?.optString("visitorData").orEmpty()
                if (returnedVisitor.isNotBlank()) {
                    sessionState.updateVisitorData(returnedVisitor)
                    poTokenMinter?.recordVisitorData(returnedVisitor)
                    poTokenProvider?.recordVisitorData(returnedVisitor)
                }
                json
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "InnerTube $endpoint (${profile.id}) error: ${err.message}", err)
        }.getOrNull()
    }

    companion object {
        private const val TAG = "InnerTubeClient"
        val DEFAULT_PLAYER_PROFILE_ORDER: List<String> =
            listOf("ANDROID_VR", "TVHTML5_SIMPLY", "TV_EMBED", "WEB_EMBED", "VISIONOS", "IOS", "WEB")
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        }
    }
}
