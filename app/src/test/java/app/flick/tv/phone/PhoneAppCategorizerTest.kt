// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.pm.ApplicationInfo
import app.flick.tv.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAppCategorizerTest {
    private fun app(pkg: String, name: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED, system: Boolean = false) =
        AppEntry(packageName = pkg, name = name, artwork = null, category = category, system = system)

    @Test
    fun androidOfficialCategoriesMapWithoutKeywords() {
        assertEquals(PhoneAppCategory.GAMES, PhoneAppCategorizer.classify(app("x.a", "Alpha", ApplicationInfo.CATEGORY_GAME)))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategorizer.classify(app("x.b", "Beta", ApplicationInfo.CATEGORY_AUDIO)))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategorizer.classify(app("x.c", "Gamma", ApplicationInfo.CATEGORY_VIDEO)))
        assertEquals(PhoneAppCategory.PHOTO_VIDEO, PhoneAppCategorizer.classify(app("x.d", "Delta", ApplicationInfo.CATEGORY_IMAGE)))
        assertEquals(PhoneAppCategory.COMMUNICATION, PhoneAppCategorizer.classify(app("x.e", "Epsilon", ApplicationInfo.CATEGORY_SOCIAL)))
        assertEquals(PhoneAppCategory.NEWS, PhoneAppCategorizer.classify(app("x.f", "Zeta", ApplicationInfo.CATEGORY_NEWS)))
        assertEquals(PhoneAppCategory.NAVIGATION, PhoneAppCategorizer.classify(app("x.g", "Eta", ApplicationInfo.CATEGORY_MAPS)))
        assertEquals(PhoneAppCategory.PRODUCTIVITY, PhoneAppCategorizer.classify(app("x.h", "Theta", ApplicationInfo.CATEGORY_PRODUCTIVITY)))
        assertEquals(PhoneAppCategory.SYSTEM_TOOLS, PhoneAppCategorizer.classify(app("x.i", "Iota", ApplicationInfo.CATEGORY_ACCESSIBILITY)))
    }

    @Test
    fun capabilitySnapshotClassifiesUndefinedCategoryApps() {
        val caps = CapabilitySnapshot(
            browsers = setOf("org.cap.browser"),
            communication = setOf("org.cap.msg"),
            media = setOf("org.cap.music"),
            photoVideo = setOf("org.cap.camera"),
            productivity = setOf("org.cap.cal"),
            navigation = setOf("org.cap.maps"),
            smartHome = setOf("org.cap.controls"),
            systemTools = setOf("org.cap.files"),
        )
        assertEquals(PhoneAppCategory.BROWSERS_WEB, PhoneAppCategorizer.classify(app("org.cap.browser", "B"), caps))
        assertEquals(PhoneAppCategory.COMMUNICATION, PhoneAppCategorizer.classify(app("org.cap.msg", "M"), caps))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategorizer.classify(app("org.cap.music", "Mu"), caps))
        assertEquals(PhoneAppCategory.PHOTO_VIDEO, PhoneAppCategorizer.classify(app("org.cap.camera", "C"), caps))
        assertEquals(PhoneAppCategory.PRODUCTIVITY, PhoneAppCategorizer.classify(app("org.cap.cal", "Ca"), caps))
        assertEquals(PhoneAppCategory.NAVIGATION, PhoneAppCategorizer.classify(app("org.cap.maps", "Ma"), caps))
        assertEquals(PhoneAppCategory.SMART_HOME, PhoneAppCategorizer.classify(app("org.cap.controls", "H"), caps))
        assertEquals(PhoneAppCategory.SYSTEM_TOOLS, PhoneAppCategorizer.classify(app("org.cap.files", "F"), caps))
    }

    @Test
    fun unknownAppsAndBrandNamesFallBackHonestlyToOther() {
        val caps = CapabilitySnapshot()
        assertEquals(PhoneAppCategory.OTHER, PhoneAppCategorizer.classify(app("com.spotify.music", "Spotify"), caps))
        assertEquals(PhoneAppCategory.OTHER, PhoneAppCategorizer.classify(app("com.whatsapp", "WhatsApp"), caps))
        assertEquals(PhoneAppCategory.OTHER, PhoneAppCategorizer.classify(app("com.example.mystery", "Mystery", system = true), caps))
    }

    @Test
    fun availableCategoriesOmitsEmptyOrdersByCountDescWithAllFirstAndOtherLast() {
        val apps = listOf(
            app("p1", "1", ApplicationInfo.CATEGORY_GAME),
            app("p2", "2", ApplicationInfo.CATEGORY_GAME),
            app("p3", "3", ApplicationInfo.CATEGORY_GAME),
            app("p4", "4", ApplicationInfo.CATEGORY_AUDIO),
            app("p5", "5", ApplicationInfo.CATEGORY_AUDIO),
            app("p6", "6", ApplicationInfo.CATEGORY_UNDEFINED),
            app("p7", "7", ApplicationInfo.CATEGORY_UNDEFINED),
            app("p8", "8", ApplicationInfo.CATEGORY_UNDEFINED),
            app("p9", "9", ApplicationInfo.CATEGORY_UNDEFINED),
        )
        val resolved = PhoneAppCategorizer.resolveAll(apps, CapabilitySnapshot())
        assertEquals(
            listOf(PhoneAppCategory.ALL, PhoneAppCategory.GAMES, PhoneAppCategory.MEDIA, PhoneAppCategory.OTHER),
            PhoneAppCategorizer.availableCategories(apps, resolved),
        )
    }

    @Test
    fun availableCategoriesReturnsEmptyWhenFewerThanTwoRealGroupsExist() {
        val singleGroup = listOf(
            app("p1", "One", ApplicationInfo.CATEGORY_GAME),
            app("p2", "Two", ApplicationInfo.CATEGORY_GAME),
        )
        val resolved = PhoneAppCategorizer.resolveAll(singleGroup, CapabilitySnapshot())
        assertTrue(PhoneAppCategorizer.availableCategories(singleGroup, resolved).isEmpty())
    }

    @Test
    fun parseAiCategoryResponseStripsThinkTagsFencesAndRejectsInvalidEntries() {
        val allowed = setOf("com.a.one", "com.b.two", "com.c.three")
        val raw = """
            {
              "choices": [{
                "message": {
                  "content": "<think>reasoning here</think>\n```json\n{\"com.a.one\":\"SMART_HOME\",\"com.b.two\":\"FAKE_CATEGORY\",\"com.c.three\":\"ALL\",\"com.unknown.pkg\":\"MEDIA\"}\n```"
                }
              }]
            }
        """.trimIndent()
        val parsed = PhoneAppAiCategorizer.parseAiCategoryResponse(raw, allowed)
        assertEquals(mapOf("com.a.one" to PhoneAppCategory.SMART_HOME), parsed)
    }

    @Test
    fun parseAiCategoryResponseHandlesMalformedInputWithoutThrowing() {
        assertTrue(PhoneAppAiCategorizer.parseAiCategoryResponse("not json at all", setOf("com.a")).isEmpty())
        assertTrue(PhoneAppAiCategorizer.parseAiCategoryResponse("{}", emptySet()).isEmpty())
    }

    @Test
    fun aiCacheInvalidatesEntriesWhenVersionCodeChanges() {
        val cache = mapOf(
            "com.keep" to CachedAppCategory(PhoneAppCategory.NAVIGATION, versionCode = 10L),
            "com.stale" to CachedAppCategory(PhoneAppCategory.GAMES, versionCode = 10L),
            "com.missing" to CachedAppCategory(PhoneAppCategory.MEDIA, versionCode = 5L),
        )
        val valid = PhoneAppAiCategorizer.filterValidOverrides(
            cache = cache,
            currentVersions = mapOf("com.keep" to 10L, "com.stale" to 11L),
        )
        assertEquals(mapOf("com.keep" to PhoneAppCategory.NAVIGATION), valid)
    }

    @Test
    fun aiCacheJsonRoundTripPreservesCategoryAndVersionCode() {
        val input = mapOf(
            "com.one" to CachedAppCategory(PhoneAppCategory.BROWSERS_WEB, 42L),
            "com.two" to CachedAppCategory(PhoneAppCategory.SMART_HOME, 7L),
        )
        val decoded = PhoneAppAiCategorizer.readCacheJson(PhoneAppAiCategorizer.encodeCacheJson(input))
        assertEquals(input, decoded)
    }

    @Test
    fun drawerAlphabetIndexAccountsForHeadersSuggestionsAndChips() {
        val apps = listOf(app("a1", "Alpha"), app("a2", "Avocado"), app("b1", "Beta"))
        val sections = groupAppsByLetter(apps)
        val idx = buildDrawerAlphabetIndex(
            apps = apps,
            sections = sections,
            showSuggestions = true,
            showCategoryChips = true,
            showAlphabetHeaders = true,
        )
        assertEquals(2, idx['A']) // 0=suggestions, 1=chips, 2=header A, 3=Alpha, 4=Avocado, 5=header B
        assertEquals(5, idx['B'])
    }
}
