// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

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
    fun parseFeedResponse(json: JSONObject): Pair<List<VideoFeedCard>, String> {
        val cards = LinkedHashMap<String, VideoFeedCard>()
        var continuation = ""
        walk(json) { node ->
            when {
                node.has("videoRenderer") -> {
                    parseVideoRenderer(node.optJSONObject("videoRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                }
                node.has("gridVideoRenderer") -> {
                    parseVideoRenderer(node.optJSONObject("gridVideoRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                }
                node.has("compactVideoRenderer") -> {
                    parseVideoRenderer(node.optJSONObject("compactVideoRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                }
                node.has("reelItemRenderer") -> {
                    parseReelItemRenderer(node.optJSONObject("reelItemRenderer"))?.let { cards.putIfAbsent(it.id, it) }
                }
                node.has("shortsLockupViewModel") -> {
                    parseShortsLockup(node.optJSONObject("shortsLockupViewModel"))?.let { cards.putIfAbsent(it.id, it) }
                }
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

    fun parsePlayerResponse(json: JSONObject, clientProfile: String = ""): VideoPlaybackBundle? {
        val videoDetails = json.optJSONObject("videoDetails") ?: return null
        val videoId = videoDetails.optString("videoId").trim()
        if (videoId.isEmpty()) return null
        val streamingData = json.optJSONObject("streamingData")
        val hlsUrl = streamingData?.optString("hlsManifestUrl").orEmpty()
        val formats = ArrayList<VideoStreamFormat>()
        val audioTracks = ArrayList<VideoAudioTrack>()

        parseFormatArray(streamingData?.optJSONArray("formats"), isMuxed = true, formats, audioTracks)
        parseFormatArray(streamingData?.optJSONArray("adaptiveFormats"), isMuxed = false, formats, audioTracks)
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
        val captions = parseCaptions(json)
        val thumbs = videoDetails.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val bestThumb = bestThumbnailUrl(thumbs)
        val expiresInSec = streamingData?.optString("expiresInSeconds")?.toLongOrNull() ?: 0L
        val expiresAt = if (expiresInSec > 0L) (System.currentTimeMillis() / 1000L) + expiresInSec else 0L

        return VideoPlaybackBundle(
            videoId = videoId,
            title = videoDetails.optString("title"),
            channelName = videoDetails.optString("author"),
            channelId = videoDetails.optString("channelId"),
            description = videoDetails.optString("shortDescription"),
            durationSec = videoDetails.optString("lengthSeconds").toLongOrNull() ?: 0L,
            viewCount = videoDetails.optString("viewCount").toLongOrNull() ?: 0L,
            isLive = videoDetails.optBoolean("isLiveContent", false) &&
                videoDetails.optBoolean("isLive", false),
            thumbnailUrl = bestThumb,
            hlsManifestUrl = hlsUrl,
            videoStreams = formats,
            audioTracks = deduplicateAudioTracks(audioTracks),
            captions = captions,
            sourceTier = "innertube",
            clientProfile = clientProfile,
            expiresAtEpochSec = expiresAt,
        )
    }

    fun parseChaptersFromNext(json: JSONObject): List<VideoChapter> {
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
        val actions = json.optJSONObject("continuationContents")
            ?.optJSONObject("liveChatContinuation")
            ?.optJSONArray("actions")
        if (actions != null) {
            for (i in 0 until actions.length()) {
                val item = actions.optJSONObject(i)
                    ?.optJSONObject("addChatItemAction")
                    ?.optJSONObject("item") ?: continue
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
        val contArr = json.optJSONObject("continuationContents")
            ?.optJSONObject("liveChatContinuation")
            ?.optJSONArray("continuations")
        val nextToken = contArr?.optJSONObject(0)
            ?.let { it.optJSONObject("invalidationContinuationData") ?: it.optJSONObject("timedContinuationData") }
            ?.optString("continuation")
            .orEmpty()
        return messages to nextToken
    }

    fun parseNextContinuations(json: JSONObject): Pair<String, String> {
        var commentsToken = ""
        var liveChatToken = ""
        walk(json) { node ->
            if (liveChatToken.isEmpty() && node.has("liveChatRenderer")) {
                liveChatToken = node.optJSONObject("liveChatRenderer")
                    ?.optJSONArray("continuations")
                    ?.optJSONObject(0)
                    ?.optJSONObject("reloadContinuationData")
                    ?.optString("continuation")
                    .orEmpty()
            }
            if (commentsToken.isEmpty() && node.has("itemSectionRenderer")) {
                val sec = node.optJSONObject("itemSectionRenderer")
                if (sec?.optString("sectionIdentifier") == "comment-item-section") {
                    commentsToken = sec.optJSONArray("contents")
                        ?.optJSONObject(0)
                        ?.optJSONObject("continuationItemRenderer")
                        ?.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")
                        ?.optString("token")
                        .orEmpty()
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
        val ownerRuns = r.optJSONObject("ownerText")?.optJSONArray("runs")
            ?: r.optJSONObject("shortBylineText")?.optJSONArray("runs")
        val channelName = ownerRuns?.optJSONObject(0)?.optString("text").orEmpty()
        val channelId = ownerRuns?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId")
            .orEmpty()
        return VideoFeedCard(
            id = id,
            title = readText(r.optJSONObject("title")),
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = bestThumbnailUrl(r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
            durationText = durationText,
            durationSec = parseDurationSeconds(durationText),
            viewCountText = readText(r.optJSONObject("shortViewCountText"))
                .ifBlank { readText(r.optJSONObject("viewCountText")) },
            publishedText = readText(r.optJSONObject("publishedTimeText")),
            isLive = isLive,
            isShort = isShort,
            isUpcoming = r.has("upcomingEventData"),
            badge = badgeText,
        )
    }

    private fun parseReelItemRenderer(r: JSONObject?): VideoFeedCard? {
        if (r == null) return null
        val id = r.optString("videoId").trim()
        if (id.isEmpty()) return null
        return VideoFeedCard(
            id = id,
            title = readText(r.optJSONObject("headline")),
            channelName = "",
            thumbnailUrl = bestThumbnailUrl(r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
            viewCountText = readText(r.optJSONObject("viewCountText")),
            isShort = true,
            badge = "SHORTS",
        )
    }

    private fun parseShortsLockup(r: JSONObject?): VideoFeedCard? {
        if (r == null) return null
        val id = r.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("reelWatchEndpoint")
            ?.optString("videoId")
            ?.trim().orEmpty()
        if (id.isEmpty()) return null
        val title = r.optJSONObject("overlayMetadata")?.optJSONObject("primaryText")?.optString("content").orEmpty()
        val views = r.optJSONObject("overlayMetadata")?.optJSONObject("secondaryText")?.optString("content").orEmpty()
        val thumb = bestThumbnailUrl(r.optJSONObject("thumbnail")?.optJSONArray("sources"))
        return VideoFeedCard(id = id, title = title, channelName = "", thumbnailUrl = thumb, viewCountText = views, isShort = true, badge = "SHORTS")
    }

    fun parseDurationSeconds(text: String): Long {
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    private fun walk(node: Any?, visitor: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                visitor(node)
                val keys = node.keys()
                while (keys.hasNext()) {
                    walk(node.opt(keys.next()), visitor)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walk(node.opt(i), visitor)
                }
            }
        }
    }
}
