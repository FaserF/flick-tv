package de.faserf.cinema.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Window
import java.lang.ref.WeakReference
import de.faserf.cinema.engine.mpv.DecoderHold
import de.faserf.cinema.engine.mpv.MpvPlayerEngine
import de.faserf.cinema.engine.output.DisplayInfo
import de.faserf.cinema.engine.output.DisplayMode
import de.faserf.cinema.engine.output.ExitRestoringOutputHost
import de.faserf.cinema.engine.output.ModeSwitch
import de.faserf.cinema.engine.output.OutputPlan
import de.faserf.cinema.engine.output.PauseSuppression
import de.faserf.designsystem.tv.TvDisplayQualityBridge
import de.faserf.designsystem.tv.selectBestDisplayMode
import de.faserf.ecosystem.platform.Android18PlatformCompat
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Coordinates Android display mode/AFR switching, HDR output & Dolby Vision Profile 7 conversion,
 * Fire TV / Shield [PauseSuppression], live HDMI `audio-spdif` passthrough updates, and
 * graceful post-HDR mode restoration ([HDR_EXIT_MS]).
 */
class CinemaPlaybackOutput(
    context: Context,
    private val engine: MpvPlayerEngine,
    private val window: () -> Window?,
    override val restoresBeforeExit: Boolean = true,
    private val switching: (Boolean) -> Unit = {},
) : ExitRestoringOutputHost {

    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val displays = appContext.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private var passthrough = false
    private var routeWatched = false
    private val shown = MutableStateFlow<DisplayMode?>(null)
    private var listening = false
    private var initial: DisplayMode? = null
    private var held = false
    private var hdrShown = false
    private var mediaQualityProfileApplied = false

    private val suppression = PauseSuppression()
    private val suppressionOver = Runnable { switching(held) }
    private val stopListening = Runnable {
        displays?.unregisterDisplayListener(modeListener)
        listening = false
    }

    private val routeCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = applyPassthrough()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = applyPassthrough()
    }

    private val modeListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val mode = CinemaDeviceOutput.display(appContext)?.current ?: return
            if (mode == shown.value) return
            shown.value = mode
            Log.i(TAG, "Display mode now ${mode.id} (${mode.width}x${mode.height} @ ${mode.refreshRate} Hz)")
        }
    }

    override val switchesBeforeOpen: Boolean = true

    override fun holdDecoder(): DecoderHold = engine.holdDecoder()

    override suspend fun display(): DisplayInfo {
        val info = CinemaDeviceOutput.display(appContext)
            ?: DisplayInfo(emptyList(), null, hdrSupported = false, hdrEnabled = false)
        shown.value = info.current
        if (initial == null) initial = info.current
        handler.removeCallbacks(stopListening)
        if (!listening) {
            displays?.registerDisplayListener(modeListener, handler)
            listening = true
        }
        return info
    }

    override suspend fun apply(plan: OutputPlan): Boolean {
        Log.i(TAG, "Applying output plan: $plan")
        engine.setHdrOutput(plan.hdrOutput)
        engine.setDolbyVisionConversion(plan.dolbyVisionConversion)
        if (plan.hdrOutput) {
            Android18PlatformCompat.enableUltraHdrIfSupported(window())
        }
        val mqCaps = runCatching { TvDisplayQualityBridge.probe(appContext) }.getOrNull()
        if (mqCaps?.mediaQualityServiceAvailable == true) {
            val profile = if (plan.hdr || plan.hdrOutput) "HDR" else "Cinema"
            mediaQualityProfileApplied = TvDisplayQualityBridge.selectMediaQualityProfile(appContext, profile)
        }
        val resolvedPlan = if (plan.mode == null && plan.frameRate != null && plan.frameRate > 0.0 && mqCaps != null) {
            val best = selectBestDisplayMode(mqCaps.availableModes, plan.frameRate.toFloat(), preferSeamless = true)
            if (best != null) {
                plan.copy(mode = DisplayMode(best.modeId, best.width, best.height, best.refreshRateHz.toDouble()))
            } else {
                plan
            }
        } else {
            plan
        }
        follow(resolvedPlan)
        return plan.hdrOutput
    }

    private suspend fun follow(plan: OutputPlan) {
        hdrShown = plan.hdr
        passthrough = plan.audioPassthrough
        if (passthrough && !routeWatched) {
            audio?.registerAudioDeviceCallback(routeCallback, handler)
            routeWatched = true
        } else {
            applyPassthrough()
        }

        val target = plan.mode
        if (target == null) {
            requestMode(0)
            return
        }
        cancelPendingRestore()
        val start = shown.value
        if (target.id == start?.id) {
            requestMode(target.id)
            return
        }
        if (window() == null) {
            Log.w(TAG, "No window available to switch display mode")
            return
        }
        suppress(plan.switchDelaySeconds)
        hold()
        try {
            requestMode(target.id)
            val switched = ModeSwitch.await(
                display = shown,
                target = target,
                startId = start?.id ?: NO_MODE,
                fps = plan.frameRate ?: 0.0,
                extraDelayMs = plan.switchDelaySeconds * 1_000L,
            )
            Log.i(TAG, "Display switch ${if (switched) "settled" else "timed out"}: mode ${shown.value?.id}")
            if (switched) engine.refreshDecoder()
        } finally {
            suppress(plan.switchDelaySeconds)
            release()
        }
    }

    private fun suppress(delaySeconds: Int) {
        suppression.begin(delaySeconds)
        handler.removeCallbacks(suppressionOver)
        handler.postDelayed(suppressionOver, PauseSuppression.length(delaySeconds).inWholeMilliseconds)
    }

    private fun unregisterDisplayListener() {
        handler.removeCallbacks(stopListening)
        if (listening) {
            displays?.unregisterDisplayListener(modeListener)
            listening = false
        }
    }

    override fun restore() {
        restoreInternal(keepDisplayListener = false)
    }

    private fun restoreInternal(keepDisplayListener: Boolean) {
        if (keepDisplayListener) {
            if (listening) {
                handler.removeCallbacks(stopListening)
                handler.postDelayed(stopListening, RESTORE_WATCH_MS)
            }
        } else {
            unregisterDisplayListener()
        }
        handler.removeCallbacks(suppressionOver)
        suppression.clear()
        release()
        restoreMode(window(), afterHdr = hdrShown)
        if (mediaQualityProfileApplied) {
            runCatching { TvDisplayQualityBridge.selectMediaQualityProfile(appContext, "Standard") }
            mediaQualityProfileApplied = false
        }
        if (routeWatched) {
            audio?.unregisterAudioDeviceCallback(routeCallback)
            routeWatched = false
        }
    }

    override suspend fun restoreBeforeExit() {
        val content = shown.value
        val pinned = window()?.attributes?.preferredDisplayModeId ?: 0
        restoreInternal(keepDisplayListener = true)
        try {
            if (content == null || pinned == 0 || content.id == initial?.id) return
            val left = ModeSwitch.awaitLeft(shown, content.id)
            Log.i(TAG, if (left) "Display left mode ${content.id}" else "Display stayed on mode ${content.id}")
        } finally {
            unregisterDisplayListener()
        }
    }

    private fun hold() {
        if (held) return
        held = true
        switching(true)
        engine.holdForDisplay(true)
    }

    private fun release() {
        if (held) {
            held = false
            engine.holdForDisplay(false)
        }
        switching(suppression.active)
    }

    private fun requestMode(id: Int) {
        val targetWindow = window() ?: return
        val attrs = targetWindow.attributes
        if (attrs.preferredDisplayModeId == id) return
        attrs.preferredDisplayModeId = id
        targetWindow.attributes = attrs
    }

    private fun applyPassthrough() {
        engine.setAudioPassthrough(
            if (passthrough) CinemaDeviceOutput.passthroughCodecs(appContext) else emptyList(),
        )
    }

    companion object {
        private const val TAG = "CinemaPlaybackOutput"
        private const val NO_MODE = -1
        private const val RESTORE_WATCH_MS = 10_000L
        const val HDR_EXIT_MS = 400L

        private val restoreHandler = Handler(Looper.getMainLooper())
        private var pendingRestore: Runnable? = null

        fun cancelPendingRestore() {
            pendingRestore?.let(restoreHandler::removeCallbacks)
            pendingRestore = null
        }

        fun restoreMode(window: Window?, afterHdr: Boolean) {
            cancelPendingRestore()
            if (window == null || window.attributes.preferredDisplayModeId == 0) return
            val windowRef = WeakReference(window)
            val restoreAction = Runnable {
                pendingRestore = null
                val targetWindow = windowRef.get() ?: return@Runnable
                val attrs = targetWindow.attributes
                attrs.preferredDisplayModeId = 0
                targetWindow.attributes = attrs
                Log.i(TAG, "Restored preferred display mode to system default")
            }
            if (afterHdr) {
                pendingRestore = restoreAction
                restoreHandler.postDelayed(restoreAction, HDR_EXIT_MS)
            } else {
                restoreAction.run()
            }
        }
    }
}
