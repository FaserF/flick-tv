// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import app.flick.tv.apps.AppEntry
import app.flick.tv.media.GlobalMediaProvider
import app.flick.tv.media.GlobalMediaSearchHit
import app.flick.tv.media.GlobalMediaSearchOrchestrator
import app.flick.tv.phone.PhoneSearchIndex
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUniversalSearchSubmitTest {

    private val githubApp = AppEntry("com.github.android", "GitHub", null)
    private val youtubeApp = AppEntry("com.google.android.youtube", "YouTube", null)
    private val pool = listOf(youtubeApp, githubApp)
    private val index = PhoneSearchIndex(pool)

    private fun ytVideoItem(title: String = "Top 10 Coding Tips") = UniversalSearchItem(
        id = "media:VIDEO:abc123",
        kind = SearchResultKind.MEDIA_ITEM,
        scope = SearchScope.MEDIA,
        title = title,
        subtitle = "YouTube",
        baseScore = 115.0,
    )

    @Test
    fun staleYoutubeTopHitIsIgnoredAndLaunchesMatchingGithubApp() {
        val staleState = UniversalSearchState(
            parsed = ParsedSearchQuery("youtube", "youtube", SearchScope.ALL, false, false),
            topHit = UniversalSearchItem(
                id = "app:0:com.google.android.youtube",
                kind = SearchResultKind.APP,
                scope = SearchScope.APPS,
                title = "YouTube",
                payload = youtubeApp,
            ),
        )
        val decision = resolveUniversalSearchSubmit(
            searchQuery = "GitHub",
            universalState = staleState,
            topApp = youtubeApp,
            searchPool = pool,
            searchIndex = index,
        )
        assertTrue(decision is SearchSubmitDecision.LaunchApp)
        assertEquals("com.github.android", (decision as SearchSubmitDecision.LaunchApp).app.packageName)
    }

    @Test
    fun staleYoutubeTopHitFallsBackToWebAiSearchWhenGithubNotInstalled() {
        val staleState = UniversalSearchState(
            parsed = ParsedSearchQuery("yt", "yt", SearchScope.ALL, false, false),
            topHit = ytVideoItem("YouTube Mix"),
        )
        val decision = resolveUniversalSearchSubmit(
            searchQuery = "GitHub",
            universalState = staleState,
            topApp = null,
            searchPool = listOf(youtubeApp),
        )
        assertEquals(SearchSubmitDecision.WebAiSearch("GitHub"), decision)
    }

    @Test
    fun nonExplicitNonMatchingYoutubeMediaItemDoesNotAutoLaunchOnEnter() {
        val state = UniversalSearchState(
            parsed = ParsedSearchQuery("GitHub", "GitHub", SearchScope.ALL, false, false),
            topHit = ytVideoItem("Funny Cats Compilation"),
        )
        assertFalse(isSafeTopHitForSubmit("GitHub", state, ytVideoItem("Funny Cats Compilation")))
        val decision = resolveUniversalSearchSubmit(
            searchQuery = "GitHub",
            universalState = state,
            topApp = null,
            searchPool = listOf(youtubeApp),
        )
        assertEquals(SearchSubmitDecision.WebAiSearch("GitHub"), decision)
    }

    @Test
    fun syntheticMusicOrYoutubeMusicNeverAutoLaunchesOnEnter() {
        val ytmItem = UniversalSearchItem(
            id = "music:ytm:weather",
            kind = SearchResultKind.MUSIC_TRACK,
            scope = SearchScope.MUSIC,
            title = "YouTube Music: \"weather\"",
            subtitle = "Direkt auf YT Music suchen",
            baseScore = 95.0,
        )
        val state = UniversalSearchState(
            parsed = ParsedSearchQuery("weather", "weather", SearchScope.ALL, false, false),
            topHit = ytmItem,
        )
        assertFalse(isSafeTopHitForSubmit("weather", state, ytmItem))
        val decision = resolveUniversalSearchSubmit("weather", state, topApp = null, searchPool = listOf(youtubeApp))
        assertEquals(SearchSubmitDecision.WebAiSearch("weather"), decision)
    }

    @Test
    fun explicitMediaCommandStillAllowsYoutubeTopHit() {
        val item = ytVideoItem("Funny Cats Compilation")
        val state = UniversalSearchState(
            parsed = ParsedSearchQuery("/vid GitHub", "GitHub", SearchScope.MEDIA, true, false),
            topHit = item,
        )
        assertTrue(isSafeTopHitForSubmit("/vid GitHub", state, item))
        val decision = resolveUniversalSearchSubmit("/vid GitHub", state, topApp = null)
        assertEquals(SearchSubmitDecision.RunTopHit(item), decision)
    }

    @Test
    fun globalMediaSearchRanksExactAppAboveVideoHit() {
        val hits = listOf(
            GlobalMediaSearchHit(id = "vid1", title = "GitHub", subtitle = "YouTube", provider = GlobalMediaProvider.VIDEO),
            GlobalMediaSearchHit(id = "com.github.android", title = "GitHub", subtitle = "App", provider = GlobalMediaProvider.APP, packageName = "com.github.android"),
        )
        val ranked = GlobalMediaSearchOrchestrator.rankAndMerge("GitHub", hits)
        assertEquals(GlobalMediaProvider.APP, ranked.first().provider)
        assertEquals("com.github.android", ranked.first().id)
    }
}
