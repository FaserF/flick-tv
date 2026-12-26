// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.cinemaproto.api.MediaChapter
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSegment
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.api.RemoteSubtitleResult
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.continuity.EpisodeContinuityInfo
import de.faserf.cinemaproto.settings.DeepLinkPlayMode
import de.faserf.cinemaproto.settings.FaserfDeepLink
import de.faserf.cinemaproto.settings.FaserfDeepLinks
import de.faserf.cinemaproto.settings.ShaderPreset

/** Decoded Emby BIF thumbnail bytes for a scrub preview position. */
data class BifPreviewFrame(
    val timestampMs: Long,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BifPreviewFrame) return false
        return timestampMs == other.timestampMs && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = 31 * timestampMs.hashCode() + bytes.contentHashCode()
}

/** Aspect / zoom mode exposed in Cinema OSD and touch gesture overlays. */
enum class CinemaZoomPreset(val label: String, val layoutMode: VideoLayout.Mode) {
    FIT("Fit", VideoLayout.Mode.FIT),
    FILL("Fill", VideoLayout.Mode.FILL),
    STRETCH("Stretch", VideoLayout.Mode.STRETCH),
    ORIGINAL("Original", VideoLayout.Mode.ORIGINAL),
}

/** Active interactive skip prompt (Intro / Credits / Recap). */
data class SkipPromptState(
    val segment: MediaSegment,
    val autoSkipRemainingSeconds: Int? = null,
) {
    val label: String
        get() = when (segment.type) {
            MediaSegmentType.INTRO -> "Skip Intro"
            MediaSegmentType.OUTRO -> "Skip Credits"
            MediaSegmentType.RECAP -> "Skip Recap"
            MediaSegmentType.PREVIEW -> "Skip Preview"
            MediaSegmentType.COMMERCIAL -> "Skip Ad"
            MediaSegmentType.UNKNOWN -> "Skip"
        }
}

/** Next-episode prompt state displayed near the end of an episode (or finale info when none follows). */
data class NextEpisodePrompt(
    val episode: MediaItem? = null,
    val countdownSeconds: Int = 0,
    val continuity: EpisodeContinuityInfo? = null,
)

/** Live UI snapshot rendered by [TvPlayerOsdOverlay] and [PhonePlayerGestureOverlay]. */
data class CinemaPlayerUiState(
    val title: String = "",
    val subtitle: String = "",
    val isLive: Boolean = false,
    val isLoading: Boolean = true,
    val isPaused: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Double = 1.0,
    val zoomPercent: Int = 100,
    val zoomPreset: CinemaZoomPreset = CinemaZoomPreset.FIT,
    val audioOffsetMs: Int = 0,
    val subtitleOffsetMs: Int = 0,
    val secondarySubtitleId: Long? = null,
    val deinterlaceEnabled: Boolean = false,
    val statsVisible: Boolean = false,
    val playbackStats: CinemaPlaybackStats = CinemaPlaybackStats(),
    val activeQualityId: String = "direct",
    val syncScope: SyncOffsetScope = SyncOffsetScope.ITEM,
    val sleepAtEndOfMedia: Boolean = false,
    val screenLocked: Boolean = false,
    val sleepTimerRemainingMin: Int? = null,
    val activeShader: ShaderPreset = ShaderPreset.NONE,
    val ambientGlowEnabled: Boolean = false,
    val tracks: List<TrackInfo> = emptyList(),
    val chapters: List<MediaChapter> = emptyList(),
    val segments: List<MediaSegment> = emptyList(),
    val activeSkip: SkipPromptState? = null,
    val episodeContinuity: EpisodeContinuityInfo? = null,
    val nextEpisodePrompt: NextEpisodePrompt? = null,
    val trickplayUrl: String? = null,
    val trickplayCrop: TrickplayTileCrop? = null,
    val bifFrame: BifPreviewFrame? = null,
    val trickplayAuthHeaders: Map<String, String> = emptyMap(),
    val scrubPreviewMs: Long? = null,
    val fileInfoSummary: String = "",
    val activeEngineLabel: String = "MPV",
    val doubleTapSeekEnabled: Boolean = true,
    val touchGesturesEnabled: Boolean = true,
    val remoteSubtitles: List<RemoteSubtitleResult> = emptyList(),
    val isSearchingSubtitles: Boolean = false,
    val isOsdVisible: Boolean = true,
    val isDisplaySwitching: Boolean = false,
    val isInPip: Boolean = false,
    val error: String? = null,
    val serverId: String? = null,
    val itemId: String? = null,
    val tmdbId: String? = null,
    val imdbId: String? = null,
    val mediaType: String = "movie",
    val liveChannelLabel: String? = null,
) {
    val audioTracks: List<TrackInfo> get() = tracks.filter { it.type == "audio" }
    val subtitleTracks: List<TrackInfo> get() = tracks.filter { it.type == "sub" }

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/** Typed launch request decoded from explicit Intent extras or `faserf-app://cinema/play|live` deep links. */
data class CinemaPlayerLaunchRequest(
    val serverId: String? = null,
    val profile: String? = null,
    val itemId: String? = null,
    val mediaSourceId: String? = null,
    val channelId: String? = null,
    val channelNumber: String? = null,
    val localFilePath: String? = null,
    val title: String? = null,
    val startMs: Long = 0L,
    val isLive: Boolean = false,
    val playMode: DeepLinkPlayMode = DeepLinkPlayMode.DEFAULT,
    val tmdbId: String? = null,
    val tvdbId: String? = null,
    val imdbId: String? = null,
    val serverSnapshotJson: String? = null,
    val settingsSnapshotJson: String? = null,
    val forceExternal: Boolean = false,
)

/** Pure deep-link dispatcher testable on JVM without Android framework classes. */
object CinemaDeepLinkDispatcher {
    fun parseUri(rawUri: String?): CinemaPlayerLaunchRequest? {
        val link = FaserfDeepLinks.parse(rawUri) ?: return null
        return when (link) {
            is FaserfDeepLink.CinemaPlay -> CinemaPlayerLaunchRequest(
                serverId = link.serverId,
                profile = link.profile,
                itemId = link.itemId,
                startMs = link.startMs ?: 0L,
                isLive = false,
                playMode = link.mode,
                tmdbId = link.tmdbId,
                tvdbId = link.tvdbId,
                imdbId = link.imdbId,
            )
            is FaserfDeepLink.CinemaLive -> CinemaPlayerLaunchRequest(
                serverId = link.serverId,
                profile = link.profile,
                channelId = link.channelId,
                channelNumber = link.channelNumber,
                isLive = true,
            )
            else -> null
        }
    }

    fun buildSharePlayUri(serverId: String?, itemId: String, startMs: Long = 0L): String =
        FaserfDeepLinks.build(
            FaserfDeepLink.CinemaPlay(
                itemId = itemId,
                serverId = serverId,
                startMs = startMs.takeIf { it > 0L },
            ),
        )
}

/** Builds Intents targeting [CinemaPlayerActivity] in the isolated `:player` process. */
object CinemaPlayerIntentBuilder {
    const val EXTRA_SERVER_ID = "extra_server_id"
    const val EXTRA_ITEM_ID = "extra_item_id"
    const val EXTRA_MEDIA_SOURCE_ID = "extra_media_source_id"
    const val EXTRA_CHANNEL_ID = "extra_channel_id"
    const val EXTRA_LOCAL_PATH = "extra_local_path"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_START_MS = "extra_start_ms"
    const val EXTRA_IS_LIVE = "extra_is_live"
    const val EXTRA_SERVER_JSON = "extra_server_json"
    const val EXTRA_SETTINGS_JSON = "extra_settings_json"
    const val EXTRA_FORCE_EXTERNAL = "extra_force_external"

    fun playItem(
        context: Context,
        serverId: String,
        itemId: String,
        title: String? = null,
        mediaSourceId: String? = null,
        startMs: Long = 0L,
        serverSnapshotJson: String? = null,
        settingsSnapshotJson: String? = null,
        forceExternal: Boolean = false,
    ): Intent = Intent(context, CinemaPlayerActivity::class.java).apply {
        putExtra(EXTRA_SERVER_ID, serverId)
        putExtra(EXTRA_ITEM_ID, itemId)
        putExtra(EXTRA_MEDIA_SOURCE_ID, mediaSourceId)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_START_MS, startMs.coerceAtLeast(0L))
        putExtra(EXTRA_IS_LIVE, false)
        serverSnapshotJson?.let { putExtra(EXTRA_SERVER_JSON, it) }
        settingsSnapshotJson?.let { putExtra(EXTRA_SETTINGS_JSON, it) }
        putExtra(EXTRA_FORCE_EXTERNAL, forceExternal)
    }

    fun playLiveChannel(
        context: Context,
        serverId: String,
        channelId: String,
        title: String? = null,
        serverSnapshotJson: String? = null,
        settingsSnapshotJson: String? = null,
    ): Intent = Intent(context, CinemaPlayerActivity::class.java).apply {
        putExtra(EXTRA_SERVER_ID, serverId)
        putExtra(EXTRA_CHANNEL_ID, channelId)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_IS_LIVE, true)
        serverSnapshotJson?.let { putExtra(EXTRA_SERVER_JSON, it) }
        settingsSnapshotJson?.let { putExtra(EXTRA_SETTINGS_JSON, it) }
    }

    fun playOfflineFile(
        context: Context,
        localPath: String,
        title: String,
        serverId: String? = null,
        itemId: String? = null,
        startMs: Long = 0L,
    ): Intent = Intent(context, CinemaPlayerActivity::class.java).apply {
        putExtra(EXTRA_LOCAL_PATH, localPath)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_SERVER_ID, serverId)
        putExtra(EXTRA_ITEM_ID, itemId)
        putExtra(EXTRA_START_MS, startMs.coerceAtLeast(0L))
    }

    fun fromIntent(intent: Intent?): CinemaPlayerLaunchRequest? {
        if (intent == null) return null
        intent.dataString?.let { raw ->
            CinemaDeepLinkDispatcher.parseUri(raw)?.let { return it }
        }
        val itemId = intent.getStringExtra(EXTRA_ITEM_ID)
        val channelId = intent.getStringExtra(EXTRA_CHANNEL_ID)
        val localPath = intent.getStringExtra(EXTRA_LOCAL_PATH)
        if (itemId.isNullOrBlank() && channelId.isNullOrBlank() && localPath.isNullOrBlank()) return null
        return CinemaPlayerLaunchRequest(
            serverId = intent.getStringExtra(EXTRA_SERVER_ID),
            itemId = itemId,
            mediaSourceId = intent.getStringExtra(EXTRA_MEDIA_SOURCE_ID),
            channelId = channelId,
            localFilePath = localPath,
            title = intent.getStringExtra(EXTRA_TITLE),
            startMs = intent.getLongExtra(EXTRA_START_MS, 0L),
            isLive = intent.getBooleanExtra(EXTRA_IS_LIVE, false),
            serverSnapshotJson = intent.getStringExtra(EXTRA_SERVER_JSON),
            settingsSnapshotJson = intent.getStringExtra(EXTRA_SETTINGS_JSON),
            forceExternal = intent.getBooleanExtra(EXTRA_FORCE_EXTERNAL, false),
        )
    }

    fun buildTrickplayCrop(
        baseUrl: String?,
        manifest: TrickplayManifest?,
        positionMs: Long,
        apiKey: String? = null,
    ): TrickplayTileCrop? {
        if (baseUrl.isNullOrBlank() || manifest == null) return null
        return TrickplayTileCrop.compute(baseUrl, manifest, positionMs, apiKey)
    }

    fun buildTrickplayUrl(baseUrl: String?, manifest: TrickplayManifest?, positionMs: Long): String? {
        if (baseUrl.isNullOrBlank() || manifest == null) return null
        return manifest.tileUrl(baseUrl, manifest.tileIndexForPositionMs(positionMs))
    }

    fun openExternalPlayer(url: String, title: String, packageName: String? = null): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), "video/*")
            putExtra("title", title)
            if (!packageName.isNullOrBlank()) setPackage(packageName)
        }
}
