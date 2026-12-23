package de.faserf.cinema.engine.output

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Selects the optimal Android display mode for a video's frame rate and (on TV) resolution.
 */
object DisplayModeSelector {
    const val RATE_TOLERANCE = 0.1
    const val MAX_CADENCE_PERIOD = 4
    const val CADENCE_TOLERANCE = 0.05
    internal val HALF_RATE_FPS = 24.5..30.5
    private const val PRECISE_RATE_ERROR = 0.005
    const val MIN_MATCHED_SHORT_SIDE = 720

    data class RefreshRateMatch(val reason: String, val priority: Int, val error: Double, val multiple: Int)
    data class Selection(val mode: DisplayMode, val reason: String)
    data class Cadence(val period: Int, val drift: Double)

    private data class Candidate(val mode: DisplayMode, val match: RefreshRateMatch)
    private data class CadenceCandidate(val mode: DisplayMode, val cadence: Cadence)

    fun matchRefreshRate(refreshRate: Double, fps: Double): RefreshRateMatch? {
        if (refreshRate <= 0.0 || fps <= 0.0) return null
        val exactError = abs(refreshRate - fps)
        if (exactError < RATE_TOLERANCE) {
            return RefreshRateMatch("exact", priority = 0, error = exactError, multiple = 1)
        }
        val multiple = (refreshRate / fps).roundToInt()
        if (multiple > 1) {
            val multipleError = abs(refreshRate - fps * multiple)
            if (multipleError < RATE_TOLERANCE * multiple) {
                return RefreshRateMatch("${multiple}x", priority = 1, error = multipleError, multiple = multiple)
            }
        }
        return null
    }

    private fun rateRanking(fps: Double, current: DisplayMode): Comparator<Candidate> {
        if (fps in HALF_RATE_FPS) return halfRateRanking(current)
        return compareBy<Candidate> { it.match.priority }
            .thenBy { it.match.priority != 0 && it.mode.id != current.id }
            .thenByDescending { it.match.multiple }
            .thenBy { it.match.error }
            .thenBy { it.mode.id != current.id }
    }

    private fun halfRateRanking(current: DisplayMode): Comparator<Candidate> =
        compareBy<Candidate> { it.match.error / it.match.multiple >= PRECISE_RATE_ERROR }
            .thenBy { it.match.multiple == 1 }
            .thenBy { it.mode.id != current.id }
            .thenBy { it.match.multiple }
            .thenBy { it.match.error }

    fun cadence(refreshRate: Double, fps: Double): Cadence? {
        if (refreshRate <= 0.0 || fps <= 0.0) return null
        val ratio = refreshRate / fps
        if (ratio < 1.0) return null
        for (period in 2..MAX_CADENCE_PERIOD) {
            val vsyncs = ratio * period
            val rounded = vsyncs.roundToInt()
            val error = abs(vsyncs - rounded)
            if (error >= CADENCE_TOLERANCE) continue
            return Cadence(period = if (rounded % period == 0) 1 else period, drift = error / period)
        }
        return null
    }

    private fun shortestCadence(fps: Double, current: DisplayMode, modes: Sequence<DisplayMode>): CadenceCandidate? =
        modes
            .mapNotNull { mode -> cadence(mode.refreshRate, fps)?.let { CadenceCandidate(mode, it) } }
            .minWithOrNull(
                compareBy<CadenceCandidate> { it.cadence.period }
                    .thenBy { it.mode.id != current.id }
                    .thenBy { it.cadence.drift }
                    .thenByDescending { it.mode.refreshRate },
            )

    fun findBestMode(
        fps: Double,
        current: DisplayMode,
        modes: List<DisplayMode>,
        videoWidth: Int,
        videoHeight: Int,
        matchResolution: Boolean,
    ): Selection? {
        if (matchResolution && videoWidth > 0 && videoHeight > 0) {
            resolutionMatch(fps, current, modes, videoWidth, videoHeight)?.let { return it }
        }
        return cadenceMatch(fps, current, modes, videoWidth, videoHeight)
    }

    private fun resolutionMatch(
        fps: Double,
        current: DisplayMode,
        modes: List<DisplayMode>,
        videoWidth: Int,
        videoHeight: Int,
    ): Selection? {
        val containing = modes.filter { it.width >= videoWidth && it.height >= videoHeight }
        if (containing.isEmpty()) return null
        val candidates = containing.filter { it.shortSide >= MIN_MATCHED_SHORT_SIDE }.ifEmpty { containing }
        val buckets = candidates.groupBy { it.area }.entries.sortedBy { it.key }.map { it.value }
        val bucket = buckets.first()
        if (fps > 0.0) {
            for (sized in buckets) {
                sized.mapNotNull { mode -> matchRefreshRate(mode.refreshRate, fps)?.let { Candidate(mode, it) } }
                    .minWithOrNull(rateRanking(fps, current))
                    ?.let { return Selection(it.mode, "resolution + ${it.match.reason} rate, error=${it.match.error}") }
            }
            shortestCadence(fps, current, bucket.asSequence())
                ?.let { return Selection(it.mode, "resolution + ${it.cadence.period}-frame cadence") }
        }
        return bucket.minWithOrNull(
            compareBy<DisplayMode> { abs(it.refreshRate - current.refreshRate) }
                .thenByDescending { it.refreshRate },
        )?.let { Selection(it, "resolution only") }
    }

    private fun cadenceMatch(
        fps: Double,
        current: DisplayMode,
        modes: List<DisplayMode>,
        videoWidth: Int,
        videoHeight: Int,
    ): Selection? {
        val sameResolution = modes.asSequence().filter { it.width == current.width && it.height == current.height }
        sameResolution.mapNotNull { mode -> matchRefreshRate(mode.refreshRate, fps)?.let { Candidate(mode, it) } }
            .minWithOrNull(rateRanking(fps, current))
            ?.let { return Selection(it.mode, "${it.match.reason}, error=${it.match.error}") }
        if (videoWidth > 0 && videoHeight > 0) {
            modes.asSequence()
                .filter { it.width >= videoWidth && it.height >= videoHeight }
                .mapNotNull { mode -> matchRefreshRate(mode.refreshRate, fps)?.let { Candidate(mode, it) } }
                .minWithOrNull(compareBy<Candidate> { abs(it.mode.area - current.area) }.then(rateRanking(fps, current)))
                ?.let { return Selection(it.mode, "${it.match.reason}, error=${it.match.error}") }
        }
        val currentPeriod = cadence(current.refreshRate, fps)?.period ?: Int.MAX_VALUE
        return shortestCadence(fps, current, sameResolution)
            ?.takeIf { it.cadence.period < currentPeriod }
            ?.let { Selection(it.mode, "${it.cadence.period}-frame cadence") }
    }

    private val DisplayMode.area: Long get() = width.toLong() * height
    private val DisplayMode.shortSide: Int get() = minOf(width, height)
}
