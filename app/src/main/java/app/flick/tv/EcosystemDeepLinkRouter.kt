// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoSettingsConfig
import java.net.URI
import java.net.URLDecoder

internal data class ParsedHttpDeepLink(
    val target: String,
    val videoId: String? = null,
    val trackId: String? = null,
    val movieId: String? = null,
)

/**
 * Centralized deep-link router for `faserf-app://`, `smarthome-launcher://`, `homeassistant://`,
 * and verified `http(s)://` App Links preserving videoId, trackId, and movieId payloads.
 */
internal object EcosystemDeepLinkRouter {
    private const val TAG = "DeepLinkRouter"

    fun dispatch(
        context: Context,
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "http" || scheme == "https") {
            return dispatchHttpLink(context, uri, ecosystem, standalone)
        }
        if (scheme == "homeassistant") {
            ecosystem.openSurfaceById("settings", standalone = standalone)
            return true
        }
        if (scheme == "smarthome-launcher") {
            val target = uri.host.orEmpty().ifBlank { uri.pathSegments.firstOrNull().orEmpty() }.lowercase()
            if (target in setOf("store", "plugins", "plugin_store")) {
                return dispatchStoreDeepLink(uri, target, ecosystem, standalone)
            }
            return if (target.isNotBlank()) ecosystem.openSurfaceById(target, standalone = standalone) else false
        }
        if (scheme != "faserf-app") return false
        val host = uri.host.orEmpty().ifBlank { uri.pathSegments.firstOrNull().orEmpty() }.lowercase()
        val firstSeg = uri.pathSegments.firstOrNull()?.lowercase().orEmpty()

        return when (host) {
            "store", "plugins", "plugin_store" -> dispatchStoreDeepLink(uri, host, ecosystem, standalone)
            "app-store", "app_store", "appstore" -> {
                val appId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() && it != "details" }
                ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "apps", initialAppId = appId), standalone)
                true
            }
            "streaming-hub", "streaming_hub", "streaming" -> {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "streaming"), standalone)
                true
            }
            "search", "media-search" -> {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"), standalone)
                true
            }
            "messaging-hub", "messaging_hub", "messaging", "messages" -> {
                val threadId = uri.getQueryParameter("thread")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.MessagingHub(initialThreadId = threadId), standalone)
                true
            }
            "google-home", "google_home", "googlehome" -> {
                val focusId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.pathSegments.getOrNull(1)?.takeIf { it.isNotBlank() }
                val kind = firstSeg.takeIf { it in setOf("device", "event", "automation") }
                ecosystem.openOverlay(EcosystemOverlay.GoogleHome(initialFocusId = focusId, initialKind = kind), standalone)
                true
            }
            "virtual-android", "virtual_android", "cloud-android", "cloud_android" -> {
                val pkg = uri.getQueryParameter("pkg")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("package")?.takeIf { it.isNotBlank() }
                val tab = uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.VirtualAndroid(initialPackage = pkg, initialTab = tab), standalone)
                true
            }
            "agents", "agy", "antigravity" -> {
                ecosystem.openOverlay(
                    EcosystemOverlay.Agents(
                        entryId = uri.getQueryParameter("entry_id")?.takeIf { it.isNotBlank() },
                        sessionId = uri.getQueryParameter("session_id")?.takeIf { it.isNotBlank() },
                    ),
                    standalone,
                )
                true
            }
            "feed" -> EcosystemGlueHelpers.dispatchFeedDeepLink(uri, ecosystem)
            "media" -> {
                val tab = firstSeg.ifBlank { uri.getQueryParameter("tab").orEmpty() }.takeIf { it.isNotBlank() }
                val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
                val videoId = uri.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(
                    EcosystemOverlay.Media(
                        initialTab = tab,
                        initialItemId = itemId,
                        serverId = serverId,
                        initialVideoId = videoId,
                    ),
                    standalone,
                )
                true
            }
            "cinema" -> dispatchCinema(context, uri, firstSeg, ecosystem, standalone)
            "play" -> dispatchUniversalPlay(uri, ecosystem, standalone)
            "live" -> {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "live_offline"), standalone)
                true
            }
            "video" -> dispatchVideo(context, uri, firstSeg, ecosystem, standalone)
            "music", "media_hub" -> {
                val trackId = uri.getQueryParameter("trackId")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
                if (trackId != null) ecosystem.openMusicWithPayload(trackId, standalone)
                else ecosystem.openOverlay(EcosystemOverlay.Music, standalone)
                true
            }
            "shorts", "shorts_hub", "reels" -> {
                val urlOrId = uri.getQueryParameter("url")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
                val provider = uri.getQueryParameter("provider")?.takeIf { it.isNotBlank() }
                val tab = uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(
                    EcosystemOverlay.Shorts(initialUrlOrId = urlOrId, initialProvider = provider, initialTab = tab),
                    standalone,
                )
                true
            }
            "notification-blocker", "notification_blocker", "notif-blocker" -> {
                ecosystem.openOverlay(EcosystemOverlay.NotificationBlocker, standalone)
                true
            }
            "ai-notifications", "ai_notifications", "notif-hub", "notification-hub" -> {
                ecosystem.openOverlay(EcosystemOverlay.AiNotificationHub(uri.getQueryParameter("cluster")), standalone)
                true
            }
            "issue-reporter", "issue_reporter", "diagnostics" -> {
                ecosystem.openOverlay(EcosystemOverlay.IssueReporter, standalone)
                true
            }
            "routines", "automation", "automations" -> {
                ecosystem.openSurfaceById("routines", standalone = standalone)
                true
            }
            "nexscore" -> {
                val gameId = uri.getQueryParameter("game")?.takeIf { it.isNotBlank() }
                    ?: firstSeg.takeIf { it.isNotBlank() }
                val roomCode = uri.getQueryParameter("room")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.NexScore(initialGameId = gameId, initialRoomCode = roomCode), standalone)
                true
            }
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> {
                val targetHost = uri.getQueryParameter("host")?.takeIf { it.isNotBlank() }
                    ?: firstSeg.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.PcRemote(host = targetHost), standalone)
                true
            }
            "updates", "fleet_updates" -> {
                app.flick.tv.updates.UpdatesDeepLinkState.set(
                    tabParam = uri.getQueryParameter("tab"),
                    changelogParam = uri.getQueryParameter("changelog"),
                )
                ecosystem.openOverlay(EcosystemOverlay.Updates, standalone)
                true
            }
            else -> if (host.isNotBlank()) ecosystem.openSurfaceById(host, standalone = standalone) else false
        }
    }

    private fun dispatchStoreDeepLink(
        uri: Uri,
        host: String,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val segs = uri.pathSegments
        val firstSeg = segs.firstOrNull()?.lowercase().orEmpty()
        val pluginSlug = uri.getQueryParameter("plugin")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("slug")?.takeIf { it.isNotBlank() }
            ?: when {
                firstSeg == "plugin" || firstSeg == "plugins" -> segs.getOrNull(1)?.takeIf { it.isNotBlank() }
                host == "plugins" && firstSeg.isNotBlank() && firstSeg !in setOf("official", "audio", "audio_extensions", "github", "studio", "ai_studio", "apps") -> firstSeg
                else -> null
            }
        val appId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
            ?: if (firstSeg == "app") segs.getOrNull(1)?.takeIf { it.isNotBlank() } else null
        val tab = when {
            pluginSlug != null -> "official"
            firstSeg == "audio" || firstSeg == "audio_extensions" -> "audio_extensions"
            appId != null || firstSeg == "app" || firstSeg == "apps" -> "apps"
            firstSeg.isNotBlank() -> firstSeg
            else -> uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() }
        }
        ecosystem.openOverlay(
            EcosystemOverlay.StoreAndPlugins(initialTab = tab, initialAppId = appId, initialPluginSlug = pluginSlug),
            standalone,
        )
        return true
    }

    /** Routes verified public & private HTTP(S) App Links into the appropriate launcher target. */
    fun resolveHttpTarget(host: String, privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST): String? {
        val h = host.trim().lowercase().removePrefix("www.")
        if (h.isEmpty()) return null
        return when {
            h == "instagram.com" || h == "m.instagram.com" ||
                h == "tiktok.com" || h == "m.tiktok.com" || h == "vm.tiktok.com" || h == "vt.tiktok.com" -> "shorts"
            h == "youtube.com" || h == "m.youtube.com" || h == "youtu.be" -> "video"
            h == "music.youtube.com" || h == "open.spotify.com" -> "music"
            h == "t.me" || h == "wa.me" -> "messaging_hub"
            h == "imdb.com" || h == "themoviedb.org" -> "cinema"
            privateBaseHost.isNotBlank() && (h == privateBaseHost || h.endsWith(".$privateBaseHost")) -> {
                val sub = h.removeSuffix(".$privateBaseHost")
                when {
                    sub.startsWith("ha") -> "settings"
                    sub.startsWith("hermes") || sub.startsWith("jarvis") -> "hermes"
                    sub.startsWith("media") || sub.startsWith("music") -> "music"
                    sub.startsWith("jellyfin") || sub.startsWith("cinema") -> "cinema"
                    else -> "settings"
                }
            }
            else -> null
        }
    }

    /**
     * Pure JVM-testable HTTP(S) App Link parser extracting `videoId`, `trackId`, or `movieId`
     * from `youtu.be/<id>`, `youtube.com/watch?v=<id>`, `open.spotify.com/track/<id>`,
     * `music.youtube.com/watch?v=<id>`, `themoviedb.org/movie/<id>`, and `imdb.com/title/<id>`.
     */
    fun parseHttpDeepLink(rawUrl: String, privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST): ParsedHttpDeepLink? {
        val parsed = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = parsed.host?.trim()?.lowercase()?.removePrefix("www.").orEmpty()
        val target = resolveHttpTarget(host, privateBaseHost) ?: return null
        val segs = parsed.path.orEmpty().split('/').filter { it.isNotBlank() }
        val query = parseQueryParams(parsed.rawQuery.orEmpty())
        val isYouTubeShortPath = (host == "youtube.com" || host == "m.youtube.com") &&
            segs.firstOrNull().equals("shorts", ignoreCase = true)
        val effectiveTarget = if (isYouTubeShortPath) "shorts" else target

        val videoId = when (host) {
            "youtu.be" -> segs.firstOrNull()
            "youtube.com", "m.youtube.com" -> query["v"]
                ?: if (segs.firstOrNull() in setOf("shorts", "live", "embed")) segs.getOrNull(1) else null
            else -> null
        }?.takeIf { it.isNotBlank() }

        val trackId = when (host) {
            "open.spotify.com" -> {
                val idx = segs.indexOfFirst { it in setOf("track", "album", "playlist", "episode") }
                if (idx >= 0) segs.getOrNull(idx + 1) else null
            }
            "music.youtube.com" -> query["v"] ?: query["list"]
            else -> null
        }?.takeIf { it.isNotBlank() }

        val movieId = when (host) {
            "themoviedb.org" -> {
                val idx = segs.indexOfFirst { it == "movie" || it == "tv" }
                if (idx >= 0) segs.getOrNull(idx + 1)?.substringBefore('-') else null
            }
            "imdb.com" -> {
                val idx = segs.indexOf("title")
                if (idx >= 0) segs.getOrNull(idx + 1) else null
            }
            else -> null
        }?.takeIf { it.isNotBlank() }

        return ParsedHttpDeepLink(target = effectiveTarget, videoId = videoId, trackId = trackId, movieId = movieId)
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else {
                val k = runCatching { URLDecoder.decode(part.substring(0, eq), "UTF-8") }.getOrDefault(part.substring(0, eq))
                val v = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault(part.substring(eq + 1))
                k to v
            }
        }.toMap()
    }

    private fun dispatchHttpLink(
        context: Context,
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val parsed = parseHttpDeepLink(uri.toString()) ?: return false
        return when (parsed.target) {
            "shorts" -> {
                ecosystem.openOverlay(
                    EcosystemOverlay.Shorts(
                        initialUrlOrId = parsed.videoId ?: uri.toString(),
                        initialProvider = when {
                            uri.host?.contains("instagram", ignoreCase = true) == true -> "instagram"
                            uri.host?.contains("tiktok", ignoreCase = true) == true -> "tiktok"
                            else -> "youtube"
                        },
                    ),
                    standalone,
                )
                true
            }
            "video" -> {
                val vid = parsed.videoId
                if (!vid.isNullOrBlank()) {
                    val videoSettings = VideoSettingsConfig.fromJson(ecosystem.configStore.current.videoSettingsJson)
                    if (videoSettings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
                        ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video", initialVideoId = vid), standalone)
                    } else {
                        ecosystem.openVideoOrBridge(vid)
                    }
                } else {
                    ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"), standalone)
                }
                true
            }
            "music" -> {
                if (!parsed.trackId.isNullOrBlank()) ecosystem.openMusicWithPayload(parsed.trackId, standalone)
                else ecosystem.openOverlay(EcosystemOverlay.Music, standalone)
                true
            }
            "messaging_hub" -> {
                ecosystem.openOverlay(EcosystemOverlay.MessagingHub(), standalone)
                true
            }
            "cinema" -> {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "cinema", initialItemId = parsed.movieId), standalone)
                true
            }
            else -> ecosystem.openSurfaceById(parsed.target, standalone = standalone)
        }
    }

    private fun dispatchUniversalPlay(
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
        val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
        val externalId = uri.getQueryParameter("tmdb")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("imdb")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("tvdb")?.takeIf { it.isNotBlank() }
        ecosystem.openOverlay(
            EcosystemOverlay.Media(
                initialTab = if (itemId != null || externalId != null) "cinema" else "for_you",
                initialItemId = itemId ?: externalId,
                serverId = serverId,
            ),
            standalone,
        )
        return true
    }

    private fun dispatchCinema(
        context: Context,
        uri: Uri,
        firstSeg: String,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
        val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
        val startMs = uri.getQueryParameter("startMs")?.toLongOrNull() ?: 0L
        if (firstSeg == "play" && itemId != null) {
            val launch = de.faserf.cinema.player.CinemaPlayerIntentBuilder.playItem(
                context = context,
                serverId = serverId.orEmpty(),
                itemId = itemId,
                startMs = startMs,
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }
                .onFailure { FaserfLogger.w(TAG, "Cinema direct play failed for $itemId", it) }
            return true
        }
        ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId, serverId = serverId), standalone)
        return true
    }

    private fun dispatchVideo(
        context: Context,
        uri: Uri,
        firstSeg: String,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val videoId = uri.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
        val startSec = (uri.getQueryParameter("startMs")?.toLongOrNull() ?: 0L) / 1000L
        val videoSettings = VideoSettingsConfig.fromJson(ecosystem.configStore.current.videoSettingsJson)
        if (videoSettings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
            val isDirectPlay = firstSeg == "play" && videoId != null
            ecosystem.openOverlay(
                EcosystemOverlay.Video(
                    initialVideoId = if (isDirectPlay) videoId else videoId,
                    finishOnEnded = isDirectPlay,
                ),
                standalone = standalone,
            )
            return true
        }
        val backend = VideoBridgeResolver.resolveActiveBackend(context, ecosystem.configStore.current.videoBackendPreference)
        if (backend != null) {
            val intent = if (firstSeg == "play" && videoId != null) {
                VideoBridgeIntentBuilder.buildVideoPlayIntent(
                    backend = backend,
                    urlOrId = videoId,
                    startSeconds = startSec,
                    finishOnEnded = true,
                )
            } else {
                VideoBridgeIntentBuilder.buildSetupLaunchIntent(context, backend)
            }
            if (intent != null) {
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { FaserfLogger.w(TAG, "External video launch failed for $videoId", it) }
                return true
            }
        }
        return false
    }
}
