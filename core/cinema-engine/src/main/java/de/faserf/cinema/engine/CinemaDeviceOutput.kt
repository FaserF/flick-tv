package de.faserf.cinema.engine

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import de.faserf.cinema.engine.mpv.DisplayHdr
import de.faserf.cinema.engine.mpv.supportedPassthroughCodecs
import de.faserf.cinema.engine.output.DeviceFeatures
import de.faserf.cinema.engine.output.DisplayInfo
import de.faserf.cinema.engine.output.DisplayMode
import de.faserf.cinema.engine.output.VideoCapabilities
import de.faserf.cinema.engine.output.VideoCodec

/**
 * Probes display modes, HDR capabilities, hardware decoders, memory, and audio passthrough routes.
 */
object CinemaDeviceOutput {
    private val HARDWARE_TYPES = mapOf(
        MediaFormat.MIMETYPE_VIDEO_AVC to VideoCodec.AVC,
        MediaFormat.MIMETYPE_VIDEO_HEVC to VideoCodec.HEVC,
        "video/av01" to VideoCodec.AV1,
        MediaFormat.MIMETYPE_VIDEO_VP9 to VideoCodec.VP9,
    )

    fun display(context: Context): DisplayInfo? {
        val display = defaultDisplay(context) ?: return null
        val modes = display.supportedModes.map {
            DisplayMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate.toDouble())
        }
        val hdr = DisplayHdr.hdrTypes(context).isNotEmpty()
        return DisplayInfo(
            modes = modes,
            current = modes.firstOrNull { it.id == display.mode.modeId },
            hdrSupported = hdr,
            hdrEnabled = hdr,
        )
    }

    fun features(context: Context, television: Boolean): DeviceFeatures {
        val displayInfo = display(context)
        val memory = ActivityManager.MemoryInfo().also {
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it)
        }
        val supportsHdrHeadroomCap = !television &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            displayInfo?.hdrSupported == true
        return DeviceFeatures(
            hdr = supportsHdrHeadroomCap,
            audioPassthrough = passthroughCodecs(context).isNotEmpty(),
            memoryBytes = memory.totalMem,
        )
    }

    fun videoCapabilities(context: Context): VideoCapabilities {
        val hdrTypes = DisplayHdr.hdrTypes(context)
        val hardware = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            !info.isEncoder && if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
            }
        }
        val types = hardware.flatMap { it.supportedTypes.asList() }.mapTo(mutableSetOf(), String::lowercase)
        return VideoCapabilities(
            hdr = hdrTypes.isNotEmpty(),
            dolbyVision = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in hdrTypes,
            hardwareCodecs = HARDWARE_TYPES.filterKeys { it in types }.values.toSet(),
        )
    }

    fun passthroughCodecs(context: Context): List<String> =
        runCatching { supportedPassthroughCodecs(context) }.getOrDefault(emptyList())

    private fun defaultDisplay(context: Context): Display? =
        context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
}
