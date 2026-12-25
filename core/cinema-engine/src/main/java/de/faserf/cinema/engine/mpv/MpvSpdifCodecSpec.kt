package de.faserf.cinema.engine.mpv

import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import de.faserf.mediacore.engine.SpatialAudioTier
import de.faserf.mediacore.engine.detectHdmiEncodings
import de.faserf.mediacore.engine.isIamfOrEclipsaCodecDescriptor
import de.faserf.mediacore.engine.selectSpatialAudioTier

enum class MpvIecShape { STEREO_48K, STEREO_192K, SURROUND_192K }

internal enum class MpvTransportOrder { RAW_THEN_CARRIER, CARRIER_THEN_RAW }

internal class MpvSpdifCodec(
    val name: String,
    val encoding: Int,
    val shape: MpvIecShape,
    val order: MpvTransportOrder,
)

internal const val MPV_IEC_SAMPLE_RATE = 48_000
internal const val MPV_IEC_CHANNEL_COUNT = 2
internal const val MPV_IEC_HIGH_SAMPLE_RATE = 192_000
internal const val IEC_CARRIER_SAMPLE_RATE = 192_000
internal const val IEC_CARRIER_CHANNEL_COUNT = 8

private const val ENCODING_DTS_UHD_P1 = 27
private const val ENCODING_DTS_HD_MA = 29
private const val ENCODING_DTS_UHD_P2 = 30

internal val MPV_SPDIF_CODECS: List<MpvSpdifCodec> = listOf(
    MpvSpdifCodec("ac3", AudioFormat.ENCODING_AC3, MpvIecShape.STEREO_48K, MpvTransportOrder.RAW_THEN_CARRIER),
    MpvSpdifCodec("eac3", AudioFormat.ENCODING_E_AC3, MpvIecShape.STEREO_192K, MpvTransportOrder.RAW_THEN_CARRIER),
    MpvSpdifCodec("truehd", AudioFormat.ENCODING_DOLBY_TRUEHD, MpvIecShape.SURROUND_192K, MpvTransportOrder.CARRIER_THEN_RAW),
    MpvSpdifCodec("dts", AudioFormat.ENCODING_DTS, MpvIecShape.STEREO_48K, MpvTransportOrder.RAW_THEN_CARRIER),
    MpvSpdifCodec("dts-hd", AudioFormat.ENCODING_DTS_HD, MpvIecShape.SURROUND_192K, MpvTransportOrder.CARRIER_THEN_RAW),
)

internal val EXTERNAL_SURROUND_ENCODINGS: Set<Int> = setOf(
    AudioFormat.ENCODING_AC3,
    AudioFormat.ENCODING_E_AC3,
)

/** Builds the comma-separated `audio-spdif` codec list supported by the active route. */
fun mpvSpdifCodecs(
    supportsEncoding: (Int) -> Boolean,
    supportsShape: (MpvIecShape) -> Boolean,
    supportsRawTrack: (Int) -> Boolean = { false },
    sinkDecodes: (Int) -> Boolean = { true },
): String {
    val carried = MPV_SPDIF_CODECS.filter {
        supportsEncoding(it.encoding) &&
            sinkDecodes(it.encoding) &&
            when (it.order) {
                MpvTransportOrder.RAW_THEN_CARRIER -> supportsRawTrack(it.encoding) || supportsShape(it.shape)
                MpvTransportOrder.CARRIER_THEN_RAW -> supportsShape(it.shape) || supportsRawTrack(it.encoding)
            }
    }
    val hasDtsHd = carried.any { it.name == "dts-hd" }
    return (if (hasDtsHd) carried.filterNot { it.name == "dts" } else carried)
        .joinToString(",") { it.name }
}

internal fun routePassthroughEncodings(
    sdkInt: Int,
    tvOrAutomotive: Boolean,
    manufacturerSetsExternalSurround: Boolean,
    directProfileEncodings: () -> Set<Int>,
    bluetoothRoute: () -> Boolean,
    directPlaybackSupported: (Int) -> Boolean,
    externalSurroundForced: () -> Boolean,
    externalSurroundEnabled: () -> Boolean,
    hdmiPlugEncodings: () -> IntArray?,
): Set<Int> = when {
    sdkInt >= Build.VERSION_CODES.TIRAMISU && tvOrAutomotive -> directProfileEncodings()
    bluetoothRoute() -> emptySet()
    sdkInt >= Build.VERSION_CODES.Q && tvOrAutomotive ->
        MPV_SPDIF_CODECS.map { it.encoding }.filter(directPlaybackSupported).toSet()
    else -> buildSet {
        val forced = externalSurroundForced()
        if ((forced || manufacturerSetsExternalSurround) && externalSurroundEnabled()) {
            addAll(EXTERNAL_SURROUND_ENCODINGS)
        }
        if (!forced) hdmiPlugEncodings()?.let { addAll(it.asIterable()) }
    }
}

internal fun mpvRawTrackWithoutOracle(encoding: Int): Boolean =
    MPV_SPDIF_CODECS.any { it.encoding == encoding && it.order == MpvTransportOrder.RAW_THEN_CARRIER }

internal fun mpvRawSampleRate(encoding: Int): Int =
    if (encoding == AudioFormat.ENCODING_DOLBY_TRUEHD) MPV_IEC_HIGH_SAMPLE_RATE else MPV_IEC_SAMPLE_RATE

internal fun mpvRawChannelMask(encoding: Int): Int = when (encoding) {
    AudioFormat.ENCODING_DTS_HD, AudioFormat.ENCODING_DOLBY_TRUEHD -> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
    else -> AudioFormat.CHANNEL_OUT_STEREO
}

internal fun rawTrackDirectModeUsable(support: Int): Boolean =
    support != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED

internal fun iecShapeDirectModeUsable(support: Int): Boolean =
    (support and AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED) != 0

internal fun isDtsEncoding(encoding: Int): Boolean =
    encoding == AudioFormat.ENCODING_DTS || encoding == AudioFormat.ENCODING_DTS_HD

private fun isDtsSinkEncoding(encoding: Int): Boolean = when (encoding) {
    AudioFormat.ENCODING_DTS,
    AudioFormat.ENCODING_DTS_HD,
    ENCODING_DTS_UHD_P1,
    ENCODING_DTS_HD_MA,
    ENCODING_DTS_UHD_P2 -> true
    else -> false
}

private fun isPcmEncoding(encoding: Int): Boolean = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT,
    AudioFormat.ENCODING_PCM_16BIT,
    AudioFormat.ENCODING_PCM_FLOAT,
    AudioFormat.ENCODING_PCM_24BIT_PACKED,
    AudioFormat.ENCODING_PCM_32BIT -> true
    else -> false
}

internal fun sinkAdvertisesDts(hdmiSinkEncodings: List<IntArray>): Boolean {
    val undescribed = { encodings: IntArray ->
        encodings.none { !isPcmEncoding(it) && it != AudioFormat.ENCODING_IEC61937 }
    }
    if (hdmiSinkEncodings.isEmpty() || hdmiSinkEncodings.any(undescribed)) return true
    return hdmiSinkEncodings.any { encodings -> encodings.any(::isDtsSinkEncoding) }
}

internal class AudioOutputRef(val type: Int, val address: String, val encodings: IntArray = IntArray(0))

internal fun movieSinkEncodings(
    outputs: List<AudioOutputRef>,
    activeRoute: List<AudioOutputRef>?,
    isHdmiOutput: (Int) -> Boolean,
): List<IntArray> {
    val hdmiOutputs = outputs.filter { isHdmiOutput(it.type) }
    if (activeRoute.isNullOrEmpty()) return hdmiOutputs.map { it.encodings }
    val activeHdmi = activeRoute.filter { isHdmiOutput(it.type) }
    if (activeHdmi.isEmpty()) return emptyList()
    return hdmiOutputs
        .filter { device -> activeHdmi.any { it.type == device.type && it.address == device.address } }
        .ifEmpty { hdmiOutputs }
        .map { it.encodings }
}

internal fun iecRouteSupported(
    sdkInt: Int,
    canSizeBuffer: () -> Boolean,
    bitstreamSupported: () -> Boolean,
    directPlaybackSupported: () -> Boolean,
    hdmiRouteAdvertised: () -> Boolean,
): Boolean = when {
    sdkInt < Build.VERSION_CODES.N -> false
    !canSizeBuffer() -> false
    sdkInt >= Build.VERSION_CODES.TIRAMISU -> bitstreamSupported()
    sdkInt >= Build.VERSION_CODES.Q -> directPlaybackSupported()
    else -> hdmiRouteAdvertised()
}

/** Pure-JVM spatial tier selector delegating to v11 `TvSpatialAudioBridge` rules (IAMF/Eclipsa -> Atmos -> DTS-HD -> DSP). */
fun resolveMpvSpatialAudioTier(
    hasIamfEclipsa: Boolean,
    hasPlatformSpatializer: Boolean,
    hasHdmiAtmos: Boolean,
    hasHdmiDtsHd: Boolean,
): SpatialAudioTier = selectSpatialAudioTier(
    hasIamfEclipsa = hasIamfEclipsa,
    hasPlatformSpatializer = hasPlatformSpatializer,
    hasHdmiAtmos = hasHdmiAtmos,
    hasHdmiDtsHd = hasHdmiDtsHd,
)

/** Pure-JVM check matching IAMF / Eclipsa Audio decoder names or MIME types. */
fun isMpvIamfOrEclipsaCodec(mimeTypes: Iterable<String>, codecName: String): Boolean =
    isIamfOrEclipsaCodecDescriptor(mimeTypes, codecName)

/** Pure-JVM HDMI encoding probe returning `(hasAtmos, hasDtsHd)`. */
fun detectMpvHdmiSpatialEncodings(encodings: IntArray): Pair<Boolean, Boolean> =
    detectHdmiEncodings(encodings)
