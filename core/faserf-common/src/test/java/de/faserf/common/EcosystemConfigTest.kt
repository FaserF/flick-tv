package de.faserf.common

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemConfigTest {
    @Test
    fun mediaHubOptOutDefaultsAreAllEnabledAndAuto() {
        val defaults = FaserfRuntimeConfig()
        assertTrue(defaults.mediaHubNativeEnabled)
        assertTrue(defaults.mediaHubTabEnabled)
        assertTrue(defaults.mediaHubIconEnabled)
        assertTrue(defaults.mediaHubMiniPlayerEnabled)
        assertTrue(defaults.mediaHubScreensaverLyricsEnabled)
        assertTrue(defaults.mediaHubCoverAmbilightEnabled)
        assertEquals("auto", defaults.mediaHubVideoPlayerMode)
    }

    @Test
    fun ecosystemConfigKeysRoundtripAllMediaHubOptOutSettings() {
        val keys = mapOf(
            "media_hub_native_enabled" to "false",
            "media_hub_tab_enabled" to "false",
            "media_hub_icon_enabled" to "false",
            "media_hub_mini_player_enabled" to "0",
            "media_hub_screensaver_lyrics_enabled" to "off",
            "media_hub_cover_ambilight_enabled" to "no",
            "media_hub_video_player_mode" to "native_media3",
        )
        var cfg = FaserfRuntimeConfig()
        for ((key, raw) in keys) {
            val spec = EcosystemConfigKeys.specFor(key)
            assertNotNull("Missing SettingSpec for $key", spec)
            val parsed = SettingParser.parse(spec!!, raw).getOrThrow()
            val patch = EcosystemConfigKeys.toPatchJson(spec, parsed)
            cfg = FaserfRuntimeConfig.applyJsonPatch(cfg, patch)
        }
        assertFalse(cfg.mediaHubNativeEnabled)
        assertFalse(cfg.mediaHubTabEnabled)
        assertFalse(cfg.mediaHubIconEnabled)
        assertFalse(cfg.mediaHubMiniPlayerEnabled)
        assertFalse(cfg.mediaHubScreensaverLyricsEnabled)
        assertFalse(cfg.mediaHubCoverAmbilightEnabled)
        assertEquals("native_media3", cfg.mediaHubVideoPlayerMode)

        assertEquals(false, EcosystemConfigKeys.getValue(cfg, "media_hub_native_enabled"))
        assertEquals(false, EcosystemConfigKeys.getValue(cfg, "media_hub_tab_enabled"))
        assertEquals(false, EcosystemConfigKeys.getValue(cfg, "media_hub_icon_enabled"))
        assertEquals(false, EcosystemConfigKeys.getValue(cfg, "media_hub_mini_player_enabled"))
        assertEquals(false, EcosystemConfigKeys.getValue(cfg, "media_hub_screensaver_lyrics_enabled"))
        assertEquals(false, EcosystemConfigKeys.getValue(cfg, "media_hub_cover_ambilight_enabled"))
        assertEquals("native_media3", EcosystemConfigKeys.getValue(cfg, "media_hub_video_player_mode"))

        val jellyfinPatch = JSONObject().put("media_hub_video_player_mode", "JELLYFIN_CLIENT")
        cfg = FaserfRuntimeConfig.applyJsonPatch(cfg, jellyfinPatch)
        assertEquals("jellyfin_client", cfg.mediaHubVideoPlayerMode)

        val invalidPatch = JSONObject().put("media_hub_video_player_mode", "vlc_unknown")
        cfg = FaserfRuntimeConfig.applyJsonPatch(cfg, invalidPatch)
        assertEquals("auto", cfg.mediaHubVideoPlayerMode)
    }

    @Test
    fun videoPlayerModeRejectsUnknownEnumAndRedactsSecrets() {
        val modeSpec = EcosystemConfigKeys.specFor("media_hub_video_player_mode")!!
        assertEquals(SettingType.Enum, modeSpec.type)
        assertEquals("auto", modeSpec.defaultValue)
        assertEquals(listOf("auto", "native_media3", "jellyfin_client"), modeSpec.enumValues)
        assertTrue(SettingParser.parse(modeSpec, "invalid_engine").isFailure)

        val cfg = FaserfRuntimeConfig(mediaHubToken = "secret-token-value")
        assertEquals("[REDACTED]", EcosystemConfigKeys.getRedacted(cfg, "media_hub_token"))
    }

    @Test
    fun jsonPatchPreservesUnspecifiedMediaHubFields() {
        val initial = FaserfRuntimeConfig(
            mediaHubTabEnabled = false,
            mediaHubVideoPlayerMode = "jellyfin_client",
        )
        val updated = FaserfRuntimeConfig.applyJsonPatch(initial, JSONObject().put("device_name", "Living Room TV"))
        assertEquals("Living Room TV", updated.deviceName)
        assertFalse(updated.mediaHubTabEnabled)
        assertEquals("jellyfin_client", updated.mediaHubVideoPlayerMode)
        assertTrue(updated.mediaHubNativeEnabled)
    }

    @Test
    fun mutualDiscoverySupportsMdnsAliasesAndTailnetUrls() {
        assertEquals("_faserf-mediahub._tcp.", MutualDiscoveryClient.MDNS_MEDIA_HUB)
        assertEquals("_faserf-media._tcp.", MutualDiscoveryClient.MDNS_MEDIA_HUB_LEGACY)
        assertEquals("_faserf-hermes._tcp.", MutualDiscoveryClient.MDNS_HERMES)

        assertTrue(MutualDiscoveryClient.isTailnetHost("http://100.100.1.2:8198"))
        assertTrue(MutualDiscoveryClient.isTailnetHost("http://100.127.255.1:8198"))
        assertTrue(MutualDiscoveryClient.isTailnetHost("https://media-box.example.ts.net"))
        assertFalse(MutualDiscoveryClient.isTailnetHost("http://203.0.113.25:8198"))
        assertFalse(MutualDiscoveryClient.isTailnetHost("http://100.63.0.1:8198"))

        assertEquals("http://192.0.2.20:8198", MutualDiscoveryClient.formatServiceUrl("192.0.2.20", 8198))
        assertEquals("http://[fe80::1]:8198", MutualDiscoveryClient.formatServiceUrl("fe80::1%wlan0", 8198))
        assertNull(MutualDiscoveryClient.formatServiceUrl("192.0.2.20", 0))
        assertNull(MutualDiscoveryClient.normalizeBaseUrl("ftp://192.0.2.20:8198"))
        assertNull(MutualDiscoveryClient.normalizeBaseUrl("http://192.0.2.20:8198\r\nbad"))

        val raw = """{
            "service":"media_hub",
            "instance_id":"hub-1",
            "version":"2.0.0",
            "lan_url":"http://198.51.100.50:8198/",
            "tailnet_url":"https://hub.example.ts.net/",
            "capabilities":["media_hub","handoff"],
            "auth_modes":["tv_qr_pairing"]
        }"""
        val parsed = MutualDiscoveryClient.parseAnnouncement(raw)
        assertNotNull(parsed)
        assertEquals("http://198.51.100.50:8198", parsed!!.baseUrl)
        assertEquals("http://198.51.100.50:8198", parsed.lanUrl)
        assertEquals("https://hub.example.ts.net", parsed.tailnetUrl)
        assertEquals(
            "http://198.51.100.50:8198",
            MutualDiscoveryClient.pickPreferredUrl(parsed.lanUrl, parsed.tailnetUrl, parsed.baseUrl),
        )
        assertEquals(
            "https://hub.example.ts.net",
            MutualDiscoveryClient.pickPreferredUrl("", parsed.tailnetUrl, parsed.tailnetUrl),
        )
    }

    @Test
    fun mutualDiscoveryRejectsInvalidSchemeAnnouncement() {
        val bad = """{"service":"media_hub","base_url":"javascript:alert(1)"}"""
        assertNull(MutualDiscoveryClient.parseAnnouncement(bad))
    }

    @Test
    fun dynamicWallpaperAndAutoDimmingDefaultsAndRoundtrip() {
        val defaults = FaserfRuntimeConfig()
        assertTrue(defaults.dynamicMediaWallpaperEnabled)
        assertTrue(defaults.dynamicMediaLockscreenEnabled)
        assertTrue(defaults.dynamicMediaMonetSyncEnabled)
        assertTrue(defaults.dynamicMediaIncludeHaPlayers)
        assertTrue(defaults.screensaverAutoDimEnabled)
        assertEquals(10, defaults.screensaverAutoDimStartMinutes)
        assertEquals(20, defaults.screensaverAutoDimRampMinutes)
        assertEquals(30, defaults.screensaverAutoDimMinPercent)

        val patch = JSONObject()
            .put("dynamic_media_wallpaper_enabled", false)
            .put("dynamic_media_lockscreen_enabled", false)
            .put("dynamic_media_monet_sync_enabled", false)
            .put("dynamic_media_include_ha_players", false)
            .put("screensaver_auto_dim_enabled", false)
            .put("screensaver_auto_dim_start_minutes", 5)
            .put("screensaver_auto_dim_ramp_minutes", 15)
            .put("screensaver_auto_dim_min_percent", 45)
        val updated = FaserfRuntimeConfig.applyJsonPatch(defaults, patch)
        assertFalse(updated.dynamicMediaWallpaperEnabled)
        assertFalse(updated.dynamicMediaLockscreenEnabled)
        assertFalse(updated.dynamicMediaMonetSyncEnabled)
        assertFalse(updated.dynamicMediaIncludeHaPlayers)
        assertFalse(updated.screensaverAutoDimEnabled)
        assertEquals(5, updated.screensaverAutoDimStartMinutes)
        assertEquals(15, updated.screensaverAutoDimRampMinutes)
        assertEquals(45, updated.screensaverAutoDimMinPercent)
        assertEquals(45, EcosystemConfigKeys.getValue(updated, "screensaver_auto_dim_min_percent"))
        assertEquals(false, EcosystemConfigKeys.getValue(updated, "dynamic_media_wallpaper_enabled"))
    }

    @Test
    fun launcherSoundscapeDefaultsAreStrictOptInAndRoundtrip() {
        val defaults = FaserfRuntimeConfig()
        assertFalse(defaults.launcherSoundscapesEnabled)
        assertEquals("warm_felt_marimba", defaults.launcherSoundscapeProfile)
        assertEquals(65, defaults.launcherSoundscapeVolumePct)

        for (profile in listOf("warm_felt_marimba", "pentatonic_raindrop_glass", "velvet_air_zen_chime")) {
            val spec = EcosystemConfigKeys.specFor(LauncherSoundscapeConfig.KEY_PROFILE)!!
            val parsed = SettingParser.parse(spec, profile).getOrThrow()
            val updated = FaserfRuntimeConfig.applyJsonPatch(defaults, EcosystemConfigKeys.toPatchJson(spec, parsed))
            assertEquals(profile, updated.launcherSoundscapeProfile)
        }

        val patched = FaserfRuntimeConfig.applyJsonPatch(
            defaults,
            JSONObject()
                .put("launcher_soundscapes_enabled", true)
                .put("launcher_soundscape_profile", "velvet_air_zen_chime")
                .put("launcher_soundscape_volume_pct", 140),
        )
        assertTrue(patched.launcherSoundscapesEnabled)
        assertEquals("velvet_air_zen_chime", patched.launcherSoundscapeProfile)
        assertEquals(100, patched.launcherSoundscapeVolumePct)
        assertEquals(true, EcosystemConfigKeys.getValue(patched, "launcher_soundscapes_enabled"))
        assertEquals("velvet_air_zen_chime", patched.toRedactedSummaryJson().optString("launcher_soundscape_profile"))

        val invalid = FaserfRuntimeConfig.applyJsonPatch(
            patched,
            JSONObject().put("launcher_soundscape_profile", "unknown_bell"),
        )
        assertEquals("warm_felt_marimba", invalid.launcherSoundscapeProfile)
    }
}
