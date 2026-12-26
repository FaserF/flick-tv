// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.state

import de.faserf.cinemaproto.api.AiExplanation
import de.faserf.cinemaproto.api.AiInterviewTurn
import de.faserf.cinemaproto.api.AiMatchItem
import de.faserf.cinemaproto.api.AiRecommendationItem
import de.faserf.cinemaproto.api.AiSearchHealth
import de.faserf.cinemaproto.api.EmbyJellyfinBridgeStatus
import de.faserf.cinemaproto.api.FaserfPluginsApi
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.StreamHubPlaybackEvent
import de.faserf.cinemaproto.api.StreamHubStatus
import de.faserf.cinemaproto.api.SuggestarrFeedItem
import de.faserf.cinemaproto.api.YoutubePluginStatus
import de.faserf.cinemaproto.requests.DuplicateGuardEvaluation
import de.faserf.cinemaproto.requests.EmbyJellyfinDuplicateScore
import de.faserf.cinemaproto.requests.SeerrDuplicateGuard
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.requests.SeerrRequestPayload
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Aggregated availability snapshot across FaserF companion server plugins. */
data class FaserfPluginCapabilities(
    val youtubePlugin: YoutubePluginStatus? = null,
    val aiSearch: AiSearchHealth? = null,
    val streamHub: StreamHubStatus? = null,
    val embyBridge: EmbyJellyfinBridgeStatus? = null,
    val issueReporter: Boolean = false,
) {
    val hasAiSearch: Boolean get() = aiSearch?.healthy == true
    val hasStreamHub: Boolean get() = streamHub?.healthy == true
    val hasYoutubePlugin: Boolean get() = youtubePlugin?.enabled == true
    val hasEmbyBridge: Boolean get() = embyBridge?.healthy == true
    val hasIssueReporter: Boolean get() = issueReporter
}

/** Resolved trailer stream returned by `youtube-jellyfin` `/api/youtubePlugin/trailers/{itemId}`. */
data class NativeTrailerStream(
    val streamUrl: String,
    val title: String? = null,
)

/**
 * Clean facade bridging `FaserfPluginsApi` (`youtube-jellyfin`, `jellyfin-streamhub`,
 * `emby-jellyfin` Seerr duplicate guard, and `jellyfin-plugin-issue-reporter`) into Cinema screens.
 */
object CinemaPluginsBridge {
    private const val TAG = "CinemaPluginsBridge"

    suspend fun probeAll(api: FaserfPluginsApi): FaserfPluginCapabilities = FaserfPluginCapabilities(
        youtubePlugin = safeCall("youtubePlugin") { api.getYoutubePluginStatus() },
        aiSearch = safeCall("aiSearch") { api.getAiSearchHealth() },
        streamHub = safeCall("streamHub") { api.getStreamHubStatus() },
        embyBridge = safeCall("embyBridge") { api.getEmbyJellyfinStatus() },
        issueReporter = safeCall("issueReporter") { api.getIssueReporterStatus() } != null,
    )

    suspend fun fetchAiRecommendations(api: FaserfPluginsApi, query: String, limit: Int = 12): List<AiRecommendationItem> =
        safeCall("aiRecs") { api.getAiRecommendations(query, limit = limit) }.orEmpty()

    suspend fun submitAiInterview(
        api: FaserfPluginsApi,
        sessionId: String? = null,
        answer: String? = null,
        mood: String? = null,
    ): AiInterviewTurn? = safeCall("aiInterview") { api.submitAiInterview(sessionId, answer, mood) }

    suspend fun explainAiRecommendation(api: FaserfPluginsApi, itemId: String, query: String? = null): AiExplanation? =
        safeCall("aiExplain") { api.explainAiRecommendation(itemId, query) }

    suspend fun fetchAiMatches(api: FaserfPluginsApi, itemId: String, limit: Int = 10): List<AiMatchItem> =
        safeCall("aiMatches") { api.getAiMatches(itemId, limit) }.orEmpty()

    suspend fun fetchSuggestarrFeed(api: FaserfPluginsApi, limit: Int = 20): List<SuggestarrFeedItem> =
        safeCall("suggestarr") { api.getSuggestarrFeed(limit = limit) }.orEmpty()

    suspend fun fetchStreamHubPlaybackEvents(api: FaserfPluginsApi, sinceSeq: Long = 0L): List<StreamHubPlaybackEvent> =
        safeCall("streamHubEvents") { api.getStreamHubPlaybackEvents(sinceSeq) }.orEmpty()

    /** Sends a redacted 1-tap playback failure report to `IssueReporter` with playback context. */
    suspend fun reportPlaybackFailure(
        api: FaserfPluginsApi,
        itemId: String,
        title: String,
        positionMs: Long,
        streamMode: String,
        errorMessage: String,
    ): Boolean = safeCall("reportPlaybackFailure") {
        val posSec = (positionMs / 1000L).coerceAtLeast(0L)
        val details = "title=$title | mode=$streamMode | pos=${posSec}s | error=$errorMessage"
        api.reportIssue(itemId = itemId, category = "playback_failure", message = details, source = "smarthome-launcher")
        true
    } ?: false

    /** Prefers `youtube-jellyfin` native trailer streams, falling back cleanly to [fallbackUrl]. */
    suspend fun resolveBestTrailer(
        client: MediaServerApiClient,
        itemId: String,
        fallbackUrl: String? = null,
    ): NativeTrailerStream? {
        fetchNativeTrailerStream(client, itemId)?.let { return it }
        val clean = fallbackUrl?.trim().orEmpty()
        return if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
            NativeTrailerStream(streamUrl = clean, title = "Trailer")
        } else {
            null
        }
    }

    /**
     * Queries `youtube-jellyfin` (`/api/youtubePlugin/trailers/{itemId}`) for a natively playable
     * trailer stream URL before falling back to the external Video Hub bridge.
     */
    suspend fun fetchNativeTrailerStream(
        client: MediaServerApiClient,
        itemId: String,
    ): NativeTrailerStream? = safeCall("youtubeTrailers") {
        val raw = client.transport.getString("/api/youtubePlugin/trailers/$itemId").trim()
        parseNativeTrailerResponse(raw, client.transport.currentBaseUrl)
    }

    internal fun parseNativeTrailerResponse(raw: String, baseUrl: String): NativeTrailerStream? {
        if (raw.isBlank()) return null
        val obj = when {
            raw.startsWith("[") -> JSONArray(raw).optJSONObject(0)
            raw.startsWith("{") -> {
                val root = JSONObject(raw)
                val nested = root.optJSONArray("trailers") ?: root.optJSONArray("items") ?: root.optJSONArray("Items")
                nested?.optJSONObject(0) ?: root
            }
            else -> null
        } ?: return null
        val candidate = obj.optString("streamUrl").ifBlank { obj.optString("url") }
            .ifBlank { obj.optString("StreamUrl") }
            .ifBlank { obj.optString("Url") }
            .trim()
        if (candidate.isBlank()) return null
        val resolved = if (candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) {
            candidate
        } else {
            "${baseUrl.trimEnd('/')}/${candidate.trimStart('/')}"
        }
        val title = obj.optString("title").ifBlank { obj.optString("name") }.ifBlank { null }
        return NativeTrailerStream(streamUrl = resolved, title = title)
    }

    /** Builds a `faserf-app://music?query=<title>+soundtrack` cross-link URI. */
    fun buildSoundtrackDeepLink(title: String): String {
        val clean = title.trim().ifBlank { "soundtrack" }
        val encoded = URLEncoder.encode("$clean soundtrack", Charsets.UTF_8.name())
        return "faserf-app://music?query=$encoded"
    }

    /** Scores a Seerr candidate via `emby-jellyfin` scoring endpoint. */
    suspend fun scoreSeerrDuplicate(
        api: FaserfPluginsApi,
        mediaType: SeerrMediaType,
        tmdbId: Int,
        tvdbId: Int? = null,
        imdbId: String? = null,
        is4k: Boolean = false,
    ): EmbyJellyfinDuplicateScore? = safeCall("embyDupGuard") {
        api.asSeerrDuplicateScorer().scoreCandidate(mediaType, tmdbId, tvdbId, imdbId, is4k)
    }

    /** Evaluates `SeerrDuplicateGuard` combining `emby-jellyfin` scoring and local library items. */
    suspend fun evaluateSeerrDuplicate(
        api: FaserfPluginsApi?,
        payload: SeerrRequestPayload,
        libraryItems: List<MediaItem> = emptyList(),
        tvdbId: Int? = null,
        imdbId: String? = null,
    ): DuplicateGuardEvaluation {
        val guard = SeerrDuplicateGuard(
            scorer = api?.let { plugins ->
                de.faserf.cinemaproto.requests.EmbyJellyfinScorer { mt, tmdb, tvdb, imdb, is4k ->
                    scoreSeerrDuplicate(plugins, mt, tmdb, tvdb, imdb, is4k)
                }
            },
        )
        return guard.evaluate(payload = payload, libraryItems = libraryItems, tvdbId = tvdbId, imdbId = imdbId)
    }

    private suspend fun <T> safeCall(op: String, block: suspend () -> T): T? = try {
        block()
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.d(TAG, "$op unavailable: ${ex.message}")
        null
    }
}
