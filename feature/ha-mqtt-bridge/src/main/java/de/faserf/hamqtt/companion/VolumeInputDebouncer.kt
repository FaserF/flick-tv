// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import java.util.concurrent.ConcurrentHashMap

/**
 * Prevents ghost double-step volume jumps (+2 / -2) caused by duplicate CEC/IR/MQTT/virtual-remote
 * triggers firing for a single physical press within a short window.
 */
object VolumeInputDebouncer {
    const val DEFAULT_WINDOW_MS = 140L
    private val VOLUME_KEYS = setOf("VOLUME_UP", "VOLUME_DOWN", "MUTE", "VOLUME_MUTE")
    private val lastDispatchMs = ConcurrentHashMap<String, Long>()

    fun shouldAllow(
        keyName: String,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): Boolean {
        val norm = keyName.trim().uppercase()
        if (norm !in VOLUME_KEYS) return true
        val prev = lastDispatchMs[norm]
        if (prev != null && nowMs >= prev && (nowMs - prev) < windowMs) {
            return false
        }
        lastDispatchMs[norm] = nowMs
        return true
    }

    fun resetForTests() {
        lastDispatchMs.clear()
    }
}
