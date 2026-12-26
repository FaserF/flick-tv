// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import java.util.Locale

/** Shared icon, deep-link, locale, and context helpers for `ha-mqtt-bridge` notifications. */
internal object NotificationUxHelpers {
    private val ICON_CANDIDATES = arrayOf("flick_notification", "ic_notification", "ic_stat_notification")

    fun resolveSmallIcon(context: Context): Int {
        val res = context.resources
        val pkg = context.packageName
        for (name in ICON_CANDIDATES) {
            val id = res.getIdentifier(name, "drawable", pkg)
            if (id != 0) return id
        }
        return android.R.drawable.ic_dialog_info
    }

    fun deepLinkIntent(context: Context, uri: String, requestCode: Int): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun isGermanLocale(): Boolean =
        Locale.getDefault().language.equals("de", ignoreCase = true)

    fun batteryPercent(context: Context): Int? = runCatching {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
        bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 1..100 }
    }.getOrNull()
}
