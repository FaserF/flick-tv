package de.faserf.cinema.engine.mpv

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display

/** Probes HDR output types supported by the default Android display. */
object DisplayHdr {
    fun supportsDolbyVision(context: Context): Boolean =
        Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in hdrTypes(context)

    fun hdrTypes(context: Context): IntArray {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return IntArray(0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { display.mode.supportedHdrTypes }.getOrNull()?.let { return it }
        }
        @Suppress("DEPRECATION")
        return display.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
    }
}
