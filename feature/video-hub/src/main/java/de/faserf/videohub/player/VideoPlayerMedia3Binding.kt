// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import okhttp3.OkHttpClient
import java.io.File

/**
 * Media3 source/track-selector construction and TV D-Pad / drag gesture binding helpers
 * extracted from [NativeVideoPlayerScreen] to keep each file concise and well under 450 lines.
 */
@OptIn(UnstableApi::class)
internal object VideoPlayerMedia3Binding {

    fun applyTrackSelectorParameters(
        trackSelector: DefaultTrackSelector,
        settings: VideoSettingsConfig,
        selectedAudioTrack: VideoAudioTrack?,
        selectedCaption: VideoCaptionTrack?,
    ) {
        val maxH = settings.maxResolution.filter(Char::isDigit).toIntOrNull()
            ?: if (settings.force4k) 2160 else Int.MAX_VALUE
        val pb = trackSelector.buildUponParameters().setMaxVideoSize(Int.MAX_VALUE, maxH)
        when (settings.preferredCodec.lowercase()) {
            "av01" -> "video/av01"
            "vp9" -> "video/x-vnd.on2.vp9"
            "h264" -> "video/avc"
            else -> null
        }?.let(pb::setPreferredVideoMimeType)
        selectedAudioTrack?.languageCode?.takeIf { it.isNotBlank() }?.let(pb::setPreferredAudioLanguage)
        if (selectedCaption != null) {
            pb.setPreferredTextLanguage(selectedCaption.languageCode).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        } else {
            pb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        }
        trackSelector.parameters = pb.build()
    }

    fun buildMediaSource(
        context: Context,
        bundle: VideoPlaybackBundle,
        sourcePlan: VideoSourcePlan,
        mpdCacheFile: File?,
        selectedCaption: VideoCaptionTrack?,
        translateToLang: String,
    ): MediaSource? {
        val httpDs = OkHttpDataSource.Factory(OkHttpClient())
        val dsFactory = DefaultDataSource.Factory(context, httpDs)
        val subConfigs = bundle.captions.mapNotNull { cap ->
            val normUrl = VideoStreamSelector.normalizeCaptionUrl(cap, translateToLang)
            if (normUrl.isBlank()) {
                null
            } else {
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(normUrl))
                    .setMimeType(VideoStreamSelector.resolveCaptionMimeType(cap))
                    .setLanguage(cap.languageCode)
                    .setLabel(cap.name)
                    .setSelectionFlags(if (selectedCaption?.languageCode == cap.languageCode) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            }
        }
        return when (sourcePlan) {
            is VideoSourcePlan.SyntheticDash -> {
                val uri = mpdCacheFile?.let { Uri.fromFile(it) } ?: Uri.parse(bundle.hlsManifestUrl)
                val item = MediaItem.Builder().setUri(uri).setMimeType(MimeTypes.APPLICATION_MPD).setSubtitleConfigurations(subConfigs).build()
                if (mpdCacheFile != null) DashMediaSource.Factory(dsFactory).createMediaSource(item)
                else HlsMediaSource.Factory(httpDs).createMediaSource(item)
            }
            is VideoSourcePlan.MergingAdaptive -> MergingMediaSource(
                ProgressiveMediaSource.Factory(httpDs).createMediaSource(MediaItem.Builder().setUri(sourcePlan.video.url).setSubtitleConfigurations(subConfigs).build()),
                ProgressiveMediaSource.Factory(httpDs).createMediaSource(MediaItem.fromUri(sourcePlan.audio.url)),
            )
            is VideoSourcePlan.Hls -> HlsMediaSource.Factory(httpDs).createMediaSource(
                MediaItem.Builder().setUri(sourcePlan.manifestUrl).setSubtitleConfigurations(subConfigs).build(),
            )
            is VideoSourcePlan.Progressive -> DefaultMediaSourceFactory(dsFactory).createMediaSource(
                MediaItem.Builder().setUri(sourcePlan.url).setSubtitleConfigurations(subConfigs).build(),
            )
            VideoSourcePlan.None -> null
        }
    }

    fun applyDragDelta(
        axis: PlayerDragGestureAxis,
        dx: Float,
        dy: Float,
        context: Context,
        activity: Activity?,
        audioManager: AudioManager?,
        currentPositionMs: Long,
        onSeekToMs: (Long) -> Unit,
        onHudText: (String) -> Unit,
    ) {
        when (axis) {
            PlayerDragGestureAxis.HORIZONTAL_SEEK -> {
                val next = (currentPositionMs + (dx * 120f).toLong()).coerceAtLeast(0L)
                onSeekToMs(next)
                onHudText(context.getString(R.string.video_gesture_seek, VideoHubDesign.formatDuration(next)))
            }
            PlayerDragGestureAxis.LEFT_BRIGHTNESS -> {
                val win = activity?.window ?: return
                val lp = win.attributes
                val next = ((if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness) - dy / 800f).coerceIn(0.05f, 1f)
                lp.screenBrightness = next
                win.attributes = lp
                onHudText(context.getString(R.string.video_gesture_brightness, (next * 100).toInt()))
            }
            PlayerDragGestureAxis.RIGHT_VOLUME -> {
                val am = audioManager ?: return
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val step = if (dy < -18f) 1 else if (dy > 18f) -1 else 0
                if (step != 0) {
                    val target = (am.getStreamVolume(AudioManager.STREAM_MUSIC) + step).coerceIn(0, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                    onHudText(context.getString(R.string.video_gesture_volume, (target * 100) / max))
                }
            }
            PlayerDragGestureAxis.NONE -> Unit
        }
    }

    fun Modifier.tvPlayerDpadKeys(
        isTv: Boolean,
        onTogglePlayPause: () -> Unit,
        onSeekRelativeMs: (Long) -> Unit,
        onToggleControls: () -> Unit,
        onShowControls: () -> Unit,
        onToggleQuickDrawer: () -> Unit,
    ): Modifier = onPreviewKeyEvent { ev ->
        if (!isTv || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (ev.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                onTogglePlayPause(); onShowControls(); true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                onSeekRelativeMs(-10_000L); onShowControls(); true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                onSeekRelativeMs(10_000L); onShowControls(); true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                onToggleControls(); true
            }
            KeyEvent.KEYCODE_MENU -> {
                onToggleQuickDrawer(); true
            }
            else -> false
        }
    }
}
