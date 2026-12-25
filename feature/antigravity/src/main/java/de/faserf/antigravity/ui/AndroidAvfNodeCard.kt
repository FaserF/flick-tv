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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.antigravity.R
import de.faserf.antigravity.android.AvfNodeController
import de.faserf.antigravity.android.ShizukuShellRunner
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Native Android 17+ AVF Debian node card & 1-click onboarding panel for Pixel devices.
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val stateLabel = when {
        status.reachable -> stringResource(R.string.agy_avf_status_online)
        status.bootstrapStaged -> stringResource(R.string.agy_avf_status_staged)
        else -> stringResource(R.string.agy_avf_status_unboarded)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC0E1422),
        border = BorderStroke(1.dp, Color(0x5556B6C2)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(
                        stringResource(R.string.agy_avf_card_title),
                        color = Color(0xFFEEF2F9),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    val meta = buildString {
                        append(stateLabel)
                        status.batteryPct?.let { append(" · $it%${if (status.charging == true) "⚡" else ""}") }
                        status.tempC?.let { append(" · ${"%.1f".format(it)}°C") }
                        if (status.version.isNotBlank()) append(" · v${status.version}")
                    }
                    Text(meta, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val ok = avfController.launchAvfTerminal()
                        feedback = context.getString(
                            if (ok) R.string.agy_avf_launched_terminal else R.string.agy_avf_terminal_missing,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4F46E5), contentColor = Color.White),
                ) { Text(stringResource(R.string.agy_avf_start_wake), fontSize = 12.sp, maxLines = 1) }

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
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    ) { Text(stringResource(R.string.agy_avf_update_cli), fontSize = 12.sp, maxLines = 1) }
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
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    ) {
                        Text(
                            stringResource(if (busy) R.string.agy_avf_staging else R.string.agy_avf_one_click_setup),
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                }

                if (avfController.isAntigravityAppInstalled()) {
                    OutlinedButton(
                        onClick = { avfController.launchAntigravityApp() },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    ) {
                        Text(stringResource(R.string.agy_avf_open_app), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
            if (feedback.isNotBlank()) {
                Text(feedback, color = FaserfDarkColors.Info, fontSize = 11.sp)
            }
        }
    }
}
