// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import de.faserf.mediacore.cache.BackgroundBudget
import de.faserf.mediacore.cache.PredictiveCachePlanner
import de.faserf.mediacore.cache.PrefetchRequest
import de.faserf.mediacore.cache.PrefetchTier
import de.faserf.mediacore.podcast.PodcastEngine
import de.faserf.mediacore.radio.DynamicRadioTuner
import de.faserf.mediacore.radio.RadioMood
import de.faserf.mediacore.radio.RadioTunerConfig
import de.faserf.mediacore.radio.RadioVariety
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())

private fun httpGetJson(url: String, token: String): JSONObject {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 6_000
        readTimeout = 12_000
        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
    }
    return try {
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (text.isBlank()) JSONObject() else JSONObject(text)
    } finally {
        conn.disconnect()
    }
}

private fun httpPostJson(url: String, body: JSONObject, token: String): JSONObject {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 6_000
        readTimeout = 15_000
        setRequestProperty("Content-Type", "application/json")
        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
    }
    return try {
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (text.isBlank()) JSONObject() else JSONObject(text)
    } finally {
        conn.disconnect()
    }
}

private fun parseTrackObj(o: JSONObject): PlaybackTrack = PlaybackTrack(
    id = o.optString("id", o.optString("track_id")),
    uri = o.optString("stream_url", o.optString("uri")),
    title = o.optString("title", "Untitled"),
    artist = o.optString("artist", "Unknown Artist"),
    album = o.optString("album", ""),
    artworkUrl = o.optString("artwork_url", o.optString("artwork")),
    durationMs = (o.optDouble("duration_s", 0.0) * 1000.0).toLong(),
    source = o.optString("source", "media_hub"),
)

/** Registers an [AudioDeviceCallback] to auto-load per-device Audio Lab profiles on route changes. */
fun FaserfPlaybackController.registerAudioDeviceAutoSwitch(context: Context): AudioDeviceCallback? {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
    val cb = object : AudioDeviceCallback() {
        private fun applyCurrentRoute() {
            val route = PerDeviceAudioProfileStore.detectActiveRoute(context)
            _uiState.value = _uiState.value.copy(activeAudioRoute = route)
            PerDeviceAudioProfileStore.loadProfile(context, route)?.let { prof ->
                updateAudioLab { cur ->
                    cur.copy(
                        bands = cur.bands.mapIndexed { idx, b -> b.copy(gainDb = prof.eqGainsDb.getOrElse(idx) { 0f }) },
                        lufsTarget = prof.lufsTarget,
                        speedRate = prof.speedRate,
                        pitchSemitones = prof.pitchSemitones,
                    )
                }
            }
        }

        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = applyCurrentRoute()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = applyCurrentRoute()
    }
    am.registerAudioDeviceCallback(cb, null)
    return cb
}

fun FaserfPlaybackController.translateCurrentLyrics(targetLang: String = "en") {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    val lines = _uiState.value.lyrics.map { it.text }
    if (base.isBlank() || lines.isEmpty()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("lines", JSONArray(lines)).put("target_lang", targetLang)
            val res = httpPostJson("$base/api/v1/lyrics/translate", body, token)
            val arr = res.optJSONArray("lines") ?: res.optJSONArray("translations") ?: JSONArray()
            val out = buildList {
                for (i in 0 until arr.length()) {
                    val el = arr.opt(i)
                    add(if (el is JSONObject) el.optString("translation", el.optString("text", "")) else el?.toString().orEmpty())
                }
            }
            _uiState.value = _uiState.value.copy(lyricsTranslations = out)
        }
    }
}

fun FaserfPlaybackController.loadRelatedTracks() {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    val track = _uiState.value.track ?: return
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val q = "title=${enc(track.title)}&artist=${enc(track.artist)}&album=${enc(track.album)}&track_id=${enc(track.id)}"
            val res = httpGetJson("$base/api/v1/music/related?$q", token)
            val arr = res.optJSONArray("similar_tracks") ?: JSONArray()
            val tracks = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(parseTrackObj(it)) }
                }
            }
            val creditsObj = res.optJSONObject("credits")
            val credits = if (creditsObj != null) {
                listOfNotNull(
                    creditsObj.optString("primary_artist").takeIf { it.isNotBlank() }?.let { "Artist: $it" },
                    creditsObj.optString("album").takeIf { it.isNotBlank() }?.let { "Album: $it" },
                ).joinToString(" · ")
            } else ""
            _uiState.value = _uiState.value.copy(relatedTracks = tracks, relatedCredits = credits)
        }
    }
}

fun FaserfPlaybackController.loadMusicSamples(limit: Int = 20) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val res = httpGetJson("$base/api/v1/music/samples?limit=$limit", token)
            val arr = res.optJSONArray("samples") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(parseTrackObj(it)) }
                }
            }
            _uiState.value = _uiState.value.copy(samplesFeed = items)
        }
    }
}

fun FaserfPlaybackController.startTunedRadio(
    seedArtists: List<String>,
    variety: RadioVariety = RadioVariety.BLEND,
    mood: RadioMood = RadioMood.ANY,
) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val cfg = RadioTunerConfig(seedArtists = seedArtists, variety = variety, mood = mood)
    val qs = DynamicRadioTuner.buildQueryParams(cfg).entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val res = httpGetJson("$base/api/v1/music/radio-tuner?$qs", token)
            val arr = res.optJSONArray("tracks") ?: JSONArray()
            val tracks = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(parseTrackObj(it)) }
                }
            }
            if (tracks.isNotEmpty()) {
                _uiState.value = _uiState.value.copy(
                    statusMessage = DynamicRadioTuner.buildStationTitle(cfg),
                )
                playTrack(tracks.first(), tracks)
            }
        }
    }
}

fun FaserfPlaybackController.loadReplayAndMixes() {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val stats = httpGetJson("$base/api/v1/stats/replay", token)
            val headline = stats.optString("headline", "${stats.optInt("total_plays", 0)} plays · ${stats.optInt("total_minutes", 0)} min")
            _uiState.value = _uiState.value.copy(replaySummary = headline)
        }
    }
}

fun FaserfPlaybackController.triggerAiDjAndAsk(prompt: String = "") {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    val ui = _uiState.value
    scope.launch(Dispatchers.IO) {
        runCatching {
            if (prompt.isBlank()) {
                val curObj = ui.track?.let { JSONObject().put("title", it.title).put("artist", it.artist) }
                val res = httpPostJson("$base/api/v1/music/ai-dj/commentary", JSONObject().put("current_track", curObj), token)
                _uiState.value = _uiState.value.copy(aiDjCommentary = res.optString("commentary"))
            } else {
                val res = httpPostJson("$base/api/v1/music/ask", JSONObject().put("prompt", prompt), token)
                _uiState.value = _uiState.value.copy(askMusicAnswer = res.optString("answer"))
            }
        }
    }
}

fun FaserfPlaybackController.scrobbleEvent(track: PlaybackTrack, completed: Boolean, listenedSec: Double = 0.0) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    val endpoint = if (completed) "/api/v1/scrobble/submit" else "/api/v1/scrobble/now-playing"
    scope.launch(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("title", track.title)
                .put("artist", track.artist)
                .put("album", track.album)
                .put("duration_sec", (track.durationMs / 1000L).toInt())
                .put("listened_sec", listenedSec)
            httpPostJson("$base$endpoint", body, token)
        }
    }
}

fun FaserfPlaybackController.loadPodcastFeed(feedUrl: String) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank() || !feedUrl.startsWith("https://")) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val res = httpGetJson("$base/api/v1/podcasts/feed?url=${enc(feedUrl)}", token)
            val arr = res.optJSONArray("episodes") ?: JSONArray()
            val eps = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        de.faserf.mediacore.podcast.PodcastEpisode(
                            id = o.optString("id"),
                            feedUrl = feedUrl,
                            title = o.optString("title"),
                            audioUrl = o.optString("audio_url"),
                            durationSec = o.optLong("duration_s", 0L),
                            artworkUrl = o.optString("artwork_url"),
                            completed = o.optBoolean("completed", false),
                        ),
                    )
                }
            }
            _uiState.value = _uiState.value.copy(podcastEpisodes = eps)
        }
    }
}

fun FaserfPlaybackController.appendExtensionLog(entry: String) {
    val updated = (_uiState.value.extensionConsoleLogs + entry).takeLast(50)
    _uiState.value = _uiState.value.copy(extensionConsoleLogs = updated)
}

fun FaserfPlaybackController.planUpcomingCacheTracks(): List<PlaybackTrack> {
    val ui = _uiState.value
    if (ui.queue.isEmpty()) return emptyList()
    val curIdx = ui.queue.indexOfFirst { it.id == ui.track?.id }.coerceAtLeast(0)
    val upcoming = ui.queue.drop(curIdx + 1)
    if (upcoming.isEmpty()) return emptyList()
    val byId = upcoming.associateBy { it.id }
    val candidates = upcoming.mapIndexed { idx, track ->
        val tier = if (idx == 0) PrefetchTier.NEXT else PrefetchTier.QUEUE_HEAD
        PrefetchRequest(trackId = track.id, tier = tier, estimatedBytes = 8L * 1024L * 1024L)
    }
    return PredictiveCachePlanner().plan(
        candidates = candidates,
        budget = BackgroundBudget(),
        thermalStatus = 0,
        nowMs = System.currentTimeMillis(),
    ).mapNotNull { byId[it.trackId] }
}
