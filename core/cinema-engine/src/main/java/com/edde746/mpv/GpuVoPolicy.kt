// Adapted from edde746/mpv-build (GPL-3.0-only); see THIRD_PARTY_NOTICES.md.
package com.edde746.mpv

import android.os.Build
import android.view.Display

/**
 * Pure policy for when an mpv session leaves the video plane (`vo=mediacodec`) for a GL video output,
 * which output to select, and how per-file decode is routed before opening a decoder.
 */
object GpuVoPolicy {
    const val PLATFORM_HDR_TO_SDR_MIN_SDK = 28
    const val DV_MIME = "video/dolby-vision"
    const val DV_PROFILE_DVHE_STN = 0x20
    const val DV_PROFILE_DVHE_ST = 0x100
    const val DV_PROFILE_DVHE_DTB = 0x80
    const val DECODE_STALL_SECONDS = 10.0
    const val DECODE_STALL_MIN_CACHE_SECONDS = 1.0

    const val REASON_DV_RESHAPE = "dv-reshape"
    const val REASON_SHADERS = "shaders"
    const val REASON_FORMAT_REJECTED = "format-rejected"
    const val REASON_SW_DECODE = "sw-decode"
    const val REASON_CODEC_SW_DECODE = "codec-sw-decode"
    const val REASON_HWDEC_OFF = "hwdec-off"
    const val REASON_HDR_ASPECTS = "hdr-aspects"
    const val REASON_TONE_MAP = "tone-map"
    const val REASON_HW_DECODE_FAILURE = "hw-decode-failure"

    val HDR_SDR_CONVERSION_MODES: Set<String> = setOf("auto", "device", "player")
    val DV_CONVERSION_MODES: Set<String> = GpuVoDvPolicy.DV_CONVERSION_MODES

    val CHEAP_RENDER_OPTIONS: Map<String, String> = linkedMapOf(
        "scale" to "bilinear",
        "cscale" to "bilinear",
        "dscale" to "bilinear",
        "dither" to "no",
        "tone-mapping" to "mobius",
    )

    internal val MPV_DEFAULT_RENDER_OPTIONS: Map<String, Set<String>> = mapOf(
        "scale" to setOf("lanczos"),
        "cscale" to setOf("", "inherit"),
        "dscale" to setOf("hermite"),
        "dither" to setOf("fruit"),
        "tone-mapping" to setOf("auto"),
    )

    data class DvDecoderCandidate(
        val name: String,
        val mime: String,
        val profiles: List<Int>,
        val isSoftwareOnly: Boolean,
    )

    enum class DvRoute(val id: String) {
        DV_DECODER("dv-decoder"),
        DV_DECODER_P81("dv-decoder-p81"),
        BASE_LAYER("base-layer"),
        RESHAPED("reshaped"),
    }

    data class DvDecoderOptions(val dolbyVision: Boolean, val p7Mode: String)

    data class DvRouting(val conversionMode: String, val displaySupportsDv: Boolean)

    enum class DecodeStall { NONE, SOFTWARE, FAIL }

    data class DecodeSample(
        val position: Double,
        val restarts: Int,
        val videoReaderPts: Double?,
        val restartPending: Boolean,
        val paused: Boolean,
        val pausedForCache: Boolean,
        val eof: Boolean,
    )

    fun needsSoftwareRender(hwdecCurrent: String?): Boolean =
        !hwdecCurrent.isNullOrBlank() && hwdecCurrent != "mediacodec"

    fun isHdrTransfer(gamma: String?): Boolean = gamma == "pq" || gamma == "hlg"

    fun needsToneMapping(
        gamma: String?,
        displayHdrTypes: IntArray,
        dolbyVisionDecoder: Boolean,
        hdrOutput: Boolean,
        conversionMode: String,
        sdkInt: Int,
    ): Boolean {
        require(conversionMode in HDR_SDR_CONVERSION_MODES) {
            "Invalid HDR-to-SDR conversion mode: $conversionMode"
        }
        if (!isHdrTransfer(gamma)) return false
        val displayTakes = when {
            dolbyVisionDecoder && Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in displayHdrTypes -> true
            gamma == "pq" -> Display.HdrCapabilities.HDR_TYPE_HDR10 in displayHdrTypes
            else -> Display.HdrCapabilities.HDR_TYPE_HLG in displayHdrTypes
        }
        if (displayTakes) return !hdrOutput && sdkInt < Build.VERSION_CODES.VANILLA_ICE_CREAM
        return when (conversionMode) {
            "player" -> true
            "device" -> false
            else -> sdkInt < PLATFORM_HDR_TO_SDR_MIN_SDK
        }
    }

    fun hardwareDroppedHdr(hdrSeen: Boolean, gamma: String?, hwdecCurrent: String?): Boolean =
        hdrSeen && hwdecCurrent == "mediacodec" && gamma != null && !isHdrTransfer(gamma)

    fun needsDvReshaping(
        doviProfile: Int?,
        conversionMode: String,
        nativeP5Decoder: Boolean,
        softwareDecode: Boolean,
    ): Boolean = GpuVoDvPolicy.needsDvReshaping(doviProfile, conversionMode, nativeP5Decoder, softwareDecode)

    fun softwareDecodeNeedsDvReshaping(
        doviProfile: Int?,
        conversionMode: String,
        hwdecCurrent: String?,
    ): Boolean = needsSoftwareRender(hwdecCurrent) && doviProfile == 5 && conversionMode == "auto"

    fun nativeDvDecoder(candidates: List<DvDecoderCandidate>, doviProfile: Int?): String? =
        GpuVoDvPolicy.nativeDvDecoder(candidates, doviProfile)

    fun dvRoute(
        doviProfile: Int?,
        decoderOptions: String?,
        candidates: List<DvDecoderCandidate>,
        hwdecCurrent: String?,
        currentVo: String?,
    ): DvRoute? = GpuVoDvPolicy.dvRoute(doviProfile, decoderOptions, candidates, hwdecCurrent, currentVo)

    fun dvDecoderOptions(
        conversionMode: String,
        displaySupportsDv: Boolean,
        doviProfile: Int?,
        nativeP5Decoder: Boolean,
    ): DvDecoderOptions = GpuVoDvPolicy.dvDecoderOptions(conversionMode, displaySupportsDv, doviProfile, nativeP5Decoder)

    fun dvRouting(
        conversionMode: String,
        displaySupportsDv: Boolean,
        dvOutputAllowed: Boolean,
    ): DvRouting = GpuVoDvPolicy.dvRouting(conversionMode, displaySupportsDv, dvOutputAllowed)

    fun needsSoftwareDecode(
        codec: String?,
        codecProfile: String?,
        hardwareHigh10: Boolean,
        hardwareHevcMain10: Boolean,
        hardwareAv1: Boolean,
    ): Boolean = when (codec) {
        "h264" -> !hardwareHigh10 && codecProfile?.startsWith("High 10") == true
        "hevc" -> !hardwareHevcMain10 && codecProfile?.startsWith("Main 10") == true
        "av1" -> !hardwareAv1
        else -> false
    }

    fun needsParkedRebuild(codec: String?, hwdec: String?, bigOceanAv1: Boolean): Boolean =
        bigOceanAv1 && codec == "av1" && !hwdec.isNullOrBlank() && hwdec != "no"

    fun pendingVideoTrackId(vid: String?, pendingVid: String?, videoTrackIds: List<Long>): Long? {
        val requested = when {
            vid == null || vid == "auto" -> pendingVid ?: return videoTrackIds.firstOrNull()
            else -> vid
        }
        val id = requested.toLongOrNull() ?: return null
        return id.takeIf { it in videoTrackIds }
    }

    fun targetFor(reasons: Set<String>): String? = when {
        reasons.isEmpty() -> null
        REASON_DV_RESHAPE in reasons -> "gpu-next"
        else -> "gpu"
    }

    fun needsCheapRenderTier(glVoActive: Boolean, textureNorm16: Boolean): Boolean =
        glVoActive && !textureNorm16

    fun isDefaultRenderOption(option: String, value: String?): Boolean =
        value != null && MPV_DEFAULT_RENDER_OPTIONS[option]?.contains(value) == true

    fun decodeStall(
        sample: DecodeSample,
        unchangedSeconds: Double,
        videoCacheSeconds: Double?,
        hardwareAllowed: Boolean,
    ): DecodeStall = when {
        sample.eof || sample.pausedForCache || (sample.paused && !sample.restartPending) -> DecodeStall.NONE
        videoCacheSeconds == null || videoCacheSeconds < DECODE_STALL_MIN_CACHE_SECONDS -> DecodeStall.NONE
        unchangedSeconds < DECODE_STALL_SECONDS -> DecodeStall.NONE
        hardwareAllowed -> DecodeStall.SOFTWARE
        else -> DecodeStall.FAIL
    }
}
