package app.flick.tv.home

import app.flick.tv.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AllAppsFocusTest {
    @Test fun reorderedAppsRetainTheirFocusedPackage() {
        assertEquals("b", drawerFocusTarget(listOf("b", "c", "a"), "b", 1))
    }

    @Test fun removingTheFocusedAppChoosesItsNextNeighbour() {
        assertEquals("c", drawerFocusTarget(listOf("a", "c", "d"), "b", 1))
    }

    @Test fun removingTheLastAppChoosesThePreviousNeighbour() {
        assertEquals("b", drawerFocusTarget(listOf("a", "b"), "c", 2))
    }

    @Test fun emptyCatalogueHasNoFocusTarget() {
        assertNull(drawerFocusTarget(emptyList(), "a", 0))
    }

    @Test fun firstOpeningStartsAtTheFirstApp() {
        assertEquals("a", drawerFocusTarget(listOf("a", "b"), null, 0))
    }

    @Test fun aSingleAppAndAnInvalidIndexRemainSafe() {
        assertEquals("a", drawerFocusTarget(listOf("a"), "removed", 20))
        assertEquals("a", drawerFocusTarget(listOf("a", "b"), null, -1))
    }

    @Test fun resolveFocusedDrawerAppMatchesPackageOrReturnsNull() {
        val apps = listOf(
            AppEntry(packageName = "com.example.a", name = "A", artwork = null),
            AppEntry(packageName = "com.example.b", name = "B", artwork = null, artworkIsBanner = true),
        )
        assertEquals("B", resolveFocusedDrawerApp(apps, "com.example.b")?.name)
        assertNull(resolveFocusedDrawerApp(apps, "com.example.missing"))
        assertNull(resolveFocusedDrawerApp(apps, null))
        assertNull(resolveFocusedDrawerApp(emptyList(), "com.example.a"))
    }

    @Test fun backdropAlphaReflectsArtworkType() {
        assertEquals(0f, allAppsBackdropAlpha(hasArtwork = false, isBanner = true), 0.001f)
        assertEquals(0.28f, allAppsBackdropAlpha(hasArtwork = true, isBanner = true), 0.001f)
        assertEquals(0.20f, allAppsBackdropAlpha(hasArtwork = true, isBanner = false), 0.001f)
    }

    @Test fun categorizeTvAllAppsGroupsFavoritesMediaVirtualAndSystem() {
        val apps = listOf(
            AppEntry(packageName = "com.netflix.ninja", name = "Netflix", artwork = null),
            AppEntry(packageName = "de.faserf.virtual.hermes", name = "Hermes", artwork = null),
            AppEntry(packageName = "com.android.settings", name = "Settings", artwork = null),
            AppEntry(packageName = "com.example.game", name = "Racing", artwork = null, category = android.content.pm.ApplicationInfo.CATEGORY_GAME),
        )
        val sections = categorizeTvAllApps(apps, pinnedPackages = setOf("com.netflix.ninja"))
        assertEquals(listOf("favorites", "media", "integrated", "games", "system"), sections.map { it.id })
        assertEquals(listOf("com.netflix.ninja"), sections.first { it.id == "favorites" }.apps.map { it.packageName })
        assertEquals(listOf("de.faserf.virtual.hermes"), sections.first { it.id == "integrated" }.apps.map { it.packageName })
    }

    @Test fun categorizedInitialFocusTargetsFirstSectionInsteadOfAlphabeticalHead() {
        val sections = listOf(
            TvAppCategorySection("favorites", "Favorites", listOf(AppEntry("com.netflix.ninja", "Netflix", null))),
            TvAppCategorySection("system", "System", listOf(AppEntry("com.android.settings", "Settings", null))),
        )
        assertEquals("com.netflix.ninja", categorizedDrawerInitialFocusTarget(sections, "com.android.settings"))
        assertEquals("com.netflix.ninja", categorizedDrawerInitialFocusTarget(sections, null))
        assertNull(categorizedDrawerInitialFocusTarget(emptyList(), "com.netflix.ninja"))
    }
}
