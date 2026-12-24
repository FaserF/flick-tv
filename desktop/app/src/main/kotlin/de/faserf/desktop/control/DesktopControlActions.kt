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

/** Executes named control actions against [DesktopAppController]. */
object DesktopControlActions {
    fun execute(
        controller: DesktopAppController,
        actionId: String,
        args: JSONObject,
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
                require(url.isNotBlank()) { "Action 'video.open' requires non-blank 'url'" }
                val title = args.optString("title", "Video")
                val startSeconds = args.optDouble("startSeconds", 0.0)
                controller.navigate(DesktopRoute.VIDEO)
                controller.playVideo(title = title, streamUrl = url, startSeconds = startSeconds)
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
                val url = args.optString("url", "").trim()
                require(url.isNotBlank()) { "Action 'jellyfin.connect' requires non-blank 'url'" }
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
                    userName = args.optString("userName", "").ifBlank { null },
                )
                controller.addOrUpdateServer(config, setActive = true)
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
                val cfg = runBlocking { controller.hubApi.getJson("/api/v1/auth/oidc/config") }
                val loginUrl = if (cfg.optBoolean("enabled", false)) {
                    runBlocking {
                        controller.hubApi.getJson("/api/v1/auth/oidc/login?redirect_after=/api/v1/auth/native-handoff?next=/")
                            .optString("url", "")
                    }
                } else {
                    ""
                }
                ok(actionId)
                    .put("status", if (cfg.optBoolean("enabled", false)) "ready" else "disabled_or_offline")
                    .put("oidcConfig", cfg)
                    .put("loginUrl", loginUrl)
            }
            "accounts.sync" -> {
                val sinceRev = args.optLong("sinceRev", 0L)
                val snapshot = runBlocking {
                    controller.hubApi.getJson("/api/v1/accounts/sync?since_rev=$sinceRev&include_secrets=false")
                }
                ok(actionId)
                    .put("status", if (snapshot.optBoolean("ok", true) && !snapshot.optBoolean("offline", false)) "synced" else "offline")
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
                val id = args.optString("id", "").trim()
                require(id.isNotBlank()) { "Action 'plugin.install' requires 'id'" }
                controller.pluginHost.setPluginEnabled(id, true)
                ok(actionId).put("pluginId", id)
            }
            "plugin.uninstall" -> {
                val id = args.optString("id", "").trim()
                require(id.isNotBlank()) { "Action 'plugin.uninstall' requires 'id'" }
                controller.pluginHost.setPluginEnabled(id, false)
                ok(actionId).put("pluginId", id)
            }
            "update.check" -> {
                val feed = args.optString("feedUrl", state.preferences.updateFeedUrl).trim()
                if (feed.isNotBlank()) {
                    controller.updatePreferences { it.copy(updateFeedUrl = feed) }
                }
                ok(actionId).put("feedUrl", feed)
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
            else -> throw NoSuchElementException("Unknown action '$actionId'")
        }
    }

    private fun ok(actionId: String): JSONObject =
        JSONObject().put("action", actionId).put("accepted", true)
}
