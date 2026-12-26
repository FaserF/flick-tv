// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.windows.WindowsToastBridge

/**
 * Reusable Windows Permissions, Firewall, Autostart, Focus Assist, and Telegram Session Gate health card.
 * Rendered in both Settings and Automations Tab 4 (matching `hermes-plugins/windows-automation`).
 */
@Composable
fun WindowsPermissionsPanel(
    preferences: DesktopPreferences,
    controller: DesktopAppController,
) {
    var refreshTick by remember { mutableStateOf(0) }
    var feedback by remember { mutableStateOf("") }
    val i18n = LocalDesktopI18n.current
    val snapshot = remember(
        refreshTick,
        preferences.telegramApprovalRequired,
        preferences.respectFocusAssist,
    ) {
        LauncherWindowsSupport.inspectPermissions(
            telegramApprovalRequired = preferences.telegramApprovalRequired,
            omnideskConnected = controller.omnideskStatus.value.daemonOnline,
            respectFocusAssist = preferences.respectFocusAssist,
        )
    }
    var autostartChecked by remember(refreshTick) {
        mutableStateOf(LauncherWindowsSupport.isAutostartEnabled())
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        tr("desk_win_perm_title"),
                        fontWeight = FontWeight.SemiBold,
                        color = DesktopColors.TextPrimary,
                    )
                    Text(
                        "${snapshot.readyCount}/${snapshot.totalCount} ${tr("desk_win_perm_ready")}",
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedButton(onClick = { refreshTick++ }) {
                    Text(tr("desk_win_perm_refresh"))
                }
            }

            snapshot.checks.forEach { check ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(check.label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                        Text(check.detail, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        text = if (check.granted) "OK" else "!",
                        color = if (check.granted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_autostart_toggle"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = autostartChecked,
                    onCheckedChange = { enabled ->
                        val ok = LauncherWindowsSupport.setAutostart(enabled)
                        autostartChecked = enabled && ok
                        feedback = if (ok) i18n.get("desk_win_autostart_saved") else i18n.get("desk_win_action_windows_only")
                        refreshTick++
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_telegram_gate"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = preferences.telegramApprovalRequired,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(telegramApprovalRequired = enabled) }
                        refreshTick++
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_focus_assist"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = preferences.respectFocusAssist,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(respectFocusAssist = enabled) }
                        refreshTick++
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_auto_mute_call"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = preferences.autoMuteOnCall,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(autoMuteOnCall = enabled) }
                    },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val ok = LauncherWindowsSupport.requestElevatedFirewallRules()
                    feedback = if (ok) i18n.get("desk_win_firewall_requested") else i18n.get("desk_win_action_windows_only")
                }) {
                    Text(tr("desk_win_firewall_btn"))
                }
                OutlinedButton(onClick = {
                    val shown = WindowsToastBridge.showToast(
                        title = LauncherWindowsSupport.APP_LABEL,
                        body = i18n.get("desk_win_test_toast_body"),
                        appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID,
                        appLabel = LauncherWindowsSupport.APP_LABEL,
                        respectFocusAssist = false,
                        fallbackTrayNotify = { t, b -> controller.onTrayNotification?.invoke(t, b) },
                    )
                    feedback = if (shown) i18n.get("desk_win_test_toast_sent") else i18n.get("desk_win_action_windows_only")
                }) {
                    Text(tr("desk_win_test_toast_btn"))
                }
            }

            if (feedback.isNotBlank()) {
                Text(feedback, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }

            // Centralized Windows 11 Native Capabilities (v11.3.0)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Global Hotkeys & Native Integrations",
                    color = DesktopColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "Hermes: Ctrl+Alt+H · Palette: Ctrl+Alt+Space · Play/Pause: Ctrl+Alt+P · Continuity: Ctrl+Alt+V",
                    color = DesktopColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val exe = ProcessHandle.current().info().command().orElse("")
                        val ok = if (exe.isNotBlank()) {
                            de.faserf.desktop.windows.WindowsFileAndProtocolRegistrar.registerDefaultMediaAssociations(
                                appName = LauncherWindowsSupport.APP_LABEL,
                                progIdPrefix = LauncherWindowsSupport.APP_NAME,
                                executablePath = exe,
                            ) > 0
                        } else false
                        feedback = if (ok) "Media file associations registered (.m3u8, .flac, .mp3, .mp4, .mkv)." else "File associations require Windows host."
                    }) {
                        Text("Register Media Associations")
                    }
                    OutlinedButton(onClick = {
                        val res = de.faserf.desktop.omnidesk.OmniDeskWinRtClient().verifyWindowsHello("Test Windows Hello gate")
                        feedback = "Windows Hello: ${if (res.verified) "Verified" else res.status}"
                    }) {
                        Text("Test Windows Hello")
                    }
                }
            }
        }
    }
}
