// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Playback status mirrored to Windows System Media Transport Controls (SMTC). */
enum class SmtcPlaybackStatus { CLOSED, STOPPED, PLAYING, PAUSED }

/** Current Windows SMTC metadata snapshot. */
data class SmtcMetadata(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val status: SmtcPlaybackStatus = SmtcPlaybackStatus.STOPPED,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val mediaType: String = "music",
)

/**
 * Windows System Media Transport Controls (SMTC) & Hardware Media Key bridge.
 *
 * Tracks the active media metadata state, accepts hardware media key commands
 * (`play_pause`, `play`, `pause`, `next`, `previous`, `stop`, `seek`), and publishes
 * state changes cleanly without requiring native WinRT DLLs during headless JVM tests.
 */
class WindowsSmtcBridge(
    private val onPlayPause: () -> Unit = {},
    private val onNext: () -> Unit = {},
    private val onPrevious: () -> Unit = {},
    private val onStop: () -> Unit = {},
    private val onSeekMs: (Long) -> Unit = {},
    private val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows"),
    private val onPublishRemote: ((SmtcMetadata) -> Unit)? = null,
) {
    private val _metadata = MutableStateFlow(SmtcMetadata())
    val metadata: StateFlow<SmtcMetadata> = _metadata.asStateFlow()

    fun publish(meta: SmtcMetadata) {
        _metadata.value = meta
        onPublishRemote?.invoke(meta)
        if (isWindows) {
            DesktopLog.d(TAG) { "SMTC update: [${meta.status}] ${meta.title} — ${meta.artist}" }
        }
    }

    fun clear() {
        val closed = SmtcMetadata(status = SmtcPlaybackStatus.CLOSED)
        _metadata.value = closed
        onPublishRemote?.invoke(closed)
    }

    /** Handles an OS / hardware media key or SMTC button command. */
    fun handleCommand(command: String, positionMs: Long? = null): Boolean {
        return when (command.trim().lowercase()) {
            "play_pause", "toggle" -> {
                onPlayPause()
                true
            }
            "play" -> {
                if (_metadata.value.status != SmtcPlaybackStatus.PLAYING) onPlayPause()
                true
            }
            "pause" -> {
                if (_metadata.value.status == SmtcPlaybackStatus.PLAYING) onPlayPause()
                true
            }
            "next", "next_track" -> {
                onNext()
                true
            }
            "previous", "prev", "previous_track" -> {
                onPrevious()
                true
            }
            "stop" -> {
                onStop()
                true
            }
            "seek" -> {
                if (positionMs != null && positionMs >= 0L) {
                    onSeekMs(positionMs)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    private companion object {
        const val TAG = "WindowsSmtcBridge"
    }
}
