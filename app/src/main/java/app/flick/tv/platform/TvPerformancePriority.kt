// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.platform

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * Dedicated low-priority background dispatcher for TV launcher maintenance, IPC diffs,
 * disk cache writes, and post-first-frame warm-ups.
 *
 * Every worker sets [Process.THREAD_PRIORITY_BACKGROUND] (+10 nice) so Linux CFS
 * strictly prioritizes the UI thread and RenderThread during D-Pad navigation.
 */
object TvBackgroundDispatcher {
    private const val MIN_THREADS = 2
    private const val MAX_THREADS = 4
    private const val LOW_RAM_THRESHOLD_BYTES = 3_500_000_000L

    private val threadSeq = AtomicInteger(1)
    private val poolSize: Int by lazy {
        val isArm32Only = android.os.Build.SUPPORTED_ABIS.orEmpty().none { it.contains("64") }
        val maxMem = Runtime.getRuntime().maxMemory()
        if (isArm32Only || maxMem in 1L..LOW_RAM_THRESHOLD_BYTES / 10L) MIN_THREADS else MAX_THREADS
    }

    private val executor: ThreadPoolExecutor by lazy {
        val factory = ThreadFactory { runnable ->
            Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                runnable.run()
            }, "tv-bg-${threadSeq.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 1
            }
        }
        ThreadPoolExecutor(
            poolSize,
            poolSize,
            45L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
            factory,
        ).apply { allowCoreThreadTimeOut(true) }
    }

    val dispatcher: CoroutineDispatcher by lazy { executor.asCoroutineDispatcher() }
}

/**
 * Pre-Screensaver Smart Idle power-saving coordinator.
 *
 * While idle (before the OS screensaver takes over):
 * - Periodic background refreshes suspend on [awaitActive]
 * - Hero/wallpaper/SmartFeed carousel rotations pause
 * - Root draws a gentle dim scrim (instant wake on any D-Pad input)
 */
object TvIdlePowerController {
    data class IdleThresholds(
        val softChromeFadeSec: Int,
        val deepPowerDimSec: Int,
    )

    /**
     * Two-stage Pre-Screensaver Smart Idle timing:
     * - Stage 1 ([IdleThresholds.softChromeFadeSec], default 60s): soft chrome fade only
     * - Stage 2 ([IdleThresholds.deepPowerDimSec], default 120s): gentle screen dim + pause polling
     */
    fun resolveThresholds(configuredFadeSeconds: Int): IdleThresholds {
        val soft = if (configuredFadeSeconds > 0) configuredFadeSeconds.coerceIn(15, 300) else 60
        val deep = (soft * 2).coerceIn(maxOf(90, soft), 300)
        return IdleThresholds(softChromeFadeSec = soft, deepPowerDimSec = deep)
    }

    private val _isIdle = MutableStateFlow(false)
    val isIdle: StateFlow<Boolean> = _isIdle.asStateFlow()

    fun setIdle(idle: Boolean) {
        if (_isIdle.value != idle) {
            _isIdle.value = idle
        }
    }

    fun markActive() {
        if (_isIdle.value) {
            _isIdle.value = false
        }
    }

    /** Suspends without polling while the launcher is in Pre-Screensaver Idle mode. */
    suspend fun awaitActive() {
        if (_isIdle.value) {
            _isIdle.first { !it }
        }
    }
}

/**
 * Zero-allocation user-interaction tracker and Low-RAM throttle guard.
 *
 * Whenever available RAM is tight (`< 300 MB` or `lowMemory == true`) and the user
 * pressed a D-Pad key within [quietMs], non-critical background syncs yield so 100%
 * of CPU, GPU, and I/O bandwidth belongs to the launcher UI.
 */
object TvLowRamInteractionGuard {
    const val LOW_AVAIL_MEM_BYTES: Long = 300L * 1024L * 1024L
    const val DEFAULT_QUIET_MS: Long = 3_500L
    private const val MEM_CACHE_TTL_MS: Long = 5_000L

    private val lastInteractionMs = AtomicLong(0L)
    private val lastMemCheckMs = AtomicLong(0L)
    @Volatile
    private var cachedMemConstrained: Boolean = false

    /** Called on every D-Pad / user input event (lock-free, zero allocation). */
    fun markUserInteraction(nowMs: Long = SystemClock.elapsedRealtime()) {
        lastInteractionMs.set(nowMs)
        TvIdlePowerController.markActive()
    }

    /** Returns true if Android reports tight RAM (< 300 MB free or `lowMemory`). */
    fun isMemoryConstrained(
        context: Context?,
        nowMs: Long = SystemClock.elapsedRealtime(),
    ): Boolean {
        if (context == null) return false
        val prevCheck = lastMemCheckMs.get()
        if (prevCheck > 0L && nowMs - prevCheck < MEM_CACHE_TTL_MS) {
            return cachedMemConstrained
        }
        val constrained = runCatching {
            val am = context.applicationContext.getSystemService(ActivityManager::class.java) ?: return@runCatching false
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.lowMemory || info.availMem < LOW_AVAIL_MEM_BYTES
        }.getOrDefault(false)
        cachedMemConstrained = constrained
        lastMemCheckMs.set(nowMs)
        return constrained
    }

    /**
     * Computes remaining wait duration (in ms) before background work should resume.
     * Pure helper for deterministic unit testing.
     */
    fun remainingQuietMs(
        nowMs: Long,
        lastInteractMs: Long,
        memConstrained: Boolean,
        quietMs: Long = DEFAULT_QUIET_MS,
    ): Long {
        if (!memConstrained || lastInteractMs <= 0L || quietMs <= 0L) return 0L
        val elapsed = (nowMs - lastInteractMs).coerceAtLeast(0L)
        return (quietMs - elapsed).coerceAtLeast(0L)
    }

    /**
     * Suspends until available RAM is comfortable OR the user has been quiet for [quietMs].
     */
    suspend fun awaitIdleWindow(
        context: Context?,
        quietMs: Long = DEFAULT_QUIET_MS,
        clock: () -> Long = { SystemClock.elapsedRealtime() },
        constrainedCheck: (Long) -> Boolean = { now -> isMemoryConstrained(context, now) },
    ) {
        if (quietMs <= 0L) return
        while (true) {
            val now = clock()
            val wait = remainingQuietMs(
                nowMs = now,
                lastInteractMs = lastInteractionMs.get(),
                memConstrained = constrainedCheck(now),
                quietMs = quietMs,
            )
            if (wait <= 0L) return
            delay(wait.coerceAtMost(500L))
        }
    }

    internal fun resetForTest() {
        lastInteractionMs.set(0L)
        lastMemCheckMs.set(0L)
        cachedMemConstrained = false
        TvIdlePowerController.markActive()
    }
}
