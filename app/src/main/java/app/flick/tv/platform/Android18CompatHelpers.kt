// SPDX-License-Identifier: MIT
package app.flick.tv.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.Window
import de.faserf.ecosystem.platform.Android18PlatformCompat

/**
 * Thin launcher delegate over centralized `repo-template/ecosystem-core` [Android18PlatformCompat].
 */
object Android18CompatHelpers {
    fun applyWindowBlur(window: Window?, radiusPx: Int = 42) =
        Android18PlatformCompat.applyWindowBlur(window, radiusPx)

    fun createFreeformLaunchOptions(context: Context, widthDp: Int = 900, heightDp: Int = 640): Bundle? =
        Android18PlatformCompat.createFreeformLaunchOptions(context, widthDp, heightDp)

    fun createClipRevealOptions(anchor: View?): Bundle? =
        Android18PlatformCompat.createClipRevealOptions(anchor)

    fun attachExplicitUriGrant(intent: Intent, uri: Uri, allowWrite: Boolean = false): Intent =
        Android18PlatformCompat.attachExplicitUriGrant(intent, uri, allowWrite)

    object OemHaptics {
        fun confirm(view: View) = Android18PlatformCompat.OemHaptics.confirm(view)
        fun reject(view: View) = Android18PlatformCompat.OemHaptics.reject(view)
        fun segmentTick(view: View) = Android18PlatformCompat.OemHaptics.segmentTick(view)
        fun gestureStart(view: View) = Android18PlatformCompat.OemHaptics.gestureStart(view)
    }
}
