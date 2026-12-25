// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import android.view.Surface
import com.edde746.mpv.MpvPlaceholderSurface
import com.edde746.mpv.MpvPlayer
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages Android video/OSD [Surface] lifecycles, placeholder fallback surface,
 * seamless frame-rate voting, and surface rebinding for [MpvPlayerEngine].
 */
internal class MpvSurfaceController(
    private val osdRenderScale: Double,
    private val submit: (label: String, action: (MpvPlayer) -> Unit) -> Unit,
    private val currentVoProvider: () -> String?,
) {
    private val videoGenCounter = AtomicLong(0L)
    private val osdGenCounter = AtomicLong(0L)
    private val frameRateVote = SurfaceFrameRateVote<Surface> { surface, rate ->
        MpvTrackAndAudioOps.applySurfaceFrameRate(surface, rate)
    }

    @Volatile private var placeholder: MpvPlaceholderSurface? = null
    @Volatile private var videoSurface: Surface? = null
    @Volatile private var osdSurface: Surface? = null
    @Volatile var videoView: MpvVideoView? = null
        private set

    fun initPlaceholder() {
        placeholder = runCatching { MpvPlaceholderSurface.create() }.getOrNull()
    }

    fun closePlaceholder() {
        placeholder?.close()
        placeholder = null
    }

    fun onStateChanged(state: EngineState, heldForDisplay: Boolean) {
        frameRateVote.onFrameRate((state.video?.fps ?: 0.0).toFloat())
        frameRateVote.onPlaybackSpeed(state.speed.toFloat())
        frameRateVote.onRunning(state.loaded && !state.paused && !heldForDisplay)
    }

    fun applySurfaceHints(hints: SurfaceHints) {
        videoView?.post { videoView?.applySurfaceHints(hints) }
    }

    fun attach(view: MpvVideoView, hints: SurfaceHints) {
        videoView = view
        view.setOsdRenderScale(osdRenderScale)
        view.applySurfaceHints(hints)
        view.setHostListener(object : MpvVideoView.HostListener {
            override fun onVideoSurfaceAvailable(surface: Surface, width: Int, height: Int) {
                videoSurface = surface
                frameRateVote.onSurfaceChanged(surface)
                rebindSurfaces()
            }

            override fun onVideoSurfaceChanged(width: Int, height: Int) {
                submit("surface-size") { p -> p.setProperty("android-surface-size", "${width}x$height") }
            }

            override fun onVideoSurfaceDestroyed() {
                videoSurface = null
                frameRateVote.onSurfaceChanged(null)
                rebindSurfaces()
            }

            override fun onOsdSurfaceAvailable(surface: Surface, width: Int, height: Int) {
                osdSurface = surface
                rebindSurfaces()
            }

            override fun onOsdSurfaceDestroyed() {
                osdSurface = null
                rebindSurfaces()
            }
        })
    }

    fun detach(view: MpvVideoView) {
        if (videoView === view) {
            view.setHostListener(null)
            videoView = null
            videoSurface = null
            osdSurface = null
            frameRateVote.onSurfaceChanged(null)
            rebindSurfaces()
        }
    }

    fun rebindSurfaces() {
        submit("attach-surfaces") { p ->
            val targetVideo = videoSurface?.takeIf(Surface::isValid)
                ?: placeholder?.surface?.takeIf(Surface::isValid)
                ?: return@submit
            val targetOsd = osdSurface?.takeIf(Surface::isValid)
            p.attachSurfaces(
                surface = targetVideo,
                osdSurface = targetOsd,
                videoGeneration = videoGenCounter.incrementAndGet(),
                osdGeneration = osdGenCounter.incrementAndGet(),
                videoOutput = currentVoProvider(),
            )
        }
    }
}
