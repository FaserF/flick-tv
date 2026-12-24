// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class PreCallPlaybackSnapshot(
    val wasPlaying: Boolean,
    val isMusic: Boolean,
    val title: String,
    val packageName: String,
    val callId: String,
)

data class PeerDeviceState(
    val deviceId: String,
    val deviceName: String,
    val role: String,
    val inputFocused: Boolean,
    val inputHint: String,
    val mediaState: String,
    val mediaTitle: String,
    val mediaArtist: String,
    val mediaPackage: String,
    val isMusic: Boolean,
    val updatedAtMs: Long,
)

data class EveningHandoffCandidate(
    val sourceDeviceId: String,
    val sourceName: String,
    val title: String,
    val packageName: String,
    val positionMs: Long,
    val expiresAtMs: Long,
)

/**
 * Pure classification helpers for cross-device call synergy and continuity handoff.
 */
object SynergyRules {
    const val HANDOFF_TTL_MS: Long = 15 * 60 * 1000L

    private val MUSIC_TOKENS = listOf(
        "spotify", "deezer", "tidal", "soundcloud", "plexamp", "music", "audio",
        "mediahub", "ytmusic", "youtube.music", "apple.android.music", "pandora",
    )
    private val VIDEO_TOKENS = listOf(
        "netflix", "prime", "amazonvideo", "disney", "jellyfin", "emby",
        "kodi", "youtube", "smarttube", "twitch", "crunchyroll", "cloudstream", "plex", "video",
    )

    fun isMusicPlayback(packageName: String, isMediaHub: Boolean = false): Boolean {
        if (isMediaHub) return true
        val p = packageName.lowercase()
        if (p.contains("youtube.music") || p.contains("ytmusic")) return true
        if (MUSIC_TOKENS.any { p.contains(it) }) return true
        if (VIDEO_TOKENS.any { p.contains(it) }) return false
        return false
    }

    /**
     * Policy: on call end, ONLY music auto-resumes. Movies/videos remain paused with a subtle Play hint.
     */
    fun shouldAutoResumeAfterCall(snapshot: PreCallPlaybackSnapshot?): Boolean {
        if (snapshot == null) return false
        return snapshot.wasPlaying && snapshot.isMusic
    }

    fun isHandoffValid(candidate: EveningHandoffCandidate?, nowMs: Long): Boolean =
        candidate != null && candidate.title.isNotBlank() && nowMs < candidate.expiresAtMs

    fun parsePeerState(json: JSONObject): PeerDeviceState? {
        val id = json.optString("device_id").trim()
        if (id.isBlank()) return null
        return PeerDeviceState(
            deviceId = id,
            deviceName = json.optString("device_name", id),
            role = json.optString("role", "tv"),
            inputFocused = json.optBoolean("input_focused", false),
            inputHint = json.optString("input_hint", ""),
            mediaState = json.optString("media_state", "idle"),
            mediaTitle = json.optString("media_title", ""),
            mediaArtist = json.optString("media_artist", ""),
            mediaPackage = json.optString("media_package", ""),
            isMusic = json.optBoolean("is_music", false),
            updatedAtMs = json.optLong("updated_at_ms", 0L),
        )
    }

    fun parseHandoff(json: JSONObject): EveningHandoffCandidate? {
        val title = json.optString("title").trim()
        val exp = json.optLong("expires_at_ms", 0L)
        if (title.isBlank() || exp <= 0L) return null
        return EveningHandoffCandidate(
            sourceDeviceId = json.optString("source_device_id", ""),
            sourceName = json.optString("source_name", "TV"),
            title = title,
            packageName = json.optString("package", ""),
            positionMs = json.optLong("position_ms", 0L),
            expiresAtMs = exp,
        )
    }
}

/**
 * Shared MQTT + HA event bus coordinating:
 * - Native & VoIP incoming call pause / TV Call HUD / music-only auto-resume
 * - Peer device live input-focus ("Type on TV") & active media state
 * - Evening cross-room handoff banners (15-min TTL)
 */
class CrossDeviceSynergyBus(
    private val configStore: EcosystemConfigStore,
    private val mqtt: MqttClientManager,
    private val scope: CoroutineScope,
    private val isTvDevice: Boolean,
    private val pauseLocalMedia: () -> Unit,
    private val resumeLocalMedia: () -> Unit,
    private val dispatchHud: (JSONObject) -> Unit,
    private val dismissHud: (String) -> Unit,
    private val launchHandoff: (packageName: String, title: String) -> Unit,
) {
    private val http = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)
    @Volatile private var preCallSnapshot: PreCallPlaybackSnapshot? = null
    @Volatile private var localInputFocused: Boolean = false
    @Volatile private var localInputHint: String = ""

    fun registerMqttHandlers() {
        val prefix = configStore.current.topicPrefix.trim('/').ifEmpty { "faserf" }
        mqtt.registerHandler("$prefix/synergy/#") { topic, payload ->
            handleIncomingTopic(topic, payload)
        }
    }

    fun handleIncomingTopic(topic: String, payload: String) {
        if (PluginRelayRouter.dispatch(topic, payload)) return
        val obj = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val selfId = configStore.current.deviceId
        when {
            topic.endsWith("/synergy/call") -> handleRemoteCallEvent(obj, selfId)
            topic.contains("/synergy/peers/") -> {
                val peer = SynergyRules.parsePeerState(obj) ?: return
                if (peer.deviceId == selfId) return
                val next = LinkedHashMap(_remotePeers.value)
                next[peer.deviceId] = peer
                _remotePeers.value = next
            }
            topic.endsWith("/synergy/handoff") -> {
                val targetId = obj.optString("target_device_id")
                if (targetId.isNotBlank() && targetId != selfId) return
                if (obj.optBoolean("clear", false)) {
                    _eveningHandoff.value = null
                    return
                }
                val candidate = SynergyRules.parseHandoff(obj)
                if (SynergyRules.isHandoffValid(candidate, System.currentTimeMillis())) {
                    _eveningHandoff.value = candidate
                    val valid = candidate!!
                    val bridge = UniversalHandoffBridgeHost.instance
                    if (bridge != null) {
                        val isMusic = SynergyRules.isMusicPlayback(valid.packageName)
                        bridge.reportActiveContext(
                            appId = valid.packageName.ifBlank { "synergy_handoff" },
                            title = valid.title,
                            stateJson = JSONObject()
                                .put("sourceDeviceId", valid.sourceDeviceId)
                                .put("sourceName", valid.sourceName)
                                .put("package", valid.packageName)
                                .put("positionMs", valid.positionMs)
                                .put("isMusic", isMusic)
                                .toString(),
                        )
                        if (isTvDevice && obj.optBoolean("auto_launch", false) && valid.packageName.isNotBlank()) {
                            bridge.requestPull(valid.sourceDeviceId.takeIf { it.isNotBlank() })
                        }
                    } else {
                        val pkg = obj.optString("package")
                        if (isTvDevice && obj.optBoolean("auto_launch", false) && pkg.isNotBlank()) {
                            launchHandoff(pkg, valid.title)
                        }
                    }
                } else {
                    _eveningHandoff.value = null
                }
            }
        }
    }

    private fun handleRemoteCallEvent(obj: JSONObject, selfId: String) {
        if (!isTvDevice) return
        val state = obj.optString("state").lowercase()
        val callId = obj.optString("call_id", "call")
        val caller = obj.optString("caller", "Unbekannt")
        val sourceLabel = obj.optString("source_label", "Anruf")
        val accentHex = obj.optString("accent_hex", "#38BDF8")
        val snap = LauncherNotificationListenerService.media.value

        when (state) {
            "ringing" -> {
                val wasPlaying = snap.state == "playing"
                val isMusic = SynergyRules.isMusicPlayback(snap.packageName, snap.mediaHubActive)
                preCallSnapshot = PreCallPlaybackSnapshot(wasPlaying, isMusic, snap.title, snap.packageName, callId)
                if (wasPlaying) pauseLocalMedia()
                val hud = JSONObject()
                    .put("id", CALL_HUD_ID)
                    .put("badge", sourceLabel)
                    .put("accent_hex", accentHex)
                    .put("title", "Anruf: $caller")
                    .put("message", if (wasPlaying) "Wiedergabe pausiert" else "Eingehender $sourceLabel-Anruf")
                    .put("position", "top_end")
                    .put("duration_s", 60)
                    .put("post_system_notification", true)
                dispatchHud(hud)
            }
            "active" -> {
                if (preCallSnapshot?.callId == callId || preCallSnapshot == null) {
                    val hud = JSONObject()
                        .put("id", CALL_HUD_ID)
                        .put("badge", sourceLabel)
                        .put("accent_hex", accentHex)
                        .put("title", "Anruf: $caller")
                        .put("message", "Anruf aktiv")
                        .put("position", "top_end")
                        .put("duration_s", 60)
                        .put("post_system_notification", false)
                    dispatchHud(hud)
                }
            }
            "ended" -> {
                dismissHud(CALL_HUD_ID)
                val saved = preCallSnapshot
                preCallSnapshot = null
                if (SynergyRules.shouldAutoResumeAfterCall(saved)) {
                    resumeLocalMedia()
                } else if (saved != null && saved.wasPlaying) {
                    val hint = JSONObject()
                        .put("id", "${CALL_HUD_ID}_ended")
                        .put("badge", "Wiedergabe")
                        .put("accent_hex", "#64748B")
                        .put("title", "Anruf beendet")
                        .put("message", "Weiter mit Play")
                        .put("position", "top_end")
                        .put("duration_s", 10)
                        .put("post_system_notification", false)
                        .put("actions", JSONArray().put(JSONObject().put("id", "resume_now").put("label", "Weiter")))
                    dispatchHud(hint)
                }
            }
        }
        FaserfLogger.d(TAG, "Handled remote call state=$state self=$selfId")
    }

    fun publishCallEvent(ev: CallSynergyEvent) {
        val cfg = configStore.current
        val prefix = cfg.topicPrefix.trim('/').ifEmpty { "faserf" }
        val json = JSONObject()
            .put("call_id", ev.callId)
            .put("state", ev.state)
            .put("caller", ev.caller)
            .put("source", ev.source.key)
            .put("source_label", ev.source.label)
            .put("accent_hex", ev.source.accentHex)
            .put("rgb_color", JSONArray(ev.source.rgb))
            .put("package", ev.packageName)
            .put("origin_device", cfg.deviceId)
            .put("ts", ev.timestampMs)
        mqtt.publish("$prefix/synergy/call", json.toString(), qos = 1, retained = false)
        if (cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()) {
            val eventName = if (ev.state == "ended") "hermes_call_ended" else "hermes_incoming_call"
            postHaEvent(cfg.haUrl, cfg.haToken, eventName, json)
        }
    }

    fun onLocalInputFocusChanged(focused: Boolean, hint: String) {
        if (localInputFocused == focused && localInputHint == hint) return
        localInputFocused = focused
        localInputHint = hint
        publishLocalPeerState()
    }

    fun publishLocalPeerState() {
        val cfg = configStore.current
        if (!cfg.mqttConfigured) return
        val prefix = cfg.topicPrefix.trim('/').ifEmpty { "faserf" }
        val snap = LauncherNotificationListenerService.media.value
        val json = JSONObject()
            .put("device_id", cfg.deviceId)
            .put("device_name", cfg.deviceName)
            .put("role", if (isTvDevice) "tv" else "phone")
            .put("input_focused", localInputFocused)
            .put("input_hint", localInputHint.take(40))
            .put("media_state", snap.state)
            .put("media_title", snap.title)
            .put("media_artist", snap.artist)
            .put("media_package", snap.packageName)
            .put("is_music", SynergyRules.isMusicPlayback(snap.packageName, snap.mediaHubActive))
            .put("updated_at_ms", System.currentTimeMillis())
        mqtt.publish("$prefix/synergy/peers/${cfg.deviceId}", json.toString(), qos = 0, retained = true)
    }

    private fun postHaEvent(haUrl: String, token: String, eventName: String, body: JSONObject) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val url = "${haUrl.trimEnd('/')}/api/events/$eventName"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        FaserfLogger.w(TAG, "HA event $eventName returned HTTP ${resp.code}")
                    }
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "HA event $eventName failed: ${err.message}", err)
            }
        }
    }

    companion object {
        private const val TAG = "CrossDeviceSynergy"
        const val CALL_HUD_ID = "active_call_hud"

        private val _remotePeers = MutableStateFlow<Map<String, PeerDeviceState>>(emptyMap())
        val remotePeers: StateFlow<Map<String, PeerDeviceState>> = _remotePeers.asStateFlow()

        private val _eveningHandoff = MutableStateFlow<EveningHandoffCandidate?>(null)
        val eveningHandoff: StateFlow<EveningHandoffCandidate?> = _eveningHandoff.asStateFlow()

        @Volatile
        private var activeMqtt: MqttClientManager? = null

        @Volatile
        private var activePrefix: String = "faserf"

        @Volatile
        private var activeSelfId: String = ""

        @Volatile
        private var activeSelfName: String = ""

        internal fun bindStatic(mqtt: MqttClientManager, prefix: String, selfId: String, selfName: String) {
            activeMqtt = mqtt
            activePrefix = prefix.trim('/').ifEmpty { "faserf" }
            activeSelfId = selfId
            activeSelfName = selfName
            PluginRelayRouter.setPublisher { ns, sub, body ->
                mqtt.publish("$activePrefix/synergy/$ns/$sub", body, qos = 1, retained = false)
            }
        }

        internal fun unbindStatic() {
            activeMqtt = null
            PluginRelayRouter.setPublisher(null)
        }

        fun sendTextToPeerTv(targetDeviceId: String, text: String): Boolean {
            val m = activeMqtt ?: return false
            if (targetDeviceId.isBlank() || text.isBlank()) return false
            val base = HaMqttDiscovery.baseTopic(activePrefix, targetDeviceId)
            val payload = JSONObject().put("command", "INPUT_TEXT").put("text", text).toString()
            return m.publish("$base/remote/command", payload, qos = 1, retained = false)
        }

        fun sendMediaCommandToPeer(targetDeviceId: String, action: String): Boolean {
            val m = activeMqtt ?: return false
            if (targetDeviceId.isBlank() || action.isBlank()) return false
            val base = HaMqttDiscovery.baseTopic(activePrefix, targetDeviceId)
            return m.publish("$base/media_player/command", JSONObject().put("action", action).toString(), qos = 1, retained = false)
        }

        fun handoffMediaToPeer(targetDeviceId: String, title: String, packageName: String, positionMs: Long = 0L): Boolean {
            val bridge = UniversalHandoffBridgeHost.instance
            if (bridge != null) {
                val isMusic = SynergyRules.isMusicPlayback(packageName)
                val payload = UniversalHandoffPayload(
                    kind = if (isMusic) HandoffContentKind.MUSIC_AUDIO else HandoffContentKind.CINEMA_VIDEO,
                    title = title,
                    positionMs = positionMs.coerceAtLeast(0L),
                    isPlaying = true,
                    virtualAppId = packageName.takeIf { it.isNotBlank() },
                    virtualAppStateJson = JSONObject()
                        .put("targetDeviceId", targetDeviceId)
                        .put("package", packageName)
                        .put("sourceDeviceId", activeSelfId)
                        .toString(),
                )
                bridge.requestHandoff(payload, title)
                return true
            }
            val m = activeMqtt ?: return false
            val payload = JSONObject()
                .put("source_device_id", activeSelfId)
                .put("source_name", activeSelfName.ifBlank { activeSelfId })
                .put("target_device_id", targetDeviceId)
                .put("title", title)
                .put("package", packageName)
                .put("position_ms", positionMs)
                .put("auto_launch", true)
                .put("expires_at_ms", System.currentTimeMillis() + SynergyRules.HANDOFF_TTL_MS)
                .toString()
            return m.publish("$activePrefix/synergy/handoff", payload, qos = 1, retained = true)
        }

        fun clearEveningHandoff() {
            _eveningHandoff.value = null
            activeMqtt?.publish("$activePrefix/synergy/handoff", JSONObject().put("clear", true).toString(), qos = 0, retained = true)
        }
    }
}
