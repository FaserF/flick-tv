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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.antigravity.android.AvfNodeController
import kotlinx.coroutines.launch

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
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC0E1422),
        border = BorderStroke(1.dp, Color(0x5556B6C2)),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Pixel Android 17 AVF Node", color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    val meta = buildString {
                        append(if (status.reachable) "Online (:7681)" else if (status.bootstrapStaged) "Staged · Start Terminal" else "Not yet onboarded")
                        status.batteryPct?.let { append(" · $it%${if (status.charging == true) "⚡" else ""}") }
                        status.tempC?.let { append(" · ${"%.1f".format(it)}°C") }
                        if (status.version.isNotBlank()) append(" · v${status.version}")
                    }
                    Text(meta, color = Color(0xFF94A3B8), fontSize = 11.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val ok = avfController.launchAvfTerminal()
                        feedback = if (ok) "Launched Linux Terminal (AVF)" else "Linux Terminal app not found"
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B5BDB)),
                ) { Text("Start / Wake", fontSize = 12.sp) }

                if (status.reachable) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            busy = true
                            val ok = avfController.triggerCliUpdate().getOrDefault(false)
                            busy = false
                            feedback = if (ok) "CLI update triggered" else "Update failed"
                            onRefresh()
                        }
                    }, enabled = !busy) { Text("Update CLI", fontSize = 12.sp) }
                } else {
                    OutlinedButton(onClick = {
                        scope.launch {
                            busy = true
                            val outcome = avfController.runOneClickOnboarding(haUrl, haToken)
                            busy = false
                            feedback = outcome.message
                            onRefresh()
                        }
                    }, enabled = !busy) { Text(if (busy) "Staging…" else "1-Click Setup", fontSize = 12.sp) }
                }

                if (avfController.isAntigravityAppInstalled()) {
                    OutlinedButton(onClick = { avfController.launchAntigravityApp() }) {
                        Text("AGY App", fontSize = 12.sp)
                    }
                }
            }
            if (feedback.isNotBlank()) {
                Text(feedback, color = Color(0xFF7DD3FC), fontSize = 11.sp)
            }
        }
    }
}
