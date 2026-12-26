// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import de.faserf.automation.AutomationRule
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Posts interactive confirmation notifications (`[Run Now]` / `[Cancel]`) for any automation
 * rule where `confirmBeforeRun = true`.
 */
object AutomationConfirmationBroker {
    private const val TAG = "AutoConfirm"
    const val CHANNEL_CONFIRM = "automation_confirmations"
    const val ACTION_CONFIRM_RECEIVER = "de.faserf.automation.CONFIRM_ACTION"
    const val EXTRA_TOKEN = "auto_confirm_token"
    const val EXTRA_APPROVED = "auto_confirm_approved"
    const val EXTRA_NOTIF_ID = "auto_confirm_notif_id"

    private data class PendingEntry(
        val ruleId: String,
        val notifId: Int,
        val expiresAtMs: Long,
        val onApprove: () -> Unit,
    )

    private val pending = ConcurrentHashMap<String, PendingEntry>()

    fun requestConfirmation(ctx: Context, rule: AutomationRule, onApprove: () -> Unit): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        ensureChannel(nm)
        val token = UUID.randomUUID().toString().take(8)
        val notifId = 5100 + (rule.id.hashCode() and 0x3FF)
        val timeoutMs = rule.confirmTimeoutSeconds.coerceIn(10, 600) * 1_000L
        pending[token] = PendingEntry(rule.id, notifId, System.currentTimeMillis() + timeoutMs, onApprove)

        val confirmPi = buildActionPi(ctx, token, approved = true, notifId, reqCode = notifId * 2)
        val cancelPi = buildActionPi(ctx, token, approved = false, notifId, reqCode = notifId * 2 + 1)

        val isDe = NotificationUxHelpers.isGermanLocale()
        val detail = buildString {
            append(rule.confirmPrompt.ifBlank { if (isDe) "Diese Automation jetzt ausführen?" else "Run this automation now?" })
            val desc = rule.description.trim()
            if (desc.isNotEmpty()) append("\n").append(desc)
            if (rule.actions.isNotEmpty()) {
                val countTxt = if (isDe) "${rule.actions.size} Aktionen" else "${rule.actions.size} actions"
                append("\n($countTxt)")
            }
        }
        val openPi = NotificationUxHelpers.deepLinkIntent(ctx, "faserf-app://routines", notifId)
        val notif = NotificationCompat.Builder(ctx, CHANNEL_CONFIRM)
            .setSmallIcon(NotificationUxHelpers.resolveSmallIcon(ctx))
            .setContentTitle(rule.name)
            .setSubText(if (isDe) "Automations-Bestätigung" else "Automation Confirmation")
            .setContentText(rule.confirmPrompt.ifBlank { if (isDe) "Diese Automation jetzt ausführen?" else "Run this automation now?" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(openPi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(timeoutMs)
            .addAction(0, if (isDe) "Ausführen" else "Run Now", confirmPi)
            .addAction(0, if (isDe) "Abbrechen" else "Cancel", cancelPi)
            .build()

        nm.notify(notifId, notif)
        FaserfLogger.i(TAG, "Confirmation requested for ${rule.id} (token=$token)")
        return true
    }

    fun resolveConfirmation(ctx: Context, token: String, approved: Boolean, scope: CoroutineScope) {
        val entry = pending.remove(token) ?: return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(entry.notifId)
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            FaserfLogger.d(TAG, "Expired confirmation ignored for ${entry.ruleId}")
            return
        }
        if (approved) {
            scope.launch {
                runCatching { entry.onApprove() }
                    .onFailure { FaserfLogger.w(TAG, "Confirmed rule ${entry.ruleId} failed: ${it.message}") }
            }
        } else {
            FaserfLogger.i(TAG, "User cancelled automation ${entry.ruleId}")
        }
    }

    private fun buildActionPi(ctx: Context, token: String, approved: Boolean, notifId: Int, reqCode: Int): PendingIntent {
        val intent = Intent(ACTION_CONFIRM_RECEIVER).apply {
            setPackage(ctx.packageName)
            putExtra(EXTRA_TOKEN, token)
            putExtra(EXTRA_APPROVED, approved)
            putExtra(EXTRA_NOTIF_ID, notifId)
        }
        return PendingIntent.getBroadcast(
            ctx,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (nm.getNotificationChannel(CHANNEL_CONFIRM) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CONFIRM, "Automation Confirmations", NotificationManager.IMPORTANCE_HIGH),
        )
    }
}
