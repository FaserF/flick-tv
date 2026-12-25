package de.faserf.hermesjarvis

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.View
import android.widget.RemoteViews
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat

/**
 * Lightweight Android 17 Glanceable Hub / Lockscreen & Home Screen [AppWidgetProvider]
 * backed by [ChargingAmbientPriorityBuilder] (zero extra Glance runtime dependencies).
 */
class HermesAmbientHubGlanceWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { appWidgetId ->
            appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context))
        }
    }

    private fun buildRemoteViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_ambient_hub)
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val batteryPct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val source = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
            else -> ""
        }

        val cached = runCatching { HermesTvDreamConfig.loadCachedDreamState(context) }.getOrNull()
        val snap = NowPlayingDreamBus.state.value
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = batteryPct,
                isCharging = isCharging,
                chargeSourceLabel = source,
                hermesActiveTasks = cached?.activeAgents ?: 0,
                haWarningText = cached?.warning.orEmpty(),
                haCriticalCount = if (!cached?.warning.isNullOrBlank()) 1 else 0,
                powerWatts = cached?.powerWatts,
                weatherSummary = cached?.weatherFormatted.orEmpty(),
                mediaTitle = snap?.title.orEmpty(),
                mediaArtist = snap?.artist.orEmpty(),
            ),
        )

        views.setTextViewText(R.id.hub_widget_clock, OsDateTimeFormat.formatTime(context))
        views.setTextViewText(R.id.hub_widget_battery, display.batteryLine)

        val summary = if (display.isMinimalIdle) {
            context.getString(R.string.widget_ambient_hub_idle)
        } else {
            display.priorityItems.joinToString("  ·  ") { "${it.icon} ${it.label}" }
        }
        views.setTextViewText(R.id.hub_widget_priority, summary)

        if (display.mediaLine != null) {
            views.setViewVisibility(R.id.hub_widget_media, View.VISIBLE)
            views.setTextViewText(R.id.hub_widget_media, display.mediaLine)
        } else {
            views.setViewVisibility(R.id.hub_widget_media, View.GONE)
        }

        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(
                context,
                0,
                launch,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.hub_widget_root, pi)
        }
        return views
    }
}
