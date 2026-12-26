// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherPresetEngineTest {
    @Test
    fun minimalStandaloneHidesUnavailableAndDisablesServerModules() {
        val cfg = LauncherPresetEngine.applyPreset(
            current = FaserfRuntimeConfig(haUrl = "https://ha.example.com", mediaHubUrl = "https://hub.example.com"),
            preset = LauncherPreset.MINIMAL_STANDALONE,
            isTv = true,
            preserveConnections = true,
        )
        assertEquals(LauncherPreset.MINIMAL_STANDALONE.id, cfg.activePreset)
        assertTrue(cfg.hideUnavailableFeatures)
        assertFalse(cfg.tvHomeTabEnabled)
        assertFalse(cfg.tvMediaTabEnabled)
        assertFalse(cfg.tvHermesTabEnabled)
        assertTrue(cfg.tvWidgetsTabEnabled)
        assertTrue(cfg.videoIconEnabled)
        assertFalse(cfg.cinemaIconEnabled)
        assertFalse(cfg.agyPluginEnabled)
        // Existing connections are preserved by default
        assertEquals("https://ha.example.com", cfg.haUrl)
        assertEquals("https://hub.example.com", cfg.mediaHubUrl)
        assertEquals(2, LauncherPresetEngine.automationTemplates(LauncherPreset.MINIMAL_STANDALONE).size)
    }

    @Test
    fun defaultPresetUsesNeutralDefaultsAndFourStarterAutomations() {
        val cfg = LauncherPresetEngine.applyPreset(
            current = FaserfRuntimeConfig(),
            preset = LauncherPreset.DEFAULT,
            isTv = false,
        )
        assertEquals(LauncherPreset.DEFAULT.id, cfg.activePreset)
        assertFalse(cfg.hideUnavailableFeatures)
        assertEquals("smarthome", cfg.topicPrefix)
        assertTrue(cfg.tvHomeTabEnabled)
        assertTrue(cfg.tvMediaTabEnabled)
        assertFalse(cfg.tvHermesTabEnabled)
        assertFalse(cfg.agyPluginEnabled)
        assertFalse(cfg.virtualAndroidEnabled)
        assertFalse(cfg.messagingHubEnabled)
        assertEquals(4, LauncherPresetEngine.automationTemplates(LauncherPreset.DEFAULT).size)
    }

    @Test
    fun faserfDefaultEnablesFullStackWithoutSecretsOrPrivateUrls() {
        val tvCfg = LauncherPresetEngine.applyPreset(
            current = FaserfRuntimeConfig(),
            preset = LauncherPreset.FASERF_DEFAULT,
            isTv = true,
        )
        assertEquals(LauncherPreset.FASERF_DEFAULT.id, tvCfg.activePreset)
        assertEquals("faserf", tvCfg.topicPrefix)
        assertEquals("dashboard-home", tvCfg.haDashboardPath)
        assertEquals("dashboard-tv-screensaver", tvCfg.haScreensaverPath)
        assertTrue(tvCfg.tvHomeTabEnabled)
        assertTrue(tvCfg.tvMediaTabEnabled)
        assertTrue(tvCfg.tvHermesTabEnabled)
        assertTrue(tvCfg.agyPluginEnabled)
        assertTrue(tvCfg.virtualAndroidEnabled)
        assertTrue(tvCfg.messagingHubEnabled)
        assertTrue(tvCfg.messagingTvPrivacyMode)
        assertEquals("org.smarttube.stable", tvCfg.smartTubePackage)
        assertEquals("SMARTTUBE", tvCfg.videoBackendPreference)
        assertEquals("org.jellyfin.androidtv", tvCfg.jellyfinClientPackage)
        assertTrue(tvCfg.omniRouteFallbackEnabled)
        assertEquals(2, tvCfg.crossfadeSeconds)

        // Strictly zero URLs, tokens, or passwords embedded in preset
        assertEquals("", tvCfg.haUrl)
        assertEquals("", tvCfg.haToken)
        assertEquals("", tvCfg.mediaHubUrl)
        assertEquals("", tvCfg.mediaHubToken)
        assertEquals("", tvCfg.hermesUrl)
        assertEquals("", tvCfg.jellyfinUrl)
        assertEquals("", tvCfg.mqttHost)
        assertEquals("", tvCfg.omniRouteUrl)

        val phoneCfg = LauncherPresetEngine.applyPreset(
            current = FaserfRuntimeConfig(),
            preset = LauncherPreset.FASERF_DEFAULT,
            isTv = false,
        )
        assertEquals("MORPHE_YOUTUBE", phoneCfg.videoBackendPreference)
        assertTrue(phoneCfg.forwardPhoneNotificationsToTv)

        val tuning = LauncherPresetEngine.applyTuningPreset(TuningConfig(), LauncherPreset.FASERF_DEFAULT, isTv = true)
        assertTrue(tuning.ambilightEnabled)
        assertEquals("living_room", tuning.ambilightRoomProfile)
        assertEquals("light.tv_backlight", tuning.ambilightParentEntity)

        val autos = LauncherPresetEngine.automationTemplates(LauncherPreset.FASERF_DEFAULT)
        assertEquals(10, autos.size)
        // Ensure neutral placeholders (no personal entity names or cities)
        autos.forEach { a ->
            val joined = (a.entityPlaceholders.values + listOf(a.nameEn, a.descriptionEn)).joinToString(" ").lowercase()
            assertFalse("Personal leak in ${a.id}", joined.contains("fabian") || joined.contains("zorneding") || joined.contains("ebersberg"))
        }
    }

    @Test
    fun preserveConnectionsFalseClearsUrlsAndTokens() {
        val cfg = LauncherPresetEngine.applyPreset(
            current = FaserfRuntimeConfig(haUrl = "https://ha.example.com", haToken = "tok123"),
            preset = LauncherPreset.MINIMAL_STANDALONE,
            isTv = true,
            preserveConnections = false,
        )
        assertEquals("", cfg.haUrl)
        assertEquals("", cfg.haToken)
    }

    @Test
    fun pluginDefaultsEnableOptInModulesOnlyInFaserfDefault() {
        val minimal = LauncherPresetEngine.pluginDefaults(LauncherPreset.MINIMAL_STANDALONE)
        val default = LauncherPresetEngine.pluginDefaults(LauncherPreset.DEFAULT)
        val faserf = LauncherPresetEngine.pluginDefaults(LauncherPreset.FASERF_DEFAULT)

        for (slug in listOf(
            "omnidesk-peripherals",
            "switchcraft",
            "morphe",
            "nexscore",
            "ha-mydealz-deals",
            "ha-foodsharing-alerts",
            "ha-mail-hub-notify",
            "ha-kadermanager-events",
        )) {
            assertEquals(false, minimal[slug])
            assertEquals(false, default[slug])
            assertEquals(true, faserf[slug])
        }
    }
}
