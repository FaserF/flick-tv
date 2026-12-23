package de.faserf.desktop.windows

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XInputGamepadsTest {
    private class Recorder : GamepadEvents {
        val events = LinkedBlockingQueue<String>()

        override fun button(button: GamepadButton, down: Boolean) {
            events += "$button ${if (down) "down" else "up"}"
        }

        override fun stick(x: Float, y: Float) {
            events += "stick $x $y"
        }

        override fun disconnected() {
            events += "disconnected"
        }

        fun drain(): List<String> = buildList { events.drainTo(this) }

        fun next(): String? = events.poll(10, TimeUnit.SECONDS)
    }

    private val neutral = XInputState(0, 0, 0)

    @Test
    fun buttonTransitionsEmitPressAndRelease() {
        val recorder = Recorder()
        XInputState(0x1000 or 0x0002 or 0x0100 or 0x8000, 0, 0).changesFrom(neutral, recorder)
        assertEquals(setOf("A down", "DPAD_DOWN down", "LEFT_SHOULDER down", "Y down"), recorder.drain().toSet())

        XInputState(0x0002, 0, 0).changesFrom(XInputState(0x1000 or 0x0002, 0, 0), recorder)
        assertEquals(listOf("A up"), recorder.drain())
    }

    @Test
    fun stickYIsInvertedSoUpIsNegative() {
        val recorder = Recorder()
        XInputState(0, 32767, 32767).changesFrom(neutral, recorder)
        XInputState(0, -32768, -32767).changesFrom(neutral, recorder)
        assertEquals(listOf("stick 1.0 -1.0", "stick -1.0 1.0"), recorder.drain())
    }

    @Test
    fun mediaCommandMappingCoversTvNavigationAndPlayback() {
        assertEquals(GamepadMediaCommand.SELECT, XInputGamepads.toMediaCommand(GamepadButton.A))
        assertEquals(GamepadMediaCommand.BACK, XInputGamepads.toMediaCommand(GamepadButton.B))
        assertEquals(GamepadMediaCommand.PLAY_PAUSE, XInputGamepads.toMediaCommand(GamepadButton.Y))
        assertEquals(GamepadMediaCommand.PLAY_PAUSE, XInputGamepads.toMediaCommand(GamepadButton.START))
        assertEquals(GamepadMediaCommand.PREV_TAB, XInputGamepads.toMediaCommand(GamepadButton.LEFT_SHOULDER))
        assertEquals(GamepadMediaCommand.NEXT_TAB, XInputGamepads.toMediaCommand(GamepadButton.RIGHT_SHOULDER))
    }

    @Test
    fun heldButtonAtResumeIsBaselineAndDisconnectEmitsEvent() {
        val recorder = Recorder()
        val state = AtomicReference<XInputState?>(XInputState(0x1000, 0, 0))
        val reads = Semaphore(0)
        val pads = XInputGamepads(recorder) { slot -> if (slot == 0) state.get().also { reads.release() } else null }
        pads.resume()
        try {
            assertTrue(reads.tryAcquire(2, 10, TimeUnit.SECONDS))
            assertEquals(emptyList(), recorder.drain())
            state.set(XInputState(0x1000 or 0x0001, 0, 0))
            assertEquals("DPAD_UP down", recorder.next())
            state.set(null)
            assertEquals("disconnected", recorder.next())
        } finally {
            pads.pause()
        }
    }

    @Test
    fun pausedStopsPolling() {
        val recorder = Recorder()
        val reads = Semaphore(0)
        val poller = AtomicReference<Thread>()
        val pads = XInputGamepads(recorder) {
            poller.set(Thread.currentThread())
            reads.release()
            neutral
        }
        pads.resume()
        assertTrue(reads.tryAcquire(5, 10, TimeUnit.SECONDS))
        pads.pause()
        poller.get().join(10_000)
        assertFalse(poller.get().isAlive)
        assertNull(recorder.events.poll())
    }
}
