// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.geometry.Rect
import app.flick.tv.R
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.LauncherAccessibilityService
import kotlin.math.roundToInt

/**
 * Android system gestures, StatusBar expansion, screen lock, clip-reveal launches,
 * and tactile haptics for the smartphone launcher.
 */
object PhoneSystemActions {
    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandNotificationsShade(context: Context): Boolean {
        val reflected = runCatching {
            val service = context.getSystemService("statusbar") ?: return@runCatching false
            val cls = Class.forName("android.app.StatusBarManager")
            cls.getMethod("expandNotificationsPanel").invoke(service)
            true
        }.onFailure {
            FaserfLogger.d("PhoneSystemActions", "StatusBar expandNotifications failed: ${it.message}")
        }.getOrDefault(false)
        if (reflected) return true
        return LauncherAccessibilityService.instance?.performGlobalKey("notifications") == true
    }

    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandQuickSettingsShade(context: Context): Boolean {
        val reflected = runCatching {
            val service = context.getSystemService("statusbar") ?: return@runCatching false
            val cls = Class.forName("android.app.StatusBarManager")
            cls.getMethod("expandSettingsPanel").invoke(service)
            true
        }.onFailure {
            FaserfLogger.d("PhoneSystemActions", "StatusBar expandSettings failed: ${it.message}")
        }.getOrDefault(false)
        if (reflected) return true
        return LauncherAccessibilityService.instance?.performGlobalKey("quick_settings") == true
    }

    fun isAccessibilityEnabled(): Boolean = LauncherAccessibilityService.instance != null

    fun tryLockScreen(): Boolean =
        LauncherAccessibilityService.instance?.performGlobalKey("lock_screen") == true

    fun openRecents(): Boolean =
        LauncherAccessibilityService.instance?.performGlobalKey("recents") == true

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { FaserfLogger.w("PhoneSystemActions", "Unable to open accessibility settings", it) }
    }

    fun buildClipRevealOptions(view: View?, bounds: Rect?): Bundle? {
        if (view == null) return null
        if (bounds != null && bounds.width > 0f && bounds.height > 0f) {
            val viewLoc = IntArray(2)
            val rootLoc = IntArray(2)
            view.getLocationInWindow(viewLoc)
            view.rootView?.getLocationInWindow(rootLoc)
            val offsetX = viewLoc[0] - rootLoc[0]
            val offsetY = viewLoc[1] - rootLoc[1]
            val maxW = view.width.coerceAtLeast(1)
            val maxH = view.height.coerceAtLeast(1)
            val rawX = (bounds.left - offsetX).roundToInt()
            val rawY = (bounds.top - offsetY).roundToInt()
            val x = rawX.coerceIn(0, (maxW - 1).coerceAtLeast(0))
            val y = rawY.coerceIn(0, (maxH - 1).coerceAtLeast(0))
            val w = bounds.width.roundToInt().coerceIn(1, (maxW - x).coerceAtLeast(1))
            val h = bounds.height.roundToInt().coerceIn(1, (maxH - y).coerceAtLeast(1))
            return runCatching {
                ActivityOptions.makeClipRevealAnimation(view, x, y, w, h).toBundle()
            }.getOrElse {
                runCatching { ActivityOptions.makeScaleUpAnimation(view, x, y, w, h).toBundle() }.getOrNull()
            }
        }
        return runCatching {
            ActivityOptions.makeCustomAnimation(
                view.context,
                R.anim.launcher_app_open_enter,
                R.anim.launcher_app_open_exit,
            ).toBundle()
        }.getOrNull()
    }

    fun launchPackageWithReveal(
        context: Context,
        view: View?,
        bounds: Rect?,
        packageName: String,
    ): Boolean {
        if (packageName == context.packageName) return false
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: context.packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opts = buildClipRevealOptions(view, bounds)
        return runCatching {
            if (opts != null) context.startActivity(intent, opts) else context.startActivity(intent)
            PhoneRecentAppsTracker.recordLaunch(packageName)
            true
        }.onFailure {
            FaserfLogger.w("PhoneSystemActions", "Launch failed for $packageName", it)
        }.getOrDefault(false)
    }

    fun openWebSearch(context: Context, query: String) {
        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(android.app.SearchManager.QUERY, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(searchIntent); true }.getOrDefault(false)
        if (!launched) {
            val url = "https://www.google.com/search?q=" + android.net.Uri.encode(query)
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
                .onFailure { FaserfLogger.w("PhoneSystemActions", "Web search failed", it) }
        }
    }
}

object PhoneHaptics {
    fun tick(view: View) {
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    fun longPress(view: View) {
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    }

    fun confirm(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        runCatching { view.performHapticFeedback(code) }
    }

    fun gestureSnap(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_START
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        runCatching { view.performHapticFeedback(code) }
    }

    fun gestureEnd(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_END
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        runCatching { view.performHapticFeedback(code) }
    }

    fun segmentTick(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        runCatching { view.performHapticFeedback(code) }
    }
}
