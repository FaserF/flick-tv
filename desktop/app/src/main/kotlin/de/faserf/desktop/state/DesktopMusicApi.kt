package de.faserf.desktop.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/** First-class native music providers unified inside Desktop Music (zero external app launches). */
enum class DesktopMusicProvider(val wire: String, val label: String) {
    ALL("all", "All"),
    SPOTIFY("spotify", "Spotify"),
    YOUTUBE_MUSIC("youtube_music", "YouTube Music"),
    JELLYFIN_EMBY("jellyfin", "Jellyfin & Emby"),
    SOUNDCLOUD("soundcloud", "SoundCloud"),
    RADIO("radio", "Radio"),
    ;

    companion object {
        fun fromWire(value: String?): DesktopMusicProvider =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: ALL
    }
}

data class DesktopMusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val provider: DesktopMusicProvider = DesktopMusicProvider.ALL,
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
)

data class DesktopLyricsLine(val timeMs: Long, val text: String)

data class DesktopSkipSegment(val startMs: Long, val endMs: Long, val category: String)

/**
 * Pure JVM client matching `MediaHubMultiProviderApi` HTTP endpoints for 100% native
 * multi-provider music (Spotify, YouTube Music, SoundCloud, Radio) with Range-stream playback,
 * synced lyrics, and SponsorBlock segments.
 */
class DesktopMusicApi(
    private val http: OkHttpClient = OkHttpClient(),
) {
    suspend fun search(
        baseUrl: String,
        query: String,
        provider: DesktopMusicProvider = DesktopMusicProvider.ALL,
        limit: Int = 30,
        authToken: String? = null,
    ): List<DesktopMusicTrack> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty() || query.isBlank()) return@withContext emptyList()
        val encoded = URLEncoder.encode(query.trim(), Charsets.UTF_8)
        val sourceParam = if (provider == DesktopMusicProvider.ALL) "" else "&source=${provider.wire}"
        val url = "$base/api/v1/search?q=$encoded&limit=$limit&item_type=track$sourceParam"
        parseTracks(fetchJson(url, authToken))
    }

    suspend fun fetchLibrarySection(
        baseUrl: String,
        section: String = "home",
        authToken: String? = null,
    ): List<DesktopMusicTrack> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return@withContext emptyList()
        val url = "$base/api/v1/library?section=${URLEncoder.encode(section, Charsets.UTF_8)}"
        parseTracks(fetchJson(url, authToken))
    }

    fun resolveStreamUrl(
        baseUrl: String,
        track: DesktopMusicTrack,
        qualityKbps: Int = 320,
    ): String {
        track.streamUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val base = baseUrl.trim().trimEnd('/')
        val id = URLEncoder.encode(track.id, Charsets.UTF_8)
        return "$base/api/v1/playback/stream?id=$id&source=${track.provider.wire}&quality=$qualityKbps"
    }

    suspend fun fetchLyrics(
        baseUrl: String,
        title: String,
        artist: String,
        durationMs: Long,
        authToken: String? = null,
    ): List<DesktopLyricsLine> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return@withContext emptyList()
        val q = "title=${URLEncoder.encode(title, Charsets.UTF_8)}&artist=${URLEncoder.encode(artist, Charsets.UTF_8)}&duration_ms=$durationMs"
        val json = try {
            fetchJson("$base/api/v1/playback/lyrics?$q", authToken)
        } catch (_: IOException) {
            return@withContext emptyList()
        }
        parseLyrics(json)
    }

    suspend fun fetchSkipSegments(
        baseUrl: String,
        trackId: String,
        provider: DesktopMusicProvider,
        authToken: String? = null,
    ): List<DesktopSkipSegment> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty() || trackId.isBlank()) return@withContext emptyList()
        val id = URLEncoder.encode(trackId, Charsets.UTF_8)
        val json = try {
            fetchJson("$base/api/v1/playback/skip-segments?id=$id&source=${provider.wire}", authToken)
        } catch (_: IOException) {
            return@withContext emptyList()
        }
        parseSkipSegments(json)
    }

    fun filterByProvider(tracks: List<DesktopMusicTrack>, provider: DesktopMusicProvider): List<DesktopMusicTrack> =
        if (provider == DesktopMusicProvider.ALL) tracks else tracks.filter { it.provider == provider }

    private fun fetchJson(url: String, authToken: String?): JSONObject {
        val builder = Request.Builder().url(url).get()
        if (!authToken.isNullOrBlank()) builder.header("Authorization", "Bearer $authToken")
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Music API returned HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    companion object {
        fun parseTracks(json: JSONObject): List<DesktopMusicTrack> {
            val array = json.optJSONArray("items") ?: json.optJSONArray("tracks") ?: JSONArray()
            return buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    if (id.isBlank()) continue
                    add(
                        DesktopMusicTrack(
                            id = id,
                            title = obj.optString("title", "Untitled"),
                            artist = obj.optString("artist", "Unknown Artist"),
                            album = obj.optString("album", ""),
                            durationMs = obj.optLong("duration_ms", obj.optLong("durationMs", 0L)),
                            provider = DesktopMusicProvider.fromWire(obj.optString("source", obj.optString("provider"))),
                            artworkUrl = obj.optString("artwork_url", obj.optString("artworkUrl")).takeIf { it.isNotBlank() },
                            streamUrl = obj.optString("stream_url", obj.optString("streamUrl")).takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }

        fun parseLyrics(json: JSONObject): List<DesktopLyricsLine> {
            val lines = json.optJSONArray("lines") ?: return emptyList()
            return buildList {
                for (i in 0 until lines.length()) {
                    val obj = lines.optJSONObject(i) ?: continue
                    val text = obj.optString("text")
                    if (text.isBlank()) continue
                    add(DesktopLyricsLine(timeMs = obj.optLong("time_ms", obj.optLong("timeMs", 0L)), text = text))
                }
            }
        }

        fun parseSkipSegments(json: JSONObject): List<DesktopSkipSegment> {
            val arr = json.optJSONArray("segments") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val start = obj.optLong("start_ms", obj.optLong("startMs", -1L))
                    val end = obj.optLong("end_ms", obj.optLong("endMs", -1L))
                    if (start < 0L || end <= start) continue
                    add(DesktopSkipSegment(start, end, obj.optString("category", "sponsor")))
                }
            }
        }

        /** Returns the segment endMs if [positionMs] falls inside a SponsorBlock skip segment, else null. */
        fun findSkipTarget(positionMs: Long, segments: List<DesktopSkipSegment>): DesktopSkipSegment? =
            segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 500L }

        /** Returns the index of the active synced lyric line for [positionMs], or -1 if before first line. */
        fun activeLyricIndex(positionMs: Long, lines: List<DesktopLyricsLine>): Int {
            var idx = -1
            for (i in lines.indices) {
                if (lines[i].timeMs <= positionMs) idx = i else break
            }
            return idx
        }
    }
}
