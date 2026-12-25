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

/**
 * Centralized `faserf-app://` deep-link router preserving path segments and query parameters
 * across `FaserfEcosystemHost.handleIncomingIntent`, `FaserfOverlayHost.openDocsUrl`,
 * Android TV preview channels, shortcuts, and plugin shelves.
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
            return dispatchHttpLink(uri, ecosystem, standalone)
        }
        if (scheme == "homeassistant") {
            ecosystem.openSurfaceById("settings", standalone = standalone)
            return true
        }
        if (scheme == "smarthome-launcher") {
            val target = uri.host.orEmpty().ifBlank { uri.pathSegments.firstOrNull().orEmpty() }.lowercase()
            return if (target.isNotBlank()) ecosystem.openSurfaceById(target, standalone = standalone) else false
        }
        if (scheme != "faserf-app") return false
        val host = uri.host.orEmpty().ifBlank { uri.pathSegments.firstOrNull().orEmpty() }.lowercase()
        val firstSeg = uri.pathSegments.firstOrNull()?.lowercase().orEmpty()

        return when (host) {
            "store", "plugins", "plugin_store" -> {
                val appId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: if (firstSeg == "app") uri.pathSegments.getOrNull(1)?.takeIf { it.isNotBlank() } else null
                val tab = when {
                    appId != null || firstSeg == "app" || firstSeg == "apps" -> "apps"
                    firstSeg.isNotBlank() -> firstSeg
                    else -> uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() }
                }
                ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = tab, initialAppId = appId), standalone)
                true
            }
            "app-store", "app_store", "appstore" -> {
                val appId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() && it != "details" }
                ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "apps", initialAppId = appId), standalone)
                true
            }
            "streaming-hub", "streaming_hub", "streaming" -> {
                ecosystem.openOverlay(EcosystemOverlay.StreamingHub, standalone)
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
            "cinema" -> dispatchCinema(context, uri, firstSeg, ecosystem, standalone)
            "video" -> dispatchVideo(context, uri, firstSeg, ecosystem, standalone)
            "music", "media_hub" -> {
                ecosystem.openOverlay(EcosystemOverlay.Music, standalone)
                true
            }
            "notification-blocker", "notification_blocker", "notif-blocker" -> {
                ecosystem.openOverlay(EcosystemOverlay.NotificationBlocker, standalone)
                true
            }
            "ai-notifications", "ai_notifications", "notif-hub", "notification-hub" -> {
                val cluster = uri.getQueryParameter("cluster")
                ecosystem.openOverlay(EcosystemOverlay.AiNotificationHub(cluster), standalone)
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

    /** Routes verified public & private HTTP(S) App Links into the appropriate launcher overlay. */
    fun resolveHttpTarget(host: String, privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST): String? {
        val h = host.trim().lowercase().removePrefix("www.")
        if (h.isEmpty()) return null
        return when {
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
                    sub.startsWith("code") || sub.startsWith("wiki") -> "settings"
                    else -> "settings"
                }
            }
            else -> null
        }
    }

    private fun dispatchHttpLink(
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val target = resolveHttpTarget(uri.host.orEmpty()) ?: return false
        return when (target) {
            "video" -> {
                ecosystem.openOverlay(EcosystemOverlay.Video(), standalone)
                true
            }
            "music" -> {
                ecosystem.openOverlay(EcosystemOverlay.Music, standalone)
                true
            }
            "messaging_hub" -> {
                ecosystem.openOverlay(EcosystemOverlay.MessagingHub(), standalone)
                true
            }
            "cinema" -> {
                ecosystem.openOverlay(EcosystemOverlay.Cinema(), standalone)
                true
            }
            else -> ecosystem.openSurfaceById(target, standalone = standalone)
        }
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
                    initialVideoId = if (isDirectPlay) videoId else null,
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
                    .onFailure { FaserfLogger.w(TAG, "External YouTube launch failed for $videoId", it) }
                return true
            }
        }
        return false
    }
}
