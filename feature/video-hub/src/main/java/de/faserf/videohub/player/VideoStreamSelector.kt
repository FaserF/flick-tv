// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.content.Context
import de.faserf.mediacore.engine.SpatialAudioProbeResult
import de.faserf.mediacore.engine.SpatialAudioTier
import de.faserf.mediacore.engine.TvSpatialAudioBridge
import de.faserf.mediacore.engine.selectSpatialAudioTier
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.VideoStreamFormat
import de.faserf.videohub.VideoDownloadItem
import de.faserf.videohub.VideoDownloadStatus
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/** Playback source plan resolved from a [VideoPlaybackBundle]. */
sealed interface VideoSourcePlan {
    data class SyntheticDash(
        val mpdXml: String,
        val fallbackAudioUrl: String = "",
    ) : VideoSourcePlan

    data class Hls(val manifestUrl: String) : VideoSourcePlan

    data class MergingAdaptive(
        val video: VideoStreamFormat,
        val audio: VideoAudioTrack,
    ) : VideoSourcePlan

    data class Progressive(val url: String) : VideoSourcePlan

    data object None : VideoSourcePlan
}

/**
 * Pure JVM-testable selector resolving high-res adaptive DASH / MergingMediaSource / libmpv
 * `--audio-files` + `--sub-files` playback, DRC-free original audio tracks, auto-translated
 * caption URLs, live track-switch reload detection, offline bundles, and `faserf-app://music?...` URIs.
 */
object VideoStreamSelector {

    fun selectSourcePlan(
        bundle: VideoPlaybackBundle,
        settings: VideoSettingsConfig,
        selectedAudioTrack: VideoAudioTrack? = null,
    ): VideoSourcePlan {
        val preferredAudio = selectedAudioTrack ?: selectPreferredAudioTrack(bundle, settings)
        if (bundle.dashManifestXml.isNotBlank() && bundle.dashManifestXml.contains("<MPD")) {
            return VideoSourcePlan.SyntheticDash(
                mpdXml = bundle.dashManifestXml,
                fallbackAudioUrl = preferredAudio?.url.orEmpty(),
            )
        }
        val maxH = settings.maxResolution.filter(Char::isDigit).toIntOrNull()
            ?: if (settings.force4k) 2160 else 2160
        val adaptiveVideo = selectBestAdaptiveVideo(bundle, maxH, settings.preferredCodec)
        if (adaptiveVideo != null && preferredAudio != null && preferredAudio.url.isNotBlank()) {
            return VideoSourcePlan.MergingAdaptive(video = adaptiveVideo, audio = preferredAudio)
        }
        if (bundle.hlsManifestUrl.isNotBlank()) {
            return VideoSourcePlan.Hls(bundle.hlsManifestUrl)
        }
        val muxed = bundle.videoStreams.filter { it.isMuxed && it.url.isNotBlank() }
        val chosen = muxed.filter { it.height in 1..maxH }.maxByOrNull { it.height }
            ?: muxed.maxByOrNull { it.height }
            ?: bundle.videoStreams.firstOrNull { it.url.isNotBlank() }
        return if (chosen != null) VideoSourcePlan.Progressive(chosen.url) else VideoSourcePlan.None
    }

    /**
     * Returns true ONLY when switching source plans requires recreating the Media3 `MediaSource`.
     * For [VideoSourcePlan.SyntheticDash] or [VideoSourcePlan.Hls] with identical manifests,
     * audio/caption track switches happen LIVE in `DefaultTrackSelector` without resetting to 0ms.
     */
    fun requiresSourceReload(previous: VideoSourcePlan?, next: VideoSourcePlan): Boolean = when {
        previous == null -> true
        previous is VideoSourcePlan.SyntheticDash && next is VideoSourcePlan.SyntheticDash ->
            previous.mpdXml != next.mpdXml
        previous is VideoSourcePlan.Hls && next is VideoSourcePlan.Hls ->
            previous.manifestUrl != next.manifestUrl
        previous is VideoSourcePlan.MergingAdaptive && next is VideoSourcePlan.MergingAdaptive ->
            previous.video.url != next.video.url || previous.audio.url != next.audio.url
        previous is VideoSourcePlan.Progressive && next is VideoSourcePlan.Progressive ->
            previous.url != next.url
        else -> true
    }

    /**
     * Builds `libmpv` `LoadRequest.options` passing external `--audio-files` (fixing silent adaptive
     * video streams) and `--sub-files` (with optional auto-translate `tlang`) plus DRC/volume-boost filters.
     */
    fun buildMpvLoadOptions(
        sourcePlan: VideoSourcePlan,
        selectedAudioTrack: VideoAudioTrack?,
        selectedCaption: VideoCaptionTrack?,
        allCaptions: List<VideoCaptionTrack> = emptyList(),
        translateToLang: String = "",
        drcNormalization: Boolean = false,
        volumeBoostDb: Int = 0,
    ): Map<String, String> = buildMap {
        val externalAudioUrl = when (sourcePlan) {
            is VideoSourcePlan.MergingAdaptive -> sourcePlan.audio.url
            is VideoSourcePlan.SyntheticDash -> selectedAudioTrack?.url?.takeIf { it.isNotBlank() }.orEmpty()
            else -> ""
        }
        if (externalAudioUrl.isNotBlank()) {
            put("audio-files", externalAudioUrl)
        }
        val subUrls = buildList {
            selectedCaption?.let { normalizeCaptionUrl(it, translateToLang) }
                ?.takeIf { it.isNotBlank() }
                ?.let(::add)
            allCaptions.take(6).forEach { cap ->
                val url = normalizeCaptionUrl(cap, translateToLang)
                if (url.isNotBlank() && url !in this) add(url)
            }
        }
        if (subUrls.isNotEmpty()) {
            put("sub-files", subUrls.joinToString(":"))
        }
        val filters = buildList {
            if (drcNormalization) add("dynaudnorm=f=150:g=15")
            if (volumeBoostDb > 0) add("volume=${volumeBoostDb.coerceIn(0, 12)}dB")
        }
        if (filters.isNotEmpty()) {
            put("af", "lavfi=[${filters.joinToString(",")}]")
        }
    }

    fun selectBestAdaptiveVideo(
        bundle: VideoPlaybackBundle,
        maxHeight: Int,
        preferredCodec: String,
    ): VideoStreamFormat? {
        val adaptive = bundle.videoStreams.filter { !it.isMuxed && it.url.isNotBlank() && it.height > 0 }
        if (adaptive.isEmpty()) return bundle.bestAdaptiveVideo?.takeIf { it.url.isNotBlank() }
        val codecHint = preferredCodec.lowercase(Locale.ROOT).trim()
        val withinCap = adaptive.filter { it.height <= maxHeight }.ifEmpty { adaptive }
        val codecMatched = when (codecHint) {
            "av01" -> withinCap.filter { it.codecs.contains("av01", true) || it.mimeType.contains("av01", true) }
            "vp9" -> withinCap.filter { it.codecs.contains("vp9", true) || it.codecs.contains("vp09", true) }
            "h264" -> withinCap.filter { it.codecs.contains("avc", true) || it.mimeType.contains("avc", true) }
            else -> emptyList()
        }.ifEmpty { withinCap }
        return codecMatched.maxWithOrNull(
            compareBy<VideoStreamFormat> { it.height }.thenBy { it.fps }.thenBy { it.bitrate },
        )
    }

    /** Probes device spatial audio tier (`IAMF`/`Eclipsa`, `Spatializer`, Atmos, DTS-HD, or DSP fallback). */
    fun probeSpatialAudio(context: Context): SpatialAudioProbeResult = TvSpatialAudioBridge.probe(context)

    /** Pure-JVM tier selector backed by v11 `media-core` `selectSpatialAudioTier`. */
    fun resolveSpatialAudioTier(
        hasIamfEclipsa: Boolean,
        hasPlatformSpatializer: Boolean,
        hasHdmiAtmos: Boolean,
        hasHdmiDtsHd: Boolean,
    ): SpatialAudioTier = selectSpatialAudioTier(hasIamfEclipsa, hasPlatformSpatializer, hasHdmiAtmos, hasHdmiDtsHd)

    /** Picks explicit audio track, preferred language, original, and prefers DRC-free / spatial tracks. */
    fun selectPreferredAudioTrack(
        bundle: VideoPlaybackBundle,
        settings: VideoSettingsConfig,
        preferredSpatialTier: SpatialAudioTier? = null,
    ): VideoAudioTrack? {
        val valid = bundle.audioTracks.filter { it.url.isNotBlank() }
        if (valid.isEmpty()) return bundle.bestAudioTrack?.takeIf { it.url.isNotBlank() }
        val lang = settings.preferredAudioLanguage.trim()
        val langMatches = if (lang.isNotBlank()) {
            valid.filter { it.languageCode.startsWith(lang, ignoreCase = true) }
        } else {
            emptyList()
        }
        val pool = when {
            langMatches.isNotEmpty() -> langMatches
            settings.forceOriginalAudio -> valid.filter { it.isOriginal }.ifEmpty { valid }
            else -> valid.filter { it.isDefault || it.isOriginal }.ifEmpty { valid }
        }
        val drcFree = pool.filter { !it.isDrc }.ifEmpty { pool }
        val spatialPreferred = when (preferredSpatialTier) {
            SpatialAudioTier.IAMF_ECLIPSA_NATIVE -> drcFree.filter { it.mimeType.contains("iamf", true) || it.displayName.contains("iamf", true) || it.displayName.contains("eclipsa", true) }
            SpatialAudioTier.HDMI_PASSTHROUGH_ATMOS -> drcFree.filter { it.mimeType.contains("ec-3", true) || it.displayName.contains("atmos", true) || it.displayName.contains("5.1", true) }
            SpatialAudioTier.HDMI_PASSTHROUGH_DTS_HD -> drcFree.filter { it.mimeType.contains("dts", true) || it.displayName.contains("dts", true) }
            else -> emptyList()
        }.ifEmpty { drcFree }
        return spatialPreferred.maxByOrNull { it.bitrate }
    }

    /** Maps a [VideoCaptionTrack] URL/format to a Media3 subtitle MIME type (`text/vtt` or `application/ttml+xml`). */
    fun resolveCaptionMimeType(track: VideoCaptionTrack): String {
        val url = track.baseUrl.lowercase(Locale.ROOT)
        return when {
            url.contains("fmt=ttml") || url.endsWith(".ttml") || url.contains("fmt=srv3") -> "application/ttml+xml"
            url.contains("fmt=srt") || url.endsWith(".srt") -> "application/x-subrip"
            else -> "text/vtt"
        }
    }

    /**
     * Builds a WebVTT-normalized caption URL and optionally appends YouTube auto-translate
     * (`&tlang=<lang>`) when [translateToLang] is requested and the track is translatable.
     */
    fun normalizeCaptionUrl(track: VideoCaptionTrack, translateToLang: String = ""): String {
        val raw = track.baseUrl.trim()
        if (raw.isBlank()) return ""
        var out = if (raw.contains("timedtext", true) && !raw.contains("fmt=")) {
            val sep = if (raw.contains('?')) '&' else '?'
            "$raw${sep}fmt=vtt"
        } else {
            raw
        }
        val cleanLang = translateToLang.trim()
        if (cleanLang.isNotBlank() &&
            track.isTranslatable &&
            !cleanLang.equals(track.languageCode, ignoreCase = true) &&
            !out.contains("tlang=", ignoreCase = true)
        ) {
            val sep = if (out.contains('?')) '&' else '?'
            out = "$out${sep}tlang=${URLEncoder.encode(cleanLang, "UTF-8")}"
        }
        return out
    }

    /** Builds a local offline [VideoPlaybackBundle] from a completed [VideoDownloadItem]. */
    fun buildOfflinePlaybackBundle(download: VideoDownloadItem): VideoPlaybackBundle? {
        if (download.status != VideoDownloadStatus.COMPLETED || download.localPath.isBlank()) return null
        val fileUri = File(download.localPath).toURI().toString()
        val mime = if (download.audioOnly) "audio/mp4" else "video/mp4"
        val stream = VideoStreamFormat(
            itag = 0,
            url = fileUri,
            mimeType = mime,
            height = if (download.audioOnly) 0 else 720,
            isMuxed = true,
        )
        return VideoPlaybackBundle(
            videoId = download.videoId,
            title = download.title.ifBlank { download.videoId },
            channelName = download.channelName,
            thumbnailUrl = download.thumbnailUrl,
            videoStreams = listOf(stream),
            sourceTier = "offline",
            clientProfile = "local_file",
        )
    }

    /**
     * Builds the 1-tap `faserf-app://music?...` handoff URI aligned with `MediaModeHandoffPayload`,
     * carrying exact `video_id`, `position_ms`, optional `title`, `source`, and queue IDs.
     */
    fun buildMusicHandoffUri(
        videoId: String,
        positionMs: Long,
        title: String = "",
        queueVideoIds: List<String> = emptyList(),
        queueIndex: Int = 0,
        source: String = "video_hub",
    ): String {
        fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
        val sb = StringBuilder("faserf-app://music?tab=player")
            .append("&video_id=").append(enc(videoId.trim()))
            .append("&position_ms=").append(positionMs.coerceAtLeast(0L))
            .append("&source=").append(enc(source))
            .append("&queue_index=").append(queueIndex.coerceAtLeast(0))
        if (title.isNotBlank()) {
            sb.append("&title=").append(enc(title.trim()))
        }
        if (queueVideoIds.isNotEmpty()) {
            sb.append("&queue=").append(enc(queueVideoIds.take(50).joinToString(",")))
        }
        return sb.toString()
    }
}
