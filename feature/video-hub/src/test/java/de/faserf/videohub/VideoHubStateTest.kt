package de.faserf.videohub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHubStateTest {
    private val tier1Backend = VideoHubBackendInfo(
        tierId = "SMARTTUBE",
        priorityRank = 1,
        packageName = "org.smarttube.stable",
        displayLabel = "Tier 1 Player",
        searchAuthority = "org.smarttube.stable.search",
        supportsFinishOnEnded = true,
        supportsChannelsRefresh = true,
        isTvVariant = true,
    )

    @Test
    fun activeItemsFollowSelectedSection() {
        val rec = VideoHubItem(id = "r1", videoId = "abc12345678", title = "Rec 1", sourceKind = VideoHubSection.RECOMMENDED)
        val sub = VideoHubItem(id = "s1", videoId = "def12345678", title = "Sub 1", sourceKind = VideoHubSection.SUBSCRIPTIONS)
        val hist = VideoHubItem(id = "h1", videoId = "ghi12345678", title = "Hist 1", sourceKind = VideoHubSection.HISTORY)
        val search = VideoHubItem(id = "q1", videoId = "jkl12345678", title = "Search 1", sourceKind = VideoHubSection.SEARCH)

        val base = VideoHubUiState(
            recommendedItems = listOf(rec),
            subscriptionItems = listOf(sub),
            historyItems = listOf(hist),
            searchResults = listOf(search),
        )

        assertEquals(listOf(rec), base.copy(activeFilter = VideoHubSection.RECOMMENDED).activeItems)
        assertEquals(listOf(sub), base.copy(activeFilter = VideoHubSection.SUBSCRIPTIONS).activeItems)
        assertEquals(listOf(hist), base.copy(activeFilter = VideoHubSection.HISTORY).activeItems)
        assertEquals(listOf(search), base.copy(activeFilter = VideoHubSection.SEARCH).activeItems)
    }

    @Test
    fun badgesAndSetupLabelsReflectActiveBackend() {
        val emptyState = VideoHubUiState()
        assertFalse(emptyState.hasInstalledBackend)
        assertEquals("No Video Backend", emptyState.activeTierBadge)
        assertEquals("Configure Video Backend", emptyState.setupButtonLabel)

        val activeState = emptyState.copy(activeBackend = tier1Backend)
        assertTrue(activeState.hasInstalledBackend)
        assertTrue(activeState.activeBackend!!.supportsInstantSearch)
        assertEquals("Tier 1 · Tier 1 Player", activeState.activeTierBadge)
        assertEquals("Open Tier 1 Player Setup & Sign-In", activeState.setupButtonLabel)
    }

    @Test
    fun durationAndNowPlayingProgressFormatCleanly() {
        assertEquals("1:05", VideoHubDesign.formatDuration(65_000L))
        assertEquals("1:01:05", VideoHubDesign.formatDuration(3_665_000L))
        assertEquals("", VideoHubDesign.formatDuration(0L))

        val liveItem = VideoHubItem(id = "l1", videoId = "vid12345678", title = "Stream", channelName = "News", isLive = true)
        assertEquals("LIVE", liveItem.formattedDuration)
        assertEquals("News · LIVE", liveItem.subtitle)

        val snapshot = VideoHubNowPlaying(title = "Demo", positionMs = 30_000L, durationMs = 120_000L, isPlaying = true)
        assertEquals(0.25f, snapshot.progressFraction, 0.001f)
        assertEquals(0f, snapshot.copy(durationMs = 0L).progressFraction, 0.001f)
    }

    @Test
    fun sectionFromIdDefaultsToRecommended() {
        assertEquals(VideoHubSection.SUBSCRIPTIONS, VideoHubSection.fromId("SUBSCRIPTIONS"))
        assertEquals(VideoHubSection.HISTORY, VideoHubSection.fromId("history"))
        assertEquals(VideoHubSection.WATCH_LATER, VideoHubSection.fromId("watch_later"))
        assertEquals(VideoHubSection.PLAYLISTS, VideoHubSection.fromId("playlists"))
        assertEquals(VideoHubSection.BOOKMARKS, VideoHubSection.fromId("bookmarks"))
        assertEquals(VideoHubSection.LIVE, VideoHubSection.fromId("live"))
        assertEquals(VideoHubSection.SEARCH, VideoHubSection.fromId("search"))
        assertEquals(VideoHubSection.RECOMMENDED, VideoHubSection.fromId("unknown"))
        assertEquals(VideoHubSection.RECOMMENDED, VideoHubSection.fromId(null))
    }

    @Test
    fun extendedSectionsResolveCorrectly() {
        val wl = VideoHubItem(id = "wl1", videoId = "wl1", title = "Watch Later", sourceKind = VideoHubSection.WATCH_LATER)
        val live = VideoHubItem(id = "lv1", videoId = "lv1", title = "Live Now", isLive = true, sourceKind = VideoHubSection.LIVE)
        val state = VideoHubUiState(watchLaterItems = listOf(wl), liveItems = listOf(live))

        assertEquals(listOf(wl), state.copy(activeFilter = VideoHubSection.WATCH_LATER).activeItems)
        assertEquals(listOf(live), state.copy(activeFilter = VideoHubSection.LIVE).activeItems)
        assertEquals(8, VideoHubSection.entries.size)
        assertEquals("1.5K", VideoHubDesign.formatCompactCount(1_500L))
        assertEquals("2.0M", VideoHubDesign.formatCompactCount(2_000_000L))
    }
}
