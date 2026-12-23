package de.faserf.cinema.engine.mpv

/**
 * Display hints applied to the video SurfaceView.
 * When [sdr] is true on API 35+, `SurfaceView.setDesiredHdrHeadroom(1f)` caps output to SDR.
 */
internal data class SurfaceHints(val sdr: Boolean = false) {
    companion object {
        val NONE: SurfaceHints = SurfaceHints()
    }
}
