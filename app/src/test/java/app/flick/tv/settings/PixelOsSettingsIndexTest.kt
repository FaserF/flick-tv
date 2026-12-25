// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelOsSettingsIndexTest {

    @Test fun catalogHasAtLeastEightyUniqueIds() {
        val entries = PixelOsSettingsIndex.entries
        assertTrue("Expected >= 80 entries, got ${entries.size}", entries.size >= 80)
        val uniqueIds = entries.map { it.id }.toSet()
        assertEquals("Duplicate IDs found in PixelOsSettingsIndex", entries.size, uniqueIds.size)
    }

    @Test fun allNinePixelCategoriesArePopulated() {
        val groups = PixelOsSettingsIndex.groups
        assertEquals("Expected 9 Pixel OS categories (incl. Pixel Specials)", 9, groups.size)
        val validGroupIds = groups.map { it.id }.toSet()
        assertEquals(9, validGroupIds.size)

        for (group in groups) {
            val items = PixelOsSettingsIndex.entriesForGroup(group.id)
            assertTrue("Category ${group.id} must be populated", items.size >= 6)
        }
        val orphans = PixelOsSettingsIndex.entries.filter { it.groupId !in validGroupIds }
        assertTrue("Orphan settings referencing unknown groupId: $orphans", orphans.isEmpty())
    }

    @Test fun zeroBlankTitlesSummariesActionsOrKeywords() {
        for (spec in PixelOsSettingsIndex.entries) {
            assertTrue("Blank id", spec.id.isNotBlank())
            assertTrue("Blank groupId for ${spec.id}", spec.groupId.isNotBlank())
            assertTrue("Blank title for ${spec.id}", spec.title.isNotBlank())
            assertTrue("Blank summary for ${spec.id}", spec.summary.isNotBlank())
            assertTrue("Blank iconKey for ${spec.id}", spec.iconKey.isNotBlank())
            assertTrue("Blank intentAction for ${spec.id}", spec.intentAction.isNotBlank())
            assertFalse("Empty keywords for ${spec.id}", spec.keywords.isEmpty())
            assertTrue(
                "Blank keyword in ${spec.id}",
                spec.keywords.all { it.isNotBlank() },
            )
        }
    }

    @Test fun englishAndGermanSearchMatchesExpectedSettings() {
        val queries = mapOf(
            "hotspot" to "px_hotspot",
            "nfc" to "px_nfc",
            "adb" to "px_dev_opts",
            "fingerprint" to "px_biometrics",
            "dark mode" to "px_dark_theme",
            "wlan" to "px_wifi",
            "ton" to "px_volume",
            "speicher" to "px_storage",
            "standort" to "px_location",
            "entwickler" to "px_dev_opts",
        )
        for ((query, expectedId) in queries) {
            val matches = PixelOsSettingsIndex.search(query)
            assertTrue(
                "Query '$query' should match '$expectedId' (got: ${matches.map { it.id }})",
                matches.any { it.id == expectedId },
            )
        }
    }

    @Test fun liveStatusFormattersStaySafeOnHeadlessDefaults() {
        val status = PixelOsLiveStatus()
        assertTrue(status.networkSummary.isNotBlank())
        assertTrue(status.bluetoothSummary.isNotBlank())
        assertTrue(status.batterySummary.isNotBlank())
        assertTrue(status.locationSummary.isNotBlank())
        assertTrue(status.privateDnsSummary.isNotBlank())
        assertTrue(status.storageSummary.isNotBlank())
        assertTrue(status.developerSummary.isNotBlank())
    }
}
