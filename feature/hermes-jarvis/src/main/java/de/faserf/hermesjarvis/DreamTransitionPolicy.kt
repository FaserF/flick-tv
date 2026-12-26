package de.faserf.hermesjarvis

internal enum class DreamVisualPhase {
    HA_LOADING_SHELL,
    HA_WEBVIEW_ACTIVE,
    NATIVE_AMBIENT_FALLBACK,
}

internal data class DreamLayerVisibility(
    val showBackdropWallpaper: Boolean,
    val showAmbientExtras: Boolean,
    val showHourlyForecast: Boolean,
    val crossfadeDurationMs: Long,
)

internal const val DREAM_HA_CROSSFADE_MS = 700L
internal const val DREAM_FALLBACK_FADE_MS = 550L
internal const val HA_OFFLINE_FALLBACK_MS = 60_000L
internal const val HA_CONNECTION_POLL_MS = 5_000L
internal const val HA_HEALTH_PROBE_MS = 30_000L

internal fun dreamLayerVisibility(
    phase: DreamVisualPhase,
    animatorScale: Float,
): DreamLayerVisibility {
    val animate = animatorScale > 0f
    return when (phase) {
        DreamVisualPhase.HA_LOADING_SHELL -> DreamLayerVisibility(
            showBackdropWallpaper = true,
            showAmbientExtras = true,
            showHourlyForecast = true,
            crossfadeDurationMs = if (animate) DREAM_HA_CROSSFADE_MS else 0L,
        )
        DreamVisualPhase.HA_WEBVIEW_ACTIVE -> DreamLayerVisibility(
            showBackdropWallpaper = false,
            showAmbientExtras = false,
            showHourlyForecast = false,
            crossfadeDurationMs = if (animate) DREAM_HA_CROSSFADE_MS else 0L,
        )
        DreamVisualPhase.NATIVE_AMBIENT_FALLBACK -> DreamLayerVisibility(
            showBackdropWallpaper = true,
            showAmbientExtras = true,
            showHourlyForecast = true,
            crossfadeDurationMs = if (animate) DREAM_FALLBACK_FADE_MS else 0L,
        )
    }
}

internal fun shouldFallbackAfterOutage(
    disconnectedSinceMs: Long,
    nowMs: Long,
    graceMs: Long = HA_OFFLINE_FALLBACK_MS,
): Boolean = disconnectedSinceMs > 0L && (nowMs - disconnectedSinceMs) >= graceMs

internal fun shouldShowHaOfflinePill(
    phase: DreamVisualPhase,
    haUrl: String,
): Boolean = phase == DreamVisualPhase.NATIVE_AMBIENT_FALLBACK && haUrl.isNotBlank()

internal val DREAM_SCENARIOS = listOf("ambient", "media", "morning", "night-clock", "energy", "news")

internal fun resolveDreamScenario(
    hasActiveMedia: Boolean,
    hasWarning: Boolean = false,
    energySaver: Boolean = false,
    hourOfDay: Int,
    powerWatts: Int? = null,
    manualMode: String = "",
    layoutMode: String = "auto_scenarios",
): String {
    val norm = manualMode.trim().lowercase()
    if (norm.isNotEmpty() && norm != "auto" && norm in DREAM_SCENARIOS) return norm
    if (layoutMode.trim().lowercase() == "unified") return "ambient"
    return when {
        hasWarning -> "ambient"
        hasActiveMedia -> "media"
        hourOfDay >= 23 || hourOfDay < 6 -> "night-clock"
        (powerWatts ?: 0) >= 1800 -> "energy"
        hourOfDay in 6..9 -> "morning"
        energySaver -> "energy"
        else -> "ambient"
    }
}

internal fun resolveDreamScenarioBadge(
    hasActiveMedia: Boolean,
    energySaver: Boolean,
    hourOfDay: Int,
): String = when {
    hasActiveMedia -> "MEDIA"
    hourOfDay in 5..10 -> "MORNING"
    hourOfDay >= 22 || hourOfDay < 5 -> "NIGHT"
    energySaver -> "ENERGY"
    else -> "AUTO"
}
