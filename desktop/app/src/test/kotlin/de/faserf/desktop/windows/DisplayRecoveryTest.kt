package de.faserf.desktop.windows

import de.faserf.desktop.windows.DisplayRecovery.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisplayRecoveryTest {
    private class FakeBackend : DisplayRecovery.Backend {
        val dwords = linkedMapOf<String, Long>()
        val strings = linkedMapOf<String, String>()
        val devicePresent = mutableMapOf(MODE_DEVICE to true, HDR_DEVICE to true, ALT_MODE_DEVICE to true, ALT_HDR_DEVICE to true)
        val events = mutableListOf<String>()
        var modeRestoreSucceeds = true
        var hdrRestoreSucceeds = true
        var modeMarkerClearSucceeds = true
        var finalModeMarkerWriteSucceeds = true
        var deleteAttempts = 0

        fun seedBoth() {
            dwords[VERSION] = 1
            dwords[MODE_CHANGED] = 1
            dwords[HDR_CHANGED] = 1
            dwords[DisplayRecovery.ORIGINAL_WIDTH] = 3840
            dwords[DisplayRecovery.ORIGINAL_HEIGHT] = 2160
            dwords[DisplayRecovery.ORIGINAL_REFRESH_RATE] = 60
            dwords[DisplayRecovery.ORIGINAL_HDR] = 0
            strings[MODE_DEVICE_NAME] = MODE_DEVICE
            strings[HDR_DEVICE_NAME] = HDR_DEVICE
        }

        override fun recordExists(): Boolean = dwords.isNotEmpty() || strings.isNotEmpty()
        override fun readDword(name: String): Long? = dwords[name]
        override fun readString(name: String): String? = strings[name]

        override fun writeDword(name: String, value: Long): Boolean {
            events += "write:$name=$value"
            if (name == MODE_CHANGED && value == 1L && !finalModeMarkerWriteSucceeds) return false
            dwords[name] = value
            return true
        }

        override fun writeString(name: String, value: String): Boolean {
            events += "write:$name"
            strings[name] = value
            return true
        }

        override fun isDevicePresent(device: String): Boolean = devicePresent[device] == true

        override fun restoreMode(device: String, width: Long, height: Long, refreshRate: Long): Boolean {
            events += "restore:mode:$device:${width}x$height@$refreshRate"
            return modeRestoreSucceeds
        }

        override fun restoreHdr(device: String, enabled: Boolean): Boolean {
            events += "restore:hdr:$device:$enabled"
            return hdrRestoreSucceeds
        }

        override fun clearMarker(name: String): Boolean {
            events += "clear:$name"
            if (name == MODE_CHANGED && !modeMarkerClearSucceeds) return false
            dwords[name] = 0
            return true
        }

        override fun deleteRecord(): Boolean {
            deleteAttempts++
            events += "delete"
            dwords.clear()
            strings.clear()
            return true
        }

        fun index(event: String) = events.indexOf(event).let { if (it < 0) events.size else it }
    }

    private fun applyMode(
        backend: FakeBackend,
        device: String = MODE_DEVICE,
        w: Long = 3840,
        h: Long = 2160,
        hz: Long = 60,
        ok: Boolean = true,
    ): Boolean {
        if (!DisplayRecovery.prepareMode(backend, device, w, h, hz)) return false
        backend.events += if (ok) "os:mode" else "os:mode:failed"
        DisplayRecovery.finalize(backend, Kind.MODE, ok)
        return ok
    }

    private fun applyHdr(backend: FakeBackend, device: String = HDR_DEVICE, enabled: Boolean = false, ok: Boolean = true): Boolean {
        if (!DisplayRecovery.prepareHdr(backend, device, enabled)) return false
        backend.events += if (ok) "os:hdr" else "os:hdr:failed"
        DisplayRecovery.finalize(backend, Kind.HDR, ok)
        return ok
    }

    @Test
    fun markersArePersistedBeforeMutation() {
        val mode = FakeBackend()
        assertTrue(applyMode(mode))
        val marker = mode.index("write:ModeChanged=1")
        assertTrue(marker < mode.index("os:mode"))
        for (e in listOf("write:ModeDeviceName", "write:OriginalWidth=3840", "write:OriginalHeight=2160", "write:OriginalRefreshRate=60")) {
            assertTrue(mode.index(e) < marker)
        }

        val failed = FakeBackend().apply { finalModeMarkerWriteSucceeds = false }
        assertFalse(applyMode(failed))
        assertFalse("os:mode" in failed.events)
    }

    @Test
    fun unknownVersionRecordIsDeletedWithoutRestore() {
        val backend = FakeBackend().apply { seedBoth(); dwords[VERSION] = 2 }
        assertFalse(DisplayRecovery.recover(backend))
        assertEquals(1, backend.deleteAttempts)
        assertFalse(backend.recordExists())
    }

    @Test
    fun validModeSurvivesMalformedHdr() {
        val backend = FakeBackend().apply { seedBoth(); dwords[DisplayRecovery.ORIGINAL_HDR] = 2 }
        assertTrue(DisplayRecovery.recover(backend))
        assertTrue(backend.events.any { it.startsWith("restore:mode:") })
        assertFalse(backend.events.any { it.startsWith("restore:hdr:") })
        assertTrue("clear:HDRChanged" in backend.events)
    }

    @Test
    fun validHdrSurvivesMalformedMode() {
        val backend = FakeBackend().apply { seedBoth(); dwords.remove(DisplayRecovery.ORIGINAL_HEIGHT) }
        assertTrue(DisplayRecovery.recover(backend))
        assertFalse(backend.events.any { it.startsWith("restore:mode:") })
        assertTrue(backend.events.any { it.startsWith("restore:hdr:") })
        assertTrue("clear:ModeChanged" in backend.events)
    }

    @Test
    fun modeAndHdrRestoreIndependentlyAndRetryWhenDeviceReturns() {
        val backend = FakeBackend().apply { seedBoth(); modeRestoreSucceeds = false }
        assertFalse(DisplayRecovery.recover(backend))
        assertEquals(1L, backend.dwords[MODE_CHANGED])
        assertEquals(1L, backend.dwords[MODE_TAKEOVER])
        assertEquals(0L, backend.dwords[HDR_CHANGED])

        backend.events.clear()
        backend.modeRestoreSucceeds = true
        assertTrue(DisplayRecovery.recover(backend))
        assertTrue(backend.events.any { it.startsWith("restore:mode:") })
        assertFalse(backend.recordExists())
        assertNull(backend.dwords[MODE_TAKEOVER])
    }

    @Test
    fun pendingHandoffRecoversReplacementThenOriginal() {
        val backend = FakeBackend().apply {
            seedBoth()
            dwords[HDR_CHANGED] = 0
            dwords[MODE_TAKEOVER] = 1
        }
        assertTrue(DisplayRecovery.prepareMode(backend, ALT_MODE_DEVICE, 1920, 1080, 120))
        assertEquals(1L, backend.dwords[Kind.MODE.handoff])

        backend.events.clear()
        assertTrue(DisplayRecovery.recover(backend))
        val altIdx = backend.index("restore:mode:$ALT_MODE_DEVICE:1920x1080@120")
        val origIdx = backend.index("restore:mode:$MODE_DEVICE:3840x2160@60")
        assertTrue(altIdx < origIdx)
        assertFalse(backend.recordExists())
    }

    @Test
    fun completeModePreservesActiveHdrSibling() {
        val backend = FakeBackend().apply { seedBoth(); dwords[MODE_TAKEOVER] = 1 }
        assertTrue(DisplayRecovery.complete(backend, Kind.MODE))
        assertEquals(0L, backend.dwords[MODE_CHANGED])
        assertEquals(1L, backend.dwords[HDR_CHANGED])
    }

    private companion object {
        const val VERSION = DisplayRecovery.VERSION
        const val MODE_DEVICE = "\\\\.\\DISPLAY1"
        const val HDR_DEVICE = "\\\\.\\DISPLAY2"
        const val ALT_MODE_DEVICE = "\\\\.\\DISPLAY3"
        const val ALT_HDR_DEVICE = "\\\\.\\DISPLAY4"
        const val MODE_CHANGED = "ModeChanged"
        const val HDR_CHANGED = "HDRChanged"
        const val MODE_TAKEOVER = "ModeTakeoverEligible"
        const val MODE_DEVICE_NAME = "ModeDeviceName"
        const val HDR_DEVICE_NAME = "HDRDeviceName"
    }
}
