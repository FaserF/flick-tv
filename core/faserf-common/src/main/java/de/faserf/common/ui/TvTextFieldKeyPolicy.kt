// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common.ui

/**
 * Pure key-handling policy for two-state Android TV editable text/search fields.
 *
 * - **Browse mode (`isEditing == false`):** D-pad directions navigate freely to adjacent controls;
 *   `DPAD_CENTER` / `ENTER` / `BUTTON_A` / printable hardware keys enter Edit mode.
 * - **Edit mode (`isEditing == true`):** `BACK` / `ESCAPE` exits Edit mode (hides IME) before
 *   dismissing the parent screen; `ENTER` / `NUMPAD_ENTER` submits and exits Edit mode;
 *   `DPAD_DOWN` / `DPAD_UP` on single-line fields exits Edit mode so focus never traps.
 */
object TvTextFieldKeyPolicy {

    enum class KeyAction {
        PASS_THROUGH,
        ENTER_EDIT,
        ENTER_EDIT_AND_TYPE,
        EXIT_EDIT,
        SUBMIT_AND_EXIT,
        EXIT_AND_MOVE_DOWN,
        EXIT_AND_MOVE_UP,
    }

    const val KEYCODE_DPAD_UP = 19
    const val KEYCODE_DPAD_DOWN = 20
    const val KEYCODE_DPAD_CENTER = 23
    const val KEYCODE_BACK = 4
    const val KEYCODE_ESCAPE = 111
    const val KEYCODE_ENTER = 66
    const val KEYCODE_NUMPAD_ENTER = 160
    const val KEYCODE_BUTTON_A = 96
    const val KEYCODE_BUTTON_SELECT = 109
    const val KEYCODE_DEL = 67

    fun isPrintableChar(unicodeChar: Int): Boolean {
        if (unicodeChar <= 0 || unicodeChar == '\n'.code || unicodeChar == '\r'.code || unicodeChar == '\t'.code) {
            return false
        }
        return !Character.isISOControl(unicodeChar)
    }

    fun resolveKeyDown(
        isEditing: Boolean,
        keyCode: Int,
        unicodeChar: Int = 0,
        singleLine: Boolean = true,
        repeatCount: Int = 0,
    ): KeyAction {
        if (!isEditing) {
            return when (keyCode) {
                KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER, KEYCODE_BUTTON_A, KEYCODE_BUTTON_SELECT ->
                    if (repeatCount == 0) KeyAction.ENTER_EDIT else KeyAction.PASS_THROUGH
                KEYCODE_DEL -> KeyAction.ENTER_EDIT
                else -> if (isPrintableChar(unicodeChar)) KeyAction.ENTER_EDIT_AND_TYPE else KeyAction.PASS_THROUGH
            }
        }
        return when (keyCode) {
            KEYCODE_BACK, KEYCODE_ESCAPE -> KeyAction.EXIT_EDIT
            KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER -> KeyAction.SUBMIT_AND_EXIT
            KEYCODE_DPAD_DOWN -> if (singleLine) KeyAction.EXIT_AND_MOVE_DOWN else KeyAction.PASS_THROUGH
            KEYCODE_DPAD_UP -> if (singleLine) KeyAction.EXIT_AND_MOVE_UP else KeyAction.PASS_THROUGH
            else -> KeyAction.PASS_THROUGH
        }
    }
}
