package de.faserf.common

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration

/**
 * Shared device form-factor detection & configurable AI assistant launcher
 * (Hermes Agent vs. Google Gemini) across Android TV (11+) and Pixel/Phone (up to 17).
 */
object DeviceModeHelper {
    const val MODE_AUTO = "auto"
    const val MODE_TV = "tv"
    const val MODE_PHONE = "phone"

    const val AI_HERMES = "hermes"
    const val AI_GEMINI = "gemini"

    fun isTvHardware(context: Context): Boolean {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = context.packageManager.hasSystemFeature("android.software.leanback")
        val hasTouch = context.packageManager.hasSystemFeature("android.hardware.touchscreen")
        return isTvMode || (hasLeanback && !hasTouch)
    }

    /**
     * Never flip touch smartphones or unfolded foldables into 10-ft TV D-Pad mode
     * merely because custom DPI (`wm density`) pushes `smallestScreenWidthDp >= 600`.
     */
    fun isPhoneMode(context: Context, override: String): Boolean = when (override.lowercase()) {
        MODE_PHONE -> true
        MODE_TV -> false
        else -> !isTvHardware(context)
    }

    fun launchAiAssistant(
        context: Context,
        config: FaserfRuntimeConfig,
        onOpenHermes: () -> Unit,
    ) {
        if (config.aiAssistantProvider == AI_GEMINI) {
            val pm = context.packageManager
            val gemini = pm.getLaunchIntentForPackage("com.google.android.apps.bard")
                ?: pm.getLeanbackLaunchIntentForPackage("com.google.android.apps.bard")
                ?: Intent(Intent.ACTION_VOICE_COMMAND)
            gemini.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching { context.startActivity(gemini); true }.getOrDefault(false)
            if (launched) return
        }
        onOpenHermes()
    }
}
