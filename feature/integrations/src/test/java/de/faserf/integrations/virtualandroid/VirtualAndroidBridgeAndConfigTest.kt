// SPDX-License-Identifier: MIT
package de.faserf.integrations.virtualandroid

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.toRedactedSummaryJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAndroidBridgeAndConfigTest {
    @Test
    fun `config defaults are strictly opt in and redact secrets`() {
        val cfg = FaserfRuntimeConfig()
        assertFalse(cfg.virtualAndroidEnabled)
        assertEquals("", cfg.virtualAndroidUrl)
        assertEquals("", cfg.virtualAndroidApiToken)
        assertFalse(cfg.virtualAndroidNotificationsEnabled)
        assertEquals("", cfg.virtualAndroidNotificationAllowlist)
        assertEquals(30, cfg.virtualAndroidPollIntervalSeconds)
        assertTrue(cfg.virtualAndroidMailHubBadgeEnabled)

        val configured = cfg.copy(
            virtualAndroidEnabled = true,
            virtualAndroidUrl = "https://android.example.com",
            virtualAndroidApiToken = "super-secret-token-value",
        )
        val summary = configured.toRedactedSummaryJson().toString()
        assertFalse("Summary must never leak raw API token", summary.contains("super-secret-token-value"))
        assertTrue(summary.contains("\"virtual_android_token_configured\":true"))
    }

    @Test
    fun `allowlist parser validates packages and empty allowlist mirrors nothing`() {
        val parsed = VirtualAndroidFilters.parseAllowlist(" de.gmx.mobile.android.mail, com.aurora.store; bad pkg! ")
        assertEquals(setOf("de.gmx.mobile.android.mail", "com.aurora.store"), parsed)

        val sample = listOf(
            VirtualAndroidNotification("k1", "de.gmx.mobile.android.mail", "GMX Mail", "New mail", "Hello", ongoing = false),
            VirtualAndroidNotification("k2", "de.gmx.mobile.android.mail", "GMX Mail", "Syncing", "Bg", ongoing = true),
            VirtualAndroidNotification("k3", "com.other.app", "Other", "Ping", "No", ongoing = false),
        )
        assertTrue(VirtualAndroidFilters.filterAllowedNotifications(sample, emptySet()).isEmpty())
        val mirrored = VirtualAndroidFilters.filterAllowedNotifications(sample, parsed)
        assertEquals(listOf("k1"), mirrored.map { it.key })
    }

    @Test
    fun `base url normalization accepts only http and https`() {
        assertEquals("https://android.example.com", VirtualAndroidFilters.normalizeBaseUrl(" https://android.example.com/// "))
        assertEquals("http://localhost:8008", VirtualAndroidFilters.normalizeBaseUrl("http://localhost:8008/"))
        assertEquals("", VirtualAndroidFilters.normalizeBaseUrl("ftp://android.example.com"))
        assertEquals("", VirtualAndroidFilters.normalizeBaseUrl("not-a-url"))
    }
}
