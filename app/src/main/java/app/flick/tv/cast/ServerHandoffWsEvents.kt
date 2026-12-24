// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.TogetherRoomState
import org.json.JSONArray
import org.json.JSONObject

/** Events decoded from `/api/ws/playback` matching the server-hub contract (#8). */
sealed interface ServerHandoffEvent {
    data class HandoffReceived(val raw: JSONObject) : ServerHandoffEvent
    data class ApprovalRequired(val approval: PendingWanApproval) : ServerHandoffEvent
    data class HandoffAck(val handoffId: String, val ok: Boolean, val message: String) : ServerHandoffEvent
    data class PullRequest(val requesterDeviceId: String, val requesterName: String) : ServerHandoffEvent
    data class ActivitySnapshot(val entries: List<ContinuityEntry>) : ServerHandoffEvent
    data class LiveActivitiesUpdated(val activities: List<LiveActivityRecord>) : ServerHandoffEvent
    data class ClipboardSynced(val entry: ClipboardEntry) : ServerHandoffEvent
    data class ProximitySuggested(val suggestion: ProximitySuggestion) : ServerHandoffEvent
    data class TogetherSynced(val state: TogetherRoomState) : ServerHandoffEvent
}

internal object ServerHandoffJsonParser {
    fun parseWsEvent(raw: String): ServerHandoffEvent? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val type = json.optString("type").ifBlank { json.optString("event") }.lowercase()
        val data = json.optJSONObject("data") ?: json.optJSONObject("payload") ?: json
        return when (type) {
            "handoff" -> ServerHandoffEvent.HandoffReceived(data)
            "handoff_approval_required" -> ServerHandoffEvent.ApprovalRequired(
                PendingWanApproval(
                    handoffId = data.optString("handoff_id", data.optString("id")),
                    sourceDeviceName = data.optString("source_device_name", data.optString("from_name", "Remote device")),
                    title = data.optString("title", "Incoming handoff"),
                    kind = data.optString("kind", "media"),
                    trustZone = data.optString("trust_zone", "remote_wan"),
                    remoteAddress = data.optString("remote_address"),
                ),
            )
            "handoff_ack" -> ServerHandoffEvent.HandoffAck(
                handoffId = data.optString("handoff_id", data.optString("id")),
                ok = data.optBoolean("ok", true),
                message = data.optString("message"),
            )
            "pull_request" -> ServerHandoffEvent.PullRequest(
                requesterDeviceId = data.optString("requester_device_id", data.optString("from_device_id")),
                requesterName = data.optString("requester_device_name", data.optString("from_name", "Peer")),
            )
            "activity_snapshot" -> ServerHandoffEvent.ActivitySnapshot(
                parseContinuityList(data.optJSONArray("activities") ?: data.optJSONArray("items")),
            )
            "live_activities" -> ServerHandoffEvent.LiveActivitiesUpdated(
                parseLiveActivities(data.optJSONArray("activities") ?: data.optJSONArray("items")),
            )
            "clipboard_sync" -> parseClipboardEntry(data)?.let { ServerHandoffEvent.ClipboardSynced(it) }
            "proximity_suggestion" -> ServerHandoffEvent.ProximitySuggested(
                ProximitySuggestion(
                    id = data.optString("id", "prox-${System.currentTimeMillis()}"),
                    room = data.optString("room"),
                    targetId = data.optString("target_id"),
                    targetName = data.optString("target_name", data.optString("room", "Nearby device")),
                    reason = data.optString("reason", "Detected nearby"),
                    autoSwitchEnabled = data.optBoolean("auto_switch", false),
                    confidence = data.optDouble("confidence", 0.8).toFloat(),
                ),
            )
            "together_sync" -> parseTogetherState(data)?.let { ServerHandoffEvent.TogetherSynced(it) }
            else -> null
        }
    }

    fun parseTargets(array: JSONArray?): List<HandoffTarget> {
        if (array == null) return emptyList()
        val out = mutableListOf<HandoffTarget>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            val proto = parseProtocol(o.optString("protocol"))
            val cat = parseCategory(o.optString("category", o.optString("device_type")))
            out.add(
                HandoffTarget(
                    id = id,
                    name = o.optString("name", id),
                    protocol = proto,
                    category = cat,
                    host = o.optString("host").takeIf { it.isNotBlank() },
                    port = o.optInt("port", 0).takeIf { it > 0 },
                    supportsAudio = o.optBoolean("supports_audio", true),
                    supportsVideo = o.optBoolean("supports_video", cat != HandoffDeviceCategory.SPEAKER && cat != HandoffDeviceCategory.SPEAKER_GROUP),
                    haEntityId = o.optString("ha_entity_id").takeIf { it.isNotBlank() },
                    modelName = o.optString("model_name").takeIf { it.isNotBlank() },
                    isPaired = o.optBoolean("is_paired", proto == HandoffProtocol.SERVER_RELAY),
                    isActiveOutput = o.optBoolean("is_active_output", false),
                    roomName = o.optString("room").ifBlank { o.optString("room_name") }.takeIf { it.isNotBlank() },
                    isOnline = o.optBoolean("is_online", true),
                ),
            )
        }
        return out
    }

    fun parseClipboardEntry(o: JSONObject): ClipboardEntry? {
        val text = o.optString("text")
        val fileUrl = o.optString("file_url").ifBlank { o.optString("download_url") }.takeIf { it.isNotBlank() }
        if (text.isBlank() && fileUrl == null) return null
        return ClipboardEntry(
            entryId = o.optString("entry_id", o.optString("id", "cb-${System.currentTimeMillis()}")),
            text = text,
            kind = o.optString("kind", if (fileUrl != null) "file" else "text"),
            sourceDevice = o.optString("source_device", o.optString("device_name")),
            timestampMs = o.optLong("timestamp_ms", System.currentTimeMillis()),
            fileUrl = fileUrl,
            fileName = o.optString("file_name").takeIf { it.isNotBlank() },
        )
    }

    fun parseClipboardList(arr: JSONArray?): List<ClipboardEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseClipboardEntry(o)?.let(::add)
            }
        }
    }

    fun parseLiveActivities(arr: JSONArray?): List<LiveActivityRecord> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val kind = runCatching {
                    HandoffContentKind.valueOf(o.optString("kind", "MUSIC_AUDIO").uppercase())
                }.getOrDefault(HandoffContentKind.MUSIC_AUDIO)
                add(
                    LiveActivityRecord(
                        activityId = o.optString("activity_id", o.optString("id", "act-$i")),
                        deviceId = o.optString("device_id"),
                        deviceName = o.optString("device_name", "Device"),
                        kind = kind,
                        title = o.optString("title"),
                        subtitle = o.optString("subtitle"),
                        artworkUrl = o.optString("artwork_url").takeIf { it.isNotBlank() },
                        roomName = o.optString("room").takeIf { it.isNotBlank() },
                        isPlaying = o.optBoolean("is_playing", true),
                        positionMs = o.optLong("position_ms", 0L),
                        durationMs = o.optLong("duration_ms", 0L),
                        updatedAtMs = o.optLong("updated_at_ms", System.currentTimeMillis()),
                        canPull = o.optBoolean("can_pull", true),
                    ),
                )
            }
        }
    }

    fun parseContinuityList(arr: JSONArray?): List<ContinuityEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    ContinuityEntry(
                        deviceId = o.optString("device_id"),
                        deviceName = o.optString("device_name", "Device"),
                        appId = o.optString("active_app", o.optString("app_id", "home")),
                        title = o.optString("title", o.optString("active_app", "Active")),
                        stateJson = o.optString("active_state").takeIf { it.isNotBlank() },
                        roomName = o.optString("room").takeIf { it.isNotBlank() },
                        updatedAtMs = o.optLong("updated_at_ms", System.currentTimeMillis()),
                    ),
                )
            }
        }
    }

    fun parseTogetherState(o: JSONObject): TogetherRoomState? {
        val roomId = o.optString("room_id", o.optString("id")).ifBlank { return null }
        val participantsArr = o.optJSONArray("participants")
        val participants = buildList {
            if (participantsArr != null) {
                for (i in 0 until participantsArr.length()) {
                    add(participantsArr.optString(i))
                }
            }
        }
        return TogetherRoomState(
            roomId = roomId,
            mediaKind = o.optString("media_kind", "video"),
            itemId = o.optString("item_id"),
            hostDeviceId = o.optString("host_device_id"),
            title = o.optString("title"),
            positionMs = o.optLong("position_ms", 0L),
            isPlaying = o.optBoolean("is_playing", false),
            participants = participants,
            updatedAtMs = o.optLong("updated_at_ms", System.currentTimeMillis()),
            serverTimestampMs = o.optLong("server_timestamp_ms", System.currentTimeMillis()),
        )
    }

    private fun parseProtocol(raw: String): HandoffProtocol = when (raw.trim().lowercase()) {
        "faserf_peer", "peer" -> HandoffProtocol.FASERF_PEER
        "google_cast", "chromecast", "cast" -> HandoffProtocol.GOOGLE_CAST
        "matter_casting", "matter" -> HandoffProtocol.MATTER_CASTING
        "airplay_2", "airplay", "airplay2" -> HandoffProtocol.AIRPLAY_2
        "dlna_upnp", "dlna", "upnp" -> HandoffProtocol.DLNA_UPNP
        "home_assistant", "ha" -> HandoffProtocol.HOME_ASSISTANT
        else -> HandoffProtocol.SERVER_RELAY
    }

    private fun parseCategory(raw: String): HandoffDeviceCategory = when (raw.trim().lowercase()) {
        "speaker_group", "group" -> HandoffDeviceCategory.SPEAKER_GROUP
        "speaker", "audio" -> HandoffDeviceCategory.SPEAKER
        "desktop", "pc", "windows" -> HandoffDeviceCategory.DESKTOP
        "phone_tablet", "phone", "tablet", "mobile" -> HandoffDeviceCategory.PHONE_TABLET
        else -> HandoffDeviceCategory.TV_DISPLAY
    }
}
