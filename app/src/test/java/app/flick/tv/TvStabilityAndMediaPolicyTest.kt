// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Intent
import app.flick.tv.apps.AndroidCataloguePolicy
import app.flick.tv.home.UnifiedMediaSourceKind
import app.flick.tv.home.computeChannelGutterAlphas
import app.flick.tv.home.resolveUnifiedMediaSource
import de.faserf.common.FaserfRuntimeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvStabilityAndMediaPolicyTest {

    @Test
    fun packageChangeFilterIgnoresOwnAndDontKillUpdates() {
        val own = "de.fabiseitz.launcher"
        assertFalse(AndroidCataloguePolicy.shouldInvalidateForPackageIntent(Intent.ACTION_PACKAGE_CHANGED, own, own, false))
        assertFalse(AndroidCataloguePolicy.shouldInvalidateForPackageIntent(Intent.ACTION_PACKAGE_CHANGED, "com.google.android.gms", own, true))
        assertTrue(AndroidCataloguePolicy.shouldInvalidateForPackageIntent(Intent.ACTION_PACKAGE_CHANGED, "com.example.app", own, false))
        assertTrue(AndroidCataloguePolicy.shouldInvalidateForPackageIntent(Intent.ACTION_PACKAGE_ADDED, own, own, true))
        assertTrue(AndroidCataloguePolicy.shouldInvalidateForPackageIntent(Intent.ACTION_PACKAGE_REMOVED, "com.example.app", own, false))
    }

    @Test
    fun modalBlockingHomeReflectsAllOverlayStates() {
        assertFalse(isTvHomeFocusBlocked(false, false, false, false, false, false))
        assertTrue(isTvHomeFocusBlocked(true, false, false, false, false, false))
        assertTrue(isTvHomeFocusBlocked(false, true, false, false, false, false))
        assertTrue(isTvHomeFocusBlocked(false, false, true, false, false, false))
        assertTrue(isTvHomeFocusBlocked(false, false, false, true, false, false))
        assertTrue(isTvHomeFocusBlocked(false, false, false, false, true, false))
        assertTrue(isTvHomeFocusBlocked(false, false, false, false, false, true))
    }

    @Test
    fun unifiedMediaSourcePrioritizesActivePlaybackProperly() {
        assertEquals(
            UnifiedMediaSourceKind.NATIVE_MUSIC,
            resolveUnifiedMediaSource(hasNativeMusicTrack = true, nativeMusicPlaying = true, hasActiveVideo = true, externalMediaActive = true),
        )
        assertEquals(
            UnifiedMediaSourceKind.EXTERNAL_SESSION,
            resolveUnifiedMediaSource(hasNativeMusicTrack = true, nativeMusicPlaying = false, hasActiveVideo = true, externalMediaActive = true),
        )
        assertEquals(
            UnifiedMediaSourceKind.NATIVE_VIDEO,
            resolveUnifiedMediaSource(hasNativeMusicTrack = false, nativeMusicPlaying = false, hasActiveVideo = true, externalMediaActive = false),
        )
        assertEquals(
            UnifiedMediaSourceKind.NATIVE_MUSIC,
            resolveUnifiedMediaSource(hasNativeMusicTrack = true, nativeMusicPlaying = false, hasActiveVideo = false, externalMediaActive = false),
        )
        assertEquals(
            UnifiedMediaSourceKind.NONE,
            resolveUnifiedMediaSource(hasNativeMusicTrack = false, nativeMusicPlaying = false, hasActiveVideo = false, externalMediaActive = false),
        )
    }

    @Test
    fun resolveEffectiveLangHonorsSystemLocale() {
        assertEquals("de", resolveEffectiveLang(FaserfRuntimeConfig(appLanguage = "system"), systemLang = "de"))
        assertEquals("en", resolveEffectiveLang(FaserfRuntimeConfig(appLanguage = "en"), systemLang = "de"))
        assertEquals("de", resolveEffectiveLang(FaserfRuntimeConfig(appLanguage = "de"), systemLang = "en"))
        assertEquals("en", resolveEffectiveLang(FaserfRuntimeConfig(appLanguage = ""), systemLang = ""))
    }

    @Test
    fun companionStatusSummaryFormatsLocalizedStates() {
        assertEquals(
            "Agent wartet auf Bestätigung",
            buildCompanionStatusSummary(0, 1, 2, 3, 0, hasPendingAlert = false, configured = true, musicPlaying = false, cinemaPlaying = false, de = true),
        )
        assertEquals(
            "3 agent(s) running · 2/4 online",
            buildCompanionStatusSummary(2, 0, 2, 4, 1, hasPendingAlert = false, configured = true, musicPlaying = false, cinemaPlaying = false, de = false),
        )
        assertEquals(
            "Kino-Modus aktiv",
            buildCompanionStatusSummary(0, 0, 1, 1, 0, hasPendingAlert = false, configured = true, musicPlaying = false, cinemaPlaying = true, de = true),
        )
        assertEquals(
            "Not connected · local buddy mode",
            buildCompanionStatusSummary(0, 0, 0, 0, 0, hasPendingAlert = false, configured = false, musicPlaying = false, cinemaPlaying = false, de = false),
        )
    }

    @Test
    fun channelGutterAlphasStaySubtleUntilFocusedOrReordering() {
        assertEquals(0.0f to 0.03f, computeChannelGutterAlphas(isReordering = false, gutterFocused = false, isRowActive = false))
        assertEquals(0.0f to 0.14f, computeChannelGutterAlphas(isReordering = false, gutterFocused = false, isRowActive = true))
        assertEquals(1.0f to 0.0f, computeChannelGutterAlphas(isReordering = false, gutterFocused = true, isRowActive = true))
        assertEquals(1.0f to 0.0f, computeChannelGutterAlphas(isReordering = true, gutterFocused = false, isRowActive = false))
    }
}
