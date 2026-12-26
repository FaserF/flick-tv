// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SmartFeedCard
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem

/**
 * Publishes Smart Home Launcher's native Android TV Preview Channels whenever any source list changes.
 */
@Composable
internal fun SyncLauncherPreviewChannels(
    context: Context,
    smartFeed: List<SmartFeedCard>,
    continueItems: List<ContinueItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    jellyfinClientPkg: String,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    recentMusicTracks: List<PlaybackTrack>,
) {
    LaunchedEffect(jellyfinRecs.map { it.id }, jellyfinClientPkg) {
        if (jellyfinRecs.isNotEmpty()) LauncherChannelPublisher.syncJellyfinRecommendations(context, jellyfinRecs, jellyfinClientPkg)
    }
    LaunchedEffect(smartFeed.map { "${it.id}:${it.title}" }) {
        if (smartFeed.isNotEmpty()) LauncherChannelPublisher.sync(context, smartFeed)
    }
    LaunchedEffect(continueItems.map { "${it.id}:${it.progress}" }) {
        if (continueItems.isNotEmpty()) LauncherChannelPublisher.syncContinueWatching(context, continueItems)
    }
    LaunchedEffect(seerrTrending.map { "${it.mediaType}:${it.id}" }) {
        if (seerrTrending.isNotEmpty()) LauncherChannelPublisher.syncSeerrTrending(context, seerrTrending)
    }
    LaunchedEffect(videoSubscriptions.map { it.id }) {
        if (videoSubscriptions.isNotEmpty()) {
            LauncherChannelPublisher.syncVideoFeed(context, LauncherChannelPublisher.ID_VIDEO_SUBS, "Subscriptions · Video", videoSubscriptions)
        }
    }
    LaunchedEffect(videoRecommended.map { it.id }) {
        if (videoRecommended.isNotEmpty()) {
            LauncherChannelPublisher.syncVideoFeed(context, LauncherChannelPublisher.ID_VIDEO_RECS, "Recommended · Video", videoRecommended)
        }
    }
    LaunchedEffect(recentMusicTracks.map { "${it.source}:${it.id}" }) {
        if (recentMusicTracks.isNotEmpty()) LauncherChannelPublisher.syncMusic(context, recentMusicTracks)
    }
}
