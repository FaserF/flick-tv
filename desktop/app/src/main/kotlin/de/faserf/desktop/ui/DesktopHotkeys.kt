package de.faserf.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import de.faserf.desktop.state.DesktopHotkeyConfig

/** Converts a Compose [KeyEvent] into a normalized hotkey string like `CTRL+SHIFT+T` or `SPACE`. */
fun formatKeyCombo(event: KeyEvent): String? {
    if (event.type != KeyEventType.KeyDown) return null
    val keyName = when (event.key) {
        Key.Spacebar -> "SPACE"
        Key.DirectionLeft -> "LEFT"
        Key.DirectionRight -> "RIGHT"
        Key.DirectionUp -> "UP"
        Key.DirectionDown -> "DOWN"
        Key.Escape -> "ESCAPE"
        Key.Enter, Key.NumPadEnter -> "ENTER"
        Key.Comma -> "COMMA"
        Key.F -> "F"
        Key.K -> "K"
        Key.M -> "M"
        Key.T -> "T"
        Key.C -> "C"
        Key.P -> "P"
        Key.S -> "S"
        Key.Tab -> "TAB"
        else -> return null
    }
    return buildString {
        if (event.isCtrlPressed) append("CTRL+")
        if (event.isShiftPressed) append("SHIFT+")
        append(keyName)
    }
}

/** Resolves a normalized combo to a logical hotkey action ID, or null if unbound. */
fun resolveHotkeyAction(combo: String, config: DesktopHotkeyConfig): String? {
    val norm = combo.trim().uppercase()
    return when (norm) {
        config.playPause.uppercase() -> "playPause"
        config.toggleFullscreen.uppercase() -> "toggleFullscreen"
        config.seekBackward.uppercase() -> "seekBackward"
        config.seekForward.uppercase() -> "seekForward"
        config.volumeUp.uppercase() -> "volumeUp"
        config.volumeDown.uppercase() -> "volumeDown"
        config.toggleMute.uppercase() -> "toggleMute"
        config.back.uppercase() -> "back"
        config.openSearch.uppercase() -> "openSearch"
        config.openSettings.uppercase() -> "openSettings"
        config.toggleTvMode.uppercase() -> "toggleTvMode"
        config.toggleCast.uppercase() -> "toggleCast"
        else -> null
    }
}
