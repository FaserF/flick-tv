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
 * Provides Show/Hide, Play/Pause, Remote Agent / MCP `:8000` toggle, Open SwitchCraft,
 * Open Settings, Phone Link, minimize-to-tray, and native Windows Toast feedback.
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
    private val onHideWindow: () -> Unit = {},
    private val isWindowVisible: () -> Boolean = { true },
    private val onToggleRemoteAgent: (() -> Unit)? = null,
    private val onOpenSwitchCraft: () -> Unit = onShowWindow,
    private val onOpenSettings: () -> Unit = onShowWindow,
    private val onCheckUpdates: (() -> Unit)? = null,
    private val iconPathProvider: () -> Path? = { AppWindow.resolveBrandIconPath("tray.ico") },
) : Closeable {
    @Volatile private var nativeTray: Win32SystemTray? = null
    @Volatile private var latestClipboardPreviews: List<String> = emptyList()
    @Volatile private var remoteAgentLabel: String = "Remote Agent / MCP :8000 (Stopped)"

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
            val items = buildMenuItems()
            val tray = Win32SystemTray.create(
                tooltip = "Smart Home Launcher",
                icoPath = icoPath,
                menuItems = items,
                onActivate = {
                    if (isWindowVisible()) onHideWindow() else onShowWindow()
                },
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

    private fun buildMenuItems(): List<TrayMenuItem> = buildList {
        add(
            TrayMenuItem(
                id = 101,
                label = "Show / Hide Smart Home Launcher",
                onClick = { if (isWindowVisible()) onHideWindow() else onShowWindow() },
            ),
        )
        add(TrayMenuItem(id = 102, label = "Play / Pause", onClick = onRemotePlayPause))
        if (onToggleRemoteAgent != null) {
            add(
                TrayMenuItem(
                    id = 103,
                    label = "Toggle $remoteAgentLabel",
                    onClick = onToggleRemoteAgent,
                ),
            )
        }
        add(TrayMenuItem.separator(104))
        add(TrayMenuItem(id = 105, label = "Phone Link", onClick = onOpenPhoneLink))
        add(TrayMenuItem(id = 106, label = "Open SwitchCraft", onClick = onOpenSwitchCraft))
        add(TrayMenuItem(id = 107, label = "Open Settings", onClick = onOpenSettings))
        if (onCheckUpdates != null) {
            add(TrayMenuItem(id = 115, label = "Check for Updates", onClick = onCheckUpdates))
        }
        add(TrayMenuItem.separator(108))
        add(TrayMenuItem(id = 109, label = "Continuity: Pull to Here", onClick = onPullToHere))
        add(
            TrayMenuItem(
                id = 110,
                label = "Paste Latest Clipboard Item",
                onClick = { if (latestClipboardPreviews.isNotEmpty()) onQuickPasteClipboard(0) },
            ),
        )
        add(TrayMenuItem(id = 111, label = "Open Handoff Picker", onClick = onOpenHandoffPicker))
        add(TrayMenuItem(id = 112, label = "Sync Clipboard", onClick = onSyncClipboard))
        add(TrayMenuItem.separator(113))
        add(TrayMenuItem(id = 114, label = "Quit", onClick = onQuit))
    }

    /** Updates the cached clipboard previews and reflects count in the tray tooltip. */
    fun updateClipboardHistoryItems(previews: List<String>) {
        latestClipboardPreviews = previews.take(10)
        val suffix = if (latestClipboardPreviews.isEmpty()) "" else " (${latestClipboardPreviews.size} clipboard items)"
        nativeTray?.updateTooltip("Smart Home Launcher$suffix")
    }

    /** Updates the Remote Agent / MCP status text shown in the tray tooltip and menu. */
    fun setRemoteAgentStatus(statusText: String) {
        remoteAgentLabel = statusText.ifBlank { "Remote Agent / MCP :8000" }
        nativeTray?.updateTooltip("Smart Home Launcher · $remoteAgentLabel".take(120))
    }

    /** Minimizes the window to the tray and surfaces a native Windows Toast notification. */
    fun minimizeToTray(hideWindow: () -> Unit = onHideWindow) {
        hideWindow()
        showToast(
            title = "Smart Home Launcher",
            message = "Running in system tray · $remoteAgentLabel",
        )
    }

    /** Shows a native Windows Toast via [WindowsToastBridge], falling back to a tray tooltip update. */
    fun showToast(
        title: String,
        message: String,
        mutedApps: Set<String> = emptySet(),
        respectFocusAssist: Boolean = true,
    ): Boolean = WindowsToastBridge.showToast(
        title = title,
        body = message,
        appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID,
        appLabel = LauncherWindowsSupport.APP_LABEL,
        mutedApps = mutedApps,
        respectFocusAssist = respectFocusAssist,
        fallbackTrayNotify = { t, b -> showNotification(t, b) },
    )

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
