package app.flick.tv.notifications

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier
import de.faserf.notify.android.NtfyUnifiedPushWakeReceiver
import de.faserf.notify.android.UnifiedPushContract
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Zero-FCM UnifiedPush / ntfy wake receiver wiring `de.faserf:notify-android` into
 * Smart Home Launcher's notification and wake-sync pipeline.
 */
class LauncherNtfyWakeReceiver : NtfyUnifiedPushWakeReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        val action = intent?.action ?: return
        val token = intent.getStringExtra(UnifiedPushContract.EXTRA_TOKEN).orEmpty()
        if (action == UnifiedPushContract.ACTION_MESSAGE || action == UnifiedPushContract.ACTION_UNREGISTERED) {
            val expected = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_TOKEN, null).orEmpty()
            if (expected.isBlank() || !constantTimeEquals(expected, token)) {
                FaserfLogger.w(TAG, "Rejected UnifiedPush action=$action with invalid or missing connector token")
                return
            }
        }
        super.onReceive(context, intent)
    }

    override fun onEnvelopeReceived(context: Context?, token: String, envelope: NotificationEnvelope) {
        val ctx = context?.applicationContext ?: return
        FaserfLogger.i(TAG, "UnifiedPush wake received id=${envelope.effectiveId} topic=${envelope.topic}")
        de.faserf.common.notify.LauncherNotificationHub.ensureInitialized(ctx)
        de.faserf.common.notify.LauncherNotificationHub.upsert(
            envelope,
            origin = de.faserf.notify.inbox.UnifiedNotificationInbox.ORIGIN_NTFY,
        )
        ctx.sendBroadcast(
            Intent(ACTION_NOTIFY_WAKE).apply {
                setPackage(ctx.packageName)
                putExtra(EXTRA_ENVELOPE_JSON, envelope.toJsonString())
                putExtra(EXTRA_TOKEN, token)
            },
        )
        if (!envelope.isSilentHud && envelope.postSystemNotification) {
            postSystemNotification(ctx, envelope)
        }
    }

    override fun onNewEndpoint(context: Context?, token: String, endpoint: String) {
        val ctx = context?.applicationContext ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedToken = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
        val effectiveToken = storedToken ?: generateConnectorToken()
        if (storedToken != null && !constantTimeEquals(storedToken, token)) {
            FaserfLogger.w(TAG, "Rejected NEW_ENDPOINT with mismatched connector token")
            return
        }
        prefs.edit()
            .putString(KEY_ENDPOINT, endpoint)
            .putString(KEY_TOKEN, effectiveToken)
            .apply()
        FaserfLogger.i(TAG, "UnifiedPush endpoint registered")
    }

    override fun onUnregistered(context: Context?, token: String) {
        val ctx = context?.applicationContext ?: return
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ENDPOINT)
            .apply()
        FaserfLogger.i(TAG, "UnifiedPush endpoint unregistered")
    }

    override fun onRegistrationFailed(context: Context?, token: String, reason: String) {
        FaserfLogger.w(TAG, "UnifiedPush registration failed: $reason")
    }

    private fun postSystemNotification(context: Context, envelope: NotificationEnvelope) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val isUrgent = envelope.triageTier == TriageTier.CRITICAL || envelope.triageTier == TriageTier.URGENT
        val channelId = if (isUrgent) {
            de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_COMMS_URGENT
        } else {
            de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_COMMS_GENERAL
        }
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureCustomChannel(
            context,
            channelId,
            if (isUrgent) {
                if (isDe) "Dringende KI- & Freigabe-Prompts" else "Urgent AI & Approvals"
            } else {
                if (isDe) "Hermes & Nachrichten" else "Hermes & Messages"
            },
            importance = if (isUrgent) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
        )
        val openIntent = android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("faserf-app://ai-notifications"),
        ).apply {
            setPackage(context.packageName)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = android.app.PendingIntent.getActivity(
            context,
            envelope.effectiveId.hashCode(),
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val title = envelope.title.ifBlank { envelope.badge.ifBlank { "Hermes" } }
        val text = envelope.message.ifBlank { envelope.expandableDetails }.ifBlank { title }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(app.flick.tv.R.drawable.flick_notification)
            .setContentTitle(title)
            .setSubText(envelope.badge.ifBlank { "Hermes" })
            .setContentText(text)
            .setContentIntent(openPi)
            .setAutoCancel(true)
        if (envelope.expandableDetails.isNotBlank() && envelope.expandableDetails != text) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText("$text\n\n${envelope.expandableDetails}".trim()))
        }
        manager.notify(envelope.effectiveId.hashCode(), builder.build())
    }

    companion object {
        const val ACTION_NOTIFY_WAKE = "app.flick.tv.NOTIFY_WAKE"
        const val EXTRA_ENVELOPE_JSON = "envelope_json"
        const val EXTRA_TOKEN = "token"
        private const val PREFS_NAME = "faserf_unifiedpush_prefs"
        private const val KEY_ENDPOINT = "unifiedpush_endpoint"
        private const val KEY_TOKEN = "unifiedpush_token"
        private const val TAG = "LauncherNtfyWakeReceiver"
        private val secureRandom = SecureRandom()

        fun getOrCreateConnectorToken(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
            if (existing != null) return existing
            val generated = generateConnectorToken()
            prefs.edit().putString(KEY_TOKEN, generated).apply()
            return generated
        }

        internal fun generateConnectorToken(): String {
            val bytes = ByteArray(32)
            secureRandom.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        internal fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(
            a.toByteArray(Charsets.UTF_8),
            b.toByteArray(Charsets.UTF_8),
        )
    }
}
