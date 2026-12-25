// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import java.util.concurrent.ConcurrentHashMap

/** Captured hardware button metadata emitted by the Live Button Recorder. */
data class CapturedKeyEvent(
    val keyCode: Int,
    val scanCode: Int,
    val deviceName: String = "",
)

/** Runtime context snapshot evaluated against [ButtonConstraint]s. */
data class ButtonEvalContext(
    val foregroundPackage: String,
    val isTv: Boolean,
    val screenOn: Boolean = true,
    val mediaPlaying: Boolean = false,
)

/**
 * Pure Kotlin state machine for Universal Button & Key Mapper.
 * Handles hardware KeyCode/ScanCode matching, Single/Double/Long press detection,
 * OEM app-launch interception with anti-loop bypass, constraints, and Live Recording.
 */
class ButtonMapperEngine {
    private val lastTapDownMs = ConcurrentHashMap<String, Long>()
    private val lastTapUpMs = ConcurrentHashMap<String, Long>()
    private val pendingSingleKey = ConcurrentHashMap<String, Long>()
    private val bypassedPackagesUntilMs = ConcurrentHashMap<String, Long>()
    private val lastOemInterceptMs = ConcurrentHashMap<String, Long>()

    @Volatile
    private var liveRecorderCallback: ((CapturedKeyEvent) -> Unit)? = null

    val isRecording: Boolean get() = liveRecorderCallback != null

    fun startRecording(onCaptured: (CapturedKeyEvent) -> Unit) {
        liveRecorderCallback = onCaptured
    }

    fun stopRecording() {
        liveRecorderCallback = null
    }

    /** Allows a package to open without OEM-intercept redirecting for [durationMs]. */
    fun allowPackageTemporarily(pkg: String, nowMs: Long, durationMs: Long = 10_000L) {
        if (pkg.isBlank()) return
        bypassedPackagesUntilMs[pkg] = nowMs + durationMs.coerceAtLeast(1_000L)
    }

    /** Processes a hardware key event; returns the matched [ButtonRule] if consumed. */
    fun onKeyEvent(
        config: ButtonMapperConfig,
        keyCode: Int,
        scanCode: Int,
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long,
        ctx: ButtonEvalContext,
        deviceName: String = "",
    ): ButtonRule? {
        if (isDown && repeatCount == 0) {
            liveRecorderCallback?.let { cb ->
                liveRecorderCallback = null
                cb(CapturedKeyEvent(keyCode = keyCode, scanCode = scanCode, deviceName = deviceName))
                return null
            }
        }
        if (!config.enabled) return null

        val candidates = config.rules.filter { rule ->
            rule.enabled &&
                rule.trigger.matchesKey(keyCode, scanCode) &&
                rule.constraint.matches(ctx)
        }
        if (candidates.isEmpty()) return null

        val sig = "${keyCode}_$scanCode"
        if (isDown) {
            if (repeatCount == 0) lastTapDownMs[sig] = nowMs
            val longRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.LONG }
            if (longRule != null) {
                val downAt = lastTapDownMs[sig] ?: nowMs
                if (nowMs - downAt >= longRule.trigger.longPressDelayMs) {
                    lastTapDownMs.remove(sig)
                    pendingSingleKey.remove(sig)
                    return longRule
                }
            }
            return null
        }

        // ACTION_UP
        val downAt = lastTapDownMs.remove(sig) ?: nowMs
        val heldMs = nowMs - downAt
        val longRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.LONG }
        if (longRule != null && heldMs >= longRule.trigger.longPressDelayMs) {
            pendingSingleKey.remove(sig)
            return longRule
        }

        val doubleRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.DOUBLE }
        val prevUp = lastTapUpMs[sig]
        lastTapUpMs[sig] = nowMs
        if (doubleRule != null && prevUp != null && (nowMs - prevUp) <= doubleRule.trigger.doublePressWindowMs) {
            lastTapUpMs.remove(sig)
            pendingSingleKey.remove(sig)
            return doubleRule
        }

        return candidates.firstOrNull { it.trigger.pressType == ButtonPressType.SINGLE }
    }

    /** Evaluates an OEM vendor app-launch window transition (e.g. TCL remote buttons). */
    fun onWindowPackageChanged(
        config: ButtonMapperConfig,
        pkg: String,
        nowMs: Long,
        ctx: ButtonEvalContext,
        debounceMs: Long = 900L,
    ): ButtonRule? {
        if (!config.enabled || pkg.isBlank()) return null
        val bypassUntil = bypassedPackagesUntilMs[pkg] ?: 0L
        if (nowMs < bypassUntil) return null

        val lastIntercept = lastOemInterceptMs[pkg] ?: 0L
        if (nowMs - lastIntercept < debounceMs) return null

        val match = config.rules.firstOrNull { rule ->
            rule.enabled &&
                rule.trigger.oemInterceptPackage.isNotBlank() &&
                rule.trigger.oemInterceptPackage.equals(pkg, ignoreCase = true) &&
                rule.constraint.matches(ctx)
        } ?: return null

        lastOemInterceptMs[pkg] = nowMs
        return match
    }

    companion object {
        /** Resolves the first available launch target from a [ButtonAction.launchTargets] chain. */
        fun resolveLaunchTarget(
            targets: List<String>,
            isPackageInstalled: (String) -> Boolean,
        ): String? = targets.firstOrNull { raw ->
            val trimmed = raw.trim()
            when {
                trimmed.startsWith("virtual:") -> trimmed.removePrefix("virtual:").isNotBlank()
                trimmed.startsWith("package:") -> isPackageInstalled(trimmed.removePrefix("package:"))
                else -> false
            }
        }
    }
}

private fun ButtonTrigger.matchesKey(eventKeyCode: Int, eventScanCode: Int): Boolean {
    if (keyCode == 0 && scanCode == 0) return false
    val keyOk = keyCode == 0 || keyCode == eventKeyCode
    val scanOk = scanCode == 0 || scanCode == eventScanCode
    return keyOk && scanOk
}

private fun ButtonConstraint.matches(ctx: ButtonEvalContext): Boolean {
    if (screenOnOnly && !ctx.screenOn) return false
    if (mediaPlayingOnly && !ctx.mediaPlaying) return false
    when (deviceFilter) {
        ButtonDeviceFilter.TV -> if (!ctx.isTv) return false
        ButtonDeviceFilter.PHONE -> if (ctx.isTv) return false
        ButtonDeviceFilter.ALL -> Unit
    }
    if (onlyInPackages.isNotEmpty() && ctx.foregroundPackage !in onlyInPackages) return false
    if (exceptInPackages.isNotEmpty() && ctx.foregroundPackage in exceptInPackages) return false
    return true
}
