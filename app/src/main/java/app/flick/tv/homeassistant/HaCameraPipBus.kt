// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.homeassistant

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight process-wide event bus for doorbell and security camera PiP alerts on TV.
 */
object HaCameraPipBus {
    private val _alert = MutableStateFlow<TvCameraPipAlert?>(null)
    val alert: StateFlow<TvCameraPipAlert?> = _alert.asStateFlow()

    fun emit(alert: TvCameraPipAlert) {
        _alert.value = alert
    }

    fun dismiss() {
        _alert.value = null
    }
}
