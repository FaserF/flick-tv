// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.desktop.phonelink.DesktopClipboardSync
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import kotlinx.coroutines.launch
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

private const val TAG = "DesktopIncomingHandoff"

internal fun DesktopAppController.createDesktopClipboardSync(
    scope: kotlinx.coroutines.CoroutineScope,
    deviceName: String,
    http: OkHttpClient,
): DesktopClipboardSync = DesktopClipboardSync(
    onLocalTextChanged = { text -> scope.launch { universalHandoff.bridge.pushClipboard(text) } },
    onBlockedByPrivacy = { res -> _state.update { it.copy(toast = "Clipboard blocked (${res.reason})") } },
    onFileDropped = { files ->
        val f = files.firstOrNull() ?: return@DesktopClipboardSync
        scope.launch {
            val up = clipboardSync.uploadDropFile(
                baseUrl = _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl },
                authToken = getSecret("launcher_bearer_token"),
                file = f,
                sourceDeviceId = deviceName,
            )
            if (up.ok) {
                universalHandoff.openModal(
                    UniversalHandoffPayload(
                        kind = HandoffContentKind.SHARED_FILE,
                        title = up.fileName,
                        fileName = up.fileName,
                        fileTransferUrl = up.downloadUrl,
                    ),
                )
            } else {
                _state.update { it.copy(toast = up.error) }
            }
        }
    },
    httpClient = http,
)

internal fun DesktopAppController.createDesktopUniversalHandoff(
    deviceName: String,
    http: OkHttpClient,
): DesktopUniversalHandoff = DesktopUniversalHandoff(
    localDeviceId = deviceName.lowercase().replace(Regex("[^a-z0-9]+"), "-"),
    localDeviceName = deviceName,
    cast = cast,
    http = http,
    hubUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
    hubTokenProvider = { getSecret("launcher_bearer_token") },
    serverAccessProvider = { _state.value.vault.activeServer?.toCastServerAccess() },
    onPauseLocalSource = { _state.value.playback?.let { if (!it.paused) togglePause() } },
    onRemoteClipboard = { text, src -> clipboardSync.applyRemoteText(text, src) },
    onIncomingHandoffJson = { json ->
        val raw = json.optJSONObject("payload") ?: json
        runCatching {
            deviceMeshBridge.executeIncomingHandoff(de.faserf.mesh.MeshHandoffEnvelope.fromJson(raw))
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed to execute incoming handoff payload" }
        }
    },
    onIncomingPullRequest = { _ -> cast.publishTransferState(exportTransferStateJson()) },
    onToast = { msg -> _state.update { it.copy(toast = msg) } },
)

/**
 * Hydrates a [CastItem.MusicQueue] track list from `tracksMetaJson` or Music API lookup.
 */
internal fun parseTracksMetaJson(tracksMetaJson: String?): List<DesktopMusicTrack> {
    if (tracksMetaJson.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(tracksMetaJson)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                add(
                    DesktopMusicTrack(
                        id = id,
                        title = obj.optString("title", "Track ${i + 1}"),
                        artist = obj.optString("artist", "Unknown Artist"),
                        album = obj.optString("album", ""),
                        durationMs = obj.optLong("duration_ms", obj.optLong("durationMs", 0L)),
                        provider = DesktopMusicProvider.fromWire(obj.optString("provider", obj.optString("source"))),
                        artworkUrl = obj.optString("artwork_url", obj.optString("artworkUrl")).takeIf { it.isNotBlank() },
                        streamUrl = obj.optString("stream_url", obj.optString("streamUrl")).takeIf { it.isNotBlank() },
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}

internal fun resolveDesktopRouteForVirtualApp(appId: String, route: String?): DesktopRoute {
    val hint = "$appId ${route.orEmpty()}".lowercase()
    return when {
        hint.contains("hermes") || hint.contains("chat") -> DesktopRoute.HERMES_CHAT
        hint.contains("agent") -> DesktopRoute.AGENTS
        hint.contains("messag") || hint.contains("whatsapp") || hint.contains("telegram") -> DesktopRoute.MESSAGING
        hint.contains("google_home") || hint.contains("home") -> DesktopRoute.GOOGLE_HOME
        hint.contains("routine") || hint.contains("automation") -> DesktopRoute.ROUTINES
        hint.contains("stream") -> DesktopRoute.STREAMING
        hint.contains("store") || hint.contains("plugin") -> DesktopRoute.STORE
        hint.contains("phone") -> DesktopRoute.PHONE_LINK
        hint.contains("music") -> DesktopRoute.MUSIC
        hint.contains("cinema") -> DesktopRoute.CINEMA
        hint.contains("remote") || hint.contains("tv") -> DesktopRoute.TV_REMOTE
        hint.contains("omni") || hint.contains("light") -> DesktopRoute.OMNIDESK
        hint.contains("switchcraft") || hint.contains("packaging") -> DesktopRoute.SWITCHCRAFT
        hint.contains("setting") -> DesktopRoute.SETTINGS
        else -> DesktopRoute.HUB
    }
}

internal fun DesktopAppController.exportTransferStateJson(): String {
    val s = _state.value
    return JSONObject().apply {
        put("device_name", s.preferences.receiverName)
        put("route", s.route.name.lowercase())
        s.playback?.let { pb ->
            put("title", pb.title)
            put("stream_url", pb.streamUrl)
            put("position_ms", (pb.positionSeconds * 1000.0).toLong())
            put("is_playing", !pb.paused)
        }
        s.activeTrack?.let { tr ->
            put("track_id", tr.id)
            put("track_title", tr.title)
            put("track_artist", tr.artist)
            put("provider", tr.provider.wire)
        }
        if (s.musicQueue.isNotEmpty()) {
            put("track_ids", JSONArray(s.musicQueue.map { it.id }))
        }
    }.toString()
}

internal suspend fun DesktopAppController.handleIncomingCastCommandFull(
    command: CastCommand,
    downloadsDir: Path = defaultDownloadsDir(),
    browserOpener: (String) -> Boolean = ::openUrlInDefaultBrowser,
): CastEvent? {
    return when (command) {
        CastCommand.Play -> {
            _state.value.playback?.let { if (it.paused) togglePause() }
            null
        }
        CastCommand.Pause -> {
            _state.value.playback?.let { if (!it.paused) togglePause() }
            null
        }
        CastCommand.Stop -> {
            stopPlayback()
            null
        }
        is CastCommand.Seek -> {
            mpvHost.seekAbsolute(command.positionMs / 1000.0)
            null
        }
        is CastCommand.SetVolume -> {
            mpvHost.setVolume((command.volume * 100.0).coerceIn(0.0, 200.0))
            null
        }
        is CastCommand.RequestTransferOut -> CastEvent.TransferState(exportTransferStateJson())
        is CastCommand.Load -> handleIncomingLoadItem(command, downloadsDir, browserOpener)
        else -> null
    }
}

private suspend fun DesktopAppController.handleIncomingLoadItem(
    command: CastCommand.Load,
    downloadsDir: Path,
    browserOpener: (String) -> Boolean,
): CastEvent.LoadAck {
    val base = command.access.baseUrls.firstOrNull().orEmpty().trimEnd('/')
    val tok = command.access.token
    return when (val item = command.item) {
        is CastItem.Video -> {
            val url = item.streamUrl?.takeIf { it.isNotBlank() }
                ?: "$base/Videos/${item.itemId}/stream?static=true&api_key=$tok"
            playVideo(
                title = item.title ?: "Cast Video ${item.itemId}",
                streamUrl = url,
                startSeconds = item.startMs / 1000.0,
                audioStreamIndex = item.audioStreamIndex,
                subtitleStreamIndex = item.subtitleStreamIndex,
            )
            CastEvent.LoadAck(true, "ok", "Playing video", item.typeName)
        }
        is CastItem.LiveTv -> {
            playVideo("Live TV ${item.channelId}", "$base/Videos/${item.channelId}/master.m3u8?api_key=$tok")
            CastEvent.LoadAck(true, "ok", "Playing Live TV", item.typeName)
        }
        is CastItem.YouTubeVideo -> {
            playVideo(
                title = item.title ?: "YouTube ${item.videoId}",
                streamUrl = "https://www.youtube.com/watch?v=${item.videoId}",
                startSeconds = item.startMs / 1000.0,
            )
            CastEvent.LoadAck(true, "ok", "Playing YouTube", item.typeName)
        }
        is CastItem.CameraStream -> {
            playVideo(item.title ?: "Camera ${item.entityId}", item.streamUrl)
            CastEvent.LoadAck(true, "ok", "Streaming camera", item.typeName)
        }
        is CastItem.MusicQueue -> {
            val hydrated = hydrateMusicQueue(item)
            val startTrack = hydrated.getOrNull(item.startIndex) ?: hydrated.firstOrNull()
            if (startTrack == null) {
                CastEvent.LoadAck(false, "empty_queue", "Could not hydrate music queue", item.typeName)
            } else {
                _state.update {
                    it.copy(
                        route = DesktopRoute.MUSIC,
                        musicQueue = hydrated,
                        activeTrack = startTrack,
                        toast = "Playing cast queue: ${startTrack.title}",
                    )
                }
                playMusicTrack(startTrack, startSeconds = item.startMs / 1000.0)
                CastEvent.LoadAck(true, "ok", "Playing queue (${hydrated.size} tracks)", item.typeName)
            }
        }
        is CastItem.VirtualApp -> {
            val targetRoute = resolveDesktopRouteForVirtualApp(item.appId, item.route)
            _state.update {
                it.copy(
                    route = targetRoute,
                    virtualAppStateJson = item.stateJson,
                    activeVirtualAppId = item.appId,
                    toast = "Synced ${item.title ?: item.appId}",
                )
            }
            universalHandoff.showVirtualAppBanner(
                VirtualAppSyncBanner(
                    appId = item.appId,
                    title = item.title ?: item.appId,
                    route = targetRoute.label,
                    sourceDevice = command.access.name,
                    stateJson = item.stateJson.orEmpty(),
                ),
            )
            CastEvent.LoadAck(true, "ok", "Opened ${item.appId}", item.typeName)
        }
        is CastItem.WebUrl -> {
            val opened = if (item.openExternally) browserOpener(item.url) else false
            _state.update {
                it.copy(toast = if (opened) "Opened ${item.title ?: item.url}" else "Received URL: ${item.url}")
            }
            CastEvent.LoadAck(true, "ok", if (opened) "Opened in browser" else "URL received", item.typeName)
        }
        is CastItem.ClipboardFile -> handleIncomingClipboardOrFile(item, downloadsDir)
        is CastItem.TogetherJoin -> {
            universalHandoff.handleIncomingTogetherJoin(item.roomId, item.mediaKind, item.itemId, item.startMs)
            val route = if (item.mediaKind.equals("music", true)) DesktopRoute.MUSIC else DesktopRoute.CINEMA
            _state.update { it.copy(route = route, toast = "Joined Together room ${item.roomId}") }
            CastEvent.LoadAck(true, "ok", "Joined room ${item.roomId}", item.typeName)
        }
        is CastItem.VoiceCallTransfer -> {
            _state.update { it.copy(route = DesktopRoute.PHONE_LINK, toast = "Transferred call: ${item.peerLabel ?: item.callId}") }
            CastEvent.LoadAck(true, "ok", "Call transferred", item.typeName)
        }
        is CastItem.ScreenMirror -> {
            _state.update { it.copy(route = DesktopRoute.PHONE_LINK, toast = "Incoming screen mirror") }
            universalHandoff.setContinuityCameraOpen(true)
            CastEvent.LoadAck(true, "ok", "Screen mirror ready", item.typeName)
        }
    }
}

private suspend fun DesktopAppController.hydrateMusicQueue(item: CastItem.MusicQueue): List<DesktopMusicTrack> {
    val parsed = parseTracksMetaJson(item.tracksMetaJson)
    if (parsed.isNotEmpty()) return parsed
    val provider = DesktopMusicProvider.fromWire(item.provider)
    val base = _state.value.preferences.mediaHubBaseUrl
    val lookedUp = if (base.isNotBlank()) {
        runCatching { musicApi.search(base, item.trackIds.first(), provider, limit = 5) }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    if (lookedUp.isNotEmpty()) {
        val byId = lookedUp.associateBy { it.id }
        return item.trackIds.map { id ->
            byId[id] ?: DesktopMusicTrack(id = id, title = "Track $id", artist = "Cast Queue", provider = provider)
        }
    }
    return item.trackIds.map { id ->
        DesktopMusicTrack(id = id, title = item.title ?: "Track $id", artist = "Cast Queue", provider = provider)
    }
}

private suspend fun DesktopAppController.handleIncomingClipboardOrFile(
    item: CastItem.ClipboardFile,
    downloadsDir: Path,
): CastEvent.LoadAck {
    if (item.kind.equals("text", true) || (!item.text.isNullOrBlank() && item.downloadUrl.isNullOrBlank())) {
        val text = item.text.orEmpty()
        val ok = clipboardSync.applyRemoteText(text, sourceDevice = "cast")
        _state.update {
            it.copy(toast = if (ok) "Clipboard synced from peer" else "Clipboard blocked by privacy filter")
        }
        return CastEvent.LoadAck(ok, if (ok) "ok" else "privacy_blocked", if (ok) "Copied to clipboard" else "Blocked", item.typeName)
    }
    val url = item.downloadUrl ?: return CastEvent.LoadAck(false, "missing_url", "No download URL provided", item.typeName)
    val fileName = (item.fileName ?: "shared-file.bin").replace(Regex("[^a-zA-Z0-9._-]"), "_")
    val saved = downloadSharedFile(okHttpClient, url, downloadsDir, fileName)
    return if (saved != null) {
        _state.update { it.copy(toast = "Downloaded $fileName to ${downloadsDir.fileName}") }
        CastEvent.LoadAck(true, "ok", "Downloaded $fileName", item.typeName)
    } else {
        _state.update { it.copy(toast = "Failed downloading $fileName") }
        CastEvent.LoadAck(false, "download_failed", "Failed downloading $fileName", item.typeName)
    }
}

internal suspend fun downloadSharedFile(
    http: OkHttpClient,
    url: String,
    downloadsDir: Path,
    fileName: String,
): File? = withContext(Dispatchers.IO) {
    runCatching {
        Files.createDirectories(downloadsDir)
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val target = downloadsDir.resolve(fileName).toFile()
            resp.body?.byteStream()?.use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            } ?: return@use null
            target
        }
    }.onFailure { err ->
        DesktopLog.w(TAG, err) { "Failed saving shared file $fileName" }
    }.getOrNull()
}

private fun defaultDownloadsDir(): Path =
    Paths.get(System.getProperty("user.home", "."), "Downloads")

internal fun openUrlInDefaultBrowser(url: String): Boolean {
    if (GraphicsEnvironment.isHeadless()) return false
    return runCatching {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else {
            false
        }
    }.getOrDefault(false)
}
