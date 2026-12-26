// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Dynamic scene-luma brightness engine with hard per-lamp min/max clamping,
 * distance attenuation, night-mode ceiling cap, and EMA smoothing.
 */
class DynamicBrightnessEngine(
    private val defaultMinDeltaPct: Int = 3,
    private val lumaGamma: Float = 0.85f,
) {
    private val smoothedByEntity = ConcurrentHashMap<String, Float>()

    fun reset() {
        smoothedByEntity.clear()
    }

    fun resetEntity(entityId: String) {
        smoothedByEntity.remove(entityId)
    }

    /**
     * Computes target brightness (%) for [spec] given [zoneLuma] (`0..255`).
     * The returned value is strictly guaranteed to be in `[spec.minBrightnessPct .. effectiveMax]`.
     */
    fun computeTarget(
        spec: SpatialLampSpec,
        zoneLuma: Float,
        dynamicEnabled: Boolean,
        nightModeActive: Boolean,
        nightMaxBrightnessPct: Int,
        smoothing: Float,
    ): Int {
        val minB = spec.minBrightnessPct.coerceIn(1, 100)
        val rawMax = spec.maxBrightnessPct.coerceIn(minB, 100)
        val effectiveMax = if (nightModeActive) {
            min(rawMax, nightMaxBrightnessPct.coerceIn(1, 100)).coerceAtLeast(minB)
        } else {
            rawMax
        }

        if (!dynamicEnabled || !spec.dynamicBrightness) {
            val base = ((minB + effectiveMax) / 2f).roundToInt().coerceIn(minB, effectiveMax)
            smoothedByEntity[spec.entityId] = base.toFloat()
            return base
        }

        val normalizedLuma = (zoneLuma / 255f).coerceIn(0f, 1f).pow(lumaGamma)
        val reactiveLuma = (normalizedLuma * spec.distance.brightnessReactivity).coerceIn(0f, 1f)
        val rawTarget = minB + (effectiveMax - minB) * reactiveLuma

        val prev = smoothedByEntity[spec.entityId]
        val effectiveSmoothing = (smoothing + spec.distance.smoothingBonus).coerceIn(0f, 0.95f)
        val smoothed = if (prev != null) {
            prev * effectiveSmoothing + rawTarget * (1f - effectiveSmoothing)
        } else {
            rawTarget
        }
        val clamped = smoothed.roundToInt().coerceIn(minB, effectiveMax)
        smoothedByEntity[spec.entityId] = clamped.toFloat()
        return clamped
    }

    /** Returns true if brightness changed enough to justify a HA update (or if never sent before). */
    fun shouldSend(lastSentPct: Int?, targetPct: Int, minDeltaPct: Int = defaultMinDeltaPct): Boolean =
        lastSentPct == null || abs(targetPct - lastSentPct) >= minDeltaPct.coerceAtLeast(1)

    companion object {
        /** Simple local-hour night window check (22:30..06:00). */
        fun isNightHour(hour: Int, minute: Int): Boolean =
            hour >= 23 || (hour == 22 && minute >= 30) || hour < 6
    }
}
