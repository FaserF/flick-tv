// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvTextFieldKeyPolicyTest {
    @Test
    fun `browse mode passes D-pad arrows through and enters edit on OK or printable key`() {
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.PASS_THROUGH,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = false, keyCode = TvTextFieldKeyPolicy.KEYCODE_DPAD_DOWN),
        )
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = false, keyCode = TvTextFieldKeyPolicy.KEYCODE_DPAD_CENTER),
        )
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT_AND_TYPE,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = false, keyCode = 29, unicodeChar = 'a'.code),
        )
        assertTrue(TvTextFieldKeyPolicy.isPrintableChar('/'.code))
        assertFalse(TvTextFieldKeyPolicy.isPrintableChar('\n'.code))
        assertFalse(TvTextFieldKeyPolicy.isPrintableChar(0))
    }

    @Test
    fun `edit mode exits on back or escape, submits on enter, and escapes on vertical D-pad`() {
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = TvTextFieldKeyPolicy.KEYCODE_BACK),
        )
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = TvTextFieldKeyPolicy.KEYCODE_ESCAPE),
        )
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.SUBMIT_AND_EXIT,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = TvTextFieldKeyPolicy.KEYCODE_ENTER),
        )
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_DOWN,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = TvTextFieldKeyPolicy.KEYCODE_DPAD_DOWN, singleLine = true),
        )
        assertEquals(
            TvTextFieldKeyPolicy.KeyAction.PASS_THROUGH,
            TvTextFieldKeyPolicy.resolveKeyDown(isEditing = true, keyCode = TvTextFieldKeyPolicy.KEYCODE_DPAD_DOWN, singleLine = false),
        )
    }
}
