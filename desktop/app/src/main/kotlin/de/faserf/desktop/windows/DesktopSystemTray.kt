// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import java.awt.Color
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.io.Closeable

/**
 * Background Windows System Tray resident host supporting Minimize-to-Tray,
 * native Windows toast popups for incoming phone notifications/SMS/calls, and quick actions.
 */
class DesktopSystemTray(
    private val onShowWindow: () -> Unit,
    private val onOpenPhoneLink: () -> Unit,
    private val onSyncClipboard: () -> Unit,
    private val onQuit: () -> Unit,
) : Closeable {
    private var trayIcon: TrayIcon? = null

    fun install(): Boolean {
        if (trayIcon != null) return true
        val supported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        if (!supported) {
            DesktopLog.d(TAG) { "SystemTray unsupported in this environment" }
            return false
        }
        return runCatching {
            val menu = PopupMenu().apply {
                add(MenuItem("Open Smart Home Launcher").apply { addActionListener { onShowWindow() } })
                add(MenuItem("Phone Link").apply { addActionListener { onOpenPhoneLink() } })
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

    fun showNotification(title: String, message: String, type: TrayIcon.MessageType = TrayIcon.MessageType.INFO) {
        val icon = trayIcon ?: return
        runCatching { icon.displayMessage(title.take(64), message.take(200), type) }
    }

    override fun close() {
        val icon = trayIcon ?: return
        runCatching { SystemTray.getSystemTray().remove(icon) }
        trayIcon = null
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
