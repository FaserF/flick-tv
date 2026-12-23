package de.faserf.desktop

import com.sun.jna.Pointer
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopMpvHostTest {
    private class FakeLibMpv : LibMpvApi {
        val options = linkedMapOf<String, String>()
        val properties = linkedMapOf<String, String>()
        val commands = mutableListOf<List<String?>>()
        var destroyed = false
        private val fakeHandle = Pointer.createConstant(1234L)

        override fun mpv_create(): Pointer = fakeHandle
        override fun mpv_initialize(ctx: Pointer): Int = 0
        override fun mpv_terminate_destroy(ctx: Pointer) { destroyed = true }
        override fun mpv_command(ctx: Pointer, args: Array<String?>): Int {
            commands += args.toList()
            return 0
        }
        override fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int = 0
        override fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int {
            options[name] = data
            return 0
        }
        override fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int {
            properties[name] = data
            return 0
        }
        override fun mpv_get_property_string(ctx: Pointer, name: String): Pointer? = null
        override fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int = 0
        override fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer? = null
        override fun mpv_wakeup(ctx: Pointer) {}
        override fun mpv_free(data: Pointer) {}
        override fun mpv_error_string(error: Int): String = "ok($error)"
    }

    @Test
    fun initializesAndAppliesDisplayOutputControls() {
        val fake = FakeLibMpv()
        val host = DesktopMpvHost { fake }
        host.initialize(
            hwnd = 999L,
            subtitleFontsDir = Path.of("fonts"),
            extraOptions = mapOf("mute" to "yes"),
        )
        assertTrue(host.isInitialized)
        assertEquals("999", fake.options["wid"])
        assertEquals("gpu-next", fake.options["vo"])
        assertEquals("yes", fake.options["mute"])

        var hdrResult = false
        host.setHdrOutput(true) { hdrResult = it }
        assertTrue(hdrResult)
        assertEquals("yes", fake.properties["target-colorspace-hint"])

        host.setSdrWhite(203.0)
        assertEquals("203", fake.properties["target-peak"])

        host.setDisplayFps(23.976)
        assertEquals("23.976", fake.properties["display-fps-override"])

        host.setAudioPassthrough(true)
        assertEquals("ac3,eac3,dts,dts-hd,truehd", fake.properties["audio-spdif"])

        host.holdForDisplay(true)
        assertEquals("yes", fake.properties["pause"])

        host.loadMedia("http://srv.local/v.mkv", startSeconds = 42.5)
        assertEquals(listOf("loadfile", "http://srv.local/v.mkv", "replace", "-1", "start=42.5", null), fake.commands.single())

        host.close()
        assertFalse(host.isInitialized)
        assertTrue(fake.destroyed)
    }
}
