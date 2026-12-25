// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

data class LauncherAppFunction(
    val id: String,
    val title: String,
    val deepLinkUri: String,
    val description: String,
)

/**
 * Exposes core SmartHome Launcher actions as Android 16/17/18 `AppFunctions` descriptors
 * and dynamic `ShortcutManagerCompat` shortcuts for Gemini, System Search, and Share sheets.
 */
object LauncherAppFunctionsBridge {
    val defaultFunctions: List<LauncherAppFunction> = listOf(
        LauncherAppFunction("run_routine", "Routine starten", "faserf-app://routines", "Öffnet das Routine Studio und führt Aufgaben aus"),
        LauncherAppFunction("tv_remote", "TV-Fernbedienung", "faserf-app://tv_remote", "Steuert Android TV über das lokale Netzwerk"),
        LauncherAppFunction("private_dns", "Private DNS", "faserf-app://private_dns", "Schaltet Private DNS / ShieldDNS um"),
        LauncherAppFunction("media_hub", "Media Hub", "faserf-app://music", "Öffnet Musik, IPTV und Streaming Hub"),
        LauncherAppFunction("smarthome", "Smart Home", "faserf-app://settings", "Öffnet Home Assistant Steuerung & Geräte"),
    )

    fun publishDynamicShortcuts(context: Context) {
        val shortcuts = defaultFunctions.take(4).map { fn ->
            ShortcutInfoCompat.Builder(context, fn.id)
                .setShortLabel(fn.title)
                .setLongLabel(fn.description)
                .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_menu_compass))
                .setIntent(
                    Intent(Intent.ACTION_VIEW, Uri.parse(fn.deepLinkUri))
                        .setPackage(context.packageName),
                )
                .build()
        }
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }
}
