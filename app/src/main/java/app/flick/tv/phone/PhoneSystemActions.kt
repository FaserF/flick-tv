// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect as AndroidRect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.View
import androidx.compose.ui.geometry.Rect
import app.flick.tv.R
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.PixelHapticsEngine
import de.faserf.hamqtt.LauncherAccessibilityService
import java.util.Locale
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
        // On API 34+ (Android 14–17), let SystemUI Shell Transitions handle app launch,
        // swipe-to-Recents, and smooth Predictive Back-to-Home natively without override.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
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
        userSerial: Long = 0L,
        componentName: String = "",
    ): Boolean {
        if (packageName == context.packageName) return false
        val opts = buildClipRevealOptions(view, bounds)
        if (userSerial > 0L) {
            val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            val handle = PhoneProfileSupport.findUserHandle(context, userSerial)
            val comp = componentName.takeIf { it.isNotBlank() }?.let(ComponentName::unflattenFromString)
                ?: la?.getActivityList(packageName, handle)?.firstOrNull()?.componentName
            if (la != null && comp != null) {
                val sourceBounds = bounds?.let {
                    AndroidRect(it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt())
                }
                return runCatching {
                    la.startMainActivity(comp, handle, sourceBounds, opts)
                    PhoneRecentAppsTracker.recordLaunch(packageName)
                    ContextualAppPredictor.recordLaunch(context, packageName)
                    true
                }.onFailure {
                    FaserfLogger.w("PhoneSystemActions", "Profile launch failed for $packageName (u$userSerial)", it)
                }.getOrDefault(false)
            }
        }
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: context.packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            if (opts != null) context.startActivity(intent, opts) else context.startActivity(intent)
            PhoneRecentAppsTracker.recordLaunch(packageName)
            ContextualAppPredictor.recordLaunch(context, packageName)
            true
        }.onFailure {
            FaserfLogger.w("PhoneSystemActions", "Launch failed for $packageName", it)
        }.getOrDefault(false)
    }

    fun openWebSearch(context: Context, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return openGoogleAiSearch(context, "")
        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(android.app.SearchManager.QUERY, trimmed)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching {
            context.startActivity(searchIntent)
            true
        }.onFailure {
            FaserfLogger.d("PhoneSystemActions", "ACTION_WEB_SEARCH unavailable: ${it.message}")
        }.getOrDefault(false)
        if (launched) return true
        val url = "https://www.google.com/search?q=" + Uri.encode(trimmed)
        return openViewUrl(context, url, "Web search failed")
    }

    /** Opens Google AI Search mode (`udm=50`), optionally prefilled with [query]. */
    fun openGoogleAiSearch(context: Context, query: String = ""): Boolean {
        val trimmed = query.trim()
        val url = if (trimmed.isEmpty()) {
            "https://www.google.com/search?udm=50"
        } else {
            "https://www.google.com/search?udm=50&q=" + Uri.encode(trimmed)
        }
        return openViewUrl(context, url, "Google AI Search failed")
    }

    /**
     * Opens Google Lens via dedicated package, Google app Lens activity, `googleapp://lens`,
     * web fallback, and finally [onFallbackQr] if nothing could be launched.
     */
    fun openGoogleLens(context: Context, onFallbackQr: (() -> Unit)? = null): Boolean {
        val pm = context.packageManager
        val candidates = listOfNotNull(
            pm.getLaunchIntentForPackage("com.google.ar.lens"),
            Intent(Intent.ACTION_MAIN).setClassName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.apps.search.lens.LensExportedActivity",
            ),
            Intent("com.google.android.gms.lens.ACTION_LENS")
                .setPackage("com.google.android.googlequicksearchbox"),
            Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://lens.google.com/")),
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(intent)
                true
            }.onFailure {
                FaserfLogger.d("PhoneSystemActions", "Lens candidate unavailable: ${it.message}")
            }.getOrDefault(false)
            if (started) return true
        }
        onFallbackQr?.invoke()
        return false
    }

    /** Launches the configured QSB AI shortcut target with graceful fallbacks. */
    fun openAiShortcut(
        context: Context,
        target: PhoneQsbAiTarget,
        query: String = "",
        onOpenHermes: (String) -> Unit,
    ): Boolean = when (target) {
        PhoneQsbAiTarget.GOOGLE_AI_SEARCH -> openGoogleAiSearch(context, query)
        PhoneQsbAiTarget.HERMES_AI -> {
            onOpenHermes(query)
            true
        }
        PhoneQsbAiTarget.GEMINI_APP -> {
            val geminiIntent = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard")
            val openedGemini = geminiIntent != null && runCatching {
                geminiIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(geminiIntent)
                true
            }.onFailure {
                FaserfLogger.d("PhoneSystemActions", "Gemini launch failed: ${it.message}")
            }.getOrDefault(false)
            if (openedGemini) {
                true
            } else {
                val voiceCmd = Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val openedVoice = runCatching {
                    context.startActivity(voiceCmd)
                    true
                }.onFailure {
                    FaserfLogger.d("PhoneSystemActions", "Voice command fallback failed: ${it.message}")
                }.getOrDefault(false)
                if (openedVoice) true else openGoogleAiSearch(context, query)
            }
        }
    }

    /** Builds a standard Android speech-recognition intent for Voice Search. */
    fun buildVoiceSearchIntent(prompt: String = "Speak to search"): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }

    /** Extracts the highest-confidence recognized phrase from a speech activity result. */
    fun extractTopVoiceResult(data: Intent?): String? =
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull { !it.isNullOrBlank() }
            ?.trim()

    private fun openViewUrl(context: Context, url: String, failureLog: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.onFailure {
            FaserfLogger.w("PhoneSystemActions", failureLog, it)
        }.getOrDefault(false)
    }
}

object PhoneHaptics {
    fun tick(view: View) {
        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
    }

    fun longPress(view: View) {
        runCatching { PixelHapticsEngine.springDetent(view.context, view) }
    }

    fun confirm(view: View) {
        runCatching { PixelHapticsEngine.confirmWave(view.context, view) }
    }

    fun gestureSnap(view: View) {
        runCatching { PixelHapticsEngine.springDetent(view.context, view) }
    }

    fun gestureEnd(view: View) {
        runCatching { PixelHapticsEngine.confirmWave(view.context, view) }
    }

    fun segmentTick(view: View) {
        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
    }
}
