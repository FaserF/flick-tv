// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.auth

import de.faserf.common.FaserfLogger
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLibrarySnapshot
import de.faserf.videoengine.VideoPlaylistRef
import org.json.JSONArray
import org.json.JSONObject

/** Local persistent library for subscriptions, watch history, watch later, bookmarks, and playlists. */
class LocalVideoLibraryStore(
    private val store: VideoKeyValueStore = InMemoryVideoKeyValueStore(),
    private val maxHistory: Int = 200,
) {
    fun snapshot(): VideoLibrarySnapshot =
        store.getString(KEY_LIBRARY)?.takeIf { it.isNotBlank() }?.let(::fromJson) ?: VideoLibrarySnapshot()

    fun save(snapshot: VideoLibrarySnapshot) {
        val stamped = snapshot.copy(updatedAtMs = System.currentTimeMillis())
        store.putString(KEY_LIBRARY, toJson(stamped).toString())
    }

    fun recordHistory(card: VideoFeedCard) {
        val cur = snapshot()
        val next = (listOf(card) + cur.watchHistory.filterNot { it.id == card.id }).take(maxHistory)
        save(cur.copy(watchHistory = next))
    }

    fun toggleSubscription(channelCard: VideoFeedCard): Boolean {
        val cur = snapshot()
        val exists = cur.subscribedChannels.any { it.id == channelCard.id }
        val next = if (exists) cur.subscribedChannels.filterNot { it.id == channelCard.id } else listOf(channelCard) + cur.subscribedChannels
        save(cur.copy(subscribedChannels = next))
        return !exists
    }

    fun toggleWatchLater(card: VideoFeedCard): Boolean {
        val cur = snapshot()
        val exists = cur.watchLater.any { it.id == card.id }
        val next = if (exists) cur.watchLater.filterNot { it.id == card.id } else listOf(card) + cur.watchLater
        save(cur.copy(watchLater = next))
        return !exists
    }

    fun upsertBookmark(bookmark: VideoBookmark) {
        val cur = snapshot()
        val next = listOf(bookmark) + cur.bookmarks.filterNot { it.videoId == bookmark.videoId && it.positionMs == bookmark.positionMs }
        save(cur.copy(bookmarks = next))
    }

    fun removeBookmark(videoId: String, positionMs: Long) {
        val cur = snapshot()
        save(cur.copy(bookmarks = cur.bookmarks.filterNot { it.videoId == videoId && it.positionMs == positionMs }))
    }

    fun upsertPlaylist(playlist: VideoPlaylistRef) {
        val cur = snapshot()
        val next = cur.playlists.filterNot { it.id == playlist.id } + playlist.copy(updatedAtMs = System.currentTimeMillis())
        save(cur.copy(playlists = next))
    }

    fun deletePlaylist(playlistId: String) {
        val cur = snapshot()
        save(cur.copy(playlists = cur.playlists.filterNot { it.id == playlistId }))
    }

    fun exportJson(): String = toJson(snapshot()).toString()

    fun importJson(raw: String): VideoLibrarySnapshot? = fromJsonOrNull(raw)?.also { save(it) }

    companion object {
        private const val TAG = "LocalVideoLibraryStore"
        private const val KEY_LIBRARY = "local_video_library_v1"

        private fun encodeCard(c: VideoFeedCard): JSONObject = JSONObject().apply {
            put("id", c.id)
            put("title", c.title)
            put("channelName", c.channelName)
            put("channelId", c.channelId)
            put("thumbnailUrl", c.thumbnailUrl)
            put("durationText", c.durationText)
            put("durationSec", c.durationSec)
            put("viewCountText", c.viewCountText)
            put("publishedText", c.publishedText)
            put("isLive", c.isLive)
            put("isShort", c.isShort)
            put("progressRatio", c.progressRatio.toDouble())
        }

        private fun decodeCard(o: JSONObject): VideoFeedCard = VideoFeedCard(
            id = o.optString("id"),
            title = o.optString("title"),
            channelName = o.optString("channelName"),
            channelId = o.optString("channelId"),
            thumbnailUrl = o.optString("thumbnailUrl"),
            durationText = o.optString("durationText"),
            durationSec = o.optLong("durationSec", 0L),
            viewCountText = o.optString("viewCountText"),
            publishedText = o.optString("publishedText"),
            isLive = o.optBoolean("isLive", false),
            isShort = o.optBoolean("isShort", false),
            progressRatio = o.optDouble("progressRatio", 0.0).toFloat(),
        )

        private fun toJson(s: VideoLibrarySnapshot): JSONObject = JSONObject().apply {
            put("updatedAtMs", s.updatedAtMs)
            put("subscribedChannels", JSONArray().apply { s.subscribedChannels.forEach { put(encodeCard(it)) } })
            put("watchHistory", JSONArray().apply { s.watchHistory.forEach { put(encodeCard(it)) } })
            put("watchLater", JSONArray().apply { s.watchLater.forEach { put(encodeCard(it)) } })
            put("bookmarks", JSONArray().apply {
                s.bookmarks.forEach { b ->
                    put(JSONObject().apply {
                        put("videoId", b.videoId)
                        put("title", b.title)
                        put("channelName", b.channelName)
                        put("positionMs", b.positionMs)
                        put("note", b.note)
                        put("thumbnailUrl", b.thumbnailUrl)
                        put("createdAtMs", b.createdAtMs)
                    })
                }
            })
            put("playlists", JSONArray().apply {
                s.playlists.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("title", p.title)
                        put("itemIds", JSONArray(p.itemIds))
                        put("updatedAtMs", p.updatedAtMs)
                        put("isSystem", p.isSystem)
                    })
                }
            })
        }

        private fun fromJson(raw: String): VideoLibrarySnapshot = fromJsonOrNull(raw) ?: VideoLibrarySnapshot()

        private fun fromJsonOrNull(raw: String): VideoLibrarySnapshot? = runCatching {
            val obj = JSONObject(raw)
            fun readCards(key: String): List<VideoFeedCard> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::decodeCard) }
            }
            val bookmarks = obj.optJSONArray("bookmarks")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val b = arr.optJSONObject(i) ?: return@mapNotNull null
                    VideoBookmark(
                        videoId = b.optString("videoId"),
                        title = b.optString("title"),
                        channelName = b.optString("channelName"),
                        positionMs = b.optLong("positionMs", 0L),
                        note = b.optString("note"),
                        thumbnailUrl = b.optString("thumbnailUrl"),
                        createdAtMs = b.optLong("createdAtMs", 0L),
                    )
                }
            }.orEmpty()
            val playlists = obj.optJSONArray("playlists")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val p = arr.optJSONObject(i) ?: return@mapNotNull null
                    val idsArr = p.optJSONArray("itemIds")
                    val ids = if (idsArr != null) (0 until idsArr.length()).map { idsArr.optString(it) } else emptyList()
                    VideoPlaylistRef(
                        id = p.optString("id"),
                        title = p.optString("title"),
                        itemIds = ids,
                        updatedAtMs = p.optLong("updatedAtMs", 0L),
                        isSystem = p.optBoolean("isSystem", false),
                    )
                }
            }.orEmpty()
            VideoLibrarySnapshot(
                subscribedChannels = readCards("subscribedChannels"),
                watchHistory = readCards("watchHistory"),
                watchLater = readCards("watchLater"),
                bookmarks = bookmarks,
                playlists = playlists,
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed parsing LocalVideoLibraryStore JSON: ${err.message}", err)
        }.getOrNull()
    }
}
