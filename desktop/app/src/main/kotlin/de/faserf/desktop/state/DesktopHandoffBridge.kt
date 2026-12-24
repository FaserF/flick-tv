// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.TogetherRoomState
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/** Active remote session controlled from Desktop's Live Continuity Bar. */
data class ActiveRemoteSession(
    val targetId: String,
    val targetName: String,
    val protocol: HandoffProtocol,
    val title: String,
    val subtitle: String = "",
    val isPlaying: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int = 75,
)

/** Banner shown when a Virtual App session was synced to or from another device. */
data class VirtualAppSyncBanner(
    val appId: String,
    val title: String,
    val route: String,
    val sourceDevice: String,
    val stateJson: String = "",
)

/** Proximity-triggered room handoff suggestion with per-room auto-switch control. */
data class ProximitySuggestion(
    val room: String,
    val targetId: String,
    val targetName: String,
    val reason: String,
    val autoSwitched: Boolean = false,
)

/** Explicit approval request raised when a `remote_wan` peer initiates a handoff. */
data class PendingWanApproval(
    val handoffId: String,
    val peerName: String,
    val trustZone: String,
    val summary: String,
    val fromCastServer: Boolean = false,
    val verificationCode: String = "",
)

/** Prompt for AirPlay 2 PIN or Matter UDC commissioning setup code. */
data class ExternalPairingPrompt(
    val targetId: String,
    val targetName: String,
    val protocol: HandoffProtocol,
    val message: String = "",
)

/** Server Bridge client speaking `/api/v1/handoff` REST endpoints and `/api/ws/playback`. */
class DesktopHandoffBridge(
    private val http: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val deviceId: String,
    private val deviceName: String,
    private val onWsEvent: (type: String, payload: JSONObject) -> Unit,
) {
    @Volatile private var ws: WebSocket? = null

    fun connectWs(capabilities: Set<String>, room: String = "") {
        val base = cleanBase() ?: return
        val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val url = "$wsBase/api/ws/playback"
        val req = Request.Builder().url(url).applyAuth().build()
        ws?.close(1000, "reconnect")
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val reg = JSONObject()
                    .put("type", "register")
                    .put("device_id", deviceId)
                    .put("device_name", deviceName)
                    .put("device_type", "windows-desktop")
                    .put("room", room)
                    .put("capabilities", JSONArray(capabilities.sorted()))
                webSocket.send(reg.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    val type = obj.optString("type").ifBlank { obj.optString("event") }
                    if (type.isNotBlank()) onWsEvent(type, obj)
                }.onFailure { err ->
                    DesktopLog.d(TAG) { "Malformed playback WS event: ${err.message}" }
                }
            }
        })
    }

    fun reportLocalState(activeApp: String, activeState: String, room: String = "") {
        val socket = ws ?: return
        val msg = JSONObject()
            .put("type", "report")
            .put("device_id", deviceId)
            .put("device_type", "windows-desktop")
            .put("room", room)
            .put("active_app", activeApp)
            .put("active_state", activeState)
        socket.send(msg.toString())
    }

    fun disconnectWs() {
        ws?.close(1000, "closed")
        ws = null
    }

    suspend fun fetchTargets(kind: HandoffContentKind? = null, refresh: Boolean = false): List<HandoffTarget> =
        withContext(Dispatchers.IO) {
            val base = cleanBase() ?: return@withContext emptyList()
            val q = buildString {
                append("?refresh=$refresh")
                if (kind != null) append("&kind=${kind.name.lowercase()}")
            }
            val json = execJson(Request.Builder().url("$base/api/v1/handoff/targets$q").get().applyAuth().build())
            parseBridgeTargets(json)
        }

    suspend fun dispatchHandoff(
        targetIds: List<String>,
        payload: UniversalHandoffPayload,
        protocolOverride: HandoffProtocol? = null,
    ): JSONObject {
        val body = JSONObject()
            .put("target_ids", JSONArray(targetIds))
            .put("source_device", deviceId)
            .put("payload", payloadToServerJson(payload))
            .apply {
                if (targetIds.isNotEmpty()) put("target_id", targetIds.first())
                if (protocolOverride != null) put("protocol", protocolOverride.name.lowercase())
            }
        return postJson("/api/v1/handoff", body)
    }

    suspend fun controlRemote(targetId: String, action: String, value: Any? = null): JSONObject =
        postJson(
            "/api/v1/handoff/control",
            JSONObject().put("target_id", targetId).put("action", action).apply {
                when (action) {
                    "seek" -> (value as? Number)?.let { put("position_ms", it.toLong().coerceAtLeast(0L)) }
                    "volume" -> (value as? Number)?.let {
                        val v = it.toDouble()
                        put("volume", (if (v > 1.0) v / 100.0 else v).coerceIn(0.0, 1.0))
                    }
                }
            },
        )

    suspend fun requestPull(sourceDeviceId: String): JSONObject =
        postJson(
            "/api/v1/handoff/pull",
            JSONObject()
                .put("requester_device_id", deviceId)
                .put("requester_device_name", deviceName)
                .put("source_device_id", sourceDeviceId),
        )

    suspend fun decideApproval(handoffId: String, approve: Boolean, remember: Boolean = false): JSONObject {
        val verb = if (approve) "approve" else "reject"
        return postJson("/api/v1/handoff/$handoffId/$verb", JSONObject().put("remember_device", remember))
    }

    suspend fun pushClipboard(text: String, isSensitive: Boolean = false, kidsMode: Boolean = false): JSONObject =
        postJson(
            "/api/v1/handoff/clipboard",
            JSONObject()
                .put("content", text)
                .put("source_device_id", deviceId)
                .put("is_sensitive", isSensitive)
                .put("kids_mode", kidsMode),
        )

    suspend fun setProximityRule(room: String, targetId: String, autoSwitch: Boolean): JSONObject =
        postJson(
            "/api/v1/handoff/proximity/rules",
            JSONObject().put("room", room).put("primary_target_id", targetId).put("auto_switch", autoSwitch),
        )

    suspend fun pairAirPlay(deviceId: String, pin: String? = null): JSONObject =
        postJson(
            "/api/v1/handoff/pair/airplay",
            JSONObject().put("device_id", deviceId).apply { if (!pin.isNullOrBlank()) put("pin", pin) },
        )

    suspend fun pairMatter(deviceId: String, setupCode: String): JSONObject =
        postJson(
            "/api/v1/handoff/pair/matter",
            JSONObject().put("device_id", deviceId).put("setup_code", setupCode),
        )

    suspend fun createTogetherRoom(name: String, mediaKind: String, itemId: String): JSONObject =
        postJson(
            "/api/v1/handoff/together",
            JSONObject().put("name", name).put("media_kind", mediaKind).put("item_id", itemId),
        )

    suspend fun joinTogetherRoom(roomId: String): JSONObject =
        postJson("/api/v1/handoff/together/${roomId.uppercase()}/join", JSONObject())

    suspend fun syncTogether(roomId: String, trackId: String, positionSec: Double, playing: Boolean): JSONObject =
        postJson(
            "/api/v1/handoff/together/sync",
            JSONObject()
                .put("room_id", roomId)
                .put("track_id", trackId)
                .put("position_sec", positionSec)
                .put("playing", playing)
                .put("client_ts_ms", System.currentTimeMillis()),
        )

    private suspend fun postJson(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val base = cleanBase() ?: return@withContext JSONObject().put("ok", false).put("error", "Hub URL not configured")
        val req = Request.Builder().url("$base$path").post(body.toString().toRequestBody(JSON_MT)).applyAuth().build()
        execJson(req)
    }

    private fun execJson(req: Request): JSONObject = runCatching {
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val obj = if (raw.isNotBlank()) runCatching { JSONObject(raw) }.getOrDefault(JSONObject()) else JSONObject()
            if (!obj.has("ok")) obj.put("ok", resp.isSuccessful)
            obj
        }
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("error", err.message ?: "Request failed")
    }

    private fun cleanBase(): String? = baseUrlProvider().trim().trimEnd('/').takeIf { it.isNotBlank() }

    private fun Request.Builder.applyAuth(): Request.Builder {
        val tok = tokenProvider().trim()
        if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        return this
    }

    companion object {
        private const val TAG = "DesktopHandoffBridge"
        private val JSON_MT = "application/json".toMediaType()

        fun parseProtocol(raw: String?): HandoffProtocol = when (raw?.trim()?.lowercase()) {
            "faserf_peer" -> HandoffProtocol.FASERF_PEER
            "server_relay" -> HandoffProtocol.SERVER_RELAY
            "google_cast" -> HandoffProtocol.GOOGLE_CAST
            "matter_casting" -> HandoffProtocol.MATTER_CASTING
            "airplay_2", "airplay" -> HandoffProtocol.AIRPLAY_2
            "dlna_upnp", "dlna" -> HandoffProtocol.DLNA_UPNP
            else -> HandoffProtocol.HOME_ASSISTANT
        }

        private fun parseCategory(raw: String?): HandoffDeviceCategory = when (raw?.trim()?.lowercase()) {
            "speaker" -> HandoffDeviceCategory.SPEAKER
            "speaker_group" -> HandoffDeviceCategory.SPEAKER_GROUP
            "phone", "tablet", "phone_tablet" -> HandoffDeviceCategory.PHONE_TABLET
            "desktop", "pc", "windows-desktop" -> HandoffDeviceCategory.DESKTOP
            else -> HandoffDeviceCategory.TV_DISPLAY
        }

        fun parseBridgeTargets(json: JSONObject): List<HandoffTarget> {
            val groups = json.optJSONArray("targets") ?: return emptyList()
            return buildList {
                for (i in 0 until groups.length()) {
                    val g = groups.optJSONObject(i) ?: continue
                    val routes = g.optJSONArray("routes")
                    val name = g.optString("name", g.optString("device_key", "Device"))
                    val room = g.optString("room").takeIf { it.isNotBlank() }
                    val cat = parseCategory(g.optString("device_type"))
                    val model = g.optString("model").takeIf { it.isNotBlank() }
                    if (routes != null && routes.length() > 0) {
                        for (j in 0 until routes.length()) {
                            val r = routes.optJSONObject(j) ?: continue
                            val tid = r.optString("target_id")
                            if (tid.isBlank()) continue
                            add(
                                HandoffTarget(
                                    id = tid,
                                    name = name,
                                    protocol = parseProtocol(r.optString("protocol")),
                                    category = cat,
                                    host = r.optString("host").ifBlank { g.optString("host") }.takeIf { it.isNotBlank() },
                                    port = r.optInt("port", 0).takeIf { it > 0 },
                                    supportsAudio = r.optBoolean("supports_audio", true),
                                    supportsVideo = r.optBoolean("supports_video", true),
                                    haEntityId = r.optString("entity_id").takeIf { it.isNotBlank() },
                                    modelName = model,
                                    isPaired = !r.optBoolean("requires_pairing", false),
                                    roomName = room,
                                    isOnline = r.optBoolean("online", g.optBoolean("online", true)),
                                ),
                            )
                        }
                    } else {
                        val tid = g.optString("preferred_target_id").ifBlank { g.optString("device_key") }
                        if (tid.isBlank()) continue
                        add(
                            HandoffTarget(
                                id = tid,
                                name = name,
                                protocol = parseProtocol(g.optString("preferred_protocol")),
                                category = cat,
                                host = g.optString("host").takeIf { it.isNotBlank() },
                                supportsAudio = g.optBoolean("supports_audio", true),
                                supportsVideo = g.optBoolean("supports_video", true),
                                modelName = model,
                                roomName = room,
                                isOnline = g.optBoolean("online", true),
                            ),
                        )
                    }
                }
            }
        }

        fun parseLiveActivities(arr: JSONArray?): List<LiveActivityRecord> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val kind = runCatching { HandoffContentKind.valueOf(o.optString("kind").uppercase()) }
                        .getOrDefault(HandoffContentKind.MUSIC_AUDIO)
                    add(
                        LiveActivityRecord(
                            activityId = o.optString("activity_id", "act-$i"),
                            deviceId = o.optString("device_id", ""),
                            deviceName = o.optString("device_name", "Device"),
                            kind = kind,
                            title = o.optString("title", "Activity"),
                            subtitle = o.optString("subtitle", ""),
                            artworkUrl = o.optString("artwork_url").takeIf { it.isNotBlank() },
                            roomName = o.optString("room").takeIf { it.isNotBlank() },
                            isPlaying = o.optBoolean("is_playing", true),
                            positionMs = o.optLong("position_ms", 0L),
                            durationMs = o.optLong("duration_ms", 0L),
                            updatedAtMs = o.optLong("updated_at_ms", 0L),
                        ),
                    )
                }
            }
        }

        fun parseTogetherRoom(o: JSONObject?): TogetherRoomState? {
            if (o == null) return null
            val id = o.optString("room_id").ifBlank { return null }
            val parts = o.optJSONArray("participants")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            return TogetherRoomState(
                roomId = id,
                mediaKind = o.optString("media_kind", "music"),
                itemId = o.optString("item_id", ""),
                hostDeviceId = o.optString("host_device_id", o.optString("host_user_id", "")),
                title = o.optString("name", o.optString("title", "")),
                positionMs = (o.optDouble("position_sec", 0.0) * 1000.0).toLong().coerceAtLeast(o.optLong("position_ms", 0L)),
                isPlaying = o.optBoolean("playing", o.optBoolean("is_playing", false)),
                participants = parts,
                updatedAtMs = o.optLong("updated_at_ms", 0L),
            )
        }

        fun payloadToServerJson(p: UniversalHandoffPayload): JSONObject = JSONObject().apply {
            put("kind", p.kind.name.lowercase())
            put("title", p.title)
            put("artist", p.subtitle)
            put("artwork_url", p.artworkUrl)
            put("stream_url", p.streamUrl)
            put("mime_type", p.contentType)
            put("position_ms", p.positionMs)
            put("duration_ms", p.durationMs)
            put("is_playing", p.isPlaying)
            p.itemId?.let { put("item_id", it) }
            p.videoId?.let { put("video_id", it) }
            p.audioStreamIndex?.let { put("audio_stream_index", it) }
            p.subtitleStreamIndex?.let { put("subtitle_stream_index", it) }
            p.virtualAppId?.let { put("virtual_app_id", it) }
            p.virtualAppRoute?.let { put("virtual_app_route", it) }
            p.virtualAppStateJson?.let { put("virtual_app_state_json", it) }
            p.webUrl?.let { put("web_url", it) }
            p.clipboardText?.let { put("clipboard_text", it) }
            p.fileName?.let { put("file_name", it) }
            p.fileMimeType?.let { put("file_mime_type", it) }
            p.fileTransferUrl?.let { put("file_transfer_url", it) }
            p.togetherRoomId?.let { put("together_room_id", it) }
            put("pause_source_on_success", p.pauseSourceOnSuccess)
        }
    }
}
