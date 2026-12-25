// SPDX-License-Identifier: MIT
package de.faserf.integrations.virtualandroid

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Allowlist-only background bridge mirroring Virtual Android notifications natively on the Pixel.
 * Empty allowlist mirrors nothing (safe opt-in default).
 * Tap opens `faserf-app://virtual-android?pkg=<package>`; dismissing triggers remote dismiss sync.
 */
object VirtualAndroidNotificationBridge {
    const val CHANNEL_ID = "virtual_android_bridge"
    private const val CHANNEL_NAME = "Virtual Android Notifications"
    private const val EXTRA_REMOTE_KEY = "va_remote_key"
    private const val TAG = "VirtualAndroidNotif"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private val postedKeys = mutableMapOf<String, Int>()

    @Synchronized
    fun syncFromConfig(context: Context, configStore: EcosystemConfigStore) {
        val cfg = configStore.current
        val allowlist = VirtualAndroidFilters.parseAllowlist(cfg.virtualAndroidNotificationAllowlist)
        val shouldRun = cfg.virtualAndroidEnabled &&
            cfg.virtualAndroidNotificationsEnabled &&
            cfg.virtualAndroidUrl.isNotBlank() &&
            cfg.virtualAndroidApiToken.isNotBlank() &&
            allowlist.isNotEmpty()

        if (!shouldRun) {
            pollJob?.cancel()
            pollJob = null
            return
        }

        ensureChannel(context)
        pollJob?.cancel()
        pollJob = scope.launch {
            val client = VirtualAndroidApiClient({ configStore.current.virtualAndroidUrl }, { configStore.current.virtualAndroidApiToken })
            while (isActive) {
                val cur = configStore.current
                val curAllow = VirtualAndroidFilters.parseAllowlist(cur.virtualAndroidNotificationAllowlist)
                if (!cur.virtualAndroidEnabled || !cur.virtualAndroidNotificationsEnabled || curAllow.isEmpty()) {
                    break
                }
                client.fetchNotifications(curAllow)
                    .onSuccess { list ->
                        val filtered = VirtualAndroidFilters.filterAllowedNotifications(list, curAllow)
                        reconcileNotifications(context, filtered)
                    }
                    .onFailure { err ->
                        FaserfLogger.d(TAG, "Poll skipped: ${err.message}")
                    }
                val intervalMs = cur.virtualAndroidPollIntervalSeconds.coerceIn(15, 600) * 1000L
                delay(intervalMs)
            }
        }
    }

    private fun reconcileNotifications(context: Context, active: List<VirtualAndroidNotification>) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val activeKeys = active.map { it.key }.toSet()

        // Cancel local notifications cleared remotely.
        val removed = postedKeys.keys.filterNot { it in activeKeys }
        removed.forEach { key ->
            postedKeys.remove(key)?.let { id -> mgr.cancel(id) }
        }

        active.forEach { notif ->
            val notifId = notif.key.hashCode() and 0x7FFFFFFF
            val openUri = Uri.parse("faserf-app://virtual-android?pkg=${Uri.encode(notif.packageName)}")
            val openIntent = Intent(Intent.ACTION_VIEW, openUri).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val openPi = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val dismissIntent = Intent(context, VirtualAndroidNotificationDismissReceiver::class.java).apply {
                putExtra(EXTRA_REMOTE_KEY, notif.key)
            }
            val dismissPi = PendingIntent.getBroadcast(
                context,
                notifId,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val built = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("${notif.appLabel}: ${notif.title}".trimEnd(':', ' '))
                .setContentText(notif.text)
                .setSubText("Virtual Android")
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .setDeleteIntent(dismissPi)
                .setOnlyAlertOnce(postedKeys.containsKey(notif.key))
                .build()

            runCatching { mgr.notify(notifId, built) }
                .onSuccess { postedKeys[notif.key] = notifId }
                .onFailure { err -> FaserfLogger.d(TAG, "notify failed: ${err.message}") }
        }
    }

    internal fun handleRemoteDismiss(context: Context, key: String) {
        if (key.isBlank()) return
        postedKeys.remove(key)
        val store = EcosystemConfigStore.get(context)
        val client = VirtualAndroidApiClient({ store.current.virtualAndroidUrl }, { store.current.virtualAndroidApiToken })
        if (!client.isConfigured()) return
        scope.launch {
            client.dismissNotification(key)
                .onFailure { err -> FaserfLogger.d(TAG, "Remote dismiss failed: ${err.message}") }
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Allowlisted notifications mirrored from your Virtual Android instance"
        }
        mgr.createNotificationChannel(ch)
    }

    internal fun remoteKeyFromIntent(intent: Intent?): String =
        intent?.getStringExtra(EXTRA_REMOTE_KEY).orEmpty()
}

/** Syncs user notification dismissals on the Pixel back to the Virtual Android instance. */
class VirtualAndroidNotificationDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val key = VirtualAndroidNotificationBridge.remoteKeyFromIntent(intent)
        if (key.isBlank()) return
        val pending = goAsync()
        Thread {
            try {
                VirtualAndroidNotificationBridge.handleRemoteDismiss(context.applicationContext, key)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
