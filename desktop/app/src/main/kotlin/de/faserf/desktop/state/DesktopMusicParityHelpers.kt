// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class DesktopPodcastEpisode(
    val id: String,
    val title: String,
    val audioUrl: String,
    val durationSec: Long = 0L,
    val artworkUrl: String = "",
    val completed: Boolean = false,
)

data class DesktopPodcastSubscription(
    val feedUrl: String,
    val title: String,
    val artworkUrl: String = "",
)

data class DesktopRelatedCredits(
    val similarTracks: List<DesktopMiniBarTrack> = emptyList(),
    val primaryArtist: String = "",
    val album: String = "",
    val contributors: List<String> = emptyList(),
)

/** Clean-room WebSocket client for `/api/ws/together/{room_id}` + Wave 2 Music Parity REST helpers. */
class DesktopMusicParityClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private var activeSocket: WebSocket? = null

    private fun url(baseUrl: String, path: String) = "${baseUrl.trimEnd('/')}$path"
    private fun enc(v: String) = URLEncoder.encode(v, StandardCharsets.UTF_8)
    private fun req(fullUrl: String, token: String): Request.Builder {
        val b = Request.Builder().url(fullUrl)
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    fun connectTogetherRoom(
        baseUrl: String,
        roomId: String,
        token: String = "",
        onRoomSync: (peers: List<String>, message: JSONObject) -> Unit,
        onStatus: (String) -> Unit,
    ): Boolean {
        disconnectTogetherRoom()
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty() || roomId.isBlank()) {
            onStatus("Media Hub URL required for Listen Together")
            return false
        }
        val wsBase = when {
            trimmed.startsWith("https://") -> "wss://${trimmed.removePrefix("https://")}"
            trimmed.startsWith("http://") -> "ws://${trimmed.removePrefix("http://")}"
            else -> "ws://$trimmed"
        }
        val wsUrl = "$wsBase/api/ws/together/${enc(roomId.trim())}"
        activeSocket = http.newWebSocket(
            req(wsUrl, token).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    onStatus("Connected to room $roomId")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching { JSONObject(text) }.onSuccess { msg ->
                        val room = msg.optJSONObject("room") ?: msg
                        val peersArr = room.optJSONArray("members") ?: room.optJSONArray("peers") ?: JSONArray()
                        val peers = buildList {
                            for (i in 0 until peersArr.length()) {
                                val p = peersArr.optString(i)
                                if (p.isNotBlank()) add(p)
                            }
                        }
                        onRoomSync(peers, msg)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    onStatus("Together disconnected: ${t.message ?: "error"}")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    onStatus("Left room $roomId")
                }
            },
        )
        return true
    }

    fun sendTogetherSync(positionSec: Double, isPlaying: Boolean, trackId: String, trackTitle: String) {
        val payload = JSONObject()
            .put("type", "sync")
            .put("position_ms", (positionSec * 1000.0).toLong())
            .put("is_playing", isPlaying)
            .put("track_id", trackId)
            .put("track_title", trackTitle)
        activeSocket?.send(payload.toString())
    }

    fun disconnectTogetherRoom() {
        activeSocket?.close(1000, "client_left")
        activeSocket = null
    }

    suspend fun translateLyrics(
        baseUrl: String,
        lines: List<String>,
        targetLang: String = "en",
        token: String = "",
    ): List<String> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || lines.isEmpty()) return@withContext emptyList()
        val body = JSONObject()
            .put("lines", JSONArray(lines))
            .put("target_lang", targetLang)
            .toString()
            .toRequestBody(jsonMedia)
        runCatching {
            http.newCall(req(url(baseUrl, "/api/v1/lyrics/translate"), token).post(body).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val obj = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                val arr = obj.optJSONArray("lines") ?: obj.optJSONArray("translations") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val el = arr.opt(i)
                        add(if (el is JSONObject) el.optString("translation", el.optString("text", "")) else el?.toString().orEmpty())
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchSongMeaning(baseUrl: String, title: String, artist: String, token: String = ""): String =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank() || title.isBlank()) return@withContext ""
            val q = "title=${enc(title)}&artist=${enc(artist)}"
            runCatching {
                http.newCall(req(url(baseUrl, "/api/v1/resolve/meaning?$q"), token).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use ""
                    val obj = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                    obj.optString("summary", obj.optString("meaning", obj.optString("description", "")))
                }
            }.getOrDefault("")
        }

    suspend fun fetchRelated(
        baseUrl: String,
        title: String,
        artist: String,
        album: String = "",
        trackId: String = "",
        token: String = "",
    ): DesktopRelatedCredits = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) return@withContext DesktopRelatedCredits()
        val q = "title=${enc(title)}&artist=${enc(artist)}&album=${enc(album)}&track_id=${enc(trackId)}"
        runCatching {
            http.newCall(req(url(baseUrl, "/api/v1/music/related?$q"), token).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use DesktopRelatedCredits()
                val obj = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                val arr = obj.optJSONArray("similar_tracks") ?: JSONArray()
                val tracks = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").ifBlank { continue }
                        add(
                            DesktopMiniBarTrack(
                                id = id,
                                title = o.optString("title", "Untitled"),
                                artist = o.optString("artist", artist),
                                album = o.optString("album", ""),
                                streamUrl = o.optString("stream_url", ""),
                                artworkUrl = o.optString("artwork_url", o.optString("artwork", "")),
                                durationSec = o.optDouble("duration_s", 0.0),
                            ),
                        )
                    }
                }
                val credits = obj.optJSONObject("credits") ?: JSONObject()
                val contribArr = credits.optJSONArray("contributors") ?: JSONArray()
                val contributors = buildList { for (i in 0 until contribArr.length()) add(contribArr.optString(i)) }
                DesktopRelatedCredits(tracks, credits.optString("primary_artist", artist), credits.optString("album", album), contributors)
            }
        }.getOrDefault(DesktopRelatedCredits())
    }

    suspend fun fetchSamples(baseUrl: String, limit: Int = 15, token: String = ""): List<DesktopMiniBarTrack> =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank()) return@withContext emptyList()
            runCatching {
                http.newCall(req(url(baseUrl, "/api/v1/music/samples?limit=$limit"), token).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("samples") ?: JSONArray()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(
                                DesktopMiniBarTrack(
                                    id = o.optString("id", "sample:$i"),
                                    title = o.optString("title", "Sample"),
                                    artist = o.optString("artist", "Artist"),
                                    streamUrl = o.optString("stream_url", ""),
                                    artworkUrl = o.optString("artwork_url", o.optString("artwork", "")),
                                    durationSec = o.optDouble("sample_duration_s", 25.0),
                                ),
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun fetchRadioTuner(
        baseUrl: String,
        seeds: List<String>,
        variety: String = "blend",
        mood: String = "any",
        token: String = "",
    ): List<DesktopMiniBarTrack> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) return@withContext emptyList()
        val q = "seeds=${enc(seeds.joinToString(","))}&variety=${enc(variety)}&mood=${enc(mood)}&limit=25"
        runCatching {
            http.newCall(req(url(baseUrl, "/api/v1/music/radio-tuner?$q"), token).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("tracks") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            DesktopMiniBarTrack(
                                id = o.optString("id", "rt:$i"),
                                title = o.optString("title", "Track"),
                                artist = o.optString("artist", "Artist"),
                                streamUrl = o.optString("stream_url", ""),
                                artworkUrl = o.optString("artwork_url", o.optString("artwork", "")),
                                durationSec = o.optDouble("duration_s", 0.0),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchPodcastSubscriptions(baseUrl: String, token: String = ""): List<DesktopPodcastSubscription> =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank()) return@withContext emptyList()
            runCatching {
                http.newCall(req(url(baseUrl, "/api/v1/podcasts/subscriptions"), token).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("subscriptions") ?: JSONArray()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(DesktopPodcastSubscription(o.optString("feed_url"), o.optString("title"), o.optString("artwork_url")))
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun fetchPodcastFeed(baseUrl: String, feedUrl: String, token: String = ""): List<DesktopPodcastEpisode> =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank() || feedUrl.isBlank()) return@withContext emptyList()
            runCatching {
                http.newCall(req(url(baseUrl, "/api/v1/podcasts/feed?url=${enc(feedUrl)}"), token).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" }).optJSONArray("episodes") ?: JSONArray()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(
                                DesktopPodcastEpisode(
                                    id = o.optString("id"),
                                    title = o.optString("title"),
                                    audioUrl = o.optString("audio_url"),
                                    durationSec = o.optLong("duration_s", 0L),
                                    artworkUrl = o.optString("artwork_url"),
                                    completed = o.optBoolean("completed", false),
                                ),
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun submitScrobble(
        baseUrl: String,
        endpoint: String,
        track: DesktopMiniBarTrack,
        listenedSec: Double = 0.0,
        token: String = "",
    ): Boolean = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || track.title.isBlank()) return@withContext false
        val body = JSONObject()
            .put("title", track.title)
            .put("artist", track.artist)
            .put("album", track.album)
            .put("duration_sec", track.durationSec.toInt())
            .put("listened_sec", listenedSec)
            .toString()
            .toRequestBody(jsonMedia)
        runCatching {
            http.newCall(req(url(baseUrl, endpoint), token).post(body).build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}
