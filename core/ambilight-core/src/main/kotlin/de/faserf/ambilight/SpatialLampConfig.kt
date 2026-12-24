// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import org.json.JSONArray
import org.json.JSONObject

/** Physical placement of a lamp relative to the display (TV or monitor). */
enum class LampZone(val id: String, val label: String) {
    LEFT("left", "Left"),
    RIGHT("right", "Right"),
    TOP("top", "Top"),
    BOTTOM("bottom", "Bottom"),
    BEHIND_TV("behind_tv", "Behind TV"),
    AMBIENT("ambient", "Room"),
    ;

    companion object {
        fun fromId(raw: String?): LampZone =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AMBIENT
    }
}

/** Distance from the display controls reactivity, smoothing, and dominant-color blending. */
enum class LampDistance(
    val id: String,
    val label: String,
    val brightnessReactivity: Float,
    val smoothingBonus: Float,
    val dominantBlend: Float,
) {
    NEAR("near", "Near", brightnessReactivity = 1.00f, smoothingBonus = 0.00f, dominantBlend = 0.00f),
    MID("mid", "Medium", brightnessReactivity = 0.75f, smoothingBonus = 0.08f, dominantBlend = 0.15f),
    FAR("far", "Far", brightnessReactivity = 0.50f, smoothingBonus = 0.15f, dominantBlend = 0.35f),
    ;

    companion object {
        fun fromId(raw: String?): LampDistance =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: NEAR
    }
}

/** Per-lamp spatial & brightness configuration enforced by both Ambilight and manual UI controls. */
data class SpatialLampSpec(
    val entityId: String,
    val label: String,
    val zone: LampZone = LampZone.AMBIENT,
    val distance: LampDistance = LampDistance.NEAR,
    val minBrightnessPct: Int = 15,
    val maxBrightnessPct: Int = 80,
    val dynamicBrightness: Boolean = true,
    val enabled: Boolean = true,
    val adaptiveLightingSwitch: String = "",
) {
    fun normalized(): SpatialLampSpec {
        val minB = minBrightnessPct.coerceIn(1, 100)
        val maxB = maxBrightnessPct.coerceIn(minB, 100)
        return copy(
            entityId = entityId.trim(),
            label = label.trim().ifBlank { entityId.trim() },
            minBrightnessPct = minB,
            maxBrightnessPct = maxB,
            adaptiveLightingSwitch = adaptiveLightingSwitch.trim(),
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("entity_id", entityId)
        put("label", label)
        put("zone", zone.id)
        put("distance", distance.id)
        put("min_brightness_pct", minBrightnessPct)
        put("max_brightness_pct", maxBrightnessPct)
        put("dynamic_brightness", dynamicBrightness)
        put("enabled", enabled)
        if (adaptiveLightingSwitch.isNotBlank()) put("adaptive_lighting_switch", adaptiveLightingSwitch)
    }

    companion object {
        fun fromJson(obj: JSONObject): SpatialLampSpec? {
            val id = obj.optString("entity_id").trim()
            if (id.isBlank()) return null
            return SpatialLampSpec(
                entityId = id,
                label = obj.optString("label").ifBlank { id },
                zone = LampZone.fromId(obj.optString("zone")),
                distance = LampDistance.fromId(obj.optString("distance")),
                minBrightnessPct = obj.optInt("min_brightness_pct", 15),
                maxBrightnessPct = obj.optInt("max_brightness_pct", 80),
                dynamicBrightness = obj.optBoolean("dynamic_brightness", true),
                enabled = obj.optBoolean("enabled", true),
                adaptiveLightingSwitch = obj.optString("adaptive_lighting_switch", ""),
            ).normalized()
        }
    }
}

/** Room presets and JSON codec for spatial lamp layouts. */
object RoomPresets {
    const val PROFILE_LIVING_ROOM = "living_room"
    const val PROFILE_BEDROOM = "bedroom"
    const val PROFILE_WOHNZIMMER = "wohnzimmer"
    const val PROFILE_SCHLAFZIMMER = "schlafzimmer"
    const val PROFILE_CUSTOM = "custom"
    val ALL_PROFILES = listOf(PROFILE_LIVING_ROOM, PROFILE_BEDROOM, PROFILE_CUSTOM)

    val LIVING_ROOM: List<SpatialLampSpec> = listOf(
        SpatialLampSpec(
            entityId = "light.tv_backlight",
            label = "TV Backlight",
            zone = LampZone.BEHIND_TV,
            distance = LampDistance.NEAR,
            minBrightnessPct = 25,
            maxBrightnessPct = 90,
            dynamicBrightness = true,
            adaptiveLightingSwitch = "switch.adaptive_lighting_living_room",
        ),
        SpatialLampSpec(
            entityId = "light.floor_lamp_left",
            label = "Floor Lamp (Left)",
            zone = LampZone.LEFT,
            distance = LampDistance.NEAR,
            minBrightnessPct = 20,
            maxBrightnessPct = 75,
            dynamicBrightness = true,
            adaptiveLightingSwitch = "switch.adaptive_lighting_living_room",
        ),
        SpatialLampSpec(
            entityId = "light.floor_lamp_right_near",
            label = "Floor Lamp (Right Near)",
            zone = LampZone.RIGHT,
            distance = LampDistance.NEAR,
            minBrightnessPct = 20,
            maxBrightnessPct = 75,
            dynamicBrightness = true,
            adaptiveLightingSwitch = "switch.adaptive_lighting_living_room",
        ),
        SpatialLampSpec(
            entityId = "light.floor_lamp_right_far",
            label = "Floor Lamp (Right Far)",
            zone = LampZone.RIGHT,
            distance = LampDistance.FAR,
            minBrightnessPct = 15,
            maxBrightnessPct = 60,
            dynamicBrightness = true,
            adaptiveLightingSwitch = "switch.adaptive_lighting_living_room",
        ),
    )

    val BEDROOM: List<SpatialLampSpec> = listOf(
        SpatialLampSpec(
            entityId = "light.bedroom_floor_lamp",
            label = "Bedroom Floor Lamp",
            zone = LampZone.LEFT,
            distance = LampDistance.NEAR,
            minBrightnessPct = 10,
            maxBrightnessPct = 50,
            dynamicBrightness = true,
            adaptiveLightingSwitch = "switch.adaptive_lighting_bedroom",
        ),
        SpatialLampSpec(
            entityId = "light.bedroom_nightstand_lamp",
            label = "Nightstand Lamp",
            zone = LampZone.RIGHT,
            distance = LampDistance.MID,
            minBrightnessPct = 10,
            maxBrightnessPct = 45,
            dynamicBrightness = true,
            adaptiveLightingSwitch = "switch.adaptive_lighting_bedroom",
        ),
    )

    // Backwards-compatible aliases referencing neutral generic template presets.
    val WOHNZIMMER: List<SpatialLampSpec> = LIVING_ROOM
    val SCHLAFZIMMER: List<SpatialLampSpec> = BEDROOM

    fun forProfile(profileId: String): List<SpatialLampSpec> = when (profileId.trim().lowercase()) {
        PROFILE_BEDROOM, PROFILE_SCHLAFZIMMER -> BEDROOM
        PROFILE_LIVING_ROOM, PROFILE_WOHNZIMMER -> LIVING_ROOM
        else -> LIVING_ROOM
    }

    fun defaultAdaptiveLightingSwitch(profileId: String): String = when (profileId.trim().lowercase()) {
        PROFILE_BEDROOM, PROFILE_SCHLAFZIMMER -> "switch.adaptive_lighting_bedroom"
        PROFILE_LIVING_ROOM, PROFILE_WOHNZIMMER -> "switch.adaptive_lighting_living_room"
        else -> ""
    }

    fun resolveLamps(profileId: String, lampsJson: String): List<SpatialLampSpec> {
        val parsed = decodeLamps(lampsJson)
        return if (parsed.isNotEmpty()) parsed else forProfile(profileId)
    }

    fun encodeLamps(lamps: List<SpatialLampSpec>): String {
        val arr = JSONArray()
        lamps.forEach { arr.put(it.normalized().toJson()) }
        return arr.toString()
    }

    fun decodeLamps(raw: String?): List<SpatialLampSpec> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(SpatialLampSpec::fromJson)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun minBrightnessFor(
        entityId: String,
        lamps: List<SpatialLampSpec>,
        fallbackMinPct: Int = 10,
    ): Int = lamps.firstOrNull { it.entityId.equals(entityId, ignoreCase = true) }
        ?.minBrightnessPct
        ?: fallbackMinPct.coerceIn(1, 100)
}
