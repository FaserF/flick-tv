// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.AutomationRule
import de.faserf.automation.TriggerSpec
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Zero-polling idle timer for [TriggerSpec.BootOrWakeIdle].
 *
 * Arms one coroutine timer per distinct configured `idleSeconds` only when an enabled rule
 * listens for that event kind (`"boot"` or `"wake"`). Any user interaction cancels all timers.
 */
object BootIdleMonitor {
    private const val TAG = "BootIdleMonitor"

    private val lock = Any()
    private val pendingJobs = mutableListOf<Job>()

    @Volatile
    var lastInteractionMs: Long = 0L
        private set

    fun requiredDelaysSeconds(kind: String, rules: List<AutomationRule>): List<Int> =
        rules.asSequence()
            .filter { it.enabled }
            .flatMap { it.triggers.asSequence() }
            .filterIsInstance<TriggerSpec.BootOrWakeIdle>()
            .filter { t ->
                (kind == "boot" && t.onBoot) || (kind == "wake" && t.onScreenWake)
            }
            .map { it.idleSeconds.coerceAtLeast(1) }
            .distinct()
            .sorted()
            .toList()

    fun arm(
        kind: String,
        rules: List<AutomationRule>,
        scope: CoroutineScope,
        onElapsed: (kind: String, idleSeconds: Int) -> Unit,
    ): Int {
        cancel("rearm:$kind")
        val delays = requiredDelaysSeconds(kind, rules)
        if (delays.isEmpty()) return 0
        synchronized(lock) {
            for (sec in delays) {
                val job = scope.launch {
                    delay(sec * 1_000L)
                    FaserfLogger.i(TAG, "Idle timer elapsed: kind=$kind idleSeconds=$sec")
                    onElapsed(kind, sec)
                }
                pendingJobs.add(job)
            }
        }
        FaserfLogger.i(TAG, "Armed ${delays.size} idle timer(s) for $kind: ${delays}s")
        return delays.size
    }

    fun recordInteraction(reason: String, nowMs: Long = System.currentTimeMillis()) {
        lastInteractionMs = nowMs
        cancel(reason)
    }

    fun cancel(reason: String) {
        val toCancel: List<Job>
        synchronized(lock) {
            if (pendingJobs.isEmpty()) return
            toCancel = pendingJobs.toList()
            pendingJobs.clear()
        }
        toCancel.forEach { it.cancel() }
        FaserfLogger.d(TAG, "Cancelled ${toCancel.size} pending idle timer(s): $reason")
    }

    fun hasPendingTimers(): Boolean = synchronized(lock) { pendingJobs.any { it.isActive } }
}
