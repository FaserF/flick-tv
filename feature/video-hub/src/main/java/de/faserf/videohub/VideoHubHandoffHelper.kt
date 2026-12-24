package de.faserf.videohub

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost

/**
 * Shared Universal Handoff and Together Mode helpers for Video Hub screens & player overlay.
 */
object VideoHubHandoffHelper {
    fun buildPayload(
        item: VideoHubItem,
        positionMs: Long = 0L,
        sponsorBlock: Boolean = true,
        streamUrl: String = "",
    ): UniversalHandoffPayload {
        val vid = item.videoId.ifBlank { item.id }
        return UniversalHandoffPayload(
            kind = HandoffContentKind.VIDEO_YOUTUBE,
            title = item.title.ifBlank { "Video" },
            subtitle = item.channelName,
            artworkUrl = item.thumbnailUrl,
            streamUrl = streamUrl.ifBlank { item.watchUrl },
            contentType = "video/mp4",
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = item.durationMs.coerceAtLeast(0L),
            isPlaying = true,
            itemId = item.id,
            videoId = vid,
            sponsorBlock = sponsorBlock,
            provider = "youtube",
            virtualAppId = "video_hub",
        )
    }

    fun dispatchHandoff(
        item: VideoHubItem,
        positionMs: Long = 0L,
        sponsorBlock: Boolean = true,
        streamUrl: String = "",
    ): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance ?: return false
        val payload = buildPayload(item, positionMs, sponsorBlock, streamUrl)
        bridge.requestHandoff(payload, payload.title)
        return true
    }

    fun dispatchFromSnapshot(snapshot: VideoHubNowPlaying, sponsorBlock: Boolean = true): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance ?: return false
        val payload = UniversalHandoffPayload(
            kind = HandoffContentKind.VIDEO_YOUTUBE,
            title = snapshot.title.ifBlank { "Video" },
            subtitle = snapshot.channelName,
            artworkUrl = snapshot.artworkUrl,
            contentType = "video/mp4",
            positionMs = snapshot.positionMs.coerceAtLeast(0L),
            durationMs = snapshot.durationMs.coerceAtLeast(0L),
            isPlaying = snapshot.isPlaying,
            sponsorBlock = sponsorBlock,
            provider = "youtube",
            virtualAppId = "video_hub",
        )
        bridge.requestHandoff(payload, payload.title)
        return true
    }

    fun startTogether(item: VideoHubItem, positionMs: Long = 0L): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance ?: return false
        bridge.startTogetherRoom(
            mediaKind = "youtube",
            itemId = item.videoId.ifBlank { item.id },
            title = item.title.ifBlank { "Video" },
            positionMs = positionMs.coerceAtLeast(0L),
        )
        return true
    }
}
