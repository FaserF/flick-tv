// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.omnidesk.OmniDeskWinRtClient
import de.faserf.desktop.shell.ShortcutEntry
import de.faserf.desktop.shell.WindowsSystemVisualState
import de.faserf.desktop.shell.WindowsThemeAndA11ySync
import java.io.Closeable
import java.nio.file.Path

/**
 * Coordinates all centralized `desktop-windows-core:11.3.0` & `desktop-shell-core:11.3.0`
 * Windows 11 native integrations for Smart Home Launcher:
 * - System-wide Global Hotkeys (`RegisterHotKey`)
 * - Taskbar progress, overlay badge, thumbnail toolbar & Jump Lists
 * - Wake Lock, Session Lock/Unlock & Battery Saver lifecycle hooks
 * - Event-driven Clipboard Listener
 * - Custom URI scheme (`smarthome-launcher://`) & media file associations
 * - Windows Theme / Accent / High-Contrast / Reduced-Motion sync
 * - OmniDesk WinRT low-latency Toast transport
 */
class WindowsNativeCoordinator(
    private val winRtClient: OmniDeskWinRtClient = OmniDeskWinRtClient(),
    private val onOpenHermes: () -> Unit = {},
    private val onOpenCommandPalette: () -> Unit = {},
    private val onPlayPause: () -> Unit = {},
    private val onContinuityPull: () -> Unit = {},
    private val onSessionLock: () -> Unit = {},
    private val onSessionUnlock: () -> Unit = {},
    private val onClipboardSequenceChanged: (Int) -> Unit = {},
) : Closeable {
    val globalHotkeys = WindowsGlobalHotkeys()
    val lifecycle = WindowsLifecycleBridge()
    val clipboardListener = WindowsClipboardListener(onClipboardChanged = onClipboardSequenceChanged)

    fun start(executablePath: String? = ProcessHandle.current().info().command().orElse(null)) {
        WindowsToastBridge.setTransport(winRtClient)
        WindowsThemeAndA11ySync.refresh()

        registerDefaultGlobalHotkeys()
        lifecycle.addSessionListener { event ->
            when (event) {
                WindowsSessionEvent.LOCK -> onSessionLock()
                WindowsSessionEvent.UNLOCK -> onSessionUnlock()
                else -> Unit
            }
        }
        lifecycle.refreshPowerState()
        clipboardListener.start()

        if (!executablePath.isNullOrBlank()) {
            registerJumpListAndProtocols(executablePath)
        }
        DesktopLog.i(TAG) { "WindowsNativeCoordinator started (hotkeys=${globalHotkeys.listBindings().size})" }
    }

    fun registerDefaultGlobalHotkeys() {
        globalHotkeys.register("hermes", DEFAULT_HOTKEY_HERMES, onOpenHermes)
        globalHotkeys.register("palette", DEFAULT_HOTKEY_PALETTE, onOpenCommandPalette)
        globalHotkeys.register("play_pause", DEFAULT_HOTKEY_PLAY_PAUSE, onPlayPause)
        globalHotkeys.register("continuity_pull", DEFAULT_HOTKEY_CONTINUITY_PULL, onContinuityPull)
    }

    fun rebindGlobalHotkey(id: String, combo: String): HotkeyRegistrationStatus =
        globalHotkeys.rebind(id, combo)

    fun registerJumpListAndProtocols(executablePath: String) {
        WindowsFileAndProtocolRegistrar.registerProtocol(
            ProtocolSchemeSpec(
                scheme = "smarthome-launcher",
                displayName = LauncherWindowsSupport.APP_LABEL,
                executablePath = executablePath,
            ),
        )
        WindowsTaskbarBridge.registerJumpList(
            appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID,
            executablePath = executablePath,
            tasks = listOf(
                JumpListTask("Media Hub", "smarthome-launcher://media", "Open Media Hub"),
                JumpListTask("Smart Home", "smarthome-launcher://smarthome", "Control Home Assistant"),
                JumpListTask("Hermes AI", "smarthome-launcher://hermes", "Open Hermes AI Assistant"),
                JumpListTask("SwitchCraft", "smarthome-launcher://switchcraft", "Open SwitchCraft"),
                JumpListTask("Settings", "smarthome-launcher://settings", "Open Settings"),
            ),
        )
    }

    fun registerMediaFileAssociations(executablePath: String): Int =
        WindowsFileAndProtocolRegistrar.registerDefaultMediaAssociations(
            appName = LauncherWindowsSupport.APP_LABEL,
            progIdPrefix = LauncherWindowsSupport.APP_NAME,
            executablePath = executablePath,
        )

    fun syncTaskbarDownloadProgress(hwnd: Long, completed: Long, total: Long) {
        if (total <= 0L || completed >= total) {
            WindowsTaskbarBridge.setProgressState(hwnd, TaskbarProgressState.NO_PROGRESS)
        } else {
            WindowsTaskbarBridge.setProgressState(hwnd, TaskbarProgressState.NORMAL)
            WindowsTaskbarBridge.setProgressValue(hwnd, completed, total)
        }
    }

    fun syncTaskbarUnreadBadge(hwnd: Long, unreadCount: Int, badgeIconPath: Path? = null) {
        if (unreadCount <= 0) {
            WindowsTaskbarBridge.setOverlayIcon(hwnd, null, "")
        } else {
            WindowsTaskbarBridge.setOverlayIcon(hwnd, badgeIconPath, "$unreadCount unread notifications")
        }
    }

    fun currentVisualState(): WindowsSystemVisualState = WindowsThemeAndA11ySync.state.value

    fun verifySensitiveAction(reason: String): Boolean = winRtClient.verifyWindowsHello(reason).verified

    override fun close() {
        WindowsToastBridge.setTransport(null)
        clipboardListener.close()
        globalHotkeys.close()
        lifecycle.close()
    }

    companion object {
        private const val TAG = "WindowsNativeCoordinator"
        const val DEFAULT_HOTKEY_HERMES = "CTRL+ALT+H"
        const val DEFAULT_HOTKEY_PALETTE = "CTRL+ALT+SPACE"
        const val DEFAULT_HOTKEY_PLAY_PAUSE = "CTRL+ALT+P"
        const val DEFAULT_HOTKEY_CONTINUITY_PULL = "CTRL+ALT+V"

        /** Default keyboard shortcuts displayed in the global `?` [FaserfShortcutsModal]. */
        val SHORTCUT_ENTRIES: List<ShortcutEntry> = listOf(
            ShortcutEntry("Global", "Open Command Palette", "CTRL+K", "Search views, media & actions"),
            ShortcutEntry("Global", "Global Command Palette (OS)", DEFAULT_HOTKEY_PALETTE, "Works even while unfocused"),
            ShortcutEntry("Global", "Open Hermes AI (OS)", DEFAULT_HOTKEY_HERMES, "System-wide Hermes jump"),
            ShortcutEntry("Global", "Continuity: Pull to Here (OS)", DEFAULT_HOTKEY_CONTINUITY_PULL, "Pull active playback/context"),
            ShortcutEntry("Global", "Play / Pause Media (OS)", DEFAULT_HOTKEY_PLAY_PAUSE, "Global playback toggle"),
            ShortcutEntry("Global", "Keyboard Shortcuts", "CTRL+/", "Toggle this cheat sheet"),
            ShortcutEntry("Global", "Settings", "CTRL+,", "Open app settings"),
            ShortcutEntry("Navigation", "Navigate Back", "ALT+LEFT"),
            ShortcutEntry("Navigation", "Navigate Forward", "ALT+RIGHT"),
            ShortcutEntry("Navigation", "Toggle Fullscreen", "F11"),
            ShortcutEntry("Media Player", "Seek -10s / Play-Pause / +10s", "J / K / L"),
            ShortcutEntry("Media Player", "Frame Step Back / Forward", "COMMA / PERIOD"),
            ShortcutEntry("Media Player", "Speed Down / Up", "LEFT_BRACKET / RIGHT_BRACKET"),
            ShortcutEntry("Media Player", "Toggle Picture-in-Picture", "P"),
            ShortcutEntry("Media Player", "Cycle Subtitles", "S"),
            ShortcutEntry("Media Player", "Toggle Mute", "M"),
            ShortcutEntry("Media Player", "Toggle Stats Overlay", "I"),
        )
    }
}
