package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DreamTransitionPolicyTest {
    @Test fun haLoadingShellHidesAmbientExtrasAndKeepsCalmBackdrop() {
        val vis = dreamLayerVisibility(DreamVisualPhase.HA_LOADING_SHELL, animatorScale = 1f)
        assertTrue(vis.showBackdropWallpaper)
        assertFalse(vis.showAmbientExtras)
        assertFalse(vis.showHourlyForecast)
        assertEquals(DREAM_HA_CROSSFADE_MS, vis.crossfadeDurationMs)
    }

    @Test fun haWebViewActiveHidesNativeShellLayers() {
        val vis = dreamLayerVisibility(DreamVisualPhase.HA_WEBVIEW_ACTIVE, animatorScale = 1f)
        assertFalse(vis.showBackdropWallpaper)
        assertFalse(vis.showAmbientExtras)
        assertFalse(vis.showHourlyForecast)
        assertEquals(DREAM_HA_CROSSFADE_MS, vis.crossfadeDurationMs)
    }

    @Test fun nativeFallbackEnablesAmbientExtrasAndForecast() {
        val vis = dreamLayerVisibility(DreamVisualPhase.NATIVE_AMBIENT_FALLBACK, animatorScale = 1f)
        assertTrue(vis.showBackdropWallpaper)
        assertTrue(vis.showAmbientExtras)
        assertTrue(vis.showHourlyForecast)
        assertEquals(DREAM_FALLBACK_FADE_MS, vis.crossfadeDurationMs)
    }

    @Test fun zeroAnimatorScaleDisablesCrossfadeDuration() {
        DreamVisualPhase.entries.forEach { phase ->
            assertEquals(0L, dreamLayerVisibility(phase, animatorScale = 0f).crossfadeDurationMs)
            assertEquals(0L, dreamLayerVisibility(phase, animatorScale = -1f).crossfadeDurationMs)
        }
    }
}
