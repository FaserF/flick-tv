package de.faserf.desktop.windows

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions

/** Gamepad buttons mapped to TV D-Pad navigation and media playback controls. */
enum class GamepadButton {
    DPAD_UP,
    DPAD_DOWN,
    DPAD_LEFT,
    DPAD_RIGHT,
    LEFT_SHOULDER,
    RIGHT_SHOULDER,
    START,
    BACK,
    A,
    B,
    X,
    Y,
}

/** High-level navigation & media commands derived from controller buttons. */
enum class GamepadMediaCommand {
    NAV_UP,
    NAV_DOWN,
    NAV_LEFT,
    NAV_RIGHT,
    SELECT,
    BACK,
    CONTEXT_MENU,
    PLAY_PAUSE,
    PREV_TAB,
    NEXT_TAB,
    SEEK_BACKWARD,
    SEEK_FORWARD,
}

/** Polling lifecycle for a system gamepad source. */
interface GamepadSource : AutoCloseable {
    fun resume()
    fun pause()
    override fun close() = pause()
}

/** Events dispatched on the gamepad poller thread. */
interface GamepadEvents {
    fun button(button: GamepadButton, down: Boolean)
    fun stick(x: Float, y: Float)
    fun disconnected()
}

/** Snapshot of one XInput controller (`XINPUT_GAMEPAD`). */
data class XInputState(val buttons: Int, val thumbX: Short, val thumbY: Short)

/** Reads XInput controller slot (0..3); null when disconnected. */
fun interface XInputReader {
    fun state(slot: Int): XInputState?
}

/**
 * Polls Windows XInput controllers (`xinput1_4.dll`, via JNA) at ~60 Hz while resumed.
 *
 * Buttons held at initial connect/resume establish baseline state instead of emitting spurious presses.
 * Disconnected slots are retried once per second to avoid slow XInput polling overhead.
 */
class XInputGamepads(
    private val events: GamepadEvents,
    private val reader: XInputReader = XInputDll,
) : GamepadSource {
    @Volatile private var thread: Thread? = null

    @Synchronized
    override fun resume() {
        if (thread != null) return
        val poller = Thread(::poll, "xinput").apply { isDaemon = true }
        thread = poller
        poller.start()
    }

    @Synchronized
    override fun pause() {
        val running = thread ?: return
        thread = null
        running.interrupt()
    }

    private fun poll() {
        val me = Thread.currentThread()
        val last = arrayOfNulls<XInputState>(SLOTS)
        for (slot in 0 until SLOTS) last[slot] = reader.state(slot)
        var tick = 0
        while (thread === me) {
            try {
                Thread.sleep(POLL_MILLIS)
            } catch (_: InterruptedException) {
                return
            }
            tick++
            for (slot in 0 until SLOTS) {
                val before = last[slot]
                if (before == null && tick % EMPTY_SLOT_TICKS != 0) continue
                val now = reader.state(slot)
                if (thread !== me) return
                when {
                    now == null -> if (before != null) events.disconnected()
                    before == null -> Unit
                    else -> now.changesFrom(before, events)
                }
                last[slot] = now
            }
        }
    }

    companion object {
        private const val SLOTS = 4
        private const val POLL_MILLIS = 16L
        private const val EMPTY_SLOT_TICKS = 60

        /** Maps a button press to its TV D-Pad navigation or media control action. */
        fun toMediaCommand(button: GamepadButton): GamepadMediaCommand = when (button) {
            GamepadButton.DPAD_UP -> GamepadMediaCommand.NAV_UP
            GamepadButton.DPAD_DOWN -> GamepadMediaCommand.NAV_DOWN
            GamepadButton.DPAD_LEFT -> GamepadMediaCommand.NAV_LEFT
            GamepadButton.DPAD_RIGHT -> GamepadMediaCommand.NAV_RIGHT
            GamepadButton.A -> GamepadMediaCommand.SELECT
            GamepadButton.B -> GamepadMediaCommand.BACK
            GamepadButton.X -> GamepadMediaCommand.CONTEXT_MENU
            GamepadButton.Y -> GamepadMediaCommand.PLAY_PAUSE
            GamepadButton.START -> GamepadMediaCommand.PLAY_PAUSE
            GamepadButton.BACK -> GamepadMediaCommand.BACK
            GamepadButton.LEFT_SHOULDER -> GamepadMediaCommand.PREV_TAB
            GamepadButton.RIGHT_SHOULDER -> GamepadMediaCommand.NEXT_TAB
        }
    }
}

/** Emits button transitions and left-stick deltas (inverted Y so up is negative). */
fun XInputState.changesFrom(before: XInputState, events: GamepadEvents) {
    for ((mask, button) in XINPUT_BUTTONS) {
        val down = (buttons and mask) != 0
        if (down != ((before.buttons and mask) != 0)) events.button(button, down)
    }
    if (thumbX != before.thumbX || thumbY != before.thumbY) {
        events.stick(normalizeAxis(thumbX), -normalizeAxis(thumbY))
    }
}

private fun normalizeAxis(value: Short): Float = (value / 32767f).coerceIn(-1f, 1f)

private val XINPUT_BUTTONS = listOf(
    0x0001 to GamepadButton.DPAD_UP,
    0x0002 to GamepadButton.DPAD_DOWN,
    0x0004 to GamepadButton.DPAD_LEFT,
    0x0008 to GamepadButton.DPAD_RIGHT,
    0x0010 to GamepadButton.START,
    0x0020 to GamepadButton.BACK,
    0x0100 to GamepadButton.LEFT_SHOULDER,
    0x0200 to GamepadButton.RIGHT_SHOULDER,
    0x1000 to GamepadButton.A,
    0x2000 to GamepadButton.B,
    0x4000 to GamepadButton.X,
    0x8000 to GamepadButton.Y,
)

private object XInputDll : XInputReader {
    private const val ERROR_DEVICE_NOT_CONNECTED = 1167
    private val buffer = Memory(16)

    interface Api : StdCallLibrary {
        fun XInputGetState(dwUserIndex: Int, pState: Pointer): Int

        companion object {
            val INSTANCE: Api = Native.load("xinput1_4", Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    override fun state(slot: Int): XInputState? {
        val result = Api.INSTANCE.XInputGetState(slot, buffer)
        if (result == ERROR_DEVICE_NOT_CONNECTED) return null
        check(result == 0) { "XInputGetState($slot) failed: $result" }
        return XInputState(
            buttons = buffer.getShort(4).toInt() and 0xFFFF,
            thumbX = buffer.getShort(8),
            thumbY = buffer.getShort(10),
        )
    }
}
