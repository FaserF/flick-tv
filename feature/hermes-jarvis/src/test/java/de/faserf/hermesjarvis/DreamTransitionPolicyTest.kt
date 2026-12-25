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

    @Test fun shouldFallbackAfterOutageRespectsSixtySecondGracePeriod() {
        assertEquals(60_000L, HA_OFFLINE_FALLBACK_MS)
        assertFalse(shouldFallbackAfterOutage(disconnectedSinceMs = 0L, nowMs = 120_000L))
        assertFalse(shouldFallbackAfterOutage(disconnectedSinceMs = 1_000L, nowMs = 1_000L))
        assertFalse(shouldFallbackAfterOutage(disconnectedSinceMs = 1_000L, nowMs = 60_999L))
        assertTrue(shouldFallbackAfterOutage(disconnectedSinceMs = 1_000L, nowMs = 61_000L))
        assertTrue(shouldFallbackAfterOutage(disconnectedSinceMs = 1_000L, nowMs = 90_000L))
        assertTrue(shouldFallbackAfterOutage(disconnectedSinceMs = 10_000L, nowMs = 15_000L, graceMs = 5_000L))
    }

    @Test fun offlinePillShownOnlyInNativeFallbackWhenHaUrlConfigured() {
        assertTrue(shouldShowHaOfflinePill(DreamVisualPhase.NATIVE_AMBIENT_FALLBACK, "https://ha.example.invalid"))
        assertFalse(shouldShowHaOfflinePill(DreamVisualPhase.NATIVE_AMBIENT_FALLBACK, ""))
        assertFalse(shouldShowHaOfflinePill(DreamVisualPhase.NATIVE_AMBIENT_FALLBACK, "   "))
        assertFalse(shouldShowHaOfflinePill(DreamVisualPhase.HA_LOADING_SHELL, "https://ha.example.invalid"))
        assertFalse(shouldShowHaOfflinePill(DreamVisualPhase.HA_WEBVIEW_ACTIVE, "https://ha.example.invalid"))
    }

    @Test fun resolveScenarioBadgePrioritizesMediaTimeAndEnergy() {
        assertEquals("MEDIA", resolveDreamScenarioBadge(hasActiveMedia = true, energySaver = true, hourOfDay = 2))
        assertEquals("MORNING", resolveDreamScenarioBadge(hasActiveMedia = false, energySaver = false, hourOfDay = 7))
        assertEquals("NIGHT", resolveDreamScenarioBadge(hasActiveMedia = false, energySaver = false, hourOfDay = 23))
        assertEquals("NIGHT", resolveDreamScenarioBadge(hasActiveMedia = false, energySaver = false, hourOfDay = 3))
        assertEquals("ENERGY", resolveDreamScenarioBadge(hasActiveMedia = false, energySaver = true, hourOfDay = 15))
        assertEquals("AUTO", resolveDreamScenarioBadge(hasActiveMedia = false, energySaver = false, hourOfDay = 15))
    }

    @Test fun resolveDreamScenarioMatchesAmbientCardParity() {
        assertEquals("ambient", resolveDreamScenario(hasActiveMedia = true, hasWarning = true, hourOfDay = 23))
        assertEquals("media", resolveDreamScenario(hasActiveMedia = true, hourOfDay = 23))
        assertEquals("night-clock", resolveDreamScenario(hasActiveMedia = false, hourOfDay = 23))
        assertEquals("night-clock", resolveDreamScenario(hasActiveMedia = false, hourOfDay = 4))
        assertEquals("energy", resolveDreamScenario(hasActiveMedia = false, hourOfDay = 14, powerWatts = 2100))
        assertEquals("morning", resolveDreamScenario(hasActiveMedia = false, hourOfDay = 8))
        assertEquals("news", resolveDreamScenario(hasActiveMedia = false, hourOfDay = 14, manualMode = "news"))
        assertEquals("ambient", resolveDreamScenario(hasActiveMedia = false, hourOfDay = 14))
    }

    @Test fun skeletonVisibleOnlyDuringHaLoadingShell() {
        assertTrue(shouldShowDreamSkeleton(DreamVisualPhase.HA_LOADING_SHELL))
        assertFalse(shouldShowDreamSkeleton(DreamVisualPhase.HA_WEBVIEW_ACTIVE))
        assertFalse(shouldShowDreamSkeleton(DreamVisualPhase.NATIVE_AMBIENT_FALLBACK))
        assertEquals(500L, DREAM_SKELETON_CROSSFADE_MS)
        assertEquals(2, DREAM_SKELETON_INSIGHT_COUNT)
        assertEquals(5, DREAM_SKELETON_KPI_COUNT)
    }
}
