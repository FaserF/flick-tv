package app.flick.tv.home

import androidx.compose.ui.graphics.Color
import app.flick.tv.ambilight.ColorMath
import app.flick.tv.ambilight.HaLightClient
import app.flick.tv.ambilight.LightSnapshot
import app.flick.tv.ambilight.RgbColor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

/**
 * Lightweight UI visual state for a HA `light.*` entity with real RGB/HS/Kelvin color & brightness.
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
        private val SCHLAFZIMMER_LIGHTS = setOf(
            "light.stehlampe_schlafzimmer",
            "light.yeelink_bslamp2_22e2_light",
            "light.bett_gluhbirne",
            "light.schlafzimmer_doppelsteckdose_stehlampe_schlafzimmer",
        )

        /** Routes a light entity to its matching room Adaptive Lighting switch. */
        fun adaptiveLightingSwitchFor(entityId: String): String {
            val id = entityId.lowercase()
            return if (id in SCHLAFZIMMER_LIGHTS || id.contains("schlafzimmer")) {
                "switch.adaptive_lighting_schlafzimmer"
            } else {
                "switch.adaptive_lighting_wohnzimmer"
            }
        }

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
    }
}

/**
 * Fetches and caches live color/brightness visuals for visible HA `light.*` tiles without
 * requiring changes to the external `de.faserf.ecosystem.ha` AAR.
 */
class HaLightVisualCache(private val client: HaLightClient) {
    private val _visuals = MutableStateFlow<Map<String, HaLightVisual>>(emptyMap())
    val visuals: StateFlow<Map<String, HaLightVisual>> = _visuals.asStateFlow()

    suspend fun refreshLights(entityIds: List<String>) {
        val unique = entityIds.filter { it.startsWith("light.") }.distinct().take(24)
        if (unique.isEmpty()) return
        val fetched = coroutineScope {
            unique.map { id ->
                async {
                    client.getState(id, quiet404 = true)?.let { id to HaLightVisual.fromSnapshot(it) }
                }
            }.awaitAll().filterNotNull()
        }
        if (fetched.isNotEmpty()) {
            _visuals.update { current ->
                val next = current.toMutableMap()
                for ((id, v) in fetched) next[id] = v
                next
            }
        }
    }

    fun applyOptimistic(
        entityId: String,
        isOn: Boolean? = null,
        brightnessPct: Int? = null,
        rgb: RgbColor? = null,
        colorTempKelvin: Int? = null,
    ) {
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
}
