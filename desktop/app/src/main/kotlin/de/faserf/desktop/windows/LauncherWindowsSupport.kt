// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.notify.NotificationEnvelope
import org.json.JSONObject
import java.awt.SystemTray

/** Launcher-specific snapshot preserving `telegram_approval_required` JSON field over `desktop-windows-core`. */
data class LauncherPermissionsSnapshot(
    val base: WindowsPermissionsSnapshot,
    val telegramApprovalRequired: Boolean,
) {
    val platform: String get() = base.platform
    val checks: List<WindowsPermissionCheck> get() = base.checks
    val readyCount: Int get() = base.readyCount
    val totalCount: Int get() = base.totalCount

    fun toJson(): JSONObject = base.toJson()
        .put("telegram_approval_required", telegramApprovalRequired)
}

/**
 * Smart Home Launcher constants and thin delegates onto `de.faserf:desktop-windows-core:11.2.0`.
 */
object LauncherWindowsSupport {
    const val APP_NAME = "SmartHomeLauncher"
    const val APP_LABEL = "Smart Home Launcher"
    const val EXE_NAME = "SmartHomeLauncher.exe"
    const val INSTALLER_NAME = "SmartHomeLauncher-windows-x64.exe"
    const val APP_USER_MODEL_ID = "FaserF.SmartHomeLauncher"
    const val CONTROL_ENV_ENABLE = "SMARTHOME_CONTROL_API"
    const val DISPLAY_RECOVERY_KEY = "Software\\FaserF\\SmartHomeLauncher\\DisplayModeOverride"

    val RecoveryBackend: DisplayRecovery.Backend = RegistryRecoveryBackend(DISPLAY_RECOVERY_KEY)

    val FIREWALL_RULES: List<FirewallRuleSpec> = listOf(
        FirewallRuleSpec("SmartHomeLauncher Companion 8765", "TCP", 8765),
        FirewallRuleSpec("SmartHomeLauncher PhoneLink 8766", "TCP", 8766),
        FirewallRuleSpec("SmartHomeLauncher MCP 8000", "TCP", 8000),
        FirewallRuleSpec("SmartHomeLauncher mDNS 5353", "UDP", 5353),
    )

    val permissions: WindowsPermissionsInspector = WindowsPermissionsInspector(
        appName = APP_NAME,
        exeName = EXE_NAME,
        firewallRules = FIREWALL_RULES,
    )

    fun inspectPermissions(
        telegramApprovalRequired: Boolean = true,
        omnideskConnected: Boolean = false,
        respectFocusAssist: Boolean = true,
    ): LauncherPermissionsSnapshot {
        val vitals = WindowsSystemControl.readVitals()
        val traySupported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val extra = listOf(
            WindowsPermissionCheck(
                id = "win_user32_input",
                label = "Win32 SendInput & UIAutomation",
                granted = isWindows,
                detail = if (isWindows) "Ready for media keys & remote input" else "Non-Windows host",
            ),
            WindowsPermissionCheck(
                id = "win_omnidesk_hid",
                label = "OmniDesk HID / LampArray Sidecar",
                granted = omnideskConnected,
                detail = if (omnideskConnected) "Sidecar reachable" else "No local OmniDesk daemon detected",
            ),
            WindowsPermissionCheck(
                id = "win_battery_saver",
                label = "Windows Battery Saver State",
                granted = !vitals.batterySaver,
                detail = if (vitals.batterySaver) "Battery saver active (throttled)" else "Normal power state",
            ),
            WindowsPermissionCheck(
                id = "telegram_approval_gate",
                label = "Telegram Session Approval Gate",
                granted = telegramApprovalRequired,
                detail = if (telegramApprovalRequired) {
                    "Protected — remote input/power requires Telegram approval"
                } else {
                    "Pre-approved — remote control allowed for paired devices"
                },
                actionHint = "telegram_gate",
            ),
        )
        val base = permissions.inspect(
            respectFocusAssist = respectFocusAssist,
            trayAvailable = traySupported,
            extraChecks = extra,
        )
        return LauncherPermissionsSnapshot(base = base, telegramApprovalRequired = telegramApprovalRequired)
    }

    fun isAutostartEnabled(): Boolean = permissions.isAutostartEnabled()
    fun setAutostart(enabled: Boolean, exePath: String? = null): Boolean = permissions.setAutostart(enabled, exePath)
    fun buildFirewallScript(): String = permissions.buildFirewallScript()
    fun requestElevatedFirewallRules(): Boolean = permissions.requestElevatedFirewallRules()

    fun showNotificationEnvelope(
        envelope: NotificationEnvelope,
        mutedApps: Set<String> = emptySet(),
        respectFocusAssist: Boolean = true,
        fallbackTrayNotify: (String, String) -> Unit = { _, _ -> },
    ): Boolean = WindowsToastBridge.showEnvelope(
        envelope = envelope,
        appUserModelId = APP_USER_MODEL_ID,
        appLabel = APP_LABEL,
        urlScheme = "smarthomelauncher",
        mutedApps = mutedApps,
        respectFocusAssist = respectFocusAssist,
        fallbackTrayNotify = fallbackTrayNotify,
    )

    fun pollOsNotifications(deviceId: String = "windows-desktop"): List<NotificationEnvelope> =
        WindowsNotificationListenerBridge.pollNotifications(deviceId = deviceId)

    fun removeOsNotification(notificationId: String): Boolean =
        WindowsNotificationListenerBridge.removeOsNotification(notificationId)
}
