// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicClockIconTest {
    @Test
    fun twelveOClockHasZeroAngles() {
        val angles = computeClockHandAngles(hour24 = 12, minute = 0, second = 0)
        assertEquals(0f, angles.hourDegrees, 0.001f)
        assertEquals(0f, angles.minuteDegrees, 0.001f)
        assertEquals(0f, angles.secondDegrees, 0.001f)
    }

    @Test
    fun threeFifteenThirtyComputesSmoothFractionalHands() {
        val angles = computeClockHandAngles(hour24 = 15, minute = 15, second = 30)
        assertEquals(180f, angles.secondDegrees, 0.001f)
        assertEquals(93f, angles.minuteDegrees, 0.001f)
        assertEquals(97.75f, angles.hourDegrees, 0.001f)
    }

    @Test
    fun sixThirtyHasDownwardHands() {
        val angles = computeClockHandAngles(hour24 = 6, minute = 30, second = 0)
        assertEquals(195f, angles.hourDegrees, 0.001f)
        assertEquals(180f, angles.minuteDegrees, 0.001f)
        assertEquals(0f, angles.secondDegrees, 0.001f)
    }

    @Test
    fun recognizesKnownClockPackagesAndComponentFallback() {
        assertTrue(isDynamicClockPackage("com.google.android.deskclock"))
        assertTrue(isDynamicClockPackage("com.android.deskclock"))
        assertTrue(isDynamicClockPackage("com.sec.android.app.clockpackage"))
        assertTrue(isDynamicClockPackage("org.example.custom", "org.example.custom.DeskClockActivity"))
        assertFalse(isDynamicClockPackage("com.google.android.calendar"))
        assertFalse(isDynamicClockPackage("com.example.timer"))
    }
}
