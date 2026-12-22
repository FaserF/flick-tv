package de.faserf.mediahub

import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class EcosystemMediaItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val source: String,
    val imageUrl: String,
    val streamUrl: String,
    val progress: Float = 0f,
)

data class IptvChannelItem(
    val id: String,
    val number: String,
    val name: String,
    val currentProgram: String,
    val logoUrl: String,
    val streamUrl: String,
)

data class SeerrDiscoverItem(
    val id: Int,
    val mediaType: String,
    val title: String,
    val overview: String,
    val posterUrl: String,
    val status: Int,
)

data class MediaHubAudioPrefs(
    val crossfadeSeconds: Int = 4,
    val djMixEnabled: Boolean = false,
    val gaplessPreload: Boolean = true,
    val normalizeVolume: Boolean = true,
)

/**
 * Hybrid ecosystem client talking to the extended `media-hub` add-on for discovery,
 * Jellyfin Continue Watching, Jellyfin IPTV channels/EPG, Seerr discovery/requests,
 * and native Audio Engine prefs (crossfade, DJ mix, gapless preload, normalize).
 * Video playback streams directly to ExoPlayer/Media3 (zero double-transcoding). Zero Plex.
 */
class MediaHubEcosystemClient(
    private val configStore: EcosystemConfigStore,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
) {
    private fun authReq(url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        val token = configStore.current.mediaHubToken
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return builder
    }

    suspend fun fetchJellyfinContinueWatching(): List<EcosystemMediaItem> = withContext(Dispatchers.IO) {
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext emptyList()
        runCatching {
            http.newCall(authReq("$base/api/v1/ecosystem/jellyfin/continue-watching").build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                buildList {
                    for (i in 0 until items.length()) {
                        val o = items.optJSONObject(i) ?: continue
                        val pos = o.optLong("position_ticks", 0L)
                        val dur = o.optLong("runtime_ticks", 0L)
                        add(
                            EcosystemMediaItem(
                                id = o.optString("id"),
                                title = o.optString("title"),
                                subtitle = o.optString("series_name").ifBlank { o.optString("type") },
                                source = "jellyfin",
                                imageUrl = o.optString("backdrop_url").ifBlank { o.optString("image_url") },
                                streamUrl = o.optString("hls_url").ifBlank { o.optString("stream_url") },
                                progress = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f,
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchIptvChannels(): List<IptvChannelItem> = withContext(Dispatchers.IO) {
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext emptyList()
        runCatching {
            http.newCall(authReq("$base/api/v1/ecosystem/iptv/channels").build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("channels") ?: JSONArray()
                buildList {
                    for (i in 0 until items.length()) {
                        val o = items.optJSONObject(i) ?: continue
                        add(
                            IptvChannelItem(
                                id = o.optString("id"),
                                number = o.optString("number"),
                                name = o.optString("name"),
                                currentProgram = o.optString("current_program"),
                                logoUrl = o.optString("logo_url"),
                                streamUrl = o.optString("stream_url"),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchSeerrDiscover(kind: String = "trending"): List<SeerrDiscoverItem> = withContext(Dispatchers.IO) {
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext emptyList()
        runCatching {
            http.newCall(authReq("$base/api/v1/ecosystem/seerr/discover?kind=$kind").build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: JSONArray()
                buildList {
                    for (i in 0 until items.length()) {
                        val o = items.optJSONObject(i) ?: continue
                        add(
                            SeerrDiscoverItem(
                                id = o.optInt("id"),
                                mediaType = o.optString("media_type", "movie"),
                                title = o.optString("title"),
                                overview = o.optString("overview"),
                                posterUrl = o.optString("poster_url"),
                                status = o.optInt("status", 1),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun submitSeerrRequest(item: SeerrDiscoverItem): Boolean = withContext(Dispatchers.IO) {
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext false
        val body = JSONObject()
            .put("media_type", item.mediaType)
            .put("media_id", item.id)
            .toString()
            .toRequestBody("application/json".toMediaType())
        runCatching {
            http.newCall(authReq("$base/api/v1/ecosystem/seerr/request").post(body).build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun fetchAudioPrefs(): MediaHubAudioPrefs? = withContext(Dispatchers.IO) {
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext null
        runCatching {
            http.newCall(authReq("$base/api/settings").build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val o = JSONObject(resp.body?.string().orEmpty())
                val s = o.optJSONObject("settings") ?: o
                MediaHubAudioPrefs(
                    crossfadeSeconds = s.optInt("crossfade_s", configStore.current.crossfadeSeconds).coerceIn(0, 12),
                    djMixEnabled = s.optBoolean("dj_mix_enabled", configStore.current.djMixEnabled),
                    gaplessPreload = s.optBoolean("gapless_preload", configStore.current.gaplessPreload),
                    normalizeVolume = s.optBoolean("normalize_volume", configStore.current.normalizeVolume),
                )
            }
        }.getOrNull()
    }

    suspend fun pushAudioPrefs(prefs: MediaHubAudioPrefs): Boolean = withContext(Dispatchers.IO) {
        configStore.update {
            it.copy(
                crossfadeSeconds = prefs.crossfadeSeconds.coerceIn(0, 12),
                djMixEnabled = prefs.djMixEnabled,
                gaplessPreload = prefs.gaplessPreload,
                normalizeVolume = prefs.normalizeVolume,
            )
        }
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext false
        val body = JSONObject()
            .put("crossfade_s", prefs.crossfadeSeconds.coerceIn(0, 12))
            .put("dj_mix_enabled", prefs.djMixEnabled)
            .put("gapless_preload", prefs.gaplessPreload)
            .put("normalize_volume", prefs.normalizeVolume)
            .toString()
            .toRequestBody("application/json".toMediaType())
        runCatching {
            http.newCall(authReq("$base/api/settings").put(body).build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}
