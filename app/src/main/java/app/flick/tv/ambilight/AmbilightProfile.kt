package app.flick.tv.ambilight

import de.faserf.common.TuningConfig

/**
 * Resolved Ambilight pacing & smoothing profile matching the user's Calm / Cinema / Dynamic choice.
 */
data class ResolvedAmbilightProfile(
    val id: String,
    val label: String,
    val segmentIntervalMs: Int,
    val wholeIntervalMs: Int,
    val smoothing: Float,
    val deltaE: Float,
    val transitionSeconds: Double,
    val saturationBoost: Float,
)

object AmbilightProfile {
    val ALL_IDS = listOf("calm", "cinema", "dynamic")

    fun resolve(cfg: TuningConfig): ResolvedAmbilightProfile = when (cfg.ambilightProfile.lowercase()) {
        "cinema" -> ResolvedAmbilightProfile(
            id = "cinema",
            label = "Cinema",
            segmentIntervalMs = cfg.ambilightMinIntervalMs.coerceAtLeast(4_000),
            wholeIntervalMs = cfg.ambilightWholeMinIntervalMs.coerceAtLeast(4_000),
            smoothing = cfg.ambilightSmoothing.coerceAtLeast(0.70f),
            deltaE = cfg.ambilightDeltaE.coerceAtLeast(14f),
            transitionSeconds = 2.0,
            saturationBoost = cfg.ambilightSaturationBoost.coerceAtMost(1.12f),
        )
        "dynamic" -> ResolvedAmbilightProfile(
            id = "dynamic",
            label = "Dynamic",
            segmentIntervalMs = cfg.ambilightMinIntervalMs.coerceAtMost(2_500).coerceAtLeast(1_500),
            wholeIntervalMs = cfg.ambilightWholeMinIntervalMs.coerceAtMost(2_000).coerceAtLeast(1_500),
            smoothing = cfg.ambilightSmoothing.coerceAtMost(0.45f),
            deltaE = cfg.ambilightDeltaE.coerceAtMost(12f),
            transitionSeconds = 1.0,
            saturationBoost = cfg.ambilightSaturationBoost.coerceAtLeast(1.10f),
        )
        else -> ResolvedAmbilightProfile(
            id = "calm",
            label = "Calm",
            segmentIntervalMs = cfg.ambilightMinIntervalMs.coerceAtLeast(5_000),
            wholeIntervalMs = cfg.ambilightWholeMinIntervalMs.coerceAtLeast(5_000),
            smoothing = cfg.ambilightSmoothing.coerceAtLeast(0.75f),
            deltaE = cfg.ambilightDeltaE.coerceAtLeast(16f),
            transitionSeconds = 2.5,
            saturationBoost = cfg.ambilightSaturationBoost.coerceAtMost(1.05f),
        )
    }

    fun nextId(current: String): String {
        val idx = ALL_IDS.indexOf(current.lowercase())
        return ALL_IDS[(idx + 1).mod(ALL_IDS.size)]
    }

    fun labelFor(id: String): String = when (id.lowercase()) {
        "cinema" -> "Cinema"
        "dynamic" -> "Dynamic"
        else -> "Calm"
    }
}
