// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import java.io.File

/**
 * Manages Windows per-user autostart via `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`
 * (`SmartHomeLauncher` value) and cleans up legacy `HermesSuperApp` autostart entries.
 */
object WindowsAutostart {
    const val RUN_KEY = """Software\Microsoft\Windows\CurrentVersion\Run"""
    const val VALUE_NAME = "SmartHomeLauncher"
    const val LEGACY_VALUE_NAME = "HermesSuperApp"

    fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    fun isEnabled(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME) != null
        }.getOrDefault(false)
    }

    fun currentCommand(): String? {
        if (!isWindows()) return null
        return runCatching {
            WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME)
        }.getOrNull()
    }

    fun setEnabled(enabled: Boolean, exePath: String = resolveExecutablePath()): Boolean {
        if (!isWindows()) return false
        return runCatching {
            if (enabled) {
                val cmd = "\"$exePath\" --minimized"
                val ok = WindowsRegistry.setString(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME, cmd)
                if (ok) removeLegacyHermesAutostart()
                ok
            } else {
                WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME)
            }
        }.getOrDefault(false)
    }

    fun removeLegacyHermesAutostart(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, LEGACY_VALUE_NAME)
        }.getOrDefault(false)
    }

    fun resolveExecutablePath(): String {
        val currentCmd = ProcessHandle.current().info().command().orElse("")
        if (currentCmd.endsWith("SmartHomeLauncher.exe", ignoreCase = true) && File(currentCmd).isFile) {
            return currentCmd
        }
        val localApp = System.getenv("LOCALAPPDATA").orEmpty()
        if (localApp.isNotBlank()) {
            val candidate = File(localApp, "Programs\\Smart Home Launcher\\SmartHomeLauncher.exe")
            if (candidate.isFile) return candidate.absolutePath
        }
        return if (currentCmd.isNotBlank()) currentCmd else "SmartHomeLauncher.exe"
    }
}
