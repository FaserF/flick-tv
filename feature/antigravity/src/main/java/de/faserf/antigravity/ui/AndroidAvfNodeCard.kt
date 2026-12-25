// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.antigravity.R
import de.faserf.antigravity.android.AvfNodeController
import de.faserf.antigravity.android.ShizukuShellRunner
import kotlinx.coroutines.launch

/**
 * M3 Expressive Android 17+ AVF Debian node card with a responsive 2-column action grid
 * so button labels never wrap vertically on narrow phones.
 */
@Composable
fun AndroidAvfNodeCard(
    status: AgyLocalAndroidStatus,
    avfController: AvfNodeController,
    haUrl: String,
    haToken: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val stateLabel = when {
        status.reachable -> stringResource(R.string.agy_avf_status_online)
        status.bootstrapStaged -> stringResource(R.string.agy_avf_status_staged)
        else -> stringResource(R.string.agy_avf_status_unboarded)
    }
    val statusColor = when {
        status.reachable -> Color(0xFF10B981)
        status.bootstrapStaged -> cs.primary
        else -> cs.onSurfaceVariant
    }
    val appInstalled = remember(avfController) { avfController.isAntigravityAppInstalled() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainer,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.agy_avf_card_title),
                        color = cs.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val meta = buildString {
                        status.batteryPct?.let { append("$it%${if (status.charging == true) "⚡" else ""}") }
                        status.tempC?.let { if (isNotEmpty()) append(" · "); append("${"%.1f".format(it)}°C") }
                        if (status.version.isNotBlank()) { if (isNotEmpty()) append(" · "); append("v${status.version}") }
                    }
                    if (meta.isNotBlank()) {
                        Text(meta, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Surface(shape = RoundedCornerShape(999.dp), color = statusColor.copy(alpha = 0.16f)) {
                    Text(
                        text = stateLabel,
                        color = statusColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // Row 1: Start / Wake + Setup / Update CLI
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val ok = avfController.launchAvfTerminal()
                        feedback = context.getString(
                            if (ok) R.string.agy_avf_launched_terminal else R.string.agy_avf_terminal_missing,
                        )
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(stringResource(R.string.agy_avf_start_wake), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (status.reachable) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busy = true
                                val ok = avfController.triggerCliUpdate().getOrDefault(false)
                                busy = false
                                feedback = context.getString(
                                    if (ok) R.string.agy_avf_cli_update_triggered else R.string.agy_avf_update_failed,
                                )
                                onRefresh()
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.agy_avf_update_cli), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busy = true
                                val outcome = avfController.runOneClickOnboarding(
                                    haUrl = haUrl,
                                    clusterToken = haToken,
                                    shizukuRunner = { cmds -> ShizukuShellRunner.runCommands(cmds) },
                                )
                                busy = false
                                feedback = outcome.message
                                onRefresh()
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(
                            text = stringResource(if (busy) R.string.agy_avf_staging else R.string.agy_avf_one_click_setup),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Row 2: Open AGY App (if installed) + Refresh
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (appInstalled) {
                    OutlinedButton(
                        onClick = { avfController.launchAntigravityApp() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.agy_avf_open_app), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(stringResource(R.string.agy_refresh), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (feedback.isNotBlank()) {
                Text(feedback, color = cs.primary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
