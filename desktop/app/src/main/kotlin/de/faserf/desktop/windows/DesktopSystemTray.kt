// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.AppWindow
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.shell.TrayMenuItem
import de.faserf.desktop.shell.Win32SystemTray
import java.io.Closeable
import java.nio.file.Path

/**
 * Native Windows 11 FFM System Tray resident host (`Shell_NotifyIconW` via [Win32SystemTray]).
 * Replaces legacy AWT `SystemTray` when running under `compose-dcomp`, using a crisp HiDPI `tray.ico`.
 */
class DesktopSystemTray(
    private val onShowWindow: () -> Unit,
    private val onOpenPhoneLink: () -> Unit,
    private val onSyncClipboard: () -> Unit,
    private val onQuit: () -> Unit,
    private val onRemotePlayPause: () -> Unit = {},
    private val onPullToHere: () -> Unit = {},
    private val onOpenHandoffPicker: () -> Unit = onShowWindow,
    private val onQuickPasteClipboard: (Int) -> Unit = {},
    private val iconPathProvider: () -> Path? = { AppWindow.resolveBrandIconPath("tray.ico") },
) : Closeable {
    @Volatile private var nativeTray: Win32SystemTray? = null
    @Volatile private var latestClipboardPreviews: List<String> = emptyList()

    fun install(): Boolean {
        nativeTray?.let { if (it.isActive) return true }
        if (!System.getProperty("os.name").startsWith("Windows")) {
            DesktopLog.d(TAG) { "Win32SystemTray skipped on non-Windows host" }
            return false
        }
        val icoPath = iconPathProvider()
        if (icoPath == null) {
            DesktopLog.w(TAG) { "tray.ico not found; system tray icon disabled" }
            return false
        }
        return runCatching {
            val items = listOf(
                TrayMenuItem(id = 101, label = "Open Smart Home Launcher", onClick = onShowWindow),
                TrayMenuItem(id = 102, label = "Phone Link", onClick = onOpenPhoneLink),
                TrayMenuItem.separator(103),
                TrayMenuItem(id = 104, label = "Continuity: Remote Play / Pause", onClick = onRemotePlayPause),
                TrayMenuItem(id = 105, label = "Continuity: Pull to Here", onClick = onPullToHere),
                TrayMenuItem(id = 106, label = "Paste Latest Clipboard Item", onClick = {
                    if (latestClipboardPreviews.isNotEmpty()) onQuickPasteClipboard(0)
                }),
                TrayMenuItem(id = 107, label = "Open Handoff Picker", onClick = onOpenHandoffPicker),
                TrayMenuItem(id = 108, label = "Sync Clipboard", onClick = onSyncClipboard),
                TrayMenuItem.separator(109),
                TrayMenuItem(id = 110, label = "Quit", onClick = onQuit),
            )
            val tray = Win32SystemTray.create(
                tooltip = "Smart Home Launcher",
                icoPath = icoPath,
                menuItems = items,
                onActivate = onShowWindow,
            )
            if (tray.isActive) {
                nativeTray = tray
                true
            } else {
                tray.close()
                false
            }
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed installing native Win32 system tray icon" }
        }.getOrDefault(false)
    }

    /** Updates the cached clipboard previews and reflects count in the tray tooltip. */
    fun updateClipboardHistoryItems(previews: List<String>) {
        latestClipboardPreviews = previews.take(10)
        val suffix = if (latestClipboardPreviews.isEmpty()) "" else " (${latestClipboardPreviews.size} clipboard items)"
        nativeTray?.updateTooltip("Smart Home Launcher$suffix")
    }

    /** Fallback notification hook when Windows toast bridge falls back to tray tooltip update. */
    fun showNotification(title: String, message: String) {
        val tip = "$title: $message".take(120)
        nativeTray?.updateTooltip(tip)
    }

    override fun close() {
        val tray = nativeTray ?: return
        nativeTray = null
        runCatching { tray.close() }
    }

    companion object {
        private const val TAG = "DesktopSystemTray"
    }
}
