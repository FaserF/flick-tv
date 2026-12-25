// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger

/**
 * Companion integration bridge for the official open-source Ares Hermes Agent app
 * (`com.hermesagent.hermes_android`, MIT). Keeps launcher telemetry, At a Glance,
 * Bento, and Dreams native while routing interactive Hermes chat straight into Ares
 * when installed (with built-in fallback when not installed).
 */
object AresCompanionBridge {
    const val ARES_PKG = "com.hermesagent.hermes_android"
    const val ACTION_QUICK_CHAT = "com.hermesagent.hermes_android.action.QUICK_CHAT"
    const val RELEASES_URL = "https://github.com/rusty4444/ares/releases/latest"

    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(ARES_PKG, 0)
        true
    }.getOrDefault(false)

    fun buildQuickChatIntent(prompt: String = ""): Intent {
        val trimmed = prompt.trim()
        return if (trimmed.isNotEmpty()) {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, trimmed)
                setPackage(ARES_PKG)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(ACTION_QUICK_CHAT).apply {
                setPackage(ARES_PKG)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun openQuickChatOrFallback(
        context: Context,
        prompt: String = "",
        onFallback: () -> Unit = {},
    ): Boolean {
        if (!isInstalled(context)) {
            onFallback()
            return false
        }
        val intent = buildQuickChatIntent(prompt)
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.onFailure {
            FaserfLogger.d("AresCompanion", "Quick chat launch failed, trying main launcher intent: ${it.message}")
        }.getOrDefault(false)
        if (launched) return true

        val mainIntent = context.packageManager.getLaunchIntentForPackage(ARES_PKG)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mainIntent != null && runCatching { context.startActivity(mainIntent); true }.getOrDefault(false)) {
            return true
        }
        onFallback()
        return false
    }

    fun openInstallPage(context: Context): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.onFailure {
        FaserfLogger.w("AresCompanion", "Unable to open Ares releases page", it)
    }.getOrDefault(false)
}
