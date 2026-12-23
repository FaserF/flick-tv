package de.faserf.cinema.engine.mpv

import kotlin.math.roundToInt

/**
 * Subtitle/OSD plane mpv options tuned by SoC vendor and device class.
 */
internal fun osdPlaneOptions(
    socManufacturer: String?,
    hardware: String,
    manufacturer: String,
    tv: Boolean,
): Map<String, String> {
    val hw = hardware.lowercase()
    val vendor = socManufacturer?.lowercase() ?: when {
        MEDIATEK_HARDWARE.matches(hw) -> "mediatek"
        hw == "amlogic" || hw.startsWith("meson") -> "amlogic"
        else -> null
    }
    return buildMap {
        if (tv && (vendor == "amlogic" || vendor == "mediatek")) {
            put("vo-mediacodec-osd-vsync-delay", "1")
        }
        val amlogicNonAmazon = vendor == "amlogic" && !manufacturer.equals("Amazon", ignoreCase = true)
        val sonyTv = tv && manufacturer.equals("Sony", ignoreCase = true)
        if (amlogicNonAmazon || sonyTv) {
            put("vo-mediacodec-letterbox-fill", "no")
        }
    }
}

private val MEDIATEK_HARDWARE = Regex("mt\\d{4}[a-z]?")

internal data class PlaneSize(val width: Int, val height: Int)

internal fun osdPlaneFixedSize(viewWidth: Int, viewHeight: Int, renderScale: Double): PlaneSize? {
    if (viewWidth <= 0 || viewHeight <= 0) return null
    if (!(renderScale > 0.0) || renderScale >= 1.0) return null
    return PlaneSize(scaledEven(viewWidth, renderScale), scaledEven(viewHeight, renderScale))
}

private fun scaledEven(value: Int, scale: Double): Int =
    (value * scale).roundToInt().coerceAtLeast(2) and 1.inv()
