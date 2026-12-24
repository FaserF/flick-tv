package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.ambilight.DesktopCaptureMode
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.omnidesk.OmniDeskLightingMode
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

private const val TAG = "DesktopAppController"

internal fun DesktopAppController.executeOmniDeskCommand(action: String, params: JSONObject): JSONObject {
    val ok = runBlocking {
        when (action.lowercase()) {
            "room_ambilight_toggle" -> {
                if (params.optBoolean("enabled", !roomAmbilight.active.value)) {
                    roomAmbilight.start()
                } else {
                    roomAmbilight.stopAndRestore()
                }
                true
            }
            "monitor_ambilight_power" -> omnideskClient.setMonitorAmbilightPower(params.optBoolean("power", true))
            "monitor_ambilight_mode" -> omnideskClient.setMonitorAmbilightMode(params.optString("mode", "ambilight"))
            "monitor_desk_glow" -> omnideskClient.setMonitorDeskGlow(params.optBoolean("enabled", true))
            "keyboard_source" -> omnideskClient.setLightingSource(OmniDeskLightingMode.fromId(params.optString("mode")))
            "keyboard_main_light" -> omnideskClient.setMainLight(
                params.optString("effect", "static"),
                params.optString("color", "#38BDF8"),
                params.optInt("brightness", 80),
            )
            "keyboard_side_light" -> omnideskClient.setSideLight(
                params.optString("effect", "static"),
                params.optString("color", "#38BDF8"),
                params.optInt("brightness", 80),
            )
            "keyboard_tft_card" -> omnideskClient.pushScreenCard(
                params.optString("title", "Smart Home"),
                params.optString("message", ""),
                params.optString("color", "#38BDF8"),
            )
            "keyboard_profile" -> omnideskClient.setProfile(params.optInt("profile", 0))
            "keyboard_overlay" -> omnideskClient.setZoneOverlay(
                params.optInt("overlay_id", 1),
                params.optString("zone", "all"),
                params.optString("color", "#FF5500"),
            )
            "pc_case_light" -> omnideskClient.setPcCaseLight(
                params.optBoolean("power", true),
                params.optString("color").ifBlank { null },
            )
            "pc_action" -> omnideskClient.sendPcAction(params.optString("command", params.optString("action", "lock")))
            "logitech_dpi" -> omnideskClient.setLogitechDpi(params.optInt("dpi", 1000))
            "logitech_smartshift" -> {
                val requested = params.optString("mode", "toggle")
                val nextMode = if (requested.equals("toggle", true)) {
                    if (omnideskStatus.value.logitech.smartShiftMode.equals("Ratchet", true)) "Free" else "Ratchet"
                } else {
                    requested
                }
                omnideskClient.setLogitechSmartShift(nextMode, if (params.has("sensitivity")) params.optInt("sensitivity") else null)
            }
            else -> false
        }
    }
    if (ok) refreshOmniDeskStatus()
    return JSONObject().put("ok", ok).put("action", action)
}

internal fun DesktopAppController.createCompanionServer(prefs: DesktopPreferences): DesktopCompanionServer =
    DesktopCompanionServer(
        port = prefs.companionPort,
        deviceId = "windows-${prefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-")}",
        deviceName = prefs.receiverName,
        onProvisionHa = { body ->
            val url = body.optString("ha_url").ifBlank { body.optString("url") }
            val tok = body.optString("ha_token").ifBlank { body.optString("token") }
            val devId = body.optString("device_id").ifBlank {
                "windows-${prefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-")}"
            }
            val devSecret = body.optString("device_secret")
            if (url.isNotBlank()) updatePreferences { it.copy(haUrl = url) }
            if (tok.isNotBlank()) saveHaToken(tok)
            if (devSecret.isNotBlank()) saveSecret("ha_device_secret", devSecret)
            if (url.isNotBlank() && tok.isNotBlank() && devSecret.isNotBlank()) {
                haSyncClient.connect(url, tok, devId, devSecret)
            }
        },
        onOmniDeskStatus = {
            JSONObject()
                .put("ok", true)
                .put("omnidesk", omnideskStatus.value.toJson())
                .put("room_ambilight", roomAmbilight.statusJson())
        },
        onOmniDeskCommand = ::dispatchOmniDeskCommand,
        onAmbilightStatus = { roomAmbilight.statusJson() },
        onAmbilightConfig = { patch ->
            val cur = roomAmbilight.config.value
            val next = cur.copy(
                enabled = patch.optBoolean("enabled", cur.enabled),
                roomProfile = patch.optString("room_profile", cur.roomProfile),
                lampsJson = if (patch.has("lamps_json")) patch.optString("lamps_json") else cur.lampsJson,
                monitorIndex = patch.optInt("monitor_index", cur.monitorIndex),
                captureMode = DesktopCaptureMode.fromId(patch.optString("capture_mode", cur.captureMode.id)),
                dynamicBrightness = patch.optBoolean("dynamic_brightness", cur.dynamicBrightness),
                nightMaxBrightness = patch.optInt("night_max_brightness", cur.nightMaxBrightness).coerceIn(15, 100),
                autoTurnOnDark = patch.optBoolean("auto_turn_on_dark", cur.autoTurnOnDark),
            )
            roomAmbilight.updateConfig(next)
            updatePreferences {
                it.copy(
                    lightingRoomProfile = next.roomProfile,
                    lightingLampsJson = next.lampsJson,
                    lightingMonitorIndex = next.monitorIndex,
                    lightingCaptureMode = next.captureMode.id,
                    lightingDynamicBrightness = next.dynamicBrightness,
                    lightingNightMaxBrightness = next.nightMaxBrightness,
                    lightingAutoTurnOnDark = next.autoTurnOnDark,
                )
            }
            roomAmbilight.statusJson()
        },
    )

internal fun DesktopCompanionServer.startSafely(): DesktopCompanionServer? =
    runCatching { start(); this }
        .onFailure { err -> DesktopLog.w(TAG, err) { "Could not start Desktop Companion server" } }
        .getOrNull()
