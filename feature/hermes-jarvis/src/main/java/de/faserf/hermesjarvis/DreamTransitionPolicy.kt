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

internal fun dreamLayerVisibility(
    phase: DreamVisualPhase,
    animatorScale: Float,
): DreamLayerVisibility {
    val animate = animatorScale > 0f
    return when (phase) {
        DreamVisualPhase.HA_LOADING_SHELL -> DreamLayerVisibility(
            showBackdropWallpaper = true,
            showAmbientExtras = false,
            showHourlyForecast = false,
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
