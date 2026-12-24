// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

import android.content.Context
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Videocam
import de.faserf.common.handoff.UniversalHandoffBridgeHost

private const val HANDOFF_PREFS_NAME = "faserf_handoff_settings"
private const val KEY_CLIPBOARD_PRIVACY = "clipboard_privacy_filter_enabled"
private const val KEY_PROXIMITY_PREFIX = "proximity_auto_switch_"

private val DEFAULT_PROXIMITY_ROOMS = listOf("Living Room", "Bedroom", "Kitchen", "Office")

/**
 * Persists lightweight Handoff & Continuity preferences local to the Launcher UI.
 */
object HandoffSettingsPrefs {
    fun isClipboardPrivacyEnabled(context: Context): Boolean =
        context.getSharedPreferences(HANDOFF_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_CLIPBOARD_PRIVACY, true)

    fun setClipboardPrivacyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(HANDOFF_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CLIPBOARD_PRIVACY, enabled)
            .apply()
    }

    fun isRoomAutoSwitchEnabled(context: Context, room: String): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance
        if (bridge != null) return bridge.isRoomAutoSwitchEnabled(room)
        return context.getSharedPreferences(HANDOFF_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("$KEY_PROXIMITY_PREFIX${room.lowercase()}", false)
    }

    fun setRoomAutoSwitchEnabled(context: Context, room: String, enabled: Boolean) {
        context.getSharedPreferences(HANDOFF_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("$KEY_PROXIMITY_PREFIX${room.lowercase()}", enabled)
            .apply()
        UniversalHandoffBridgeHost.instance?.setRoomAutoSwitch(room, enabled)
    }
}

/**
 * Renders the Handoff & Continuity settings category items inside [LauncherSettingsHub].
 */
internal fun LazyListScope.renderHandoffContinuityItems(
    context: Context,
    deviceId: String,
    onNotice: (String) -> Unit,
) {
    item {
        OsStatusPill(
            label = "Universal Handoff",
            value = if (UniversalHandoffBridgeHost.instance != null) "Connected (Multi-Protocol)" else "Host bridge unbound",
            ok = UniversalHandoffBridgeHost.instance != null,
        )
    }
    item {
        val enabled = HandoffSettingsPrefs.isClipboardPrivacyEnabled(context)
        OsSettingRow(
            title = "Universal Clipboard 2.0 Privacy Filter",
            detail = if (enabled) "ON — Blocks API keys, JWTs, bearer tokens & OTP hints" else "OFF — Syncs clipboard text unfiltered",
            icon = Icons.Default.ContentPaste,
        ) {
            val next = !HandoffSettingsPrefs.isClipboardPrivacyEnabled(context)
            HandoffSettingsPrefs.setClipboardPrivacyEnabled(context, next)
            onNotice("Clipboard privacy filter: ${if (next) "ON" else "OFF"}")
        }
    }
    DEFAULT_PROXIMITY_ROOMS.forEach { room ->
        item(key = "proximity_room_$room") {
            val active = HandoffSettingsPrefs.isRoomAutoSwitchEnabled(context, room)
            OsSettingRow(
                title = "Proximity Auto-Switch · $room",
                detail = if (active) "ON — Automatically offer/switch playback in $room" else "OFF — Manual handoff only",
                icon = Icons.Default.Sensors,
            ) {
                val next = !HandoffSettingsPrefs.isRoomAutoSwitchEnabled(context, room)
                HandoffSettingsPrefs.setRoomAutoSwitchEnabled(context, room, next)
                onNotice("$room auto-switch: ${if (next) "ON" else "OFF"}")
            }
        }
    }
    item {
        OsSettingRow(
            title = "NFC Tag Writer (1-Tap Handoff)",
            detail = "Write room handoff URI onto an NFC sticker for instant tap-to-transfer",
            icon = Icons.Default.Nfc,
        ) {
            val bridge = UniversalHandoffBridgeHost.instance
            if (bridge != null) {
                bridge.openNfcTagWriter(targetId = deviceId.ifBlank { "default" }, roomName = "Living Room")
                onNotice("Opened NFC Tag Writer")
            } else {
                onNotice("NFC Tag Writer requires active host bridge")
            }
        }
    }
    item {
        OsSettingRow(
            title = "Continuity Camera Test",
            detail = "Stream this device camera wirelessly to a desktop or TV receiver",
            icon = Icons.Default.Videocam,
        ) {
            val bridge = UniversalHandoffBridgeHost.instance
            if (bridge != null) {
                bridge.startContinuityCamera("camera")
                onNotice("Starting Continuity Camera…")
            } else {
                onNotice("Continuity Camera unavailable")
            }
        }
    }
    item {
        OsSettingRow(
            title = "Continuity Wireless Mic Test",
            detail = "Use this device as a low-latency wireless microphone",
            icon = Icons.Default.Mic,
        ) {
            val bridge = UniversalHandoffBridgeHost.instance
            if (bridge != null) {
                bridge.startContinuityCamera("mic")
                onNotice("Starting Wireless Mic…")
            } else {
                onNotice("Wireless Mic unavailable")
            }
        }
    }
    item {
        OsSettingRow(
            title = "Pull Active Session Here",
            detail = "Resume whatever is currently playing on another FaserF device",
            icon = Icons.Default.Cast,
        ) {
            val bridge = UniversalHandoffBridgeHost.instance
            if (bridge != null) {
                bridge.requestPull(null)
                onNotice("Pulling active session…")
            } else {
                onNotice("Pull-to-Here unavailable")
            }
        }
    }
}
