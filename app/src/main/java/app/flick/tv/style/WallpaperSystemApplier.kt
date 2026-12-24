// SPDX-License-Identifier: MIT
package app.flick.tv.style

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.IBinder
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.common.FaserfLogger
import de.faserf.wallpaperstyle.SystemWallpaperTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Applies wallpapers to Android's system [WallpaperManager] (Home, Lock, or Both),
 * opens the Live Wallpaper chooser, and drives smooth pager wallpaper parallax offsets.
 */
object WallpaperSystemApplier {
    suspend fun applySystemWallpaper(
        context: Context,
        uri: String,
        target: SystemWallpaperTarget,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (target == SystemWallpaperTarget.LAUNCHER_ONLY) return@withContext Result.success(Unit)
        runCatching {
            val wm = WallpaperManager.getInstance(context.applicationContext)
            val loader = ImageLoader(context.applicationContext)
            val req = ImageRequest.Builder(context.applicationContext)
                .data(uri)
                .allowHardware(false)
                .build()
            val result = loader.execute(req)
            val bitmap = (result as? SuccessResult)?.drawable
                ?.let { it as? BitmapDrawable }
                ?.bitmap
                ?: error("Could not decode wallpaper bitmap")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val flags = when (target) {
                    SystemWallpaperTarget.HOME_SCREEN -> WallpaperManager.FLAG_SYSTEM
                    SystemWallpaperTarget.LOCK_SCREEN -> WallpaperManager.FLAG_LOCK
                    SystemWallpaperTarget.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                    SystemWallpaperTarget.LAUNCHER_ONLY -> 0
                }
                if (flags != 0) wm.setBitmap(bitmap, null, true, flags)
            } else {
                wm.setBitmap(bitmap)
            }
            Unit
        }.onFailure { err ->
            FaserfLogger.w("WallpaperApplier", "Failed setting system wallpaper ($target)", err)
        }
    }

    fun openSystemLiveWallpaperChooser(context: Context): Boolean {
        val intent = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.onFailure { err ->
            FaserfLogger.d("WallpaperApplier", "Live wallpaper chooser unavailable: ${err.message}")
        }.getOrDefault(false)
    }

    fun updateSystemWallpaperOffset(context: Context, windowToken: IBinder?, xOffset: Float) {
        if (windowToken == null) return
        runCatching {
            val wm = WallpaperManager.getInstance(context.applicationContext)
            wm.setWallpaperOffsetSteps(0.25f, 1f)
            wm.setWallpaperOffsets(windowToken, xOffset.coerceIn(0f, 1f), 0.5f)
        }.onFailure { err ->
            FaserfLogger.d("WallpaperApplier", "Wallpaper offset update skipped: ${err.message}")
        }
    }
}
