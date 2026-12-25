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
        if (!uri.scheme.equals("faserf-app", ignoreCase = true)) return false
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
            "issue-reporter", "issue_reporter", "diagnostics" -> {
                ecosystem.openOverlay(EcosystemOverlay.IssueReporter, standalone)
                true
            }
            else -> if (host.isNotBlank()) ecosystem.openSurfaceById(host, standalone = standalone) else false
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
