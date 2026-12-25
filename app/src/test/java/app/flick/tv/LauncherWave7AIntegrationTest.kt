// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import app.flick.tv.home.UnifiedContinueMerger
import app.flick.tv.media.GlobalMediaProvider
import app.flick.tv.media.GlobalMediaSearchHit
import app.flick.tv.media.GlobalMediaSearchOrchestrator
import app.flick.tv.media.UnifiedMediaTab
import app.flick.tv.media.rankCrossProviderForYou
import de.faserf.cinema.state.UnifiedContinueEntry
import de.faserf.hamqtt.HaMqttMediaTelemetryHelper
import de.faserf.hermesjarvis.HermesCommandRouter
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.streaming.StreamingContentType
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingTitle
import de.faserf.videohub.VideoHubItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherWave7AIntegrationTest {

    @Test
    fun ecosystemDeepLinkRouterParsesHttpPayloads() {
        val ytShort = EcosystemDeepLinkRouter.parseHttpDeepLink("https://youtu.be/dQw4w9WgXcQ?t=42")
        assertNotNull(ytShort)
        assertEquals("video", ytShort!!.target)
        assertEquals("dQw4w9WgXcQ", ytShort.videoId)

        val ytWatch = EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.youtube.com/watch?v=abc123XYZ")
        assertNotNull(ytWatch)
        assertEquals("video", ytWatch!!.target)
        assertEquals("abc123XYZ", ytWatch.videoId)

        val spotify = EcosystemDeepLinkRouter.parseHttpDeepLink("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=test")
        assertNotNull(spotify)
        assertEquals("music", spotify!!.target)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", spotify.trackId)

        val tmdb = EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.themoviedb.org/movie/603-the-matrix")
        assertNotNull(tmdb)
        assertEquals("cinema", tmdb!!.target)
        assertEquals("603", tmdb.movieId)
    }

    @Test
    fun unifiedMediaTabMapsAllFiveTabsAndAliases() {
        assertEquals(5, UnifiedMediaTab.entries.size)
        assertEquals(UnifiedMediaTab.FOR_YOU, UnifiedMediaTab.fromRaw(null))
        assertEquals(UnifiedMediaTab.FOR_YOU, UnifiedMediaTab.fromRaw("discover"))
        assertEquals(UnifiedMediaTab.CINEMA, UnifiedMediaTab.fromRaw("cinema"))
        assertEquals(UnifiedMediaTab.VIDEO, UnifiedMediaTab.fromRaw("videos"))
        assertEquals(UnifiedMediaTab.STREAMING, UnifiedMediaTab.fromRaw("streaming-hub"))
        assertEquals(UnifiedMediaTab.LIVE_OFFLINE, UnifiedMediaTab.fromRaw("downloads"))
    }

    @Test
    fun globalMediaSearchOrchestratorRanksAndDeduplicates() {
        val hits = listOf(
            GlobalMediaSearchHit("s1", "Dune Trailer", "YouTube", GlobalMediaProvider.VIDEO),
            GlobalMediaSearchHit("c1", "Dune", "Movie · 2021", GlobalMediaProvider.CINEMA),
            GlobalMediaSearchHit("c1", "Dune", "Movie · 2021", GlobalMediaProvider.CINEMA),
            GlobalMediaSearchHit("m1", "Dune Theme", "Hans Zimmer", GlobalMediaProvider.MUSIC),
            GlobalMediaSearchHit("st1", "Dune: Part Two", "Netflix", GlobalMediaProvider.STREAMING),
        )
        val ranked = GlobalMediaSearchOrchestrator.rankAndMerge("dune", hits)
        assertEquals(4, ranked.size)
        assertEquals(GlobalMediaProvider.CINEMA, ranked.first().provider)
        assertEquals("Dune", ranked.first().title)
    }

    @Test
    fun crossProviderForYouAndUnifiedContinueMergeProperly() {
        val cw = listOf(
            UnifiedContinueEntry("id1", "srv1", "Severance", "S2E1", "Episode", 600_000L, 3_000_000L, 0.2f, "https://img/sev.jpg"),
        )
        val vids = listOf(
            VideoHubItem(id = "v1", videoId = "yt1", title = "Kotlin 2.3 Deep Dive", channelName = "Tech"),
        )
        val tracks = listOf(
            PlaybackTrack("t1", "https://audio/1.mp3", "Midnight City", "M83", "Hurry Up", "https://img/m83.jpg", 240_000L, "spotify"),
        )
        val streams = listOf(
            StreamingTitle(id = "st1", title = "Andor", service = StreamingService.DISNEY_PLUS, contentType = StreamingContentType.SERIES, rating = 8.4),
        )

        val tvMerged = UnifiedContinueMerger.mergeForTv(cw, vids, tracks, emptyList(), "de.fabiseitz.launcher")
        assertEquals(3, tvMerged.size)
        assertTrue(tvMerged.any { it.intentUri.contains("cinema/play?id=id1") })
        assertTrue(tvMerged.any { it.intentUri.contains("video/play?videoId=yt1") })
        assertTrue(tvMerged.any { it.intentUri.contains("music?trackId=t1") })

        val forYou = rankCrossProviderForYou(cw, vids, streams)
        assertEquals(3, forYou.size)
        assertEquals("Severance", forYou.first().title)
    }

    @Test
    fun hermesCommandRouterSupportsCastSkipQueueRoutineAndMediaSearch() {
        val cast = HermesCommandRouter.routeLocalCommand("Play Dune on Living Room TV", emptyList(), emptyList(), false)
        assertNotNull(cast)
        assertEquals("cast_handoff", cast!!.actions.first().type)
        assertEquals("Dune|Living Room TV", cast.actions.first().target)

        val skipIntro = HermesCommandRouter.routeLocalCommand("skip intro", emptyList(), emptyList(), false)
        assertNotNull(skipIntro)
        assertEquals("media_skip_intro", skipIntro!!.actions.first().type)

        val skipSponsor = HermesCommandRouter.routeLocalCommand("skip sponsor", emptyList(), emptyList(), false)
        assertNotNull(skipSponsor)
        assertEquals("media_skip_sponsor", skipSponsor!!.actions.first().type)

        val queue = HermesCommandRouter.routeLocalCommand("play Synthwave next", emptyList(), emptyList(), false)
        assertNotNull(queue)
        assertEquals("media_queue_query", queue!!.actions.first().type)
        assertEquals("Synthwave", queue.actions.first().target)

        val routine = HermesCommandRouter.routeLocalCommand("Create routine dim lights at sunset", emptyList(), emptyList(), false)
        assertNotNull(routine)
        assertEquals("create_routine", routine!!.actions.first().type)
        assertEquals("dim lights at sunset", routine.actions.first().target)

        val ytSearch = HermesCommandRouter.routeLocalCommand("youtube android tv launcher", emptyList(), emptyList(), false)
        assertNotNull(ytSearch)
        assertEquals("search_video", ytSearch!!.actions.first().type)

        val cinemaSearch = HermesCommandRouter.routeLocalCommand("cinema blade runner", emptyList(), emptyList(), false)
        assertNotNull(cinemaSearch)
        assertEquals("search_cinema", cinemaSearch!!.actions.first().type)
    }

    @Test
    fun haTelemetryMediaSourceMapsCorrectly() {
        assertEquals("spotify", HaMqttMediaTelemetryHelper.resolveMediaSource("com.spotify.tv.android", ""))
        assertEquals("cinema", HaMqttMediaTelemetryHelper.resolveMediaSource("org.jellyfin.androidtv", ""))
        assertEquals("video", HaMqttMediaTelemetryHelper.resolveMediaSource("com.teamsmarttube.videomanager.tv", ""))
        assertEquals("music", HaMqttMediaTelemetryHelper.resolveMediaSource("com.google.android.youtube.tvmusic", ""))
        assertEquals("idle", HaMqttMediaTelemetryHelper.resolveMediaSource("", ""))
    }
}
