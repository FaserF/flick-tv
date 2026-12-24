package de.faserf.videohub

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import de.faserf.common.FaserfLogger

/**
 * Helper for Android System Picture-in-Picture (`PictureInPictureParams`), including
 * API 31+ `autoEnterEnabled` so swiping Home seamlessly collapses video playback into PiP.
 */
object VideoPipHelper {
    private const val TAG = "VideoPipHelper"

    fun findActivity(context: Context): Activity? {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return null
    }

    fun isPipSupported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun buildParams(
        width: Int = 16,
        height: Int = 9,
        autoEnter: Boolean = true,
    ): PictureInPictureParams {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val ratio = (safeW.toFloat() / safeH.toFloat()).coerceIn(0.42f, 2.39f)
        val rational = Rational((ratio * 100).toInt(), 100)
        val builder = PictureInPictureParams.Builder().setAspectRatio(rational)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    fun updateAutoEnter(activity: Activity?, enabled: Boolean, width: Int = 16, height: Int = 9) {
        if (activity == null || !isPipSupported(activity)) return
        runCatching {
            activity.setPictureInPictureParams(buildParams(width, height, autoEnter = enabled))
        }.onFailure {
            FaserfLogger.w(TAG, "Failed updating PiP auto-enter params", it)
        }
    }

    fun enterPip(activity: Activity?, width: Int = 16, height: Int = 9): Boolean {
        if (activity == null || !isPipSupported(activity)) return false
        return runCatching {
            activity.enterPictureInPictureMode(buildParams(width, height, autoEnter = true))
        }.onFailure {
            FaserfLogger.w(TAG, "Failed entering Picture-in-Picture mode", it)
        }.getOrDefault(false)
    }
}
