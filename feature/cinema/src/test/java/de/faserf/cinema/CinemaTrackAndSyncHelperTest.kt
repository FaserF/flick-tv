// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.ui.DpadSelectHoldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CinemaTrackAndSyncHelperTest {
    @Test
    fun formatsTwoLineRichTrackLabelWithFlags() {
        val track = TrackInfo(
            id = 2L,
            type = "sub",
            language = "deu",
            title = "German SDH Forced",
            codec = "ass",
            isDefault = true,
            isForced = true,
            isExternal = false,
            selected = false,
        )
        val lbl = CinemaTrackAndSyncHelper.formatTrackLabel(track, Locale.ENGLISH)
        assertTrue(lbl.primary.contains("German", ignoreCase = true))
        assertTrue(lbl.secondary!!.contains("ASS"))
        assertTrue(lbl.secondary!!.contains("Forced"))
        assertTrue(lbl.secondary!!.contains("SDH"))
    }

    @Test
    fun clampsSyncOffsetAndComputesEndsAtTime() {
        assertEquals(10_000, CinemaTrackAndSyncHelper.clampOffsetMs(25_000))
        assertEquals(-10_000, CinemaTrackAndSyncHelper.clampOffsetMs(-99_000))
        assertEquals("+120ms", CinemaTrackAndSyncHelper.formatOffsetMs(120))
        assertEquals("-50ms", CinemaTrackAndSyncHelper.formatOffsetMs(-50))
        val endStr = CinemaTrackAndSyncHelper.formatEndsAtTime(nowEpochMs = 1_700_000_000_000L, positionMs = 0L, durationMs = 3_600_000L, speed = 1.0)
        assertTrue(endStr != null && endStr.matches(Regex("""\d{2}:\d{2}""")))
    }

    @Test
    fun dpadHoldStateSuppressesTrailingKeyUpAfterLongPress() {
        val hold = DpadSelectHoldState()
        assertTrue(hold.onKeyDown(true))
        assertTrue(hold.onHoldTimeout())
        assertFalse(hold.onKeyUp(true)) // suppressed so short-click never fires after hold

        assertTrue(hold.onKeyDown(true))
        assertTrue(hold.onKeyUp(true)) // normal short press
    }
}
