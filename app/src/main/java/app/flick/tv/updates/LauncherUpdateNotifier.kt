// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.flick.tv.R
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.UpdateNotificationPermissionHelper
import de.faserf.updater.UpdatePreferencesStore

/**
 * OS-style actionable Android update notifications with playback deferral,
 * Snooze (24h), Skip Version, Changelog, and Update Now actions.
 */
object LauncherUpdateNotifier {
    const val NOTIFICATION_ID = 7105
    const val ACTION_SNOOZE_24H = "app.flick.tv.updates.ACTION_SNOOZE_24H"
    const val ACTION_SKIP_VERSION = "app.flick.tv.updates.ACTION_SKIP_VERSION"
    const val EXTRA_VERSION = "extra_update_version"

    fun notifyAvailable(
        context: Context,
        version: String,
        channel: String,
        changelogSummary: String? = null,
        stagedReady: Boolean = false,
        isMediaPlaying: Boolean = false,
    ) {
        val app = context.applicationContext
        val otaSettings = LauncherOtaSettings(app)
        if (otaSettings.notifyMode != LauncherNotifyMode.OS_AND_BADGE) return
        if (otaSettings.shouldSkipVersion(version)) return
        if (!UpdateNotificationPermissionHelper.isGranted(app)) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val suppressAlert = isMediaPlaying && otaSettings.deferDuringPlayback
        val title = if (stagedReady) {
            "Update v$version ready ($channel)"
        } else {
            "Smart Home Launcher v$version available ($channel)"
        }
        val body = changelogSummary?.trim()?.takeIf { it.isNotBlank() }?.take(220)
            ?: if (stagedReady) "Verified & ready to install." else "Tap to view changelog or update."

        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val openIntent = deepLinkIntent(app, "faserf://updates?tab=ota&action=install", 10)
        val snoozeIntent = actionBroadcastIntent(app, ACTION_SNOOZE_24H, version, 12)
        val skipIntent = actionBroadcastIntent(app, ACTION_SKIP_VERSION, version, 13)

        val builder = NotificationCompat.Builder(app, FaserfNotificationChannelRegistry.CH_SYS_UPDATES)
            .setSmallIcon(R.drawable.ic_virtual_updates)
            .setContentTitle(title)
            .setSubText(if (isDe) "Launcher-Update · $channel" else "Launcher Update · $channel")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(if (suppressAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, if (stagedReady) { if (isDe) "Installieren" else "Install Now" } else { if (isDe) "Aktualisieren" else "Update Now" }, openIntent)
            .addAction(0, if (isDe) "24h später" else "Snooze 24h", snoozeIntent)
            .addAction(0, if (isDe) "Überspringen" else "Skip", skipIntent)

        nm.notify(NOTIFICATION_ID, builder.build())
    }

    fun dismiss(context: Context) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIFICATION_ID)
    }

    fun handleSnooze(context: Context) {
        LauncherOtaSettings(context).snoozeForHours(24)
        dismiss(context)
    }

    fun handleSkip(context: Context, version: String) {
        val clean = version.trim().removePrefix("v")
        if (clean.isNotBlank()) {
            UpdatePreferencesStore(context).ignoredVersion = clean
        }
        dismiss(context)
    }

    private fun deepLinkIntent(context: Context, uriString: String, requestCode: Int): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            `package` = context.packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionBroadcastIntent(
        context: Context,
        action: String,
        version: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, UpdateNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_VERSION, version)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
