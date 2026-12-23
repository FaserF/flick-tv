package de.faserf.cinema.engine.output

import android.util.Log
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Waits for an Android display mode switch request to land and settle. */
object ModeSwitch {
    const val SETTLE_MS = 2_000L
    const val WATCHDOG_MARGIN_MS = 3_000L
    const val EXIT_SETTLE_MS = 250L
    const val EXIT_WATCHDOG_MS = 3_000L

    fun landed(current: DisplayMode?, target: DisplayMode, startId: Int, fps: Double): Boolean = when {
        current == null || current.id == startId -> false
        current.id == target.id -> true
        else -> DisplayModeSelector.matchRefreshRate(current.refreshRate, fps) != null
    }

    suspend fun await(
        display: StateFlow<DisplayMode?>,
        target: DisplayMode,
        startId: Int,
        fps: Double,
        extraDelayMs: Long,
    ): Boolean {
        withTimeoutOrNull(SETTLE_MS + extraDelayMs + WATCHDOG_MARGIN_MS) {
            display.first { landed(it, target, startId, fps) }
        } ?: return landed(display.value, target, startId, fps)
        delay(SETTLE_MS + extraDelayMs)
        return landed(display.value, target, startId, fps)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun awaitLeft(display: StateFlow<DisplayMode?>, contentId: Int): Boolean =
        withTimeoutOrNull(EXIT_WATCHDOG_MS) {
            display.transformLatest { mode ->
                if (mode != null && mode.id != contentId) {
                    delay(EXIT_SETTLE_MS)
                    emit(Unit)
                }
            }.first()
        } != null
}

/**
 * Suppresses transient system pause / audio-noisy events emitted by TV boxes (Fire TV, Shield)
 * while HDMI renegotiates during a display mode switch.
 */
class PauseSuppression(private val timeSource: TimeSource = TimeSource.Monotonic) {
    private var deadline: TimeMark? = null

    fun begin(delaySeconds: Int) {
        deadline = timeSource.markNow() + length(delaySeconds)
    }

    val active: Boolean
        get() = deadline?.hasNotPassedNow() == true

    fun clear() {
        deadline = null
    }

    companion object {
        fun length(delaySeconds: Int): Duration = (2 + delaySeconds.coerceAtLeast(0) + 1).seconds
    }
}

/** Tracks display mode / HDR mutations so failed restores retry cleanly. */
class DisplayRestore {
    var modeChanged: Boolean = false
    var hdrChanged: Boolean = false
    val anyChanged: Boolean get() = modeChanged || hdrChanged

    fun restoreAll(restoreHdr: () -> Boolean, restoreMode: () -> Boolean) {
        if (hdrChanged) hdrChanged = !restored("system HDR", restoreHdr)
        if (modeChanged) modeChanged = !restored("display mode", restoreMode)
    }

    private fun restored(what: String, restore: () -> Boolean): Boolean {
        val accepted = try {
            restore()
        } catch (error: Exception) {
            Log.w(TAG, "Restoring $what failed; will retry", error)
            return false
        }
        if (accepted) Log.i(TAG, "Restored $what") else Log.w(TAG, "$what restore refused; will retry")
        return accepted
    }

    private companion object {
        const val TAG = "DisplayRestore"
    }
}
