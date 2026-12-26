// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import kotlin.math.abs
import kotlin.math.roundToInt

data class DisplayModeSnapshot(
    val width: Int,
    val height: Int,
    val refreshHz: Double,
    val deviceName: String = "",
)

/**
 * Pure refresh-rate matching planner paired with [DisplayRecovery] so abnormal exits
 * always restore the desktop's original refresh rate on next launch.
 */
object WindowsDisplayMatching {
    private const val TAG = "WindowsDisplayMatching"
    private const val DEFAULT_TOLERANCE_HZ = 0.25

    fun pickBestRefreshHz(
        videoFps: Double,
        supportedHz: List<Double>,
        toleranceHz: Double = DEFAULT_TOLERANCE_HZ,
    ): Double? {
        if (videoFps <= 0.0 || supportedHz.isEmpty()) return null
        val exact = supportedHz.firstOrNull { abs(it - videoFps) <= toleranceHz }
        if (exact != null) return exact
        // Prefer exact integer multiples (e.g., 24 -> 48/72/120 Hz, 25 -> 50/100 Hz)
        val multiples = supportedHz.filter { hz ->
            val ratio = hz / videoFps
            ratio >= 1.9 && abs(ratio - ratio.roundToInt()) <= 0.02
        }
        return multiples.minOrNull()
    }

    fun applyMatch(
        videoFps: Double,
        current: DisplayModeSnapshot,
        supportedHz: List<Double>,
        recoveryBackend: DisplayRecovery.Backend = LauncherWindowsSupport.RecoveryBackend,
        modeApplier: (Double) -> Boolean,
    ): Double? {
        val targetHz = pickBestRefreshHz(videoFps, supportedHz) ?: return null
        if (abs(targetHz - current.refreshHz) <= 0.05) return current.refreshHz
        runCatching {
            recoveryBackend.savePending(current.refreshHz.roundToInt())
        }.onFailure { DesktopLog.w(TAG, it) { "Unable to persist display recovery state" } }
        val ok = runCatching { modeApplier(targetHz) }.getOrDefault(false)
        return if (ok) targetHz else null
    }

    fun restoreOriginal(
        original: DisplayModeSnapshot,
        recoveryBackend: DisplayRecovery.Backend = LauncherWindowsSupport.RecoveryBackend,
        modeApplier: (Double) -> Boolean,
    ): Boolean {
        val ok = runCatching { modeApplier(original.refreshHz) }.getOrDefault(false)
        if (ok) runCatching { recoveryBackend.clearPending() }
        return ok
    }
}
