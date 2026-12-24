package de.faserf.mediahub.controller

import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RadioStationItem(
    val stationUuid: String,
    val name: String,
    val streamUrl: String,
    val country: String = "",
    val codec: String = "MP3",
    val bitrate: Int = 0,
    val favicon: String = "",
)

data class LocalAudioItem(
    val id: String,
    val title: String,
    val artist: String,
    val uri: String,
    val durationMs: Long,
)

/**
 * Provides HTTPS-only Radio Browser lookup, local offline cache tracking, and MediaStore audio scan.
 */
class RadioAndOfflineRepository(
    private val context: Context,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
) {
    private val offlineDir: File
        get() = File(context.filesDir, "media_offline_cache").apply { mkdirs() }

    suspend fun fetchTopStations(limit: Int = 30): List<RadioStationItem> = withContext(Dispatchers.IO) {
        fetchStations("/api/v1/radio/top?limit=$limit")
    }

    suspend fun searchStations(query: String): List<RadioStationItem> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        fetchStations("/api/v1/radio/search?q=$q&limit=30")
    }

    private fun fetchStations(path: String): List<RadioStationItem> {
        val base = baseUrlProvider().trimEnd('/')
        if (base.isBlank()) return emptyList()
        return runCatching {
            val conn = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                val tok = tokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching emptyList()
                val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("stations") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val url = o.optString("stream_url").trim()
                    if (!url.startsWith("https://")) return@mapNotNull null
                    RadioStationItem(
                        stationUuid = o.optString("stationuuid", url),
                        name = o.optString("name", "Radio Station"),
                        streamUrl = url,
                        country = o.optString("country"),
                        codec = o.optString("codec", "MP3"),
                        bitrate = o.optInt("bitrate", 0),
                        favicon = o.optString("favicon"),
                    )
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchSongMeaning(title: String, artist: String): String = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trimEnd('/')
        if (base.isBlank() || title.isBlank()) return@withContext ""
        runCatching {
            val t = URLEncoder.encode(title, "UTF-8")
            val a = URLEncoder.encode(artist, "UTF-8")
            val conn = (URL("$base/api/v1/lyrics/meaning?title=$t&artist=$a").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                val tok = tokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching ""
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                if (!json.optBoolean("found", false)) "" else json.optString("summary")
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")
    }

    suspend fun scanLocalAudio(): List<LocalAudioItem> = withContext(Dispatchers.IO) {
        val out = mutableListOf<LocalAudioItem>()
        runCatching {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
            )
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (cursor.moveToNext() && out.size < 200) {
                    val id = cursor.getLong(idCol)
                    out += LocalAudioItem(
                        id = "local:$id",
                        title = cursor.getString(titleCol).orEmpty().ifBlank { "Track $id" },
                        artist = cursor.getString(artistCol).orEmpty().ifBlank { "Local Audio" },
                        uri = "${MediaStore.Audio.Media.EXTERNAL_CONTENT_URI}/$id",
                        durationMs = cursor.getLong(durCol),
                    )
                }
            }
        }
        out
    }

    fun listOfflineFiles(): List<File> =
        offlineDir.listFiles()?.filter { it.isFile && it.length() > 0 }?.sortedByDescending { it.lastModified() }.orEmpty()

    suspend fun downloadTrackOffline(trackId: String, streamUrl: String): Boolean = withContext(Dispatchers.IO) {
        val safeName = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
        val target = File(offlineDir, "$safeName.audio")
        runCatching {
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                val tok = tokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching false
                conn.inputStream.use { inp -> target.outputStream().use { out -> inp.copyTo(out) } }
                target.length() > 0
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }
}
