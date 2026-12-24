// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import java.awt.Color
import java.awt.Menu
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.io.Closeable

/**
 * Background Windows System Tray resident host supporting Minimize-to-Tray,
 * native Windows toast popups, and a minimal Continuity Flyout menu
 * (Active Remote Play/Pause, Pull-to-Here, Clipboard History quick paste, Open Handoff Picker).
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
) : Closeable {
    private var trayIcon: TrayIcon? = null
    private var clipboardMenu: Menu? = null

    fun install(): Boolean {
        if (trayIcon != null) return true
        val supported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        if (!supported) {
            DesktopLog.d(TAG) { "SystemTray unsupported in this environment" }
            return false
        }
        return runCatching {
            val clipSubMenu = Menu("Clipboard History").also { clipboardMenu = it }
            val menu = PopupMenu().apply {
                add(MenuItem("Open Smart Home Launcher").apply { addActionListener { onShowWindow() } })
                add(MenuItem("Phone Link").apply { addActionListener { onOpenPhoneLink() } })
                addSeparator()
                add(MenuItem("Continuity: Remote Play / Pause").apply { addActionListener { onRemotePlayPause() } })
                add(MenuItem("Continuity: Pull to Here").apply { addActionListener { onPullToHere() } })
                add(clipSubMenu)
                add(MenuItem("Open Handoff Picker").apply { addActionListener { onOpenHandoffPicker() } })
                add(MenuItem("Sync Clipboard").apply { addActionListener { onSyncClipboard() } })
                addSeparator()
                add(MenuItem("Quit").apply { addActionListener { onQuit() } })
            }
            val icon = TrayIcon(createTrayGlyph(), "Smart Home Launcher", menu).apply {
                isImageAutoSize = true
                addActionListener { onShowWindow() }
            }
            SystemTray.getSystemTray().add(icon)
            trayIcon = icon
            true
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed installing system tray icon" }
        }.getOrDefault(false)
    }

    /** Updates the quick-paste Clipboard History submenu items shown in the Continuity Flyout. */
    fun updateClipboardHistoryItems(previews: List<String>) {
        val menu = clipboardMenu ?: return
        runCatching {
            menu.removeAll()
            if (previews.isEmpty()) {
                menu.add(MenuItem("(Empty)").apply { isEnabled = false })
            } else {
                previews.take(10).forEachIndexed { idx, label ->
                    val safe = label.replace('\n', ' ').take(48)
                    menu.add(MenuItem(safe).apply { addActionListener { onQuickPasteClipboard(idx) } })
                }
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "Failed updating tray clipboard menu: ${err.message}" }
        }
    }

    fun showNotification(title: String, message: String, type: TrayIcon.MessageType = TrayIcon.MessageType.INFO) {
        val icon = trayIcon ?: return
        runCatching { icon.displayMessage(title.take(64), message.take(200), type) }
    }

    override fun close() {
        val icon = trayIcon ?: return
        runCatching { SystemTray.getSystemTray().remove(icon) }
        trayIcon = null
        clipboardMenu = null
    }

    private fun createTrayGlyph(): BufferedImage {
        val img = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = Color(0x38, 0xBD, 0xF8)
        g.fillRoundRect(1, 1, 14, 14, 4, 4)
        g.color = Color(0x0B, 0x11, 0x20)
        g.fillOval(5, 5, 6, 6)
        g.dispose()
        return img
    }

    companion object {
        private const val TAG = "DesktopSystemTray"
    }
}
