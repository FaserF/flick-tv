// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopLog
import org.json.JSONArray
import org.json.JSONObject
import java.awt.SystemTray
import java.util.concurrent.TimeUnit

data class WindowsPermissionCheck(
    val id: String,
    val label: String,
    val granted: Boolean,
    val detail: String,
    val actionHint: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("granted", granted)
        .put("platform", "windows")
        .put("detail", detail)
        .put("action_hint", actionHint)
}

data class WindowsPermissionsSnapshot(
    val platform: String,
    val telegramApprovalRequired: Boolean,
    val checks: List<WindowsPermissionCheck>,
) {
    val readyCount: Int get() = checks.count { it.granted }
    val totalCount: Int get() = checks.size

    fun toJson(): JSONObject = JSONObject()
        .put("ts", System.currentTimeMillis() / 1000L)
        .put("platform", platform)
        .put("telegram_approval_required", telegramApprovalRequired)
        .put("checks", JSONArray().apply { checks.forEach { put(it.toJson()) } })
        .put("summary", JSONObject().put("ready", readyCount).put("total", totalCount))
}

/**
 * Inspects and manages Windows desktop permissions, Defender Firewall rules,
 * HKCU Run autostart, Focus Assist, Battery Saver, OmniDesk HID, and Telegram Session Gate.
 */
object WindowsPermissionsInspector {
    private const val TAG = "WindowsPermissionsInspector"
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val RUN_VALUE = "SmartHomeLauncher"

    val FIREWALL_RULES: List<Triple<String, String, Int>> = listOf(
        Triple("SmartHomeLauncher Companion 8765", "TCP", 8765),
        Triple("SmartHomeLauncher PhoneLink 8766", "TCP", 8766),
        Triple("SmartHomeLauncher mDNS 5353", "UDP", 5353),
    )

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    fun inspect(
        telegramApprovalRequired: Boolean = true,
        omnideskConnected: Boolean = false,
        respectFocusAssist: Boolean = true,
    ): WindowsPermissionsSnapshot {
        val win = isWindows()
        val vitals = WindowsSystemControl.readVitals()
        val autostart = if (win) isAutostartEnabled() else false
        val firewallOk = if (win) areFirewallRulesInstalled() else false
        val traySupported = runCatching { SystemTray.isSupported() }.getOrDefault(false)

        val checks = listOf(
            WindowsPermissionCheck(
                id = "win_user32_input",
                label = "Win32 SendInput & UIAutomation",
                granted = win,
                detail = if (win) "Ready for media keys & remote input" else "Non-Windows host",
            ),
            WindowsPermissionCheck(
                id = "win_audio_endpoint",
                label = "Windows Audio Endpoint & SMTC",
                granted = win,
                detail = if (win) "Master mute & media transport ready" else "Requires Windows host",
            ),
            WindowsPermissionCheck(
                id = "win_firewall_rules",
                label = "Windows Defender Firewall Rules",
                granted = firewallOk,
                detail = if (firewallOk) "Ports TCP 8765, TCP 8766, UDP 5353 allowed" else "Rules missing for Companion/Phone Link/mDNS",
                actionHint = if (firewallOk) "" else "firewall",
            ),
            WindowsPermissionCheck(
                id = "win_autostart",
                label = "Start with Windows (Minimized)",
                granted = autostart,
                detail = if (autostart) "Registered in HKCU Run (--minimized)" else "Not registered (optional)",
                actionHint = "autostart",
            ),
            WindowsPermissionCheck(
                id = "win_system_tray",
                label = "System Tray Resident Host",
                granted = traySupported,
                detail = if (traySupported) "Background tray available" else "SystemTray unavailable in headless session",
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
                id = "win_focus_assist",
                label = "Focus Assist / Gaming DND",
                granted = !vitals.focusAssistBusy || !respectFocusAssist,
                detail = when {
                    vitals.focusAssistBusy && respectFocusAssist -> "Busy / Fullscreen — toasts muted"
                    vitals.focusAssistBusy -> "Busy detected (override active)"
                    else -> "Notifications allowed"
                },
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

        return WindowsPermissionsSnapshot(
            platform = System.getProperty("os.name").orEmpty().ifBlank { "unknown" },
            telegramApprovalRequired = telegramApprovalRequired,
            checks = checks,
        )
    }

    fun isAutostartEnabled(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            !WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, RUN_VALUE).isNullOrBlank()
        }.getOrDefault(false)
    }

    fun setAutostart(enabled: Boolean, exePath: String? = null): Boolean {
        if (!isWindows()) return false
        return runCatching {
            if (!enabled) {
                WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, RUN_VALUE)
            } else {
                val resolved = exePath?.takeIf { it.isNotBlank() }
                    ?: ProcessHandle.current().info().command().orElse("SmartHomeLauncher.exe")
                WindowsRegistry.setString(
                    WindowsRegistry.Root.CURRENT_USER,
                    RUN_KEY,
                    RUN_VALUE,
                    "\"$resolved\" --minimized",
                )
            }
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed updating autostart registry entry" }
        }.getOrDefault(false)
    }

    fun areFirewallRulesInstalled(): Boolean {
        if (!isWindows()) return false
        return FIREWALL_RULES.all { (name, _, _) ->
            runCatching {
                val proc = ProcessBuilder("netsh", "advfirewall", "firewall", "show", "rule", "name=$name")
                    .redirectErrorStream(true)
                    .start()
                val ok = proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
                if (!ok) proc.destroyForcibly()
                ok
            }.getOrDefault(false)
        }
    }

    /** Generates the elevated PowerShell command string that registers all required firewall rules. */
    fun buildFirewallScript(): String = FIREWALL_RULES.joinToString("; ") { (name, proto, port) ->
        "netsh advfirewall firewall delete rule name=\"$name\" | Out-Null; " +
            "netsh advfirewall firewall add rule name=\"$name\" dir=in action=allow protocol=$proto localport=$port profile=private,domain"
    }

    /** Prompts Windows UAC to add inbound Private/Domain firewall rules for Companion, Phone Link & mDNS. */
    fun requestElevatedFirewallRules(): Boolean {
        if (!isWindows()) return false
        val inner = buildFirewallScript().replace("'", "''")
        val launch = "Start-Process powershell.exe -Verb RunAs -ArgumentList '-NoProfile','-Command','$inner'"
        return runCatching {
            ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", launch).start()
            true
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Failed launching elevated firewall setup" }
        }.getOrDefault(false)
    }
}
