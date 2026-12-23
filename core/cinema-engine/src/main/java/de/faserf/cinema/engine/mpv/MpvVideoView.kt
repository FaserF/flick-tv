package de.faserf.cinema.engine.mpv

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout

/**
 * Dual-surface Android view hosting mpv's hardware video plane (`SurfaceView`)
 * and separate subtitle/OSD overlay plane (`SurfaceView`).
 */
class MpvVideoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    interface HostListener {
        fun onVideoSurfaceAvailable(surface: Surface, width: Int, height: Int)
        fun onVideoSurfaceChanged(width: Int, height: Int)
        fun onVideoSurfaceDestroyed()
        fun onOsdSurfaceAvailable(surface: Surface, width: Int, height: Int)
        fun onOsdSurfaceDestroyed()
    }

    val videoSurfaceView: SurfaceView = SurfaceView(context).apply {
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                applySurfaceHints(currentHints)
                listener?.onVideoSurfaceAvailable(holder.surface, width, height)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                listener?.onVideoSurfaceChanged(width, height)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                listener?.onVideoSurfaceDestroyed()
            }
        })
    }

    val osdSurfaceView: SurfaceView = SurfaceView(context).apply {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                applyOsdRenderScale()
                listener?.onOsdSurfaceAvailable(holder.surface, width, height)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                applyOsdRenderScale()
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                listener?.onOsdSurfaceDestroyed()
            }
        })
    }

    private var listener: HostListener? = null
    private var currentHints: SurfaceHints = SurfaceHints.NONE
    private var osdRenderScale: Double = 1.0

    init {
        val fillParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)
        addView(videoSurfaceView, fillParams)
        addView(osdSurfaceView, fillParams)
    }

    fun setHostListener(hostListener: HostListener?) {
        listener = hostListener
        if (hostListener != null) {
            if (videoSurfaceView.holder.surface.isValid) {
                hostListener.onVideoSurfaceAvailable(videoSurfaceView.holder.surface, width, height)
            }
            if (osdSurfaceView.holder.surface.isValid) {
                hostListener.onOsdSurfaceAvailable(osdSurfaceView.holder.surface, width, height)
            }
        }
    }

    fun setOsdRenderScale(scale: Double) {
        osdRenderScale = scale.coerceIn(0.1, 1.0)
        applyOsdRenderScale()
    }

    internal fun applySurfaceHints(hints: SurfaceHints) {
        currentHints = hints
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val headroom = if (hints.sdr) 1.0f else 0.0f
            videoSurfaceView.setDesiredHdrHeadroom(headroom)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyOsdRenderScale()
    }

    private fun applyOsdRenderScale() {
        val fixed = osdPlaneFixedSize(width, height, osdRenderScale)
        if (fixed != null) {
            osdSurfaceView.holder.setFixedSize(fixed.width, fixed.height)
        } else {
            osdSurfaceView.holder.setSizeFromLayout()
        }
    }
}
