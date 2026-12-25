// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowStyleTest {
    @Test fun rowBelowHeaderStaysFullyOpaque() {
        assertEquals(1.0f, computeBehindHeaderAlpha(itemTopPx = 220, itemHeightPx = 180, headerBottomPx = 160, isActiveRow = false), 0.001f)
        assertEquals(1.0f, computeBehindHeaderAlpha(itemTopPx = 160, itemHeightPx = 180, headerBottomPx = 160, isActiveRow = false), 0.001f)
    }

    @Test fun rowPartiallyBehindHeaderFadesSmoothly() {
        val mid = computeBehindHeaderAlpha(itemTopPx = 100, itemHeightPx = 180, headerBottomPx = 160, isActiveRow = false)
        assertTrue("Expected mid alpha between $BEHIND_HEADER_MIN_ALPHA and 1.0, got $mid", mid > BEHIND_HEADER_MIN_ALPHA && mid < 1.0f)
    }

    @Test fun rowBehindHeaderFadesTo94PercentTransparent() {
        assertEquals(
            BEHIND_HEADER_MIN_ALPHA,
            computeBehindHeaderAlpha(itemTopPx = 0, itemHeightPx = 180, headerBottomPx = 160, isActiveRow = false),
            0.001f,
        )
        assertEquals(
            BEHIND_HEADER_MIN_ALPHA,
            computeBehindHeaderAlpha(itemTopPx = -80, itemHeightPx = 180, headerBottomPx = 160, isActiveRow = false),
            0.001f,
        )
    }

    @Test fun activeFocusedRowNeverFadesOutBehindHeader() {
        assertEquals(1.0f, computeBehindHeaderAlpha(itemTopPx = -40, itemHeightPx = 180, headerBottomPx = 160, isActiveRow = true), 0.001f)
    }
}
