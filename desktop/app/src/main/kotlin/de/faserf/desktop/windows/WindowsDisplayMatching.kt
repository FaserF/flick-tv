package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A progressive display mode available on the active monitor. */
data class DisplayMode(val id: Int, val width: Int, val height: Int, val refreshRate: Double) {
    fun describe(): String = "${width}x$height@${"%.3f".format(Locale.ROOT, refreshRate)}"
}

/** Snapshot of the display hosting the player window. */
data class DisplayInfo(
    val modes: List<DisplayMode>,
    val current: DisplayMode?,
    val hdrSupported: Boolean,
    val hdrEnabled: Boolean,
)

/** Computed display output plan for the current media item. */
data class OutputPlan(
    val frameRate: Double?,
    val mode: DisplayMode?,
    val enableHdr: Boolean,
    val hdr: Boolean,
    val hdrOutput: Boolean,
    val audioPassthrough: Boolean,
    val switchDelaySeconds: Int = 0,
)

/** Display capabilities reported to settings UI. */
data class DeviceFeatures(val hdr: Boolean, val audioPassthrough: Boolean)

/** Engine callbacks invoked while applying display plans. */
interface DisplayOutputSink {
    fun holdForDisplay(hold: Boolean)
    fun setDisplayFps(fps: Double?)
    fun setHdrOutput(enabled: Boolean, done: (Boolean) -> Unit = {})
    fun setSdrWhite(nits: Double?)
    fun setAudioPassthrough(enabled: Boolean)
}

/** Host bridge used by playback controllers to read, apply, and restore display state. */
interface PlaybackOutputHost {
    suspend fun display(): DisplayInfo
    suspend fun apply(plan: OutputPlan): Boolean
    fun restore()
}

/** Tracks which display attributes were modified so restore runs HDR-first, then mode. */
class DisplayRestore(var modeChanged: Boolean = false, var hdrChanged: Boolean = false) {
    val anyChanged: Boolean get() = modeChanged || hdrChanged

    fun restoreAll(restoreHdr: () -> Boolean, restoreMode: () -> Boolean) {
        if (hdrChanged) restoreHdr()
        if (modeChanged) restoreMode()
    }
}

/**
 * Runs [switch] on the [display] thread, waits [settle] if switched, and always invokes [release]
 * so a cancelled plan never leaves playback permanently held.
 */
suspend fun heldSwitch(
    display: CoroutineDispatcher,
    switch: () -> Boolean,
    settle: suspend () -> Unit,
    release: () -> Unit,
) {
    try {
        if (withContext(display) { switch() }) settle()
    } finally {
        release()
    }
}

/**
 * Refresh-rate matching and Windows HDR dynamic range manager.
 *
 * Serializes reads, switches, restores, and crash-recovery checks onto one daemon thread.
 * HDR is toggled before mode changes (and restored before mode restores) because Windows drops
 * temporary modes when toggling HDR.
 */
class WindowsDisplayMatching(
    private val window: () -> Long,
    private val backend: DisplayRecovery.Backend = RegistryRecoveryBackend,
    private val onEvent: (name: String, detail: Map<String, Any?>) -> Unit = { _, _ -> },
) : AutoCloseable {
    private val thread: ExecutorService = Executors.newSingleThreadExecutor {
        Thread(it, "display-matching").apply { isDaemon = true }
    }
    private val dispatcher = thread.asCoroutineDispatcher()
    private val shutdownHook = Thread(::close, "display-restore")
    private val holds = AtomicInteger()

    private var display: WindowsDisplay? = null
    private var switchedTo: WindowsDisplay.Mode? = null
    private var modeDisplay: WindowsDisplay? = null
    private var originalMode: WindowsDisplay.Mode? = null
    private var hdrDisplay: WindowsDisplay? = null
    private var originalHdr: Boolean? = null
    private val restore = DisplayRestore()
    private var modeLive = false
    private var hdrLive = false

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
        post("recovery") { recover() }
    }

    fun features(): DeviceFeatures {
        val current = try {
            window().takeIf { it != 0L }?.let(WindowsDisplay::forWindow)
        } catch (e: RuntimeException) {
            DesktopLog.w(TAG, e) { "Reading display capabilities failed; disabling display switching" }
            null
        }
        return DeviceFeatures(hdr = current?.hdr()?.supported == true, audioPassthrough = true)
    }

    fun host(sink: DisplayOutputSink): PlaybackOutputHost = object : PlaybackOutputHost {
        override suspend fun display(): DisplayInfo {
            val hwnd = window()
            return withContext(dispatcher) { read(hwnd) }
        }

        override suspend fun apply(plan: OutputPlan): Boolean {
            sink.setAudioPassthrough(plan.audioPassthrough)
            if (thread.isShutdown) return false
            val hold = holds.incrementAndGet()
            val hdrTaken = CompletableDeferred<Boolean>()
            heldSwitch(
                dispatcher,
                switch = { applyPlan(plan, sink) { hdrTaken.complete(it) } },
                settle = { delay(plan.switchDelaySeconds.coerceAtLeast(0) * 1000L) },
                release = { if (holds.get() == hold) sink.holdForDisplay(false) },
            )
            return hdrTaken.await()
        }

        override fun restore() = post("restore") { restoreDisplay(sink) }
    }

    fun notifyDisplayChanged() = post("recovery") { recover() }

    override fun close() {
        if (thread.isShutdown) return
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook)
        } catch (_: IllegalStateException) {
            // JVM shutdown already in progress.
        }
        post("restore") { restoreDisplay(null) }
        thread.shutdown()
        thread.awaitTermination(15, TimeUnit.SECONDS)
    }

    private fun post(what: String, block: () -> Unit) {
        if (thread.isShutdown) return
        thread.execute {
            try {
                block()
            } catch (e: RuntimeException) {
                DesktopLog.w(TAG, e) { "display $what failed" }
            }
        }
    }

    private fun read(hwnd: Long): DisplayInfo {
        restoreDisplay(null)
        val current = WindowsDisplay.forWindow(hwnd).also { display = it }
        val hdr = current.hdr()
        val info = DisplayInfo(
            modes = current.modes().map { it.toDisplayMode() },
            current = current.currentMode()?.toDisplayMode(),
            hdrSupported = hdr?.supported == true,
            hdrEnabled = hdr?.enabled == true,
        )
        onEvent(
            "displayInfo",
            mapOf(
                "device" to current.device,
                "current" to info.current?.describe(),
                "modes" to info.modes.map(DisplayMode::describe),
                "hdrSupported" to info.hdrSupported,
                "hdrEnabled" to info.hdrEnabled,
            ),
        )
        return info
    }

    private fun applyPlan(plan: OutputPlan, sink: DisplayOutputSink, hdrTaken: (Boolean) -> Unit): Boolean {
        val active = display ?: run {
            sink.setHdrOutput(plan.hdrOutput, hdrTaken)
            return false
        }
        val mode = plan.mode
        val hdrOn = originalHdr != null
        val held = plan.enableHdr != hdrOn || (if (mode == null) switchedTo != null else switchedTo?.frequency != mode.id)
        if (held) sink.holdForDisplay(true)
        val (hdrSet, modeSet) = applySwitch(active, plan, sink)
        sink.setHdrOutput(plan.hdrOutput, hdrTaken)
        if (hdrSet == false || modeSet == false) {
            DesktopLog.w(TAG) { "Display switch refused: hdr=$hdrSet mode=$modeSet for $plan" }
        }
        val currentMode = active.currentMode()
        val hdrEnabled = active.hdr()?.enabled
        if (modeSet != null) sink.setDisplayFps(if (switchedTo != null) currentMode?.refreshHz else null)
        val sdrWhite = if (plan.hdrOutput && hdrEnabled == true) active.sdrWhiteNits() else null
        sink.setSdrWhite(sdrWhite)
        onEvent(
            "displayApplied",
            mapOf(
                "frameRate" to plan.frameRate,
                "mode" to mode?.describe(),
                "enableHdr" to plan.enableHdr,
                "hdrOutput" to plan.hdrOutput,
                "switchDelaySeconds" to plan.switchDelaySeconds,
                "sdrWhite" to sdrWhite,
                "hdrSet" to hdrSet,
                "modeSet" to modeSet,
                "held" to held,
                "current" to currentMode?.toDisplayMode()?.describe(),
                "hdrEnabled" to hdrEnabled,
            ),
        )
        return held
    }

    private fun applySwitch(active: WindowsDisplay, plan: OutputPlan, sink: DisplayOutputSink): Pair<Boolean?, Boolean?> {
        var hdrSet: Boolean? = null
        var modeSet: Boolean? = null
        if (plan.enableHdr != (originalHdr != null)) {
            hdrSet = if (plan.enableHdr) setHdr(active, true) else restoreHdr(sink)
            if (switchedTo != null && active.currentMode()?.frequency != switchedTo?.frequency) {
                modeRestored()
                if (plan.mode == null) modeSet = true
            }
        }
        val mode = plan.mode
        if (mode == null) {
            if (originalMode != null) modeSet = restoreMode()
        } else if (switchedTo?.frequency != mode.id) {
            modeSet = setMode(active, WindowsDisplay.Mode(mode.width, mode.height, mode.id, mode.refreshRate))
        }
        return hdrSet to modeSet
    }

    private fun restoreDisplay(sink: DisplayOutputSink?) {
        val active = display ?: modeDisplay ?: hdrDisplay
        display = null
        if (active == null || !restore.anyChanged) return
        var hdr: Boolean? = null
        var mode: Boolean? = null
        restore.restoreAll(
            restoreHdr = { restoreHdr(sink).also { hdr = it } },
            restoreMode = { restoreMode().also { mode = it } },
        )
        if (mode == true) sink?.setDisplayFps(null)
        onEvent("displayRestored", mapOf("modeRestored" to mode, "hdrRestored" to hdr))
    }

    private fun setMode(active: WindowsDisplay, target: WindowsDisplay.Mode): Boolean {
        val wasChanged = originalMode != null
        if (!wasChanged) {
            originalMode = active.currentMode() ?: return false
            modeDisplay = active
        }
        val original = originalMode ?: return false
        val device = modeDisplay?.device ?: return false
        if (!DisplayRecovery.prepareMode(backend, device, original.width.toLong(), original.height.toLong(), original.frequency.toLong())) {
            if (!wasChanged) clearMode()
            return false
        }
        modeLive = true
        val changed = active.setMode(target)
        if (changed) {
            DisplayRecovery.finalize(backend, DisplayRecovery.Kind.MODE, osApplySucceeded = true)
            switchedTo = target
            restore.modeChanged = true
        } else if (!wasChanged) {
            val completed = DisplayRecovery.finalize(backend, DisplayRecovery.Kind.MODE, osApplySucceeded = false)
            modeLive = false
            clearMode()
            if (!completed) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.MODE)
        }
        return changed
    }

    private fun restoreMode(): Boolean {
        val target = modeDisplay ?: return false
        if (!target.restoreMode()) {
            modeLive = false
            DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.MODE)
            return false
        }
        modeRestored()
        return true
    }

    private fun modeRestored() {
        clearMode()
        val completed = DisplayRecovery.complete(backend, DisplayRecovery.Kind.MODE)
        modeLive = false
        if (!completed) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.MODE)
    }

    private fun clearMode() {
        originalMode = null
        modeDisplay = null
        switchedTo = null
        restore.modeChanged = false
    }

    private fun setHdr(active: WindowsDisplay, enabled: Boolean): Boolean {
        if (originalHdr != null && hdrDisplay?.device != active.device && !restoreHdr(null)) return false
        val wasChanged = originalHdr != null
        val target = if (wasChanged) hdrDisplay ?: active else active
        if (!wasChanged) {
            originalHdr = target.hdr()?.enabled ?: return false
            hdrDisplay = target
        }
        val original = originalHdr ?: return false
        if (!DisplayRecovery.prepareHdr(backend, target.device, original)) {
            if (!wasChanged) clearHdr()
            return false
        }
        hdrLive = true
        val set = target.setHdr(enabled)
        val changed = set || target.hdr()?.enabled != original
        if (changed) {
            DisplayRecovery.finalize(backend, DisplayRecovery.Kind.HDR, osApplySucceeded = true)
            restore.hdrChanged = true
        } else if (!wasChanged) {
            val completed = DisplayRecovery.finalize(backend, DisplayRecovery.Kind.HDR, osApplySucceeded = false)
            hdrLive = false
            clearHdr()
            if (!completed) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.HDR)
        }
        return set
    }

    private fun restoreHdr(sink: DisplayOutputSink?): Boolean {
        val original = originalHdr ?: return false
        val target = hdrDisplay ?: return false
        if (sink != null) {
            sink.setHdrOutput(false)
            Thread.sleep(HINT_SETTLE_MS)
        }
        val state = target.hdr()
        if (state == null || (state.enabled != original && !target.setHdr(original))) {
            hdrLive = false
            DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.HDR)
            return false
        }
        clearHdr()
        val completed = DisplayRecovery.complete(backend, DisplayRecovery.Kind.HDR)
        hdrLive = false
        if (!completed) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.HDR)
        return true
    }

    private fun clearHdr() {
        originalHdr = null
        hdrDisplay = null
        restore.hdrChanged = false
    }

    private fun recover() {
        if ((modeLive && hdrLive) || !backend.recordExists()) return
        val completed = DisplayRecovery.recover(backend, modeLive, hdrLive)
        onEvent("displayRecovered", mapOf("completed" to completed, "modeLive" to modeLive, "hdrLive" to hdrLive))
    }

    private companion object {
        const val TAG = "DisplayMatching"
        const val HINT_SETTLE_MS = 200L

        fun WindowsDisplay.Mode.toDisplayMode() =
            DisplayMode(id = frequency, width = width, height = height, refreshRate = WindowsDisplay.refreshOf(frequency))
    }
}
