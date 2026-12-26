// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Handles Snooze 24h and Skip Version actions from [LauncherUpdateNotifier] notifications. */
class UpdateNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            LauncherUpdateNotifier.ACTION_SNOOZE_24H -> LauncherUpdateNotifier.handleSnooze(context)
            LauncherUpdateNotifier.ACTION_SKIP_VERSION -> {
                val version = intent.getStringExtra(LauncherUpdateNotifier.EXTRA_VERSION).orEmpty()
                LauncherUpdateNotifier.handleSkip(context, version)
            }
        }
    }
}
