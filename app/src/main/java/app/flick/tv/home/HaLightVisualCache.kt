package app.flick.tv.home

import androidx.compose.ui.graphics.Color
import app.flick.tv.ambilight.ColorMath
import app.flick.tv.ambilight.HaLightClient
import app.flick.tv.ambilight.LightSnapshot
import app.flick.tv.ambilight.RgbColor
import de.faserf.ecosystem.ha.HaLiveEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

/**
 * Lightweight UI visual state for a HA `light.*` entity with brightness and color metadata.
 */
data class HaLightVisual(
    val entityId: String,
    val isOn: Boolean,
    val brightnessPct: Int?,
    val displayRgb: RgbColor,
    val colorTempKelvin: Int?,
    val colorMode: String,
    val effect: String?,
) {
    val composeColor: Color
        get() = Color(displayRgb.r / 255f, displayRgb.g / 255f, displayRgb.b / 255f)

    val detailLabel: String
        get() = when {
            !isOn -> "OFF"
            brightnessPct != null && colorTempKelvin != null -> "$brightnessPct% · ${colorTempKelvin}K"
            brightnessPct != null -> "$brightnessPct%"
            else -> "ON"
        }

    companion object {
        private val FALLBACK_WARM_WHITE = RgbColor(255, 206, 150)

        /**
         * Dynamically resolves a matching `switch.adaptive_lighting_*` entity from the live
         * entity list by matching shared room/name tokens. Returns `null` when none exist.
         */
        fun adaptiveLightingSwitchFor(
            entityId: String,
            availableSwitchIds: Collection<String> = emptyList(),
        ): String? {
            if (availableSwitchIds.isEmpty()) return null
            val lightTokens = entityId.substringAfter('.').lowercase()
                .split('_', '-', ' ')
                .filter { it.length >= 3 && it !in GENERIC_LIGHT_TOKENS }
            if (lightTokens.isEmpty()) return null
            return availableSwitchIds
                .filter { it.startsWith("switch.adaptive_lighting_", ignoreCase = true) }
                .firstOrNull { sw ->
                    val suffix = sw.lowercase().removePrefix("switch.adaptive_lighting_")
                    lightTokens.any { token -> suffix.contains(token) }
                }
        }

        private val GENERIC_LIGHT_TOKENS = setOf("light", "lamp", "led", "leds", "strip", "bulb", "smart")

        fun fromSnapshot(snap: LightSnapshot): HaLightVisual {
            val rgb = when {
                snap.colorMode == "color_temp" && snap.colorTempKelvin != null ->
                    ColorMath.kelvinToRgb(snap.colorTempKelvin)
                snap.rgbColor != null -> snap.rgbColor
                snap.hsColor != null -> ColorMath.hsToRgb(snap.hsColor.hue, snap.hsColor.saturation)
                snap.colorTempKelvin != null -> ColorMath.kelvinToRgb(snap.colorTempKelvin)
                else -> FALLBACK_WARM_WHITE
            }
            val pct = snap.brightness?.let { ((it / 255f) * 100f).roundToInt().coerceIn(1, 100) }
            return HaLightVisual(
                entityId = snap.entityId,
                isOn = snap.isOn,
                brightnessPct = pct,
                displayRgb = rgb,
                colorTempKelvin = snap.colorTempKelvin,
                colorMode = snap.colorMode,
                effect = snap.effect,
            )
        }

        fun fromLiveEntity(entity: HaLiveEntity, previous: HaLightVisual? = null): HaLightVisual {
            val isOn = entity.state.equals("on", ignoreCase = true)
            val parsedPct = when {
                entity.brightness in 1..255 -> ((entity.brightness / 255f) * 100f).roundToInt().coerceIn(1, 100)
                else -> Regex("""(\d{1,3})\s*%""").find(entity.detail)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 100)
            }
            return HaLightVisual(
                entityId = entity.entityId,
                isOn = isOn,
                brightnessPct = parsedPct ?: if (isOn) previous?.brightnessPct else null,
                displayRgb = previous?.displayRgb ?: FALLBACK_WARM_WHITE,
                colorTempKelvin = previous?.colorTempKelvin,
                colorMode = previous?.colorMode.orEmpty(),
                effect = previous?.effect,
            )
        }
    }
}

/**
 * Caches light visual state derived directly from [HaLiveStateRepository] entities
 * (eliminating the 24-request HTTP storm on tab open). Optional single-entity refresh
 * is available when opening an individual light control dialog.
 */
class HaLightVisualCache(private val client: HaLightClient) {
    private val _visuals = MutableStateFlow<Map<String, HaLightVisual>>(emptyMap())
    val visuals: StateFlow<Map<String, HaLightVisual>> = _visuals.asStateFlow()
    private val optimisticUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastColorFetchMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Hydrates visuals directly from live WebSocket/cached entities with zero HTTP storms. */
    fun syncFromEntities(entities: List<HaLiveEntity>, nowMs: Long = System.currentTimeMillis()) {
        val lights = entities.filter { it.domain == "light" }
        if (lights.isEmpty()) return
        _visuals.update { current ->
            val next = current.toMutableMap()
            for (entity in lights) {
                val lockUntil = optimisticUntilMs[entity.entityId] ?: 0L
                val incoming = HaLightVisual.fromLiveEntity(entity, current[entity.entityId])
                if (nowMs < lockUntil && current.containsKey(entity.entityId)) {
                    // Keep optimistic state during in-flight WS echo window to avoid snapping back.
                    continue
                }
                next[entity.entityId] = incoming
            }
            next
        }
    }

    /** Lazily refreshes real RGB/Kelvin attributes for visible ON lights (throttled per entity). */
    suspend fun hydrateVisibleColors(entityIds: List<String>, maxAgeMs: Long = 30_000L) {
        val now = System.currentTimeMillis()
        for (entityId in entityIds.take(12)) {
            if (!entityId.startsWith("light.")) continue
            if (now < (optimisticUntilMs[entityId] ?: 0L)) continue
            if (now - (lastColorFetchMs[entityId] ?: 0L) < maxAgeMs) continue
            lastColorFetchMs[entityId] = now
            client.getState(entityId, quiet404 = true)?.let { snap ->
                if (System.currentTimeMillis() >= (optimisticUntilMs[entityId] ?: 0L)) {
                    _visuals.update { current -> current + (entityId to HaLightVisual.fromSnapshot(snap)) }
                }
            }
        }
    }

    /** Refreshes a single light on demand (e.g., when the user opens its detail dialog). */
    suspend fun refreshSingle(entityId: String) {
        if (!entityId.startsWith("light.")) return
        lastColorFetchMs[entityId] = System.currentTimeMillis()
        client.getState(entityId, quiet404 = true)?.let { snap ->
            _visuals.update { current -> current + (entityId to HaLightVisual.fromSnapshot(snap)) }
        }
    }

    fun applyOptimistic(
        entityId: String,
        isOn: Boolean? = null,
        brightnessPct: Int? = null,
        rgb: RgbColor? = null,
        colorTempKelvin: Int? = null,
        lockWindowMs: Long = OPTIMISTIC_LOCK_MS,
    ) {
        optimisticUntilMs[entityId] = System.currentTimeMillis() + lockWindowMs
        _visuals.update { current ->
            val prev = current[entityId] ?: HaLightVisual(
                entityId = entityId,
                isOn = isOn ?: true,
                brightnessPct = brightnessPct ?: 50,
                displayRgb = rgb ?: colorTempKelvin?.let(ColorMath::kelvinToRgb) ?: RgbColor(255, 206, 150),
                colorTempKelvin = colorTempKelvin,
                colorMode = when {
                    colorTempKelvin != null -> "color_temp"
                    rgb != null -> "rgb"
                    else -> ""
                },
                effect = null,
            )
            val resolvedRgb = when {
                colorTempKelvin != null -> ColorMath.kelvinToRgb(colorTempKelvin)
                rgb != null -> rgb
                else -> prev.displayRgb
            }
            current + (
                entityId to prev.copy(
                    isOn = isOn ?: prev.isOn,
                    brightnessPct = brightnessPct ?: prev.brightnessPct,
                    displayRgb = resolvedRgb,
                    colorTempKelvin = colorTempKelvin ?: (if (rgb != null) null else prev.colorTempKelvin),
                    colorMode = when {
                        colorTempKelvin != null -> "color_temp"
                        rgb != null -> "rgb"
                        else -> prev.colorMode
                    },
                )
            )
        }
    }

    companion object {
        const val OPTIMISTIC_LOCK_MS = 1_800L
    }
}
