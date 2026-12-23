package de.faserf.desktop.windows

import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions

/** Host accessibility settings exposed to the desktop UI. */
data class SystemAccessibility(
    val reducedMotion: Boolean = false,
    val screenReader: Boolean = false,
    val textScale: Float = 1f,
)

/**
 * Reads Windows accessibility settings via JNA `SystemParametersInfoW` and `HKCU\Software\Microsoft\Accessibility`.
 */
object WindowsAccessibility {
    private const val SPI_GETSCREENREADER = 0x0046
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
    private const val ACCESSIBILITY_KEY = "Software\\Microsoft\\Accessibility"

    fun read(): SystemAccessibility = SystemAccessibility(
        reducedMotion = !flag(SPI_GETCLIENTAREAANIMATION),
        screenReader = flag(SPI_GETSCREENREADER),
        textScale = (WindowsRegistry.dword(WindowsRegistry.Root.CURRENT_USER, ACCESSIBILITY_KEY, "TextScaleFactor") ?: 100L) / 100f,
    )

    private fun flag(action: Int): Boolean {
        val value = IntByReference(0)
        check(Api.INSTANCE.SystemParametersInfoW(action, 0, value, 0)) { "SystemParametersInfoW($action) failed" }
        return value.value != 0
    }

    private interface Api : StdCallLibrary {
        fun SystemParametersInfoW(uiAction: Int, uiParam: Int, pvParam: IntByReference, fWinIni: Int): Boolean

        companion object {
            val INSTANCE: Api = Native.load("user32", Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }
}
