// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressPointSpec
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest

/**
 * Publishes Android 16 / 17 QPR3 / 18 segmented `ProgressStyle` Live Updates for
 * multi-step automation routine runs and cleanly demotes them on completion.
 */
internal object RoutineLiveProgressNotifier {
    fun notificationIdFor(ruleId: String): Int = 7100 + (ruleId.hashCode() and 0x0FFF)

    fun publishStep(
        context: Context,
        ruleId: String,
        ruleName: String,
        stepIndex: Int,
        totalSteps: Int,
    ) {
        if (totalSteps < 2) return
        val currentStep = (stepIndex + 1).coerceIn(1, totalSteps)
        val clampedTotal = totalSteps.coerceAtMost(8)
        val scaledProgress = if (totalSteps > clampedTotal) {
            ((currentStep * clampedTotal) / totalSteps).coerceIn(1, clampedTotal)
        } else {
            currentStep
        }
        val segments = List(clampedTotal) { ProgressSegmentSpec(length = 1) }
        val points = (1 until clampedTotal).map { ProgressPointSpec(position = it) }
        runCatching {
            RichNotificationDispatcher.publish(
                context,
                RichNotificationRequest(
                    channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                    notificationId = notificationIdFor(ruleId),
                    groupKey = "live_updates:routines",
                    title = ruleName.ifBlank { "Routine" },
                    body = "Step $currentStep/$totalSteps",
                    ongoing = true,
                    silent = true,
                    progress = scaledProgress,
                    progressMax = clampedTotal,
                    promotedShortText = "$currentStep/$totalSteps",
                    actionReceiverPackage = context.packageName,
                    progressSegments = segments,
                    progressPoints = points,
                ),
            )
        }
    }

    fun finish(context: Context, ruleId: String) {
        runCatching {
            RichNotificationDispatcher.endLiveUpdate(context, notificationIdFor(ruleId), cancelAfter = true)
        }
    }
}
