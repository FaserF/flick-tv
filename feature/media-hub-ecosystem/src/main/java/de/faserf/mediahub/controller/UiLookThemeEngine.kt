package de.faserf.mediahub.controller

import org.json.JSONObject

enum class MediaLookMode {
    LIQUID_GLASS,
    IMMERSIVE_MESH,
    OLED_BLACKOUT,
    CLASSIC_EXPRESSIVE,
}

data class UiLookOverlay(
    val lookMode: MediaLookMode = MediaLookMode.IMMERSIVE_MESH,
    val amoledBlack: Boolean = false,
    val accentHex: String? = null,
    val backgroundHex: String? = null,
    val surfaceHex: String? = null,
    val hiddenParts: Set<String> = emptySet(),
    val textScale: Float = 1.0f,
    val navOrder: List<String> = listOf("home", "search", "library"),
)

/**
 * Parses declarative `ui.style` extension manifests (accent/bg/surface, hide[], text.scale, nav order)
 * with WCAG luminance safety checks so white foreground text remains legible.
 */
object UiLookThemeEngine {
    private val ALLOWED_NAV = setOf("home", "search", "library")
    private val HEX_REGEX = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    fun parseManifestUi(uiJson: JSONObject?): UiLookOverlay {
        if (uiJson == null) return UiLookOverlay()
        val colors = uiJson.optJSONObject("colors")
        val accent = colors?.optString("accent")?.takeIf { HEX_REGEX.matches(it) }
        val bg = colors?.optString("background")?.takeIf { HEX_REGEX.matches(it) && isDarkEnoughForWhiteText(it) }
        val surface = colors?.optString("surface")?.takeIf { HEX_REGEX.matches(it) && isDarkEnoughForWhiteText(it) }

        val hidden = mutableSetOf<String>()
        uiJson.optJSONArray("hide")?.let { arr ->
            for (i in 0 until arr.length().coerceAtMost(20)) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let(hidden::add)
            }
        }

        val scale = uiJson.optJSONObject("styles")
            ?.optJSONObject("text")
            ?.optDouble("scale", 1.0)
            ?.toFloat()
            ?.coerceIn(0.85f, 1.30f) ?: 1.0f

        val navArr = uiJson.optJSONObject("order")?.optJSONArray("nav")
        val nav = if (navArr != null && navArr.length() == 3) {
            val parsed = (0 until 3).map { navArr.optString(it).lowercase() }
            if (parsed.toSet() == ALLOWED_NAV) parsed else listOf("home", "search", "library")
        } else {
            listOf("home", "search", "library")
        }

        return UiLookOverlay(
            accentHex = accent,
            backgroundHex = bg,
            surfaceHex = surface,
            hiddenParts = hidden,
            textScale = scale,
            navOrder = nav,
        )
    }

    internal fun isDarkEnoughForWhiteText(hex: String): Boolean {
        val clean = hex.removePrefix("#")
        val rgb = if (clean.length == 8) clean.substring(2) else clean
        val r = rgb.substring(0, 2).toIntOrNull(16)?.div(255.0) ?: return false
        val g = rgb.substring(2, 4).toIntOrNull(16)?.div(255.0) ?: return false
        val b = rgb.substring(4, 6).toIntOrNull(16)?.div(255.0) ?: return false
        val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return lum <= 0.20
    }
}
