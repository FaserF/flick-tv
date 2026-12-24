// SPDX-License-Identifier: MIT
package de.faserf.desktop.style

import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import java.io.File

/**
 * Applies a local image file as the Windows desktop wallpaper via `SystemParametersInfoW`.
 * Gracefully reports unsupported on non-Windows platforms.
 */
object WindowsWallpaperApplier {
    private const val SPI_SETDESKWALLPAPER = 0x0014
    private const val SPIF_UPDATEINIFILE = 0x01
    private const val SPIF_SENDWININICHANGE = 0x02

    private interface User32Wallpaper : StdCallLibrary {
        fun SystemParametersInfoW(
            uiAction: Int,
            uiParam: Int,
            pvParam: WString,
            fWinIni: Int,
        ): Boolean
    }

    fun applyDesktopWallpaper(imagePath: String): Result<String> {
        val file = File(imagePath.trim())
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalArgumentException("Wallpaper file not found: $imagePath"))
        }
        val osName = System.getProperty("os.name").orEmpty()
        if (!osName.startsWith("Windows", ignoreCase = true)) {
            return Result.success("Saved in app (OS wallpaper apply is Windows-only; running on $osName)")
        }
        return runCatching {
            val user32 = Native.load("user32", User32Wallpaper::class.java)
            val ok = user32.SystemParametersInfoW(
                SPI_SETDESKWALLPAPER,
                0,
                WString(file.absolutePath),
                SPIF_UPDATEINIFILE or SPIF_SENDWININICHANGE,
            )
            check(ok) { "Windows SystemParametersInfoW returned false" }
            "Applied as Windows desktop wallpaper"
        }
    }
}
