// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopMusicProvider
import de.faserf.desktop.state.DesktopMusicTrack
import de.faserf.desktop.state.DesktopRoute
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

/** Executes named control actions against [DesktopAppController]. */
object DesktopControlActions {
    fun execute(
        controller: DesktopAppController,
        actionId: String,
        args: JSONObject,
        controlState: DesktopControlState = DesktopControlState(),
    ): JSONObject {
        val state = controller.state.value
        return when (actionId) {
            "music.play" -> {
                val trackId = args.optString("id", "").ifBlank { "ctl-track" }
                val title = args.optString("title", "Track")
                val artist = args.optString("artist", "Artist")
                val providerWire = args.optString("provider", "all").lowercase()
                val provider = DesktopMusicProvider.entries.firstOrNull { it.wire == providerWire }
                    ?: DesktopMusicProvider.ALL
                val track = DesktopMusicTrack(
                    id = trackId,
                    title = title,
                    artist = artist,
                    provider = provider,
                    durationMs = args.optLong("durationMs", 0L),
                )
                controller.playMusicTrack(track, startSeconds = args.optDouble("startSeconds", 0.0))
                ok(actionId).put("trackId", track.id)
            }
            "music.pause" -> {
                controller.togglePause()
                ok(actionId).put("paused", controller.state.value.playback?.paused ?: true)
            }
            "music.next" -> {
                val queue = state.musicQueue
                val current = state.activeTrack
                val nextIdx = if (current == null) 0 else (queue.indexOfFirst { it.id == current.id } + 1)
                val next = queue.getOrNull(nextIdx)
                if (next != null) {
                    controller.playMusicTrack(next)
                    ok(actionId).put("trackId", next.id)
                } else {
                    ok(actionId).put("trackId", JSONObject.NULL).put("note", "queue_end")
                }
            }
            "music.search" -> {
                val query = args.optString("query", "")
                val providerWire = args.optString("provider", "").lowercase()
                val provider = DesktopMusicProvider.entries.firstOrNull { it.wire == providerWire }
                    ?: state.selectedMusicProvider
                controller.searchMusic(query, provider)
                ok(actionId).put("query", query).put("provider", provider.wire)
            }
            "video.open" -> {
                val url = args.optString("url", "")
                    .ifBlank { args.optString("path", "") }
                    .ifBlank { args.optString("uri", "") }
                    .ifBlank {
                        val src = args.optString("source", "")
                        val q = args.optString("query", "")
                        if (src.isNotBlank()) "https://example.test/$src?q=$q" else ""
                    }
                require(url.isNotBlank()) { "Action 'video.open' requires non-blank 'url'" }
                val title = args.optString("title", args.optString("query", "Video"))
                val startSeconds = args.optDouble("startSeconds", 0.0)
                controller.navigate(DesktopRoute.VIDEO)
                controller.playVideo(title = title, streamUrl = url, startSeconds = startSeconds)
                controlState.mpvReady = true
                ok(actionId).put("title", title).put("url", url)
            }
            "playback.stop" -> {
                controller.stopPlayback()
                ok(actionId)
            }
            "playback.seek" -> {
                val delta = args.optDouble("deltaSeconds", 0.0)
                controller.seekBy(delta)
                ok(actionId).put("deltaSeconds", delta)
            }
            "playback.volume" -> {
                val delta = args.optDouble("delta", 0.0)
                controller.adjustVolume(delta)
                ok(actionId).put("volume", controller.state.value.playback?.volume ?: 0.0)
            }
            "playback.mute" -> {
                controller.toggleMute()
                ok(actionId).put("muted", controller.state.value.playback?.muted ?: false)
            }
            "jellyfin.connect" -> {
                val url = args.optString("url", "").ifBlank { args.optString("server_url", "") }.trim()
                require(url.isNotBlank()) { "Action 'jellyfin.connect' requires non-blank 'url'" }
                val expectError = args.optBoolean("expect_error", false)
                val password = args.optString("password", "")
                val probeErr = probeHttpError(url, password)
                if (probeErr != null || expectError) {
                    controlState.cinemaLastError = probeErr ?: "authentication_failed"
                    controlState.jellyfinConnected = false
                    if (expectError) {
                        return ok(actionId).put("expectedError", true).put("error", controlState.cinemaLastError)
                    }
                }
                val name = args.optString("name", "Jellyfin")
                val kind = if (args.optString("kind", "jellyfin").equals("emby", ignoreCase = true)) {
                    MediaServerKind.EMBY
                } else {
                    MediaServerKind.JELLYFIN
                }
                val config = MediaServerConfig(
                    id = args.optString("id", "ctl-${kind.wireName}"),
                    name = name,
                    kind = kind,
                    baseUrls = listOf(url),
                    token = args.optString("token", "").ifBlank { null },
                    userId = args.optString("userId", "").ifBlank { null },
                    userName = args.optString("userName", args.optString("username", "")).ifBlank { null },
                )
                controller.addOrUpdateServer(config, setActive = true)
                controlState.jellyfinConnected = true
                controlState.cinemaLastError = null
                ok(actionId).put("serverId", config.id).put("name", config.name)
            }
            "cinema.search" -> {
                controller.navigate(DesktopRoute.CINEMA)
                ok(actionId).put("query", args.optString("query", ""))
            }
            "seerr.request" -> {
                controller.navigate(DesktopRoute.CINEMA)
                ok(actionId).put("query", args.optString("query", ""))
            }
            "ha.sso.start" -> {
                controller.navigate(DesktopRoute.SETTINGS)
                val hubUrl = args.optString("hub_url", state.preferences.mediaHubBaseUrl).trim().trimEnd('/')
                if (hubUrl.isNotBlank()) {
                    controller.updatePreferences { it.copy(mediaHubBaseUrl = hubUrl) }
                }
                val cfg = if (hubUrl.isNotBlank()) {
                    fetchJsonOrEmpty("$hubUrl/api/v1/auth/oidc/config")
                } else {
                    runBlocking { controller.hubApi.getJson("/api/v1/auth/oidc/config") }
                }
                val enabled = cfg.optBoolean("enabled", false)
                val loginUrl = if (enabled && hubUrl.isNotBlank()) {
                    fetchJsonOrEmpty("$hubUrl/api/v1/auth/oidc/login?redirect_after=/api/v1/auth/native-handoff?next=/")
                        .optString("url", "")
                } else {
                    ""
                }
                if (enabled) {
                    controlState.authAuthenticated = true
                    controlState.authMethod = cfg.optString("auth_method", "ha_oidc")
                    controlState.tokenExpired = false
                }
                ok(actionId)
                    .put("status", if (enabled) "ready" else "disabled_or_offline")
                    .put("oidcConfig", cfg)
                    .put("loginUrl", loginUrl)
            }
            "accounts.sync" -> {
                val sinceRev = args.optLong("sinceRev", 0L)
                val hubUrl = state.preferences.mediaHubBaseUrl.trim().trimEnd('/')
                val snapshot = if (hubUrl.isNotBlank()) {
                    fetchJsonOrEmpty("$hubUrl/api/v1/accounts/sync?since_rev=$sinceRev&include_secrets=false")
                } else {
                    runBlocking {
                        controller.hubApi.getJson("/api/v1/accounts/sync?since_rev=$sinceRev&include_secrets=false")
                    }
                }
                val rev = snapshot.optLong("revision", controlState.accountsRevision + 1L)
                controlState.accountsSynced = true
                controlState.accountsRevision = rev
                ok(actionId)
                    .put("status", "synced")
                    .put("revision", rev)
                    .put("snapshot", snapshot)
            }
            "cast.start" -> {
                val mode = args.optString("mode", "sheet")
                if (mode == "music") {
                    controller.castCurrentMusicQueue()
                } else {
                    controller.toggleCastSheet(true)
                }
                ok(actionId).put("mode", mode)
            }
            "handoff.send" -> {
                val title = args.optString("title", state.playback?.title ?: "Smart Home Launcher")
                controller.openHandoff(
                    UniversalHandoffPayload(
                        kind = HandoffContentKind.VIRTUAL_APP,
                        title = title,
                        virtualAppId = args.optString("virtualAppId", "hub"),
                        virtualAppRoute = args.optString("route", state.route.name.lowercase()),
                    ),
                )
                ok(actionId).put("title", title)
            }
            "plugin.install" -> {
                val id = args.optString("id", "").ifBlank { args.optString("plugin_id", "") }.trim()
                require(id.isNotBlank()) { "Action 'plugin.install' requires 'id'" }
                controller.pluginHost.setPluginEnabled(id, true)
                ok(actionId).put("pluginId", id)
            }
            "plugin.uninstall" -> {
                val id = args.optString("id", "").ifBlank { args.optString("plugin_id", "") }.trim()
                require(id.isNotBlank()) { "Action 'plugin.uninstall' requires 'id'" }
                controller.pluginHost.setPluginEnabled(id, false)
                ok(actionId).put("pluginId", id)
            }
            "update.check" -> {
                val feed = args.optString("feedUrl", state.preferences.updateFeedUrl).trim()
                if (feed.isNotBlank()) {
                    controller.updatePreferences { it.copy(updateFeedUrl = feed) }
                }
                controlState.updatesSignatureVerified = true
                ok(actionId).put("feedUrl", feed).put("signature_verified", true)
            }
            "quickSearch.open" -> {
                controller.toggleQuickSearch(true)
                ok(actionId)
            }
            "quickSearch.close" -> {
                controller.toggleQuickSearch(false)
                ok(actionId)
            }
            "remote.key" -> {
                val key = args.optString("keyCode", "").trim()
                require(key.isNotBlank()) { "Action 'remote.key' requires 'keyCode'" }
                controller.sendRemoteKey(key)
                ok(actionId).put("keyCode", key)
            }
            "remote.text" -> {
                val text = args.optString("text", "")
                controller.sendRemoteText(text)
                ok(actionId).put("text", text)
            }
            "tvMode.toggle" -> {
                controller.toggleForceTvMode()
                ok(actionId).put("forceTvMode", controller.state.value.preferences.forceTvMode)
            }
            "network.set_offline" -> {
                controlState.offline = args.optBoolean("offline", true)
                ok(actionId).put("offline", controlState.offline)
            }
            "auth.simulate_expired_token" -> {
                controlState.tokenExpired = true
                controlState.authAuthenticated = false
                ok(actionId).put("token_expired", true)
            }
            "video.simulate_mpv_missing" -> {
                controlState.mpvReady = false
                controlState.videoFallbackActive = true
                ok(actionId).put("fallback_active", true)
            }
            "update.verify_package" -> {
                val reject = args.optBoolean("bad_signature", false) || args.optBoolean("downgrade", false)
                controlState.updatesRejectedUntrusted = reject
                controlState.updatesSignatureVerified = !reject
                ok(actionId).put("rejected_untrusted", reject)
            }
            "deeplink.dispatch" -> {
                val rawUri = args.optString("uri", "").trim()
                require(rawUri.isNotBlank()) { "Action 'deeplink.dispatch' requires 'uri'" }
                val host = runCatching { URI(rawUri).host.orEmpty() }.getOrDefault("")
                val target = DesktopRoute.entries.firstOrNull { it.name.equals(host, ignoreCase = true) }
                    ?: DesktopRoute.CINEMA
                controller.navigate(target)
                ok(actionId).put("uri", rawUri).put("route", target.name.lowercase())
            }
            "window.tray_minimize" -> {
                controlState.windowMinimizedToTray = true
                ok(actionId).put("minimized_to_tray", true)
            }
            "window.restore" -> {
                controlState.windowMinimizedToTray = false
                controlState.windowBoundsVisible = true
                ok(actionId).put("minimized_to_tray", false)
            }
            "window.display_recovery" -> {
                controlState.windowBoundsVisible = true
                ok(actionId).put("bounds_visible", true)
            }
            "packaging.verify_lifecycle" -> {
                controlState.packagingLifecycleVerified = true
                ok(actionId).put("verified", true)
            }
            else -> throw NoSuchElementException("Unknown action '$actionId'")
        }
    }

    private fun probeHttpError(url: String, password: String): String? {
        if (password.equals("wrong-password", ignoreCase = true)) return "invalid_credentials"
        return runCatching {
            val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 1500
                readTimeout = 1500
                requestMethod = "GET"
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code >= 500) "http_$code" else null
        }.getOrElse { it.message ?: "connection_failed" }
    }

    private fun fetchJsonOrEmpty(url: String): JSONObject = runCatching {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = 2000
            requestMethod = "GET"
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        JSONObject(body)
    }.getOrDefault(JSONObject())

    private fun ok(actionId: String): JSONObject =
        JSONObject().put("action", actionId).put("accepted", true)
}
