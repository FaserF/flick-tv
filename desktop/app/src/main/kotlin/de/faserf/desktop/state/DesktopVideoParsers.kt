// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal fun formatVideoTimestamp(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

internal fun DesktopVideoItem.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("video_id", videoId)
    put("title", title)
    put("dearrow_title", deArrowTitle)
    put("channel_name", channelName)
    put("channel_id", channelId)
    put("thumbnail_url", thumbnailUrl)
    put("dearrow_thumbnail_url", deArrowThumbnailUrl)
    put("duration_ms", durationMs)
    put("is_short", isShort)
    put("is_live", isLive)
    put("watch_url", watchUrl)
    put("kind", kind)
    likeCount?.let { put("like_count", it) }
    dislikeCount?.let { put("dislike_count", it) }
    rydRatio?.let { put("ryd_ratio", it) }
}

internal object DesktopVideoParsers {
    fun parseItems(arr: JSONArray?): List<DesktopVideoItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val vid = o.optString("video_id", o.optString("id")).trim()
                val title = o.optString("title").trim()
                if (vid.isEmpty() || title.isEmpty()) continue
                val likes = o.optLong("like_count", -1L).takeIf { it >= 0L }
                val dislikes = o.optLong("dislike_count", -1L).takeIf { it >= 0L }
                val ratio = if (o.has("ryd_ratio") && !o.isNull("ryd_ratio")) {
                    o.optDouble("ryd_ratio", Double.NaN).takeIf { !it.isNaN() }
                } else if (likes != null && dislikes != null && (likes + dislikes) > 0L) {
                    likes.toDouble() / (likes + dislikes).toDouble()
                } else {
                    null
                }
                add(
                    DesktopVideoItem(
                        id = o.optString("id", vid).ifBlank { vid },
                        videoId = vid,
                        title = title,
                        deArrowTitle = o.optString("dearrow_title", o.optString("deArrowTitle")),
                        channelName = o.optString("channel_name", o.optString("channelName")),
                        channelId = o.optString("channel_id", o.optString("channelId")),
                        thumbnailUrl = o.optString("thumbnail_url", o.optString("thumbnailUrl")),
                        deArrowThumbnailUrl = o.optString("dearrow_thumbnail_url", o.optString("deArrowThumbnailUrl")),
                        durationMs = o.optLong("duration_ms", o.optLong("durationMs", 0L)),
                        isShort = o.optBoolean("is_short", o.optBoolean("isShort", false)),
                        isLive = o.optBoolean("is_live", o.optBoolean("isLive", false)),
                        watchUrl = o.optString("watch_url", "https://www.youtube.com/watch?v=$vid"),
                        kind = o.optString("kind", "trending"),
                        likeCount = likes,
                        dislikeCount = dislikes,
                        rydRatio = ratio,
                    ),
                )
            }
        }
    }

    fun parseResolve(j: JSONObject, fallback: DesktopVideoItem): DesktopVideoResolveResult {
        val hdrObj = j.optJSONObject("headers")
        val headers = buildMap {
            if (hdrObj != null) {
                for (k in hdrObj.keys()) {
                    val v = hdrObj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
            }
        }
        val segs = parseSponsorSegments(j.optJSONArray("sponsor_segments") ?: j.optJSONArray("sponsorSegments"))
        val chaps = parseChapters(j.optJSONArray("chapters"))
        val videoStreams = parseVideoStreams(j.optJSONArray("video_streams") ?: j.optJSONArray("videoStreams") ?: j.optJSONArray("formats"))
        val audioTracks = parseAudioTracks(j.optJSONArray("audio_tracks") ?: j.optJSONArray("audioTracks"))
        val primaryStream = j.optString("stream_url", j.optString("streamUrl"))
        val bestAudio = audioTracks.firstOrNull { it.url.isNotBlank() && it.url != primaryStream }?.url.orEmpty()
        val rydObj = j.optJSONObject("ryd")
        val likes = (rydObj?.optLong("likes", -1L) ?: j.optLong("ryd_like_count", -1L)).takeIf { it >= 0L }
        val dislikes = (rydObj?.optLong("dislikes", -1L) ?: j.optLong("ryd_dislike_count", -1L)).takeIf { it >= 0L }
        val ratio = when {
            rydObj != null && rydObj.has("ratio") -> rydObj.optDouble("ratio", Double.NaN).takeIf { !it.isNaN() }
            j.has("ryd_ratio") -> j.optDouble("ryd_ratio", Double.NaN).takeIf { !it.isNaN() }
            likes != null && dislikes != null && (likes + dislikes) > 0L -> likes.toDouble() / (likes + dislikes).toDouble()
            else -> fallback.rydRatio
        }
        return DesktopVideoResolveResult(
            resolved = j.optBoolean("resolved", false),
            videoId = j.optString("video_id", fallback.videoId).ifBlank { fallback.videoId },
            streamUrl = primaryStream,
            audioStreamUrl = bestAudio,
            proxyStreamUrl = j.optString("proxy_stream_url", j.optString("proxyStreamUrl")),
            dashManifestUrl = j.optString("dash_manifest_url", j.optString("dashManifestUrl")),
            mimeType = j.optString("mime_type", j.optString("mimeType")),
            headers = headers,
            title = j.optString("title", fallback.title).ifBlank { fallback.title },
            deArrowTitle = j.optString("dearrow_title", fallback.deArrowTitle),
            channelName = j.optString("channel_name", fallback.channelName),
            thumbnailUrl = j.optString("thumbnail_url", fallback.thumbnailUrl),
            deArrowThumbnailUrl = j.optString("dearrow_thumbnail_url", fallback.deArrowThumbnailUrl),
            durationMs = j.optLong("duration_ms", fallback.durationMs),
            isLive = j.optBoolean("is_live", fallback.isLive),
            watchUrl = j.optString("watch_url", fallback.watchUrl),
            audioLanguage = j.optString("audio_language", j.optString("audioLanguage")),
            videoStreams = videoStreams,
            audioTracks = audioTracks,
            sponsorSegments = segs,
            chapters = chaps,
            rydLikeCount = likes,
            rydDislikeCount = dislikes,
            rydRatio = ratio,
        )
    }

    fun parseVideoStreams(arr: JSONArray?): List<DesktopVideoStreamOption> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url").trim()
                if (url.isEmpty()) continue
                val height = o.optInt("height", 0)
                val codec = o.optString("codec", o.optString("vcodec", ""))
                val bitrate = o.optInt("bitrate_kbps", o.optInt("tbr", 0))
                val label = o.optString("label", if (height > 0) "${height}p ${codec.uppercase()}".trim() else codec.ifBlank { "Stream" })
                add(
                    DesktopVideoStreamOption(
                        url = url,
                        height = height,
                        codec = codec,
                        mimeType = o.optString("mime_type", o.optString("mimeType", "")),
                        bitrateKbps = bitrate,
                        label = label,
                    ),
                )
            }
        }
    }

    fun parseAudioTracks(arr: JSONArray?): List<DesktopVideoAudioTrack> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url").trim()
                if (url.isEmpty()) continue
                val lang = o.optString("language", o.optString("lang", ""))
                val isOrig = o.optBoolean("is_original", o.optBoolean("isOriginal", false))
                val label = o.optString("label", if (isOrig) "$lang (Original)".trim() else lang.ifBlank { "Audio #${i + 1}" })
                add(
                    DesktopVideoAudioTrack(
                        url = url,
                        language = lang,
                        label = label,
                        bitrateKbps = o.optInt("bitrate_kbps", o.optInt("abr", 0)),
                        isOriginal = isOrig,
                    ),
                )
            }
        }
    }

    fun parseSponsorSegments(arr: JSONArray?): List<DesktopSponsorSegment> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = o.optDouble("start_sec", o.optDouble("startSec", -1.0))
                val end = o.optDouble("end_sec", o.optDouble("endSec", -1.0))
                if (start < 0.0 || end <= start) continue
                add(
                    DesktopSponsorSegment(
                        category = o.optString("category", "sponsor").ifBlank { "sponsor" },
                        startSec = start,
                        endSec = end,
                        uuid = o.optString("uuid", ""),
                        actionType = o.optString("action_type", o.optString("actionType", "skip")),
                    ),
                )
            }
        }
    }

    fun parseChapters(arr: JSONArray?): List<DesktopVideoChapter> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isEmpty()) continue
                add(
                    DesktopVideoChapter(
                        title = title,
                        startSec = o.optDouble("start_sec", o.optDouble("startSec", 0.0)).coerceAtLeast(0.0),
                        endSec = o.optDouble("end_sec", o.optDouble("endSec", 0.0)).coerceAtLeast(0.0),
                    ),
                )
            }
        }
    }

    fun parseComments(arr: JSONArray?): List<DesktopVideoComment> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text", o.optString("commentText")).trim()
                if (text.isEmpty()) continue
                add(
                    DesktopVideoComment(
                        id = o.optString("id", "c_$i"),
                        author = o.optString("author", o.optString("authorName", "Viewer")),
                        text = text,
                        published = o.optString("published", o.optString("commentedTime")),
                        likeCount = o.optLong("like_count", o.optLong("likeCount", 0L)),
                        pinned = o.optBoolean("pinned", false),
                    ),
                )
            }
        }
    }

    fun parseAuth(j: JSONObject): DesktopVideoAuthStatus = DesktopVideoAuthStatus(
        signedIn = j.optBoolean("signed_in", j.optBoolean("signedIn", false)),
        accountName = j.optString("account_name", j.optString("accountName")),
        email = j.optString("email", ""),
        avatarUrl = j.optString("avatar_url", j.optString("avatarUrl")),
        userCode = j.optString("user_code", j.optString("userCode")),
        verificationUrl = j.optString("verification_url", j.optString("verificationUrl")),
        deviceCodeExpiresInSec = j.optInt("expires_in", j.optInt("deviceCodeExpiresInSec", 0)),
        syncedDevices = j.optInt("synced_devices", j.optInt("syncedDevices", 0)),
        lastSyncedAt = j.optString("last_synced_at", j.optString("lastSyncedAt")),
        statusMessage = j.optString("message", j.optString("status_message")),
    )

    fun parseLibrary(j: JSONObject): DesktopVideoLibrary {
        val bmArr = j.optJSONArray("bookmarks")
        val bookmarks = buildList {
            if (bmArr != null) {
                for (i in 0 until bmArr.length()) {
                    val o = bmArr.optJSONObject(i) ?: continue
                    val vid = o.optString("video_id", o.optString("videoId")).trim()
                    if (vid.isEmpty()) continue
                    add(
                        DesktopVideoBookmark(
                            id = o.optString("id", "bm_$i"),
                            videoId = vid,
                            title = o.optString("title", vid),
                            positionSec = o.optDouble("position_sec", o.optDouble("positionSec", 0.0)),
                            note = o.optString("note", ""),
                            createdAt = o.optString("created_at", o.optString("createdAt")),
                        ),
                    )
                }
            }
        }
        return DesktopVideoLibrary(
            watchLater = parseItems(j.optJSONArray("watch_later") ?: j.optJSONArray("watchLater")),
            history = parseItems(j.optJSONArray("history")),
            subscriptions = parseItems(j.optJSONArray("subscriptions")),
            bookmarks = bookmarks,
        )
    }

    private val HEIGHT_RE = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE)

    fun normalizeFeedKind(raw: String): String = when (raw.trim().lowercase()) {
        "", "recommended", "for_you", "foryou" -> "for_you"
        "subscriptions", "subs", "fesubscriptions" -> "subscriptions"
        else -> raw.trim().lowercase()
    }

    fun normalizeAuthAction(raw: String): String = when (raw.trim().lowercase()) {
        "start", "poll", "sync", "sign_out" -> raw.trim().lowercase()
        "logout", "signout" -> "sign_out"
        "login", "device_start" -> "start"
        else -> "sync"
    }

    fun qualityToMaxHeight(quality: String, prefer4k: Boolean = true): Int {
        val match = HEIGHT_RE.find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return match?.coerceIn(144, 4320) ?: if (prefer4k) 2160 else 1080
    }

    fun buildResolveUrl(
        baseUrl: String,
        videoId: String,
        settings: DesktopVideoSettings,
        qualityOverride: String? = null,
        audioOnly: Boolean = false,
    ): String {
        val effQuality = qualityOverride?.takeIf { it.isNotBlank() } ?: settings.preferredQuality
        val maxHeight = qualityToMaxHeight(effQuality, settings.prefer4k)
        val clean = baseUrl.trim().trimEnd('/')
        val encId = java.net.URLEncoder.encode(videoId, Charsets.UTF_8)
        val encQ = java.net.URLEncoder.encode(effQuality, Charsets.UTF_8)
        val encC = java.net.URLEncoder.encode(settings.preferredCodec, Charsets.UTF_8)
        return "$clean/api/v1/video/resolve?id=$encId&max_height=$maxHeight&quality=$encQ&codec=$encC&original_audio=${settings.forceOriginalAudio}&audio_only=$audioOnly"
    }
}
