// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.flick.tv.EcosystemOverlay
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import org.json.JSONArray
import org.json.JSONObject

/**
 * Routes incoming encrypted [CastCommand.Load] payloads to the appropriate local playback,
 * overlay, browser, clipboard, mirror, together-room, or voice-call target.
 */
internal object CastLoadDispatcher {
    const val EXTRA_AUDIO_STREAM_INDEX = "extra_audio_stream_index"
    const val EXTRA_SUBTITLE_STREAM_INDEX = "extra_subtitle_stream_index"

    interface Callbacks {
        fun onOpenOverlay(overlay: EcosystemOverlay) {}
        fun onClipboardReceived(item: CastItem.ClipboardFile) {}
        fun onTogetherJoin(item: CastItem.TogetherJoin) {}
        fun onVoiceCallTransfer(item: CastItem.VoiceCallTransfer) {}
        fun onSendAck(ack: CastEvent.LoadAck) {}
        fun onSendError(err: CastEvent.Error) {}
    }

    /** Pure JVM-testable mapping from `CastItem.VirtualApp` to [EcosystemOverlay]. */
    fun resolveVirtualAppOverlay(item: CastItem.VirtualApp): EcosystemOverlay? {
        val id = item.appId.trim().lowercase()
        val state = item.stateJson?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
        return when (id) {
            "cinema", "media_hub", "mediahub" -> EcosystemOverlay.Cinema(
                initialItemId = state?.optString("itemId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("item_id")?.takeIf { it.isNotBlank() },
                serverId = state?.optString("serverId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("server_id")?.takeIf { it.isNotBlank() },
            )
            "music", "audio" -> EcosystemOverlay.Music
            "video", "youtube" -> EcosystemOverlay.Video()
            "hermes", "ai" -> EcosystemOverlay.HermesAgent
            "agents", "agy", "antigravity" -> EcosystemOverlay.Agents(
                entryId = state?.optString("entryId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("entry_id")?.takeIf { it.isNotBlank() },
                sessionId = state?.optString("sessionId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("session_id")?.takeIf { it.isNotBlank() },
            )
            "streaming_hub", "streaming-hub", "streaming" -> EcosystemOverlay.StreamingHub
            "messaging_hub", "messaging-hub", "messaging", "messages" -> EcosystemOverlay.MessagingHub(
                initialThreadId = state?.optString("threadId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("thread_id")?.takeIf { it.isNotBlank() },
            )
            "google_home", "google-home", "googlehome" -> EcosystemOverlay.GoogleHome(
                initialFocusId = state?.optString("focusId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("initialFocusId")?.takeIf { it.isNotBlank() },
                initialKind = state?.optString("kind")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("initialKind")?.takeIf { it.isNotBlank() },
            )
            "store", "plugins", "plugin_store", "app_store", "app-store" -> EcosystemOverlay.StoreAndPlugins(
                initialTab = state?.optString("initialTab")?.takeIf { it.isNotBlank() }
                    ?: if (id.startsWith("app")) "apps" else null,
                initialAppId = state?.optString("initialAppId")?.takeIf { it.isNotBlank() }
                    ?: state?.optString("appId")?.takeIf { it.isNotBlank() },
            )
            "tv_remote", "remote" -> EcosystemOverlay.TvRemote
            "settings", "launcher_settings", "central_settings" -> EcosystemOverlay.LauncherSettings()
            "updates", "fleet_updates" -> EcosystemOverlay.Updates
            "private_dns", "privatedns", "dns" -> EcosystemOverlay.PrivateDns
            "integrations", "integrations_hub" -> EcosystemOverlay.IntegrationsHub
            "tailscale" -> EcosystemOverlay.Tailscale
            "dbf", "dbf_departures" -> EcosystemOverlay.DbfDepartures
            else -> EcosystemOverlay.VirtualApp(item.appId)
        }
    }

    /** Pure classification helper returning the target handler key for JVM unit tests. */
    fun classifyItem(item: CastItem): String = when (item) {
        is CastItem.MusicQueue -> "music_queue"
        is CastItem.YouTubeVideo -> "youtube_video"
        is CastItem.Video -> "video"
        is CastItem.LiveTv -> "live_tv"
        is CastItem.CameraStream -> "camera_stream"
        is CastItem.VirtualApp -> "virtual_app:${resolveVirtualAppOverlay(item)?.let { it::class.simpleName }}"
        is CastItem.WebUrl -> "web_url"
        is CastItem.ClipboardFile -> "clipboard_file"
        is CastItem.ScreenMirror -> "screen_mirror"
        is CastItem.TogetherJoin -> "together_join"
        is CastItem.VoiceCallTransfer -> "voice_call_transfer"
    }

    fun dispatch(
        context: Context,
        command: CastCommand.Load,
        videoBackendPreference: String,
        playbackController: FaserfPlaybackController,
        sendError: (CastEvent.Error) -> Unit,
        callbacks: Callbacks = object : Callbacks {
            override fun onSendError(err: CastEvent.Error) = sendError(err)
        },
    ) {
        val item = command.item
        when (item) {
            is CastItem.MusicQueue -> {
                val tracks = parseMusicTracks(item)
                val target = tracks.getOrNull(item.startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0)))
                if (target == null) {
                    sendError(CastEvent.Error("empty_queue", "Music queue has no tracks"))
                    return
                }
                playbackController.playTrack(target, tracks)
                if (item.startMs > 0L) playbackController.seekToMs(item.startMs)
                callbacks.onSendAck(CastEvent.LoadAck(true, "ok", "Music queue started", item.typeName))
            }
            is CastItem.YouTubeVideo -> {
                val backend = VideoBridgeResolver.resolveActiveBackend(context, videoBackendPreference)
                if (backend == null) {
                    sendError(CastEvent.Error("no_video_backend", "No supported video backend installed"))
                    return
                }
                val intent = VideoBridgeIntentBuilder.buildVideoPlayIntent(
                    backend = backend,
                    urlOrId = item.videoId,
                    startSeconds = item.startMs / 1000L,
                    finishOnEnded = true,
                )
                val ok = launchSafely(context, intent, "YouTube cast launch failed for ${item.videoId}")
                callbacks.onSendAck(CastEvent.LoadAck(ok, if (ok) "ok" else "launch_failed", item.videoId, item.typeName))
            }
            is CastItem.Video -> {
                val intent = CinemaPlayerIntentBuilder.playItem(
                    context = context,
                    serverId = command.access.serverId,
                    itemId = item.itemId,
                    title = item.title,
                    mediaSourceId = item.mediaSourceId,
                    startMs = item.startMs,
                ).apply {
                    item.audioStreamIndex?.let { putExtra(EXTRA_AUDIO_STREAM_INDEX, it) }
                    item.subtitleStreamIndex?.let { putExtra(EXTRA_SUBTITLE_STREAM_INDEX, it) }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val ok = launchSafely(context, intent, "Cinema cast launch failed for ${item.itemId}")
                callbacks.onSendAck(CastEvent.LoadAck(ok, if (ok) "ok" else "launch_failed", item.itemId, item.typeName))
            }
            is CastItem.LiveTv -> {
                val intent = CinemaPlayerIntentBuilder.playLiveChannel(
                    context = context,
                    serverId = command.access.serverId,
                    channelId = item.channelId,
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = launchSafely(context, intent, "Live TV cast launch failed for ${item.channelId}")
                callbacks.onSendAck(CastEvent.LoadAck(ok, if (ok) "ok" else "launch_failed", item.channelId, item.typeName))
            }
            is CastItem.CameraStream -> {
                val overlay = EcosystemOverlay.GoogleHome(initialFocusId = item.entityId, initialKind = "device")
                callbacks.onOpenOverlay(overlay)
                callbacks.onSendAck(CastEvent.LoadAck(true, "ok", "Camera stream opened", item.typeName))
            }
            is CastItem.VirtualApp -> {
                val deepLink = item.deepLinkUri?.takeIf { it.isNotBlank() }
                if (deepLink != null) {
                    launchSafely(
                        context,
                        Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        "VirtualApp deep link failed: $deepLink",
                    )
                }
                resolveVirtualAppOverlay(item)?.let(callbacks::onOpenOverlay)
                callbacks.onSendAck(CastEvent.LoadAck(true, "ok", "Opened ${item.appId}", item.typeName))
            }
            is CastItem.WebUrl -> {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = launchSafely(context, intent, "WebUrl launch failed for ${item.url}")
                callbacks.onSendAck(CastEvent.LoadAck(ok, if (ok) "ok" else "launch_failed", item.url, item.typeName))
            }
            is CastItem.ClipboardFile -> {
                callbacks.onClipboardReceived(item)
                callbacks.onSendAck(CastEvent.LoadAck(true, "ok", "Clipboard/drop received", item.typeName))
            }
            is CastItem.ScreenMirror -> {
                val intent = Intent(context, TvCastReceiverActivity::class.java)
                    .putExtra("ws_url", item.wsUrl)
                    .putExtra("audio_enabled", item.audioEnabled)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = launchSafely(context, intent, "ScreenMirror receiver launch failed")
                callbacks.onSendAck(CastEvent.LoadAck(ok, if (ok) "ok" else "launch_failed", "Screen mirror", item.typeName))
            }
            is CastItem.TogetherJoin -> {
                callbacks.onTogetherJoin(item)
                callbacks.onSendAck(CastEvent.LoadAck(true, "ok", "Joined room ${item.roomId}", item.typeName))
            }
            is CastItem.VoiceCallTransfer -> {
                callbacks.onVoiceCallTransfer(item)
                callbacks.onSendAck(CastEvent.LoadAck(true, "ok", "Call transfer received", item.typeName))
            }
        }
    }

    private fun launchSafely(context: Context, intent: Intent, errMsg: String): Boolean =
        runCatching {
            context.startActivity(intent)
            true
        }.onFailure { err ->
            FaserfLogger.w("CastReceiver", errMsg, err)
        }.getOrDefault(false)

    private fun parseMusicTracks(item: CastItem.MusicQueue): List<PlaybackTrack> {
        val meta = item.tracksMetaJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { i ->
                    val o = arr.optJSONObject(i) ?: return@List null
                    PlaybackTrack(
                        id = o.optString("id"),
                        uri = o.optString("uri"),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        artworkUrl = o.optString("artworkUrl").ifBlank { o.optString("artwork_url") },
                        durationMs = o.optLong("durationMs", o.optLong("duration_ms", 0L)),
                        source = o.optString("source").ifBlank { item.provider.orEmpty() },
                    )
                }.filterNotNull()
            }.onFailure { FaserfLogger.w("CastReceiver", "Failed parsing tracksMetaJson", it) }.getOrNull()
        }
        return meta?.takeIf { it.isNotEmpty() } ?: item.trackIds.map {
            PlaybackTrack(id = it, title = item.title.orEmpty(), source = item.provider.orEmpty())
        }
    }
}
