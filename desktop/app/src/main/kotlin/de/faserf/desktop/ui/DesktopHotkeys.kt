// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import de.faserf.desktop.state.DesktopHotkeyConfig

/**
 * Converts a Compose [KeyEvent] into a normalized hotkey string like `CTRL+K`, `SPACE`, `J`,
 * `COMMA`, `PERIOD`, `LEFT_BRACKET`, or `RIGHT_BRACKET`.
 */
fun formatKeyCombo(event: KeyEvent): String? {
    if (event.type != KeyEventType.KeyDown) return null
    val keyName = keyToName(event.key) ?: return null
    return buildString {
        if (event.isCtrlPressed) append("CTRL+")
        if (event.isAltPressed) append("ALT+")
        if (event.isShiftPressed) append("SHIFT+")
        append(keyName)
    }
}

internal fun keyToName(key: Key): String? = when (key) {
    Key.Spacebar -> "SPACE"
    Key.DirectionLeft -> "LEFT"
    Key.DirectionRight -> "RIGHT"
    Key.DirectionUp -> "UP"
    Key.DirectionDown -> "DOWN"
    Key.Escape -> "ESCAPE"
    Key.Enter, Key.NumPadEnter -> "ENTER"
    Key.Comma -> "COMMA"
    Key.Period -> "PERIOD"
    Key.LeftBracket -> "LEFT_BRACKET"
    Key.RightBracket -> "RIGHT_BRACKET"
    Key.A -> "A"
    Key.B -> "B"
    Key.C -> "C"
    Key.F -> "F"
    Key.I -> "I"
    Key.J -> "J"
    Key.K -> "K"
    Key.L -> "L"
    Key.M -> "M"
    Key.P -> "P"
    Key.S -> "S"
    Key.T -> "T"
    Key.V -> "V"
    Key.X -> "X"
    Key.Z -> "Z"
    Key.Tab -> "TAB"
    Key.Slash -> "SLASH"
    Key.F11 -> "F11"
    else -> null
}

/**
 * Resolves a normalized combo to a logical global shell hotkey action ID, or null if unbound.
 */
fun resolveHotkeyAction(combo: String, config: DesktopHotkeyConfig): String? {
    val norm = combo.trim().uppercase()
    return when (norm) {
        "F11" -> "toggleFullscreen"
        "CTRL+SLASH", "SHIFT+SLASH" -> "openShortcuts"
        "ALT+LEFT" -> "navBack"
        "ALT+RIGHT" -> "navForward"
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

/**
 * Resolves media-player-specific shortcuts active while [DesktopPlayerOverlay] is visible:
 * `J/K/L` (seek -10s / play-pause / seek +10s), `SPACE`, `,/.` (frame step), `[/]` (speed),
 * `S` (cycle subtitle), `F` (fullscreen), `M` (mute), `I` (stats), `P` (PiP), `A`/`B` (A-B loop),
 * `V` (Audio/Video toggle), `Z`/`X` (subtitle delay), `CTRL+Z`/`CTRL+X` (audio delay).
 */
fun resolvePlayerOverlayAction(combo: String, config: DesktopHotkeyConfig = DesktopHotkeyConfig()): String? {
    val norm = combo.trim().uppercase()
    return when (norm) {
        "J" -> "seekBack10"
        "K", config.playPause.uppercase() -> "playPause"
        "L" -> "seekForward10"
        "COMMA" -> "frameBack"
        "PERIOD" -> "frameForward"
        "LEFT_BRACKET" -> "speedDown"
        "RIGHT_BRACKET" -> "speedUp"
        "S" -> "cycleSubtitles"
        "F", config.toggleFullscreen.uppercase() -> "toggleFullscreen"
        "M", config.toggleMute.uppercase() -> "toggleMute"
        "I" -> "toggleStats"
        "P" -> "togglePip"
        "A" -> "setAbLoopA"
        "B" -> "setAbLoopB"
        "V" -> "toggleAudioVideo"
        "Z" -> "subDelayDown"
        "X" -> "subDelayUp"
        "CTRL+Z" -> "audioDelayDown"
        "CTRL+X" -> "audioDelayUp"
        "LEFT" -> "seekBack5"
        "RIGHT" -> "seekForward5"
        "UP" -> "volumeUp"
        "DOWN" -> "volumeDown"
        "ESCAPE" -> "closePlayer"
        else -> resolveHotkeyAction(norm, config)
    }
}
