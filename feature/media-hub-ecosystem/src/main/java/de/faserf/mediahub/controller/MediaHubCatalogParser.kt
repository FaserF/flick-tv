package de.faserf.mediahub.controller

import de.faserf.mediacore.sync.PlaybackTrack
import org.json.JSONArray
import org.json.JSONObject

enum class PlaybackOutputMode(val key: String, val label: String) {
    LOCAL_MEDIA3("local", "Local TV"),
    SERVER_REMOTE("server", "Server / Cast");

    companion object {
        fun fromKey(raw: String): PlaybackOutputMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: LOCAL_MEDIA3
    }
}

data class MediaShelf(
    val id: String,
    val title: String,
    val items: List<PlaybackTrack>,
)

data class MediaExtensionInfo(
    val id: String,
    val name: String,
    val version: String,
    val enabled: Boolean,
    val updateAvailable: Boolean = false,
)

data class TogetherRoomInfo(
    val id: String,
    val name: String,
    val code: String,
    val members: Int = 1,
)

data class CastDeviceInfo(
    val id: String,
    val name: String,
    val kind: String = "cast",
)

object MediaHubCatalogParser {
    fun nextRepeatMode(current: String): String = when (current.lowercase()) {
        "off" -> "all"
        "all" -> "one"
        else -> "off"
    }

    fun parseTrack(obj: JSONObject?): PlaybackTrack? {
        if (obj == null) return null
        val id = obj.optString("id").ifBlank { obj.optString("track_id") }.ifBlank { obj.optString("videoId") }
        val title = obj.optString("title").ifBlank { obj.optString("name") }
        if (id.isBlank() && title.isBlank()) return null
        return PlaybackTrack(
            id = id.ifBlank { title.hashCode().toString() },
            title = title.ifBlank { id },
            artist = obj.optString("artist").ifBlank { obj.optString("subtitle") },
            album = obj.optString("album"),
            artworkUrl = obj.optString("artwork_url")
                .ifBlank { obj.optString("thumbnail") }
                .ifBlank { obj.optString("cover") }
                .ifBlank { obj.optString("image") },
            durationMs = obj.optLong("duration_ms").takeIf { it > 0L }
                ?: (obj.optLong("duration") * 1000L).coerceAtLeast(0L),
        )
    }

    fun parseTrackArray(arr: JSONArray?): List<PlaybackTrack> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { parseTrack(arr.optJSONObject(it)) }
    }

    fun parseHomeShelves(body: String): List<MediaShelf> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("shelves")
            ?: root.optJSONArray("sections")
            ?: root.optJSONArray("items")
            ?: return emptyList()
        val shelves = mutableListOf<MediaShelf>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val items = parseTrackArray(obj.optJSONArray("items") ?: obj.optJSONArray("tracks"))
            if (items.isNotEmpty()) {
                shelves += MediaShelf(
                    id = obj.optString("id", "shelf_$i"),
                    title = obj.optString("title", "Shelf ${i + 1}"),
                    items = items,
                )
            }
        }
        if (shelves.isEmpty()) {
            val flat = parseTrackArray(arr)
            if (flat.isNotEmpty()) shelves += MediaShelf("for_you", "For You", flat)
        }
        return shelves
    }

    fun parseLibraryTracks(body: String): List<PlaybackTrack> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val tracks = parseTrackArray(root.optJSONArray("tracks") ?: root.optJSONArray("items") ?: root.optJSONArray("liked"))
        if (tracks.isNotEmpty()) return tracks
        return parseTrackArray(root.optJSONArray("playlists"))
    }

    fun parseSearchTracks(body: String): List<PlaybackTrack> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        return parseTrackArray(root.optJSONArray("results") ?: root.optJSONArray("tracks") ?: root.optJSONArray("items"))
    }

    fun parseExtensions(body: String): List<MediaExtensionInfo> {
        val arr = runCatching { JSONObject(body).optJSONArray("extensions") }.getOrNull()
            ?: runCatching { JSONObject(body).optJSONArray("items") }.getOrNull()
            ?: runCatching { JSONArray(body) }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { o.optString("ext_id") }.ifBlank { return@mapNotNull null }
            MediaExtensionInfo(
                id = id,
                name = o.optString("name", id),
                version = o.optString("version", "1.0.0"),
                enabled = o.optBoolean("enabled", true),
                updateAvailable = o.optBoolean("update_available", false),
            )
        }
    }

    fun parseTogetherRooms(body: String): List<TogetherRoomInfo> {
        val arr = runCatching { JSONObject(body).optJSONArray("rooms") }.getOrNull()
            ?: runCatching { JSONArray(body) }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { o.optString("room_id") }.ifBlank { return@mapNotNull null }
            TogetherRoomInfo(
                id = id,
                name = o.optString("name", "Room $id"),
                code = o.optString("code", id),
                members = o.optInt("members", o.optInt("member_count", 1)),
            )
        }
    }

    fun parseCastDevices(body: String): List<CastDeviceInfo> {
        val arr = runCatching { JSONObject(body).optJSONArray("devices") }.getOrNull()
            ?: runCatching { JSONArray(body) }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { o.optString("uuid") }.ifBlank { return@mapNotNull null }
            CastDeviceInfo(id = id, name = o.optString("name", id), kind = o.optString("kind", "cast"))
        }
    }
}
