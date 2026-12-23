package de.faserf.cinema.engine.mpv

import android.content.ComponentCallbacks2

/**
 * Memory-aware demuxer cache sizing with gradual recovery after Android trim-memory events.
 */
data class DemuxerBudget(val maxBytes: Long, val maxBackBytes: Long) {
    val totalBytes: Long get() = maxBytes + maxBackBytes

    fun narrowedTo(wanted: DemuxerBudget): DemuxerBudget = DemuxerBudget(
        maxBytes = minOf(maxBytes, wanted.maxBytes),
        maxBackBytes = minOf(maxBackBytes, wanted.maxBackBytes),
    )

    fun widenedToward(steady: DemuxerBudget): DemuxerBudget? = when {
        maxBytes < steady.maxBytes -> {
            val rung = AHEAD_RUNGS.firstOrNull { it > maxBytes } ?: steady.maxBytes
            copy(maxBytes = minOf(rung, steady.maxBytes))
        }
        maxBackBytes < steady.maxBackBytes -> copy(maxBackBytes = steady.maxBackBytes)
        else -> null
    }

    fun canWiden(next: DemuxerBudget, availMemBytes: Long, thresholdBytes: Long, lowMemory: Boolean): Boolean {
        if (lowMemory) return false
        val threshold = if (thresholdBytes > 0L) thresholdBytes else UNKNOWN_THRESHOLD_BYTES
        return availMemBytes - threshold >= RESTORE_HEADROOM_FACTOR * (next.totalBytes - totalBytes)
    }

    companion object {
        private const val MIB = 1024L * 1024L
        private val AHEAD_RUNGS = listOf(32L * MIB, 64L * MIB, 100L * MIB)
        const val RESTORE_POLL_MS = 30_000L
        const val RESTORE_QUIET_MS = 60_000L
        private const val RESTORE_HEADROOM_FACTOR = 4L
        private const val UNKNOWN_THRESHOLD_BYTES = 256L * MIB
        private const val CRITICAL_AHEAD_BYTES = 32L * MIB
        private const val CRITICAL_AHEAD_SECONDS = 6L
        private const val MIN_MEASURABLE_CACHE_SECONDS = 1.0
        private const val TIGHT_MEMORY_BYTES = 1536L * MIB
        private const val MID_MEMORY_BYTES = 2560L * MIB

        fun forDeviceMemory(totalMemBytes: Long): DemuxerBudget? = when {
            totalMemBytes <= 0L -> null
            totalMemBytes < TIGHT_MEMORY_BYTES -> DemuxerBudget(32L * MIB, 16L * MIB)
            totalMemBytes < MID_MEMORY_BYTES -> DemuxerBudget(64L * MIB, 32L * MIB)
            else -> null
        }

        fun streamRingCapBytes(totalMemBytes: Long): Long = when {
            totalMemBytes <= 0L -> 64L * MIB
            totalMemBytes < TIGHT_MEMORY_BYTES -> 32L * MIB
            totalMemBytes < MID_MEMORY_BYTES -> 64L * MIB
            else -> 128L * MIB
        }

        fun forTrimLevel(steady: DemuxerBudget, level: Int, streamByteRate: Long = 0L): DemuxerBudget? {
            @Suppress("DEPRECATION")
            return when (level) {
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
                -> DemuxerBudget(
                    maxBytes = minOf(maxOf(CRITICAL_AHEAD_BYTES, streamByteRate * CRITICAL_AHEAD_SECONDS), steady.maxBytes),
                    maxBackBytes = 0L,
                )
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
                ComponentCallbacks2.TRIM_MEMORY_MODERATE,
                -> steady.copy(maxBackBytes = 0L)
                else -> null
            }
        }

        fun streamByteRate(cachedBytes: Long, cachedSeconds: Double, fileBytes: Long, fileSeconds: Double): Long {
            val cached = if (cachedBytes > 0L && cachedSeconds >= MIN_MEASURABLE_CACHE_SECONDS) {
                (cachedBytes / cachedSeconds).toLong()
            } else {
                0L
            }
            val average = if (fileBytes > 0L && fileSeconds > 0.0) (fileBytes / fileSeconds).toLong() else 0L
            return maxOf(cached, average)
        }
    }
}
