// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureAvailabilityResolverTest {
    @Test
    fun standaloneConfigGatesServerBackedFeaturesAndKeepsLocalOnesAvailable() {
        val cfg = FaserfRuntimeConfig()
        val all = FeatureAvailabilityResolver.evaluateAll(cfg)

        // Local-only features remain available
        assertTrue(all.getValue("video").available)
        assertTrue(all.getValue("app_store").available)
        assertTrue(all.getValue("private_dns").available)
        assertTrue(all.getValue("remote").available)
        assertTrue(all.getValue("routines").available)
        assertTrue(all.getValue("tab_widgets").available)

        // Server-backed features are gated with hints
        assertFalse(all.getValue("tab_home").available)
        assertEquals(FeatureRequirement.HOME_ASSISTANT, all.getValue("tab_home").requirement)
        assertTrue(all.getValue("tab_home").hintEn.isNotBlank())
        assertTrue(all.getValue("tab_home").hintDe.isNotBlank())
        assertFalse(all.getValue("tab_media").available)
        assertFalse(all.getValue("tab_hermes").available)
        assertFalse(all.getValue("cinema").available)
        assertFalse(all.getValue("music").available)
        assertFalse(all.getValue("paperless").available)
        assertFalse(all.getValue("shielddns").available)
        assertFalse(all.getValue("aegisbot").available)
        assertFalse(all.getValue("tailscale").available)
        assertFalse(all.getValue("virtual_android").available)
    }

    @Test
    fun partialAndFullConfigurationsUnlockMatchingFeatures() {
        val haOnly = FaserfRuntimeConfig(haUrl = "https://ha.example.com")
        val haMap = FeatureAvailabilityResolver.evaluateAll(haOnly)
        assertTrue(haMap.getValue("tab_home").available)
        assertTrue(haMap.getValue("smarthome").available)
        assertTrue(haMap.getValue("google_home").available)
        assertFalse(haMap.getValue("cinema").available)
        assertFalse(haMap.getValue("tab_hermes").available)

        val jellyfinOnly = FaserfRuntimeConfig(jellyfinUrl = "https://jf.example.com")
        val jfMap = FeatureAvailabilityResolver.evaluateAll(jellyfinOnly)
        assertTrue(jfMap.getValue("cinema").available)
        assertTrue(jfMap.getValue("tab_media").available)
        assertFalse(jfMap.getValue("music").available)

        val hubCfg = FaserfRuntimeConfig(
            mediaHubUrl = "https://hub.example.com",
            hermesUrl = "https://hermes.example.com",
            paperlessUrl = "https://paperless.example.com",
            virtualAndroidEnabled = true,
            virtualAndroidUrl = "https://android.example.com",
        )
        val hubMap = FeatureAvailabilityResolver.evaluateAll(hubCfg)
        assertTrue(hubMap.getValue("cinema").available)
        assertTrue(hubMap.getValue("music").available)
        assertTrue(hubMap.getValue("messaging").available)
        assertTrue(hubMap.getValue("tab_hermes").available)
        assertTrue(hubMap.getValue("paperless").available)
        assertTrue(hubMap.getValue("virtual_android").available)
    }

    @Test
    fun virtualAppIdMappingCoversKeyPackages() {
        assertEquals("cinema", FeatureAvailabilityResolver.featureIdForVirtualApp("de.faserf.virtual.cinema"))
        assertEquals("smarthome", FeatureAvailabilityResolver.featureIdForVirtualApp("virtual.homeassistant"))
        assertEquals("shielddns", FeatureAvailabilityResolver.featureIdForVirtualApp("virtual.shielddns"))
        assertEquals("video", FeatureAvailabilityResolver.featureIdForVirtualApp("virtual.video"))
    }
}
