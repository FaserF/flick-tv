// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger

/**
 * Posts and silently updates grouped digest notifications (`IMPORTANCE_LOW`, `setOnlyAlertOnce`,
 * `setSilent`) so replaced apps like Snapchat never re-ring or vibrate on burst updates.
 */
object SilentDigestNotifier {
    const val CHANNEL_ID = "launcher_ai_digest"
    const val GROUP_KEY = "launcher_ai_digest_group"
    const val ACTION_CLEAR_CLUSTER = "de.faserf.hamqtt.ACTION_CLEAR_DIGEST_CLUSTER"
    const val EXTRA_CLUSTER_KEY = "cluster_key"
    const val DEEP_LINK_URI = "smarthomelauncher://ai-notifications"
    private const val TAG = "SilentDigestNotifier"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "AI Notification Digest",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Stumm gebündelte und zusammengefasste Benachrichtigungen (z. B. Snapchat)"
            setShowBadge(true)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        runCatching { nm.createNotificationChannel(channel) }
            .onFailure { err -> FaserfLogger.w(TAG, "Failed to create digest channel: ${err.message}", err) }
    }

    fun notificationIdFor(clusterKey: String): Int = 42_000 + (clusterKey.hashCode() and 0x7FFF)

    fun postOrUpdateCluster(context: Context, cluster: DigestClusterSummary) {
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse("$DEEP_LINK_URI?cluster=${Uri.encode(cluster.clusterKey)}")).apply {
            `package` = context.packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPending = PendingIntent.getActivity(
            context,
            notificationIdFor(cluster.clusterKey),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val clearIntent = Intent(context, DigestActionReceiver::class.java).apply {
            action = ACTION_CLEAR_CLUSTER
            putExtra(EXTRA_CLUSTER_KEY, cluster.clusterKey)
        }
        val clearPending = PendingIntent.getBroadcast(
            context,
            notificationIdFor(cluster.clusterKey) + 100_000,
            clearIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val isDe = de.faserf.hamqtt.NotificationUxHelpers.isGermanLocale()
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(de.faserf.hamqtt.NotificationUxHelpers.resolveSmallIcon(context))
            .setContentTitle(cluster.headline)
            .setContentText(cluster.summaryText)
            .setSubText(
                if (cluster.usedAiEngine == DigestClusterSummary.ENGINE_GEMINI_NANO) {
                    "Gemini Nano"
                } else {
                    if (isDe) "Stumm gebündelt" else "Silent Digest"
                },
            )
            .setNumber(cluster.itemCount.coerceAtLeast(1))
            .setGroup(GROUP_KEY)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setWhen(cluster.latestTimestampMs)
            .setShowWhen(true)
            .setContentIntent(contentPending)
            .addAction(0, if (isDe) "Leeren" else "Clear", clearPending)

        if (cluster.previewLines.size >= 2) {
            val inbox = NotificationCompat.InboxStyle()
                .setBigContentTitle(cluster.headline)
                .setSummaryText(cluster.summaryText)
            cluster.previewLines.take(6).forEach(inbox::addLine)
            builder.setStyle(inbox)
        } else {
            builder.setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(cluster.headline)
                    .bigText(cluster.summaryText),
            )
        }

        runCatching { nm.notify(notificationIdFor(cluster.clusterKey), builder.build()) }
            .onFailure { err -> FaserfLogger.d(TAG, "Digest notify failed: ${err.message}") }
    }

    fun cancelCluster(context: Context, clusterKey: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(notificationIdFor(clusterKey)) }
    }

    fun cancelAll(context: Context, clusterKeys: Collection<String>) {
        clusterKeys.forEach { cancelCluster(context, it) }
    }
}

/** Handles quick-action broadcasts from silent digest notifications (e.g. "Leeren"). */
class DigestActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SilentDigestNotifier.ACTION_CLEAR_CLUSTER) return
        val clusterKey = intent.getStringExtra(SilentDigestNotifier.EXTRA_CLUSTER_KEY)?.trim().orEmpty()
        if (clusterKey.isEmpty()) return
        NotificationDigestCoordinator.get(context).clearCluster(context, clusterKey)
    }
}
