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
        return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    fun isPhoneMode(context: Context, override: String): Boolean = when (override.lowercase()) {
        MODE_PHONE -> true
        MODE_TV -> false
        else -> !isTvHardware(context) && context.resources.configuration.smallestScreenWidthDp < 600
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
