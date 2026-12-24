// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pure 500 ms D-Pad SELECT/OK long-press state machine with KeyUp suppression:
 * - Short press fires [onShortPress].
 * - Holding `DPAD_CENTER` / `ENTER` for `500 ms` fires [onLongPress] and swallows the trailing KeyUp.
 * - Pressing `Key.Menu` or `Key.Info` opens the context menu immediately.
 */
class DpadSelectHoldState {
    private var isKeyDown = false
    private var suppressNextKeyUp = false
    private var holdFired = false

    fun onKeyDown(isSelectKey: Boolean): Boolean {
        if (!isSelectKey) return false
        if (!isKeyDown) {
            isKeyDown = true
            holdFired = false
            return true // caller starts 500 ms timer
        }
        return false
    }

    fun onHoldTimeout(): Boolean {
        if (!isKeyDown || holdFired) return false
        holdFired = true
        suppressNextKeyUp = true
        return true
    }

    /** Returns `true` if caller should fire short-press click action. */
    fun onKeyUp(isSelectKey: Boolean): Boolean {
        if (!isSelectKey) return false
        val wasShort = isKeyDown && !holdFired && !suppressNextKeyUp
        isKeyDown = false
        holdFired = false
        suppressNextKeyUp = false
        return wasShort
    }
}

@Composable
fun Modifier.dpadSelectHoldAndMenu(
    holdDurationMs: Long = 500L,
    onShortPress: () -> Unit,
    onHoldMenu: () -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    val state = remember { DpadSelectHoldState() }
    val jobRef = remember { arrayOfNulls<Job>(1) }

    return this.onPreviewKeyEvent { ev ->
        val isSelect = ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter
        val isMenu = ev.key == Key.Menu || ev.key == Key.Info
        if (isMenu && ev.type == KeyEventType.KeyDown) {
            onHoldMenu()
            return@onPreviewKeyEvent true
        }
        if (!isSelect) return@onPreviewKeyEvent false
        when (ev.type) {
            KeyEventType.KeyDown -> {
                if (state.onKeyDown(true)) {
                    jobRef[0]?.cancel()
                    jobRef[0] = scope.launch {
                        delay(holdDurationMs)
                        if (state.onHoldTimeout()) onHoldMenu()
                    }
                }
                true
            }
            KeyEventType.KeyUp -> {
                jobRef[0]?.cancel()
                if (state.onKeyUp(true)) onShortPress()
                true
            }
            else -> false
        }
    }
}
