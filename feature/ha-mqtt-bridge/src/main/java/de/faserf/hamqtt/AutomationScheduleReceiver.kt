// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import de.faserf.automation.AutomationRule
import de.faserf.automation.TriggerSpec
import de.faserf.common.FaserfLogger
import java.util.Calendar

/**
 * Exact alarm scheduler for [TriggerSpec.TimeScheduleCron] (`"HH:mm"`) rules.
 * Automatically reschedules for the next day after firing.
 */
class AutomationScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expr = intent.getStringExtra(EXTRA_EXPR).orEmpty()
        if (expr.isNotBlank()) {
            val today = AutomationSystemMonitors.currentDayOfWeekToken()
            if (AutomationSystemMonitors.cronExpressionMatchesDay(expr, today)) {
                FaserfLogger.i(TAG, "Cron trigger fired: $expr (day=$today)")
                AutomationRuntimeBridge.dispatchCronFired(expr)
            }
            scheduleDailyExpr(context, expr, forceTomorrow = true)
        }
    }

    companion object {
        private const val TAG = "AutoSchedule"
        private const val EXTRA_EXPR = "faserf_cron_expr"
        private val TIME_REGEX = Regex("^(\\d{1,2}):(\\d{2})(\\|[A-Za-z,]+)?$")

        fun syncWithRules(context: Context, rules: List<AutomationRule>) {
            val exprs = rules
                .filter { it.enabled }
                .flatMap { it.triggers }
                .filterIsInstance<TriggerSpec.TimeScheduleCron>()
                .map { it.expression.trim() }
                .distinct()
            exprs.forEach { scheduleDailyExpr(context, it, forceTomorrow = false) }
        }

        private fun scheduleDailyExpr(context: Context, expr: String, forceTomorrow: Boolean) {
            val match = TIME_REGEX.matchEntire(expr) ?: return
            val hour = match.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: return
            val min = match.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: return
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, min)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (forceTomorrow || timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = PendingIntent.getBroadcast(
                context,
                expr.hashCode(),
                Intent(context, AutomationScheduleReceiver::class.java).putExtra(EXTRA_EXPR, expr),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Failed to schedule alarm for $expr: ${err.message}")
            }
        }
    }
}
