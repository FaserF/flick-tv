package de.faserf.cinema.engine.mpv

/**
 * Manages the `Surface.setFrameRate` vote on the active video Surface.
 * Single-threaded by caller discipline.
 */
internal class SurfaceFrameRateVote<S : Any>(private val setFrameRate: (S, Float) -> Unit) {
    private var surface: S? = null
    private var frameRate = 0f
    private var speed = 1f
    private var started = false
    private var voted = 0f

    fun onSurfaceChanged(surface: S?) {
        if (this.surface === surface) return
        clear()
        this.surface = surface
        update(force = true)
    }

    fun revote() {
        update(force = true)
    }

    fun onFrameRate(fps: Float) {
        val next = if (fps.isFinite() && fps > 0f) fps else 0f
        if (frameRate == next) return
        frameRate = next
        update(force = false)
    }

    fun onPlaybackSpeed(speed: Float) {
        val next = if (speed.isFinite() && speed > 0f) speed else 1f
        if (this.speed == next) return
        this.speed = next
        update(force = false)
    }

    fun onRunning(running: Boolean) {
        if (started == running) return
        started = running
        if (running) update(force = false) else clear()
    }

    private fun update(force: Boolean) {
        val target = surface ?: return
        val rate = if (started && frameRate > 0f) frameRate * speed else 0f
        if (!force && rate == voted) return
        voted = rate
        setFrameRate(target, rate)
    }

    private fun clear() {
        val target = surface ?: return
        if (voted == 0f) return
        voted = 0f
        setFrameRate(target, 0f)
    }
}
