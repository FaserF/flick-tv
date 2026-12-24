// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.googlehome.GoogleHomeCommand
import de.faserf.googlehome.GoogleHomeCommandResult
import de.faserf.googlehome.GoogleHomeDevice
import de.faserf.googlehome.GoogleHomeDeviceType
import de.faserf.googlehome.GoogleHomeRoom
import de.faserf.googlehome.GoogleHomeStructure
import de.faserf.googlehome.GoogleHomeTrait
import de.faserf.googlehome.HaGoogleHomeFallbackAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Full-fidelity Home Assistant fallback adapter for Google Home:
 * - Exposes ALL Home Assistant entities (no 24-entity cap).
 * - Groups entities dynamically into inferred room/area buckets (no single `ha_default` bucket).
 * - Dispatches full trait commands via HA REST `/api/services/{domain}/{service}`.
 */
internal class GoogleHomeHaFallback(
    private val configProvider: () -> FaserfRuntimeConfig,
    private val entitiesProvider: suspend () -> List<HaLiveEntity>,
    private val fallbackToggle: suspend (String) -> Boolean,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
) : HaGoogleHomeFallbackAdapter {

    override val isAvailable: Boolean
        get() = configProvider().haConfigured

    override suspend fun executeCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        val cfg = configProvider()
        val entityId = command.deviceId
        val domain = entityId.substringBefore('.', "")
        if (domain.isBlank() || !cfg.haConfigured) {
            val ok = fallbackToggle(entityId)
            return GoogleHomeCommandResult(
                success = ok,
                message = if (ok) "Sent via Home Assistant" else "Home Assistant command failed",
                deviceId = entityId,
                requestId = command.requestId,
            )
        }
        val (svcDomain, svcName, payload) = mapTraitCommandToHaService(domain, entityId, command)
        val ok = callHaService(cfg.haUrl, cfg.haToken, svcDomain, svcName, payload)
        return GoogleHomeCommandResult(
            success = ok,
            message = if (ok) "Executed $svcDomain.$svcName" else "Failed $svcDomain.$svcName",
            deviceId = entityId,
            requestId = command.requestId,
        )
    }

    override suspend fun fetchStructures(): List<GoogleHomeStructure> {
        val entities = entitiesProvider()
        if (entities.isEmpty()) return emptyList()
        val roomsByName = linkedMapOf<String, MutableList<GoogleHomeDevice>>()
        for (entity in entities) {
            val roomName = inferRoomName(entity)
            val roomId = roomName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "general" }
            val device = entity.toGoogleHomeDevice(roomId)
            roomsByName.getOrPut(roomName) { mutableListOf() }.add(device)
        }
        val rooms = roomsByName.entries.sortedBy { it.key.lowercase() }.map { (roomName, devices) ->
            val roomId = roomName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "general" }
            GoogleHomeRoom(
                id = roomId,
                name = roomName,
                structureId = "ha_home",
                devices = devices.sortedBy { it.name.lowercase() },
            )
        }
        return listOf(GoogleHomeStructure(id = "ha_home", name = "Home Assistant", rooms = rooms))
    }

    private suspend fun callHaService(
        baseUrl: String,
        token: String,
        domain: String,
        service: String,
        payload: JSONObject,
    ): Boolean = withContext(Dispatchers.IO) {
        val url = "${baseUrl.trimEnd('/')}/api/services/$domain/$service"
        runCatching {
            val req = Request.Builder()
                .url(url)
                .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp -> resp.isSuccessful }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "HA service call $domain.$service failed", err)
        }.getOrDefault(false)
    }

    private fun mapTraitCommandToHaService(
        domain: String,
        entityId: String,
        command: GoogleHomeCommand,
    ): Triple<String, String, JSONObject> {
        val base = JSONObject().put("entity_id", entityId)
        val cmd = command.command.lowercase()
        val params = command.params
        return when {
            command.traitName == "brightness" || cmd in setOf("set_brightness", "brightness") -> {
                val pct = params["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: 100
                Triple("light", if (pct == 0) "turn_off" else "turn_on", base.apply { if (pct > 0) put("brightness_pct", pct) })
            }
            command.traitName == "color_temp" || cmd in setOf("set_color_temp", "color_temp") -> {
                val kelvin = params["kelvin"]?.toIntOrNull()?.coerceIn(1500, 9000) ?: 3500
                Triple("light", "turn_on", base.put("color_temp_kelvin", kelvin))
            }
            command.traitName == "thermostat" || domain == "climate" -> {
                val temp = params["target_celsius"]?.toDoubleOrNull() ?: params["temperature"]?.toDoubleOrNull()
                val mode = params["mode"]?.takeIf { it.isNotBlank() }
                when {
                    temp != null -> Triple("climate", "set_temperature", base.put("temperature", temp).apply { if (mode != null) put("hvac_mode", mode) })
                    mode != null -> Triple("climate", "set_hvac_mode", base.put("hvac_mode", mode))
                    else -> Triple("climate", "toggle", base)
                }
            }
            command.traitName == "lock" || domain == "lock" -> {
                val svc = when (cmd) {
                    "unlock", "open" -> "unlock"
                    "lock", "close" -> "lock"
                    else -> if (params["locked"]?.toBooleanStrictOrNull() == false) "unlock" else "lock"
                }
                Triple("lock", svc, base)
            }
            domain == "cover" -> {
                val pos = params["position"]?.toIntOrNull()?.coerceIn(0, 100)
                when {
                    pos != null -> Triple("cover", "set_cover_position", base.put("position", pos))
                    cmd in setOf("open", "on", "turn_on") -> Triple("cover", "open_cover", base)
                    cmd in setOf("close", "off", "turn_off") -> Triple("cover", "close_cover", base)
                    else -> Triple("cover", "toggle", base)
                }
            }
            domain == "fan" -> {
                val pct = params["percent"]?.toIntOrNull()?.coerceIn(0, 100)
                if (pct != null) Triple("fan", "set_percentage", base.put("percentage", pct))
                else Triple("fan", onOffService(cmd), base)
            }
            domain == "scene" -> Triple("scene", "turn_on", base)
            domain == "script" -> Triple("script", "turn_on", base)
            domain == "automation" -> Triple("automation", "trigger", base)
            domain == "media_player" -> {
                val vol = params["volume_percent"]?.toIntOrNull()?.coerceIn(0, 100)
                when {
                    vol != null -> Triple("media_player", "volume_set", base.put("volume_level", vol / 100.0))
                    cmd in setOf("play", "media_play") -> Triple("media_player", "media_play", base)
                    cmd in setOf("pause", "media_pause") -> Triple("media_player", "media_pause", base)
                    cmd in setOf("stop", "media_stop") -> Triple("media_player", "media_stop", base)
                    cmd in setOf("mute", "volume_mute") -> Triple("media_player", "volume_mute", base.put("is_volume_muted", params["muted"]?.toBooleanStrictOrNull() ?: true))
                    else -> Triple("media_player", onOffService(cmd), base)
                }
            }
            else -> Triple(domain, onOffService(cmd), base)
        }
    }

    private fun onOffService(cmd: String): String = when (cmd) {
        "on", "turn_on", "true" -> "turn_on"
        "off", "turn_off", "false" -> "turn_off"
        else -> "toggle"
    }

    private fun HaLiveEntity.toGoogleHomeDevice(roomId: String): GoogleHomeDevice {
        val type = when (domain) {
            "light" -> GoogleHomeDeviceType.LIGHT
            "switch", "input_boolean" -> GoogleHomeDeviceType.SWITCH
            "climate" -> GoogleHomeDeviceType.THERMOSTAT
            "lock" -> GoogleHomeDeviceType.LOCK
            "camera" -> GoogleHomeDeviceType.CAMERA
            "media_player" -> GoogleHomeDeviceType.SPEAKER
            "binary_sensor", "sensor" -> GoogleHomeDeviceType.SENSOR
            else -> GoogleHomeDeviceType.OTHER
        }
        val isOn = state.equals("on", ignoreCase = true) || state.equals("playing", ignoreCase = true)
        val traits = buildList<GoogleHomeTrait> {
            add(GoogleHomeTrait.OnOff(isOn))
            if (domain == "light") {
                val pct = brightness?.let { ((it / 255.0) * 100).toInt().coerceIn(0, 100) } ?: if (isOn) 100 else 0
                add(GoogleHomeTrait.Brightness(pct))
            }
            if (domain == "climate") {
                val parsedTemp = currentTemp.trim().toDoubleOrNull() ?: 21.0
                add(GoogleHomeTrait.Thermostat(currentCelsius = parsedTemp, targetCelsius = parsedTemp, mode = state.lowercase()))
            }
            if (domain == "lock") {
                add(GoogleHomeTrait.Lock(isLocked = state.equals("locked", ignoreCase = true)))
            }
            if (domain == "camera") {
                add(GoogleHomeTrait.Camera(isStreaming = state.equals("streaming", ignoreCase = true)))
            }
            if (domain == "media_player") {
                add(GoogleHomeTrait.Media(state = state.lowercase()))
            }
        }
        return GoogleHomeDevice(
            id = entityId,
            name = name,
            roomId = roomId,
            structureId = "ha_home",
            type = type,
            traits = traits,
            isFavorite = isOn,
            isOnline = !state.equals("unavailable", ignoreCase = true),
            source = "ha_fallback",
        )
    }

    private fun inferRoomName(entity: HaLiveEntity): String {
        val raw = entity.name.trim()
        val sep = listOf(" - ", ": ", " · ").firstOrNull { raw.contains(it) }
        if (sep != null) {
            val prefix = raw.substringBefore(sep).trim()
            if (prefix.length in 3..24) return prefix
        }
        val words = raw.split(' ')
        if (words.size >= 2 && words.first().length in 4..18 && entity.domain in setOf("light", "switch", "climate", "cover", "fan", "media_player")) {
            return words.first()
        }
        return entity.domain.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    private companion object {
        const val TAG = "GoogleHomeHaFallback"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
