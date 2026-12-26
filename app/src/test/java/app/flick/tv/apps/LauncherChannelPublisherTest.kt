// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherChannelPublisherTest {
    @Test fun diffUpdatesExistingInsertsNewAndDeletesOnlyStale() {
        val existing = mapOf(
            "jf_1" to 10L,
            "jf_2" to 20L,
            "jf_stale" to 30L,
        )
        val desired = listOf("jf_2", "jf_3", "jf_1", "jf_2")
        val diff = computeChannelProgramDiff(existing, desired)

        assertEquals(listOf("jf_3"), diff.toInsert)
        assertEquals(mapOf("jf_2" to 20L, "jf_1" to 10L), diff.toUpdate)
        assertEquals(listOf(30L), diff.toDelete)
    }

    @Test fun smartFeedDeepLinksResolveToKnownFaserfAppRoutes() {
        assertEquals("faserf-app://cinema", resolveSmartFeedDeepLink("tab_media"))
        assertEquals("faserf-app://music", resolveSmartFeedDeepLink("tab_music"))
        assertEquals("faserf-app://music", resolveSmartFeedDeepLink("media_open_player"))
        assertEquals("faserf-app://hermes", resolveSmartFeedDeepLink("tab_hermes"))
        assertEquals("faserf-app://settings", resolveSmartFeedDeepLink("settings"))
        assertEquals("faserf-app://settings", resolveSmartFeedDeepLink("tab_ha"))
        assertTrue(resolveSmartFeedDeepLink("unknown").startsWith("faserf-app://"))
    }

    @Test fun officialLabelsAvoidSevenTruncation() {
        assertEquals("Joyn", AndroidCatalogueLabels.humanizePackageLabel("de.prosiebensat1digital.seventv"))
        assertEquals("ZDF", AndroidCatalogueLabels.humanizePackageLabel("com.zdf.android.mediathek", "ZDFmediathek"))
    }
}
