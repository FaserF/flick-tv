// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.videobridge.VideoInlinePreviewResolver
import de.faserf.videobridge.VideoInlinePreviewSpec
import de.faserf.videobridge.VideoPreviewKind
import de.faserf.videoengine.innertube.InnerTubeParsers
import org.json.JSONArray
import org.json.JSONObject

/** Dual-casing (snake_case & camelCase) JSON parsers for Media Hub Wave 2A sidecar & Piped responses. */
internal object VideoRouterParsers {
    fun browseIdToKind(browseId: String): String = when (browseId.trim().uppercase()) {
        "FEWHAT_TO_WATCH" -> "home"
        "FESUBSCRIPTIONS" -> "subscriptions"
        "FEHISTORY" -> "history"
        "FETRENDING", "FEEXPLORE" -> "trending"
        "FELIBRARY", "FEVLL" -> "library"
        "VLWL" -> "watch_later"
        else -> browseId.trim().lowercase().removePrefix("fe").ifBlank { "home" }
    }

    fun parseMediaHubPlayback(json: JSONObject, fallbackVideoId: String): VideoPlaybackBundle {
        val videoId = json.optStr("videoId", "video_id").ifBlank { json.optString("id", fallbackVideoId) }
        val hlsUrl = json.optStr("hlsManifestUrl", "hls_manifest_url", "hls_url").ifBlank { json.optString("hls") }
        val parsedStreams = parseSidecarStreams(
            json.optJSONArray("videoStreams")
                ?: json.optJSONArray("video_streams")
                ?: json.optJSONArray("formats"),
        )
        val directStreamUrl = json.optStr("streamUrl", "stream_url")
        val videoStreams = if (parsedStreams.isNotEmpty() || directStreamUrl.isBlank() || directStreamUrl == hlsUrl) {
            parsedStreams
        } else {
            listOf(
                VideoStreamFormat(
                    itag = 0,
                    url = directStreamUrl,
                    mimeType = json.optStr("mimeType", "mime_type").ifBlank { "video/mp4" },
                    height = json.optInt("max_height", 0),
                    isMuxed = true,
                ),
            )
        }
        val audioTracks = parseSidecarAudioTracks(json.optJSONArray("audioTracks") ?: json.optJSONArray("audio_tracks"))
        val captions = parseSidecarCaptions(json.optJSONArray("captions") ?: json.optJSONArray("subtitles"))
        val chapters = parseSidecarChapters(json.optJSONArray("chapters"))
        val rawDashXml = json.optStr("dashManifestXml", "dash_manifest_xml")
        val durationMs = json.optLng("durationMs", "duration_ms", 0L)
        val durationSec = json.optLng(
            "durationSec",
            "duration_sec",
            if (durationMs > 0L) durationMs / 1_000L else json.optLong("duration", 0L),
        )
        val bundle = VideoPlaybackBundle(
            videoId = videoId,
            title = json.optStr("title"),
            channelName = json.optStr("channelName", "channel_name").ifBlank { json.optString("uploader") },
            channelId = json.optStr("channelId", "channel_id"),
            description = json.optStr("description"),
            durationSec = durationSec,
            viewCount = json.optLng("viewCount", "view_count", json.optLong("views", 0L)),
            isLive = json.optBool("isLive", "is_live", false),
            thumbnailUrl = json.optStr("thumbnailUrl", "thumbnail_url").ifBlank { json.optString("thumbnail") },
            hlsManifestUrl = hlsUrl,
            dashManifestXml = rawDashXml,
            storyboardSpec = json.optStr("storyboardSpec", "storyboard_spec"),
            playbackTrackingUrl = json.optStr("playbackTrackingUrl", "playback_tracking_url"),
            videoStreams = videoStreams,
            audioTracks = audioTracks,
            captions = captions,
            chapters = chapters,
            commentsContinuation = json.optStr("commentsContinuation", "comments_continuation"),
            liveChatContinuation = json.optStr("liveChatContinuation", "live_chat_continuation"),
            sourceTier = "media_hub",
            clientProfile = json.optStr("clientProfile", "client_profile"),
        )
        return InnerTubeParsers.attachSelectedTracksAndDash(bundle)
    }

    fun parseMediaHubPreview(json: JSONObject, fallbackVideoId: String): VideoInlinePreviewSpec {
        val vid = json.optStr("videoId", "video_id").ifBlank { fallbackVideoId }
        val framesArr = json.optJSONArray("frames") ?: json.optJSONArray("fallbackFrameUrls")
        val frames = buildList {
            if (framesArr != null) {
                for (i in 0 until framesArr.length()) {
                    val u = framesArr.optString(i).trim()
                    if (u.isNotEmpty()) add(u)
                }
            }
        }.ifEmpty { VideoInlinePreviewResolver.storyboardFrames(vid) }
        val kindStr = json.optStr("kind").lowercase()
        val streamUrl = json.optStr("streamUrl", "stream_url", "primaryUrl")
        val kind = when {
            kindStr.contains("stream") && streamUrl.isNotBlank() -> VideoPreviewKind.DIRECT_STREAM
            frames.size > 1 -> VideoPreviewKind.STORYBOARD_FRAMES
            else -> VideoPreviewKind.HQ_MOTION_THUMBNAIL
        }
        val primary = when (kind) {
            VideoPreviewKind.DIRECT_STREAM -> streamUrl
            else -> frames.firstOrNull().orEmpty().ifBlank { json.optStr("thumbnailUrl", "thumbnail_url") }
        }
        return VideoInlinePreviewSpec(
            videoId = vid,
            kind = kind,
            primaryUrl = primary,
            fallbackFrameUrls = frames,
            debounceMs = json.optLng("debounceMs", "debounce_ms", VideoInlinePreviewSpec.DEFAULT_FOCUS_DEBOUNCE_MS),
            maxDurationMs = json.optLng("maxDurationMs", "max_duration_ms", VideoInlinePreviewSpec.DEFAULT_MAX_PREVIEW_MS),
        )
    }

    fun parseGenericCards(arr: JSONArray?): List<VideoFeedCard> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optStr("id", "videoId", "video_id")
            if (id.isBlank()) return@mapNotNull null
            VideoFeedCard(
                id = id,
                title = o.optStr("title"),
                channelName = o.optStr("channelName", "channel_name").ifBlank { o.optString("author") },
                channelId = o.optStr("channelId", "channel_id"),
                thumbnailUrl = o.optStr("thumbnailUrl", "thumbnail_url").ifBlank { o.optString("thumbnail") },
                durationText = o.optStr("durationText", "duration_text"),
                durationSec = o.optLng("durationSec", "duration_sec", 0L),
                viewCountText = o.optStr("viewCountText", "view_count_text"),
                publishedText = o.optStr("publishedText", "published_text", "published_at"),
                isLive = o.optBool("isLive", "is_live", false),
                isShort = o.optBool("isShort", "is_short", false),
                isUpcoming = o.optBool("isUpcoming", "is_upcoming", false),
                badge = o.optStr("badge"),
            )
        }
    }

    fun parseComments(json: JSONObject): Pair<List<VideoComment>, String> {
        val arr = json.optJSONArray("comments") ?: json.optJSONArray("items") ?: return emptyList<VideoComment>() to ""
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val likesText = o.optStr("likeCountText", "like_count_text").ifBlank {
                if (o.has("likes")) o.optLong("likes", 0L).takeIf { it > 0L }?.toString().orEmpty() else ""
            }
            VideoComment(
                id = o.optStr("id", "comment_id").ifBlank { "comment_$i" },
                author = o.optStr("author", "author_name"),
                authorAvatarUrl = o.optStr("authorAvatarUrl", "author_avatar_url"),
                text = o.optStr("text", "content"),
                publishedText = o.optStr("publishedText", "published_text", "published_at"),
                likeCountText = likesText,
                replyCount = o.optInt("replyCount", o.optInt("reply_count", 0)),
                isPinned = o.optBool("isPinned", "is_pinned", o.optBoolean("pinned", false)),
                isCreator = o.optBool("isCreator", "is_creator", false),
                continuationToken = o.optStr("continuationToken", "continuation_token"),
            )
        }
        val next = json.optStr("continuation", "next_continuation", "nextContinuation", "nextpage")
        return list to next
    }

    fun parsePipedCards(arr: JSONArray?): List<VideoFeedCard> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("url").substringAfter("v=").substringBefore("&").trim()
            if (id.isEmpty()) return@mapNotNull null
            VideoFeedCard(
                id = id,
                title = o.optString("title"),
                channelName = o.optString("uploaderName"),
                thumbnailUrl = o.optString("thumbnail"),
                durationSec = o.optLong("duration", 0L),
                viewCountText = o.optLong("views", 0L).takeIf { it > 0 }?.toString().orEmpty(),
                publishedText = o.optString("uploadedDate"),
                isShort = o.optBoolean("isShort", false),
                isLive = o.optLong("duration", 0L) <= 0L && o.optString("uploadedDate").contains("live", ignoreCase = true),
            )
        }
    }

    private fun parseSidecarStreams(arr: JSONArray?): List<VideoStreamFormat> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = s.optStr("url")
            if (url.isBlank()) return@mapNotNull null
            val bitrate = s.optLng("bitrate", "bit_rate", s.optLong("bitrate_kbps", 0L) * 1_000L)
            VideoStreamFormat(
                itag = s.optInt("itag", 0),
                url = url,
                mimeType = s.optStr("mimeType", "mime_type"),
                width = s.optInt("width", 0),
                height = s.optInt("height", 0),
                fps = s.optInt("fps", 0),
                bitrate = bitrate,
                qualityLabel = s.optStr("qualityLabel", "quality_label", "quality"),
                codecs = s.optStr("codecs", "codec"),
                isHdr = s.optBool("isHdr", "is_hdr", false),
                isHls = s.optBool("isHls", "is_hls", false),
                isMuxed = s.optBool("isMuxed", "is_muxed", !s.optBool("videoOnly", "video_only", true)),
                audioLanguage = s.optStr("audioLanguage", "audio_language"),
                isOriginalAudio = s.optBool("isOriginalAudio", "is_original_audio", false),
            )
        }
    }

    private fun parseSidecarAudioTracks(arr: JSONArray?): List<VideoAudioTrack> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val a = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = a.optStr("url")
            if (url.isBlank()) return@mapNotNull null
            val bitrate = a.optLng("bitrate", "bit_rate", a.optLong("bitrate_kbps", 0L) * 1_000L)
            VideoAudioTrack(
                id = a.optStr("id", "track_id", "audio_track_id").ifBlank { "audio_$i" },
                displayName = a.optStr("displayName", "display_name", "name"),
                languageCode = a.optStr("languageCode", "language_code", "language"),
                url = url,
                bitrate = bitrate,
                mimeType = a.optStr("mimeType", "mime_type"),
                isOriginal = a.optBool("isOriginal", "is_original", false),
                isDefault = a.optBool("isDefault", "is_default", false),
                codecs = a.optStr("codecs", "codec"),
                isDrc = a.optBool("isDrc", "is_drc", false),
            )
        }
    }

    private fun parseSidecarCaptions(arr: JSONArray?): List<VideoCaptionTrack> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = c.optStr("baseUrl", "base_url", "url")
            if (url.isBlank()) return@mapNotNull null
            VideoCaptionTrack(
                languageCode = c.optStr("languageCode", "language_code", "code", "lang"),
                name = c.optStr("name", "label"),
                baseUrl = url,
                isAutoGenerated = c.optBool("isAutoGenerated", "is_auto_generated", false),
                isTranslatable = c.optBool("isTranslatable", "is_translatable", true),
            )
        }
    }

    private fun parseSidecarChapters(arr: JSONArray?): List<VideoChapter> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val ch = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = ch.optStr("title")
            if (title.isBlank()) return@mapNotNull null
            val startMs = ch.optLng("startMs", "start_ms", ch.optLong("start_sec", 0L) * 1_000L)
            VideoChapter(title = title, startMs = startMs, thumbnailUrl = ch.optStr("thumbnailUrl", "thumbnail_url"))
        }
    }

    private fun JSONObject.optStr(vararg keys: String): String {
        for (k in keys) {
            val v = optString(k, "")
            if (v.isNotBlank() && v != "null") return v
        }
        return ""
    }

    private fun JSONObject.optLng(first: String, second: String, default: Long): Long = when {
        has(first) -> optLong(first, default)
        has(second) -> optLong(second, default)
        else -> default
    }

    private fun JSONObject.optBool(first: String, second: String, default: Boolean): Boolean = when {
        has(first) -> optBoolean(first, default)
        has(second) -> optBoolean(second, default)
        else -> default
    }
}
