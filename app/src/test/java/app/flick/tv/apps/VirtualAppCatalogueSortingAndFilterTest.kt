// SPDX-License-Identifier: MIT
package app.flick.tv.apps

import android.content.pm.ApplicationInfo
import app.flick.tv.phone.CapabilitySnapshot
import app.flick.tv.phone.PhoneAppAiCategorizer
import app.flick.tv.phone.PhoneAppCategorizer
import app.flick.tv.phone.PhoneAppCategory
import app.flick.tv.phone.PhoneSearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VirtualAppCatalogueSortingAndFilterTest {
    private fun app(pkg: String, name: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED) =
        AppEntry(packageName = pkg, name = name, artwork = null, category = category)

    @Test
    fun sortCatalogueAlphaMixesVirtualAndNormalAppsNaturally() {
        val mixed = listOf(
            app("com.example.youtube", "YouTube"),
            app("com.example.amazon", "Amazon"),
            app("virtual.faserf.media", "Media Hub"),
            app("de.faserf.virtual.hermes", "Hermes"),
            app("com.example.netflix", "Netflix"),
            app("virtual.faserf.alpha", "alpha Tools"),
        )
        val sorted = VirtualAppCatalogueBuilder.sortCatalogueAlpha(mixed, Locale.US)
        assertEquals(
            listOf("alpha Tools", "Amazon", "Hermes", "Media Hub", "Netflix", "YouTube"),
            sorted.map { it.name },
        )
    }

    @Test
    fun isVirtualPackageMatchesBothVirtualPrefixesOnly() {
        assertTrue(VirtualAppCatalogueBuilder.isVirtualPackage("virtual.faserf.media"))
        assertTrue(VirtualAppCatalogueBuilder.isVirtualPackage("de.faserf.virtual.hermes"))
        assertFalse(VirtualAppCatalogueBuilder.isVirtualPackage("com.example.virtualapp"))
        assertFalse(VirtualAppCatalogueBuilder.isVirtualPackage("com.google.android.youtube"))
    }

    @Test
    fun phoneIntegratedCategoryReturnsBothVirtualPrefixesAndAppearsAfterAll() {
        val apps = listOf(
            app("com.example.game", "Chess", ApplicationInfo.CATEGORY_GAME),
            app("virtual.faserf.media", "Media Hub"),
            app("de.faserf.virtual.hermes", "Hermes"),
            app("com.example.other", "Notes"),
        )
        val resolved = PhoneAppCategorizer.resolveAll(apps, CapabilitySnapshot())
        assertEquals(PhoneAppCategory.INTEGRATED, resolved["virtual.faserf.media"])
        assertEquals(PhoneAppCategory.INTEGRATED, resolved["de.faserf.virtual.hermes"])
        assertEquals(PhoneAppCategory.GAMES, resolved["com.example.game"])
        assertEquals(PhoneAppCategory.OTHER, resolved["com.example.other"])

        val categories = PhoneAppCategorizer.availableCategories(apps, resolved)
        assertEquals(
            listOf(
                PhoneAppCategory.ALL,
                PhoneAppCategory.INTEGRATED,
                PhoneAppCategory.GAMES,
                PhoneAppCategory.OTHER,
            ),
            categories,
        )

        val integratedOnly = PhoneSearchEngine.filterByCategory(
            apps = apps,
            category = PhoneAppCategory.INTEGRATED,
            hiddenPackages = emptySet(),
            resolvedCategories = emptyMap(),
        )
        assertEquals(
            listOf("virtual.faserf.media", "de.faserf.virtual.hermes"),
            integratedOnly.map { it.packageName },
        )
    }

    @Test
    fun aiCategorizerRejectsIntegratedCategoryOverrides() {
        val raw = """{"com.example.a":"INTEGRATED","com.example.b":"MEDIA"}"""
        val parsed = PhoneAppAiCategorizer.parseAiCategoryResponse(raw, setOf("com.example.a", "com.example.b"))
        assertEquals(mapOf("com.example.b" to PhoneAppCategory.MEDIA), parsed)
    }
}
