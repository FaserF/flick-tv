// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHomeChannelsConfigTest {
    @Test
    fun legacyMigrationPrependsHeroAndExpandsPreviewChannels() {
        val previews = listOf(
            Triple(10L, "YouTube", "com.google.android.youtube.tv"),
            Triple(20L, "Jellyfin", "org.jellyfin.androidtv"),
        )
        val resolved = TvHomeChannelsCodec.resolveEffectiveChannels(
            savedJson = "",
            legacyRowOrder = listOf("your_apps", "continue_watching", "smart_feed", "channels"),
            legacyHiddenRows = setOf("smart_feed"),
            previewChannels = previews,
        )
        assertEquals("hero_carousel", resolved.first().id)
        assertTrue(resolved.first().visible)
        assertFalse(resolved.first { it.id == "smart_feed" }.visible)
        assertTrue(resolved.any { it.id == "preview:10" && it.customTitle == "YouTube" && it.visible })
        assertTrue(resolved.any { it.id == "preview:20" && it.customTitle == "Jellyfin" && it.visible })
    }

    @Test
    fun jsonRoundTripPreservesCustomCategoriesAndSettings() {
        val base = TvHomeChannelsCodec.resetDefaults(listOf(Triple(1L, "YouTube", "com.yt")))
        val (withCustom, created) = TvHomeChannelsCodec.addCustomAppCategory(
            list = base,
            title = "Streaming",
            packages = listOf("com.netflix.ninja", "org.jellyfin.androidtv"),
            cardSize = TvChannelCardSize.LARGE,
            layoutMode = TvChannelLayoutMode.GRID,
            idOverride = "custom:stream1",
        )
        val edited = TvHomeChannelsCodec.setChannelVisible(withCustom, "smart_feed", false)
        val moved = TvHomeChannelsCodec.moveChannel(edited, created.id, -2)

        val encoded = TvHomeChannelsCodec.encode(moved)
        val decoded = TvHomeChannelsCodec.decode(encoded)
        val restored = decoded.first { it.id == "custom:stream1" }
        assertEquals("Streaming", restored.customTitle)
        assertEquals(TvChannelCardSize.LARGE, restored.cardSize)
        assertEquals(TvChannelLayoutMode.GRID, restored.layoutMode)
        assertEquals(listOf("com.netflix.ninja", "org.jellyfin.androidtv"), restored.appPackages)
        assertFalse(decoded.first { it.id == "smart_feed" }.visible)

        val deleted = TvHomeChannelsCodec.deleteCustomChannel(decoded, "custom:stream1")
        assertTrue(deleted.none { it.id == "custom:stream1" })
        // Built-in rows cannot be deleted via deleteCustomChannel
        val keepBuiltin = TvHomeChannelsCodec.deleteCustomChannel(deleted, "your_apps")
        assertTrue(keepBuiltin.any { it.id == "your_apps" })
    }

    @Test
    fun moveChannelClampsAtBoundaries() {
        val base = listOf(
            TvHomeChannelConfig("hero_carousel", TvChannelKind.BUILTIN),
            TvHomeChannelConfig("your_apps", TvChannelKind.BUILTIN),
            TvHomeChannelConfig("continue_watching", TvChannelKind.BUILTIN),
        )
        assertEquals("hero_carousel", TvHomeChannelsCodec.moveChannel(base, "hero_carousel", -5).first().id)
        assertEquals("continue_watching", TvHomeChannelsCodec.moveChannel(base, "continue_watching", 5).last().id)
        assertEquals("your_apps", TvHomeChannelsCodec.moveChannel(base, "your_apps", -1).first().id)
    }

    @Test
    fun newlyDiscoveredPreviewChannelsAreAppendedAutomatically() {
        val saved = TvHomeChannelsCodec.encode(
            listOf(
                TvHomeChannelConfig("hero_carousel", TvChannelKind.BUILTIN),
                TvHomeChannelConfig("your_apps", TvChannelKind.BUILTIN),
                TvHomeChannelConfig("tv_inputs", TvChannelKind.BUILTIN),
            ),
        )
        val resolved = TvHomeChannelsCodec.resolveEffectiveChannels(
            savedJson = saved,
            legacyRowOrder = listOf("your_apps"),
            legacyHiddenRows = emptySet(),
            previewChannels = listOf(Triple(99L, "SmartTube", "org.smarttube.stable")),
        )
        val previewIdx = resolved.indexOfFirst { it.id == "preview:99" }
        val inputsIdx = resolved.indexOfFirst { it.id == "tv_inputs" }
        assertTrue(previewIdx >= 0 && previewIdx < inputsIdx)
    }

    @Test
    fun aspectRatioOverlayFlagsAndSelfChannelDeduplicationWork() {
        val base = listOf(
            TvHomeChannelConfig("continue_watching", TvChannelKind.BUILTIN, visible = true),
            TvHomeChannelConfig(
                id = "preview:42",
                kind = TvChannelKind.PREVIEW_CHANNEL,
                previewChannelId = 42L,
                previewPackageName = "de.faserf.launcher",
                previewInternalProviderId = "faserf_continue_watching",
                aspectRatio = TvChannelAspectRatio.POSTER_2_3,
                showSourceBadge = false,
                showItemTitle = false,
                showProgress = false,
                hideWhenEmpty = false,
            ),
        )
        assertTrue(TvHomeChannelsCodec.isShadowedByVisibleBuiltin(base[1], base))
        val hiddenBuiltin = TvHomeChannelsCodec.setChannelVisible(base, "continue_watching", false)
        assertFalse(TvHomeChannelsCodec.isShadowedByVisibleBuiltin(hiddenBuiltin[1], hiddenBuiltin))

        val decoded = TvHomeChannelsCodec.decode(TvHomeChannelsCodec.encode(base))
        val restored = decoded.first { it.id == "preview:42" }
        assertEquals(TvChannelAspectRatio.POSTER_2_3, restored.aspectRatio)
        assertEquals("faserf_continue_watching", restored.previewInternalProviderId)
        assertFalse(restored.showSourceBadge)
        assertFalse(restored.showItemTitle)
        assertFalse(restored.showProgress)
        assertFalse(restored.hideWhenEmpty)
    }
}
