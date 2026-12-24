package de.faserf.mediahub.controller

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerHttpTransport
import de.faserf.cinemaproto.api.MusicApi
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.designsystem.lyrics.LyricWord
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight browse snapshot for Jellyfin & Emby music libraries.
 */
data class ServerMusicSnapshot(
    val serverName: String = "",
    val serverKind: MediaServerKind = MediaServerKind.JELLYFIN,
    val artists: List<MediaItem> = emptyList(),
    val albums: List<MediaItem> = emptyList(),
    val tracks: List<PlaybackTrack> = emptyList(),
    val error: String = "",
)

/**
 * Bridges `de.faserf:cinema-protocol-core` [MusicApi] for native Jellyfin/Emby
 * music browsing, Instant Mix, bitrate presets, and synced `/Audio/{id}/Lyrics`.
 */
class JellyfinMusicRepository(
    private val configProvider: () -> MediaServerConfig?,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private var cachedKey: String = ""
    private var cachedMusicApi: MusicApi? = null
    private val resolvedUserIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    val isConfigured: Boolean
        get() = configProvider() != null

    fun currentConfig(): MediaServerConfig? = configProvider()

    private suspend fun resolveUserIdIfNeeded(cfg: MediaServerConfig): MediaServerConfig {
        val existing = cfg.userId?.trim().orEmpty()
        if (existing.isNotEmpty() && !existing.equals("me", ignoreCase = true)) {
            return cfg
        }
        val base = cfg.baseUrls.firstOrNull()?.trim()?.trimEnd('/').orEmpty()
        val token = cfg.token?.trim().orEmpty()
        if (base.isBlank() || token.isBlank()) return cfg
        val cacheKey = "$base|${token.hashCode()}"
        resolvedUserIds[cacheKey]?.let { return cfg.copy(userId = it) }
        val resolved = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$base/${"Users"}/Me")
                    .header("X-Emby-Token", token)
                    .header("Authorization", "MediaBrowser Token=\"$token\"")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val id = JSONObject(resp.body?.string().orEmpty()).optString("Id").trim()
                    id.takeIf { it.isNotEmpty() }
                }
            }.onFailure {
                FaserfLogger.w(TAG, "Failed to resolve Users/Me UUID", it)
            }.getOrNull()
        }
        if (resolved != null) {
            resolvedUserIds[cacheKey] = resolved
            return cfg.copy(userId = resolved)
        }
        return cfg
    }

    private fun musicApi(cfgOverride: MediaServerConfig? = null): MusicApi? {
        val raw = cfgOverride ?: configProvider() ?: return null
        val base = raw.baseUrls.firstOrNull()?.trim()?.trimEnd('/').orEmpty()
        val cachedUid = resolvedUserIds["$base|${raw.token?.trim().orEmpty().hashCode()}"]
        val cfg = if (!cachedUid.isNullOrBlank() && (raw.userId.isNullOrBlank() || raw.userId.equals("me", ignoreCase = true))) {
            raw.copy(userId = cachedUid)
        } else raw
        val key = "${cfg.id}|${cfg.baseUrls.joinToString(",")}|${cfg.userId}|${cfg.token.hashCode()}"
        if (key == cachedKey && cachedMusicApi != null) return cachedMusicApi
        val transport = MediaServerHttpTransport(cfg, httpClient = httpClient)
        return MusicApi(transport).also {
            cachedKey = key
            cachedMusicApi = it
        }
    }

    suspend fun loadOverview(limit: Int = 40): ServerMusicSnapshot {
        val rawCfg = configProvider() ?: return ServerMusicSnapshot(error = "No Jellyfin/Emby server configured.")
        val cfg = resolveUserIdIfNeeded(rawCfg)
        val api = musicApi(cfg) ?: return ServerMusicSnapshot(error = "Music client unavailable.")
        return try {
            val artists = api.getArtists(limit = limit).items
            val albums = api.getAlbums(limit = limit).items
            val tracks = api.getTracks(limit = limit).items.map { it.toPlaybackTrack(cfg.kind) }
            ServerMusicSnapshot(
                serverName = cfg.name,
                serverKind = cfg.kind,
                artists = artists,
                albums = albums,
                tracks = tracks,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Failed to load Jellyfin/Emby music overview", ex)
            ServerMusicSnapshot(serverName = cfg.name, serverKind = cfg.kind, error = ex.message.orEmpty().ifBlank { "Music load failed." })
        }
    }

    suspend fun getAlbumTracks(albumId: String, limit: Int = 200): List<PlaybackTrack> {
        val rawCfg = configProvider() ?: return emptyList()
        val cfg = resolveUserIdIfNeeded(rawCfg)
        val api = musicApi(cfg) ?: return emptyList()
        return safeList("getAlbumTracks") {
            api.getTracks(albumId = albumId, limit = limit).items.map { it.toPlaybackTrack(cfg.kind) }
        }
    }

    suspend fun getArtistTracks(artistId: String, limit: Int = 100): List<PlaybackTrack> {
        val rawCfg = configProvider() ?: return emptyList()
        val cfg = resolveUserIdIfNeeded(rawCfg)
        val api = musicApi(cfg) ?: return emptyList()
        return safeList("getArtistTracks") {
            api.getTracks(artistId = artistId, limit = limit).items.map { it.toPlaybackTrack(cfg.kind) }
        }
    }

    suspend fun getInstantMix(seedItemId: String, limit: Int = 50): List<PlaybackTrack> {
        val rawCfg = configProvider() ?: return emptyList()
        val cfg = resolveUserIdIfNeeded(rawCfg)
        val api = musicApi(cfg) ?: return emptyList()
        return safeList("getInstantMix") {
            api.getInstantMix(seedItemId, limit = limit).map { it.toPlaybackTrack(cfg.kind) }
        }
    }

    suspend fun fetchLyrics(trackId: String): List<LyricLine> {
        val rawCfg = configProvider() ?: return emptyList()
        val api = musicApi(resolveUserIdIfNeeded(rawCfg)) ?: return emptyList()
        return try {
            val res = api.getLyrics(trackId) ?: return emptyList()
            res.lines.mapIndexed { idx, line ->
                val start = line.startMs ?: (idx * 3_000L)
                val nextStart = res.lines.getOrNull(idx + 1)?.startMs ?: (start + 4_000L)
                LyricLine(
                    startMs = start,
                    endMs = nextStart.coerceAtLeast(start + 500L),
                    text = line.text,
                    words = emptyList(),
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Failed to fetch lyrics for $trackId", ex)
            emptyList()
        }
    }

    fun buildStreamUrl(trackId: String, preset: MusicBitratePreset): String? {
        val api = musicApi() ?: return null
        return runCatching { api.buildAudioStreamUrl(trackId, preset) }
            .onFailure { FaserfLogger.w(TAG, "Failed to build audio stream URL for $trackId", it) }
            .getOrNull()
    }

    private suspend fun safeList(op: String, block: suspend () -> List<PlaybackTrack>): List<PlaybackTrack> =
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Jellyfin/Emby $op failed", ex)
            emptyList()
        }

    companion object {
        private const val TAG = "JellyfinMusicRepo"

        /**
         * Derives a [MediaServerConfig] from legacy [FaserfRuntimeConfig] fields when
         * a dedicated multi-server vault entry is not supplied.
         */
        fun configFromRuntime(cfg: FaserfRuntimeConfig): MediaServerConfig? {
            val url = cfg.jellyfinUrl.trim().trimEnd('/')
            val token = cfg.jellyfinApiKey.trim()
            if (url.isBlank() || token.isBlank()) return null
            val deviceId = cfg.deviceId.ifBlank { "faserf-music" }
            return MediaServerConfig(
                id = "runtime-jellyfin",
                name = "Jellyfin",
                kind = MediaServerKind.JELLYFIN,
                baseUrls = listOf(url),
                userId = "me",
                userName = cfg.deviceName,
                deviceId = deviceId,
                token = token,
            )
        }
    }
}

private fun MediaItem.toPlaybackTrack(kind: MediaServerKind): PlaybackTrack = PlaybackTrack(
    id = id,
    uri = id,
    title = name,
    artist = artists.firstOrNull().orEmpty(),
    album = albumName.orEmpty(),
    artworkUrl = primaryImageUrl.orEmpty(),
    durationMs = runTimeMs ?: 0L,
    source = kind.name.lowercase(),
)
