// Adapted from edde746/mpv-build (GPL-3.0-only); see THIRD_PARTY_NOTICES.md.
package com.edde746.mpv

internal object GpuVoDvPolicy {
    val DV_CONVERSION_MODES: Set<String> = setOf("auto", "disabled", "native", "dv81", "hevc", "hevc_strip")

    fun needsDvReshaping(
        doviProfile: Int?,
        conversionMode: String,
        nativeP5Decoder: Boolean,
        softwareDecode: Boolean,
    ): Boolean = doviProfile == 5 && conversionMode == "auto" && (softwareDecode || !nativeP5Decoder)

    fun nativeDvDecoder(candidates: List<GpuVoPolicy.DvDecoderCandidate>, doviProfile: Int?): String? {
        val profileBit = when (doviProfile) {
            5 -> GpuVoPolicy.DV_PROFILE_DVHE_STN
            8 -> GpuVoPolicy.DV_PROFILE_DVHE_ST
            else -> return null
        }
        return dvDecoderFor(candidates, profileBit)
    }

    private fun dvDecoderFor(candidates: List<GpuVoPolicy.DvDecoderCandidate>, profileBit: Int): String? =
        candidates.firstOrNull { candidate ->
            !candidate.isSoftwareOnly &&
                !isFfmpegSoftwareDecoderName(candidate.name) &&
                candidate.mime.equals(GpuVoPolicy.DV_MIME, ignoreCase = true) &&
                profileBit in candidate.profiles
        }?.name

    private fun isFfmpegSoftwareDecoderName(name: String): Boolean =
        name.contains("OMX.google") ||
            name.contains("OMX.ffmpeg") ||
            (name.contains("OMX.SEC") && name.contains(".sw.")) ||
            name == "OMX.qcom.video.decoder.hevcswvdec"

    fun dvRoute(
        doviProfile: Int?,
        decoderOptions: String?,
        candidates: List<GpuVoPolicy.DvDecoderCandidate>,
        hwdecCurrent: String?,
        currentVo: String?,
    ): GpuVoPolicy.DvRoute? {
        if (doviProfile == null || hwdecCurrent.isNullOrBlank()) return null
        if (!hwdecCurrent.startsWith("mediacodec")) {
            return if (currentVo == "gpu-next") GpuVoPolicy.DvRoute.RESHAPED else GpuVoPolicy.DvRoute.BASE_LAYER
        }
        val dolbyVision = effectiveOption(decoderOptions, "dolby_vision")?.let(::avOptionBool) ?: true
        return when (doviProfile) {
            5, 8 -> if (dolbyVision && nativeDvDecoder(candidates, doviProfile) != null) {
                GpuVoPolicy.DvRoute.DV_DECODER
            } else {
                GpuVoPolicy.DvRoute.BASE_LAYER
            }
            7 -> {
                val p7Mode = if (dolbyVision) dvP7Mode(effectiveOption(decoderOptions, "dv_p7_mode")) else "strip"
                when {
                    p7Mode == "strip" -> GpuVoPolicy.DvRoute.BASE_LAYER
                    p7Mode != "convert" && dvDecoderFor(candidates, GpuVoPolicy.DV_PROFILE_DVHE_DTB) != null ->
                        GpuVoPolicy.DvRoute.DV_DECODER
                    p7Mode != "native" && dvDecoderFor(candidates, GpuVoPolicy.DV_PROFILE_DVHE_ST) != null ->
                        GpuVoPolicy.DvRoute.DV_DECODER_P81
                    else -> GpuVoPolicy.DvRoute.BASE_LAYER
                }
            }
            else -> GpuVoPolicy.DvRoute.BASE_LAYER
        }
    }

    fun dvDecoderOptions(
        conversionMode: String,
        displaySupportsDv: Boolean,
        doviProfile: Int?,
        nativeP5Decoder: Boolean,
    ): GpuVoPolicy.DvDecoderOptions = when (conversionMode) {
        "auto" -> when {
            displaySupportsDv -> GpuVoPolicy.DvDecoderOptions(dolbyVision = true, p7Mode = "auto")
            else -> GpuVoPolicy.DvDecoderOptions(dolbyVision = doviProfile == 5 && nativeP5Decoder, p7Mode = "strip")
        }
        "disabled", "native" -> GpuVoPolicy.DvDecoderOptions(dolbyVision = true, p7Mode = "native")
        "dv81" -> GpuVoPolicy.DvDecoderOptions(dolbyVision = true, p7Mode = "convert")
        "hevc", "hevc_strip" -> GpuVoPolicy.DvDecoderOptions(dolbyVision = true, p7Mode = "strip")
        else -> throw IllegalArgumentException("Invalid DV conversion mode: $conversionMode")
    }

    fun dvRouting(
        conversionMode: String,
        displaySupportsDv: Boolean,
        dvOutputAllowed: Boolean,
    ): GpuVoPolicy.DvRouting = if (dvOutputAllowed) {
        GpuVoPolicy.DvRouting(conversionMode, displaySupportsDv)
    } else {
        GpuVoPolicy.DvRouting("auto", displaySupportsDv = false)
    }

    private fun effectiveOption(options: String?, key: String): String? =
        options?.split(',')?.lastOrNull { it.substringBefore('=') == key }?.substringAfter('=', "")

    private fun avOptionBool(value: String): Boolean = when (value.lowercase()) {
        "false", "n", "no", "disable", "disabled", "off" -> false
        else -> value.toIntOrNull()?.let { it != 0 } ?: true
    }

    private fun dvP7Mode(value: String?): String = when (value?.lowercase()) {
        "native", "1" -> "native"
        "convert", "2" -> "convert"
        "strip", "3" -> "strip"
        else -> "auto"
    }
}
