// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.common.FaserfLogger
import de.faserf.videobridge.manifest.DashAudioStream
import de.faserf.videobridge.manifest.DashByteRange
import de.faserf.videobridge.manifest.DashCaptionTrack
import de.faserf.videobridge.manifest.DashColorInfo
import de.faserf.videobridge.manifest.DashManifestRequest
import de.faserf.videobridge.manifest.DashVideoStream
import de.faserf.videobridge.manifest.HeatmapPoint
import de.faserf.videobridge.manifest.MostReplayedHeatmap
import de.faserf.videobridge.manifest.StoryboardSpriteParser
import de.faserf.videobridge.manifest.VideoTrackSelectionPolicy
import de.faserf.videobridge.manifest.YouTubeDashMpdBuilder
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoChapter
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoStreamFormat
import de.faserf.videoengine.innertube.InnerTubeFormatParsers.bestThumbnailUrl
import de.faserf.videoengine.innertube.InnerTubeFormatParsers.deduplicateAudioTracks
import de.faserf.videoengine.innertube.InnerTubeFormatParsers.extractBadge
import de.faserf.videoengine.innertube.InnerTubeFormatParsers.parseCaptions
import de.faserf.videoengine.innertube.InnerTubeFormatParsers.parseFormatArray
import de.faserf.videoengine.innertube.InnerTubeFormatParsers.readText
import org.json.JSONArray
import org.json.JSONObject

/** Pure-Kotlin parsers for InnerTube v1 JSON payloads (`browse`, `search`, `player`, `next`, `live_chat`). */
object InnerTubeParsers {
    private const val TAG = "InnerTubeParsers"

    fun parseFeedResponse(json: JSONObject): Pair<List<VideoFeedCard>, String> {
        val cards = LinkedHashMap<String, VideoFeedCard>()
        var continuation = ""
        walk(json) { node ->
            when {
                node.has("videoRenderer") -> parseVideoRenderer(node.optJSONObject("videoRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                node.has("gridVideoRenderer") -> parseVideoRenderer(node.optJSONObject("gridVideoRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                node.has("compactVideoRenderer") -> parseVideoRenderer(node.optJSONObject("compactVideoRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                node.has("reelItemRenderer") -> parseReelItemRenderer(node.optJSONObject("reelItemRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                node.has("shortsLockupViewModel") -> parseShortsLockup(node.optJSONObject("shortsLockupViewModel"))?.let { cards.putIfAbsent(it.id, it) }
                continuation.isEmpty() && node.has("continuationItemRenderer") -> {
                    continuation = node.optJSONObject("continuationItemRenderer")
                        ?.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")
                        ?.optString("token")
                        .orEmpty()
                }
            }
        }
        return cards.values.toList() to continuation
    }

    /** Parses `reel/reel_watch_sequence` responses into ordered Short [VideoFeedCard] entries. */
    fun parseReelWatchSequence(json: JSONObject): Pair<List<VideoFeedCard>, String> {
        val cards = LinkedHashMap<String, VideoFeedCard>()
        val entries = json.optJSONArray("entries")
        if (entries != null) {
            for (i in 0 until entries.length()) {
                val cmd = entries.optJSONObject(i)?.optJSONObject("command")
                val watch = cmd?.optJSONObject("reelWatchEndpoint") ?: continue
                val id = watch.optString("videoId").trim()
                if (id.isEmpty()) continue
                val thumbs = watch.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                val thumbUrl = bestThumbnailUrl(thumbs).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
                val title = readText(watch.optJSONObject("overlay")?.optJSONObject("reelPlayerOverlayRenderer")?.optJSONObject("reelPlayerHeaderSupportedRenderers")?.optJSONObject("reelPlayerHeaderRenderer")?.optJSONObject("reelTitleText"))
                cards.putIfAbsent(
                    id,
                    VideoFeedCard(
                        id = id,
                        title = title,
                        channelName = "",
                        thumbnailUrl = thumbUrl,
                        isShort = true,
                        badge = "SHORTS",
                    ),
                )
            }
        }
        val (extra, cont) = parseFeedResponse(json)
        extra.forEach { cards.putIfAbsent(it.id, it.copy(isShort = true)) }
        val nextCont = json.optString("continuationEndpoint").ifBlank { cont }
        return cards.values.toList() to nextCont
    }

    fun parsePlayerResponse(
        json: JSONObject,
        clientProfile: String = "",
        challengeResolver: ((rawUrl: String, signatureCipher: String?) -> String?)? = null,
    ): VideoPlaybackBundle? {
        val videoDetails = json.optJSONObject("videoDetails") ?: return null
        val videoId = videoDetails.optString("videoId").trim()
        if (videoId.isEmpty()) return null
        val streamingData = json.optJSONObject("streamingData")
        val hlsUrl = streamingData?.optString("hlsManifestUrl").orEmpty()
        val formats = ArrayList<VideoStreamFormat>()
        val audioTracks = ArrayList<VideoAudioTrack>()

        parseFormatArray(streamingData?.optJSONArray("formats"), isMuxed = true, formats, audioTracks, challengeResolver)
        parseFormatArray(streamingData?.optJSONArray("adaptiveFormats"), isMuxed = false, formats, audioTracks, challengeResolver)
        if (hlsUrl.isNotBlank()) {
            formats.add(
                VideoStreamFormat(
                    itag = 999,
                    url = hlsUrl,
                    mimeType = "application/x-mpegURL",
                    qualityLabel = "HLS",
                    isHls = true,
                    isMuxed = true,
                ),
            )
        }
        val description = videoDetails.optString("shortDescription")
        val durationSec = videoDetails.optString("lengthSeconds").toLongOrNull() ?: 0L
        val durationMs = durationSec * 1_000L
        val isLive = videoDetails.optBoolean("isLiveContent", false) && videoDetails.optBoolean("isLive", false)
        val captions = parseCaptions(json)
        val dedupedAudio = deduplicateAudioTracks(audioTracks)
        val storyboardSpec = json.optJSONObject("storyboards")
            ?.optJSONObject("playerStoryboardSpecRenderer")
            ?.optString("spec")
            .orEmpty()
        val storyboardManifest = storyboardSpec.takeIf { it.isNotBlank() }?.let {
            StoryboardSpriteParser.parseSpec(it, videoDurationMs = durationMs)
        }
        val heatmap = parseHeatmap(json, videoDurationMs = durationMs)
        val descriptionChapters = StoryboardSpriteParser.parseDescriptionChapters(
            description,
            videoDurationMs = durationMs.takeIf { it > 0L },
        ).map { ch -> VideoChapter(title = ch.title, startMs = ch.startMs, thumbnailUrl = ch.thumbnailUrl.orEmpty()) }
        val playbackTracking = json.optJSONObject("playbackTracking")
        val trackingUrl = playbackTracking?.optJSONObject("videostatsWatchtimeUrl")?.optString("baseUrl").orEmpty()
            .ifBlank { playbackTracking?.optJSONObject("videostatsPlaybackUrl")?.optString("baseUrl").orEmpty() }
        val expiresInSec = streamingData?.optString("expiresInSeconds")?.toLongOrNull() ?: 0L
        val expiresAt = if (expiresInSec > 0L) (System.currentTimeMillis() / 1000L) + expiresInSec else 0L

        val baseBundle = VideoPlaybackBundle(
            videoId = videoId,
            title = videoDetails.optString("title"),
            channelName = videoDetails.optString("author"),
            channelId = videoDetails.optString("channelId"),
            description = description,
            durationSec = durationSec,
            viewCount = videoDetails.optString("viewCount").toLongOrNull() ?: 0L,
            isLive = isLive,
            thumbnailUrl = bestThumbnailUrl(videoDetails.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
            hlsManifestUrl = hlsUrl,
            storyboardSpec = storyboardSpec,
            storyboardManifest = storyboardManifest,
            heatmap = heatmap,
            playbackTrackingUrl = trackingUrl,
            videoStreams = formats,
            audioTracks = dedupedAudio,
            captions = captions,
            chapters = descriptionChapters,
            sourceTier = "innertube",
            clientProfile = clientProfile,
            expiresAtEpochSec = expiresAt,
        )
        return attachSelectedTracksAndDash(baseBundle)
    }

    /** Attaches synthetic MPEG-DASH MPD XML plus policy-selected `bestAdaptiveVideo` and `bestAudioTrack`. */
    fun attachSelectedTracksAndDash(
        bundle: VideoPlaybackBundle,
        policy: VideoTrackSelectionPolicy = VideoTrackSelectionPolicy(),
    ): VideoPlaybackBundle {
        val (bestVideo, bestAudio) = selectBestTracks(bundle, policy)
        val mpd = buildDashManifestXml(bundle)
        return bundle.copy(
            dashManifestXml = if (mpd.isNotBlank()) mpd else bundle.dashManifestXml,
            bestAdaptiveVideo = bestVideo,
            bestAudioTrack = bestAudio,
        )
    }

    fun selectBestTracks(
        bundle: VideoPlaybackBundle,
        policy: VideoTrackSelectionPolicy = VideoTrackSelectionPolicy(),
    ): Pair<VideoStreamFormat?, VideoAudioTrack?> {
        val adaptiveVideos = bundle.videoStreams.filter { !it.isMuxed && !it.isHls && it.url.isNotBlank() }
        val videoPool = adaptiveVideos.ifEmpty { bundle.videoStreams.filter { !it.isHls && it.url.isNotBlank() } }
        val dashVideos = videoPool.mapIndexed { idx, s -> s.toDashVideoStream(idx) }
        val selectedDashVideo = policy.selectPreferredVideo(dashVideos)
        val bestVideo = selectedDashVideo?.let { chosen ->
            videoPool.firstOrNull { it.url == chosen.url && it.itag == chosen.itag } ?: videoPool.firstOrNull { it.url == chosen.url }
        } ?: videoPool.maxByOrNull { it.height * 10_000L + it.bitrate }

        val playableAudio = bundle.audioTracks.filter { it.url.isNotBlank() }
        val dashAudio = playableAudio.mapIndexed { idx, a -> a.toDashAudioStream(idx) }
        val selectedDashAudio = policy.selectPreferredAudio(dashAudio)
        val bestAudio = selectedDashAudio?.let { chosen ->
            playableAudio.firstOrNull { it.url == chosen.url }
        } ?: playableAudio.firstOrNull()

        return bestVideo to bestAudio
    }

    /** Builds a synthetic MPEG-DASH `.mpd` manifest XML whenever adaptive playable streams exist. */
    fun buildDashManifestXml(bundle: VideoPlaybackBundle): String {
        val adaptiveVideo = bundle.videoStreams
            .filter { !it.isMuxed && !it.isHls && it.url.isNotBlank() && it.width > 0 && it.height > 0 && it.bitrate > 0L }
            .mapIndexed { idx, s -> s.toDashVideoStream(idx) }
        val adaptiveAudio = bundle.audioTracks
            .filter { it.url.isNotBlank() && it.bitrate > 0L }
            .mapIndexed { idx, a -> a.toDashAudioStream(idx) }
        if (adaptiveVideo.isEmpty() && adaptiveAudio.isEmpty()) return ""
        val durationMs = (bundle.durationSec * 1_000L).coerceAtLeast(0L)
        if (durationMs <= 0L && !bundle.isLive) return ""
        val dashCaptions = bundle.captions.mapIndexed { idx, c ->
            DashCaptionTrack(
                id = "${c.languageCode.ifBlank { "und" }}_$idx",
                url = c.baseUrl,
                language = c.languageCode.ifBlank { "und" },
                mimeType = if (c.baseUrl.contains("fmt=ttml")) DashCaptionTrack.MIME_TTML else DashCaptionTrack.MIME_VTT,
                label = c.name.ifBlank { null },
                isAutoGenerated = c.isAutoGenerated,
            )
        }
        return runCatching {
            YouTubeDashMpdBuilder.build(
                DashManifestRequest(
                    durationMs = durationMs,
                    videoStreams = adaptiveVideo,
                    audioStreams = adaptiveAudio,
                    captions = dashCaptions,
                    isLive = bundle.isLive,
                ),
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed generating synthetic DASH MPD for ${bundle.videoId}: ${err.message}", err)
        }.getOrDefault("")
    }

    private fun VideoStreamFormat.toDashVideoStream(fallbackIdx: Int): DashVideoStream = DashVideoStream(
        itag = if (itag > 0) itag else (300 + fallbackIdx),
        url = url,
        mimeType = mimeType.ifBlank { "video/mp4" },
        codecs = codecs.ifBlank { if (mimeType.contains("webm")) "vp09.00.41.08" else "avc1.640028" },
        width = width.coerceAtLeast(1),
        height = height.coerceAtLeast(1),
        bitrate = bitrate.coerceAtLeast(1L),
        fps = fps.coerceAtLeast(30),
        initRange = rangeOrNull(initRangeStart, initRangeEnd),
        indexRange = rangeOrNull(indexRangeStart, indexRangeEnd),
        colorInfo = if (colorPrimaries.isNotBlank() || colorTransfer.isNotBlank() || colorMatrix.isNotBlank()) {
            DashColorInfo(
                primaries = colorPrimaries.ifBlank { null },
                transferCharacteristics = colorTransfer.ifBlank { null },
                matrixCoefficients = colorMatrix.ifBlank { null },
            )
        } else null,
    )

    private fun VideoAudioTrack.toDashAudioStream(fallbackIdx: Int): DashAudioStream = DashAudioStream(
        itag = id.substringAfter("itag_").toIntOrNull() ?: (140 + fallbackIdx),
        url = url,
        mimeType = mimeType.ifBlank { "audio/webm" },
        codecs = codecs.ifBlank { if (mimeType.contains("mp4")) "mp4a.40.2" else "opus" },
        bitrate = bitrate.coerceAtLeast(1L),
        sampleRate = sampleRate.coerceAtLeast(8_000),
        channels = channels.coerceAtLeast(1),
        language = languageCode.ifBlank { "und" },
        displayName = displayName.ifBlank { null },
        isOriginal = isOriginal,
        isDrc = isDrc,
        isDescriptive = isDescriptive,
        initRange = rangeOrNull(initRangeStart, initRangeEnd),
        indexRange = rangeOrNull(indexRangeStart, indexRangeEnd),
    )

    fun parseHeatmap(json: JSONObject, videoDurationMs: Long = 0L): MostReplayedHeatmap? {
        val points = ArrayList<HeatmapPoint>()
        walk(json) { node ->
            if (node.has("heatMarkerIntensityScoreNormalized") && node.has("timeRangeStartMillis")) {
                val startMs = node.optString("timeRangeStartMillis").toLongOrNull() ?: node.optLong("timeRangeStartMillis", -1L)
                val durMs = node.optString("markerDurationMillis").toLongOrNull() ?: node.optLong("markerDurationMillis", 0L)
                val score = node.optDouble("heatMarkerIntensityScoreNormalized", Double.NaN)
                if (startMs >= 0L && !score.isNaN()) {
                    points.add(HeatmapPoint(startMs = startMs, durationMs = durMs.coerceAtLeast(0L), intensityNormalized = score.coerceIn(0.0, 1.0)))
                }
            }
        }
        if (points.isNotEmpty()) {
            val sorted = points.distinctBy { it.startMs }.sortedBy { it.startMs }
            val effDur = videoDurationMs.takeIf { it > 0L }
                ?: sorted.lastOrNull()?.let { it.startMs + it.durationMs } ?: 0L
            return MostReplayedHeatmap(points = sorted, durationMs = effDur)
        }
        return StoryboardSpriteParser.parseHeatmapJson(json.toString(), videoDurationMs = videoDurationMs)
    }

    fun parseChaptersFromNext(json: JSONObject, videoDurationMs: Long? = null): List<VideoChapter> {
        val bridgeChapters = StoryboardSpriteParser.parseChaptersJson(json.toString(), videoDurationMs = videoDurationMs)
        if (bridgeChapters.isNotEmpty()) {
            return bridgeChapters.map { ch ->
                VideoChapter(title = ch.title, startMs = ch.startMs, thumbnailUrl = ch.thumbnailUrl.orEmpty())
            }
        }
        val chapters = ArrayList<VideoChapter>()
        walk(json) { node ->
            val renderer = node.optJSONObject("chapterRenderer") ?: return@walk
            val title = readText(renderer.optJSONObject("title")).trim()
            val startMs = renderer.optLong("timeRangeStartMillis", -1L)
            if (title.isNotEmpty() && startMs >= 0L) {
                val thumb = bestThumbnailUrl(renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                chapters.add(VideoChapter(title = title, startMs = startMs, thumbnailUrl = thumb))
            }
        }
        return chapters.distinctBy { it.startMs }.sortedBy { it.startMs }
    }

    fun parseCommentsResponse(json: JSONObject): Pair<List<VideoComment>, String> {
        val comments = ArrayList<VideoComment>()
        var continuation = ""
        walk(json) { node ->
            val renderer = node.optJSONObject("commentRenderer")
            if (renderer != null) {
                val id = renderer.optString("commentId").ifBlank { renderer.hashCode().toString() }
                val author = readText(renderer.optJSONObject("authorText"))
                val text = readText(renderer.optJSONObject("contentText"))
                if (text.isNotBlank()) {
                    val avatar = bestThumbnailUrl(renderer.optJSONObject("authorThumbnail")?.optJSONArray("thumbnails"))
                    comments.add(
                        VideoComment(
                            id = id,
                            author = author,
                            authorAvatarUrl = avatar,
                            text = text,
                            publishedText = readText(renderer.optJSONObject("publishedTimeText")),
                            likeCountText = readText(renderer.optJSONObject("voteCount")),
                            replyCount = renderer.optInt("replyCount", 0),
                            isPinned = renderer.has("pinnedCommentBadge"),
                            isCreator = renderer.optBoolean("authorIsChannelOwner", false),
                        ),
                    )
                }
            }
            if (continuation.isEmpty() && node.has("continuationItemRenderer")) {
                continuation = node.optJSONObject("continuationItemRenderer")
                    ?.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    .orEmpty()
            }
        }
        return comments to continuation
    }

    fun parseLiveChatResponse(json: JSONObject): Pair<List<VideoLiveChatMessage>, String> {
        val messages = ArrayList<VideoLiveChatMessage>()
        val actions = json.optJSONObject("continuationContents")?.optJSONObject("liveChatContinuation")?.optJSONArray("actions")
        if (actions != null) {
            for (i in 0 until actions.length()) {
                val item = actions.optJSONObject(i)?.optJSONObject("addChatItemAction")?.optJSONObject("item") ?: continue
                val paid = item.optJSONObject("liveChatPaidMessageRenderer")
                val textRenderer = item.optJSONObject("liveChatTextMessageRenderer") ?: paid ?: continue
                val msg = readText(textRenderer.optJSONObject("message"))
                if (msg.isBlank()) continue
                messages.add(
                    VideoLiveChatMessage(
                        id = textRenderer.optString("id"),
                        author = readText(textRenderer.optJSONObject("authorName")),
                        authorAvatarUrl = bestThumbnailUrl(textRenderer.optJSONObject("authorPhoto")?.optJSONArray("thumbnails")),
                        message = msg,
                        timestampUsec = textRenderer.optString("timestampUsec").toLongOrNull() ?: 0L,
                        superChatAmount = if (paid != null) readText(paid.optJSONObject("purchaseAmountText")) else "",
                    ),
                )
            }
        }
        val nextToken = json.optJSONObject("continuationContents")?.optJSONObject("liveChatContinuation")
            ?.optJSONArray("continuations")?.optJSONObject(0)
            ?.let { it.optJSONObject("invalidationContinuationData") ?: it.optJSONObject("timedContinuationData") }
            ?.optString("continuation").orEmpty()
        return messages to nextToken
    }

    fun parseNextContinuations(json: JSONObject): Pair<String, String> {
        var commentsToken = ""
        var liveChatToken = ""
        walk(json) { node ->
            if (liveChatToken.isEmpty() && node.has("liveChatRenderer")) {
                liveChatToken = node.optJSONObject("liveChatRenderer")?.optJSONArray("continuations")
                    ?.optJSONObject(0)?.optJSONObject("reloadContinuationData")?.optString("continuation").orEmpty()
            }
            if (commentsToken.isEmpty() && node.has("itemSectionRenderer")) {
                val sec = node.optJSONObject("itemSectionRenderer")
                if (sec?.optString("sectionIdentifier") == "comment-item-section") {
                    commentsToken = sec.optJSONArray("contents")?.optJSONObject(0)
                        ?.optJSONObject("continuationItemRenderer")?.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")?.optString("token").orEmpty()
                }
            }
        }
        return commentsToken to liveChatToken
    }

    private fun parseVideoRenderer(r: JSONObject?): VideoFeedCard? {
        if (r == null) return null
        val id = r.optString("videoId").trim()
        if (id.isEmpty()) return null
        val durationText = readText(r.optJSONObject("lengthText"))
        val badgeText = extractBadge(r.optJSONArray("badges"))
        val isLive = badgeText.contains("LIVE", ignoreCase = true) || durationText.equals("LIVE", ignoreCase = true)
        val isShort = badgeText.contains("SHORTS", ignoreCase = true) ||
            (r.optJSONObject("navigationEndpoint")?.optJSONObject("reelWatchEndpoint") != null)
        val ownerRuns = r.optJSONObject("ownerText")?.optJSONArray("runs") ?: r.optJSONObject("shortBylineText")?.optJSONArray("runs")
        return VideoFeedCard(
            id = id,
            title = readText(r.optJSONObject("title")),
            channelName = ownerRuns?.optJSONObject(0)?.optString("text").orEmpty(),
            channelId = ownerRuns?.optJSONObject(0)?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty(),
            thumbnailUrl = bestThumbnailUrl(r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
            durationText = durationText,
            durationSec = parseDurationSeconds(durationText),
            viewCountText = readText(r.optJSONObject("shortViewCountText")).ifBlank { readText(r.optJSONObject("viewCountText")) },
            publishedText = readText(r.optJSONObject("publishedTimeText")),
            isLive = isLive,
            isShort = isShort,
            isUpcoming = r.has("upcomingEventData"),
            badge = badgeText,
        )
    }

    private fun parseReelItemRenderer(r: JSONObject?): VideoFeedCard? {
        val id = r?.optString("videoId")?.trim().orEmpty()
        if (id.isEmpty()) return null
        return VideoFeedCard(
            id = id, title = readText(r?.optJSONObject("headline")), channelName = "",
            thumbnailUrl = bestThumbnailUrl(r?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
            viewCountText = readText(r?.optJSONObject("viewCountText")), isShort = true, badge = "SHORTS",
        )
    }

    private fun parseShortsLockup(r: JSONObject?): VideoFeedCard? {
        val id = r?.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")
            ?.optString("videoId")?.trim().orEmpty()
        if (id.isEmpty()) return null
        val meta = r?.optJSONObject("overlayMetadata")
        return VideoFeedCard(
            id = id, title = meta?.optJSONObject("primaryText")?.optString("content").orEmpty(),
            channelName = "", thumbnailUrl = bestThumbnailUrl(r?.optJSONObject("thumbnail")?.optJSONArray("sources")),
            viewCountText = meta?.optJSONObject("secondaryText")?.optString("content").orEmpty(),
            isShort = true, badge = "SHORTS",
        )
    }

    fun parseDurationSeconds(text: String): Long {
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    private fun rangeOrNull(start: Long, end: Long): DashByteRange? =
        if (start >= 0L && end >= start) DashByteRange(start, end) else null

    private fun walk(node: Any?, visitor: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                visitor(node)
                val keys = node.keys()
                while (keys.hasNext()) walk(node.opt(keys.next()), visitor)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), visitor)
        }
    }
}
