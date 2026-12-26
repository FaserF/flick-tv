// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.escalation.EscalationEngine
import kotlinx.coroutines.delay

/**
 * Full-window hold-to-dismiss escalation break modal for Desktop wellbeing & Shorts caps.
 */
@Composable
fun DesktopEscalationOverlay(
    envelope: NotificationEnvelope,
    onAcknowledge: () -> Unit,
    onSnooze: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spec = envelope.escalation
    val holdMs = (spec?.holdToDismissMs ?: 0L).coerceAtLeast(0L)
    val canSnooze = spec == null || EscalationEngine.canSnooze(spec)
    var holding by remember(envelope.effectiveId) { mutableStateOf(false) }
    var progress by remember(envelope.effectiveId) { mutableFloatStateOf(if (holdMs <= 0L) 1f else 0f) }

    LaunchedEffect(holding, holdMs, envelope.effectiveId) {
        if (holdMs <= 0L) {
            progress = 1f
            return@LaunchedEffect
        }
        if (!holding) {
            progress = 0f
            return@LaunchedEffect
        }
        val stepMs = 40L
        var elapsed = 0L
        while (holding && elapsed < holdMs) {
            delay(stepMs)
            elapsed += stepMs
            progress = (elapsed.toFloat() / holdMs.toFloat()).coerceIn(0f, 1f)
        }
        if (holding && progress >= 1f) {
            onAcknowledge()
        }
    }

    Box(
        modifier = modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DesktopColors.SurfaceElevated),
            border = BorderStroke(1.dp, DesktopColors.Warning.copy(alpha = 0.6f)),
            modifier = Modifier.widthIn(max = 460.dp).padding(24.dp),
        ) {
            Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = envelope.badge.ifBlank { "BREAK REQUIRED" },
                    style = MaterialTheme.typography.labelSmall,
                    color = DesktopColors.Warning,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = envelope.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = DesktopColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = envelope.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesktopColors.TextMuted,
                )
                if (holdMs > 0L) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = DesktopColors.Warning,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .background(DesktopColors.Warning.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                            .pointerInput(envelope.effectiveId) {
                                detectTapGestures(
                                    onPress = {
                                        holding = true
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            holding = false
                                        }
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (holding) "Keep holding..." else "Hold ${(holdMs / 1000.0)}s to dismiss",
                            color = DesktopColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    if (holdMs <= 0L) {
                        Button(onClick = onAcknowledge, modifier = Modifier.weight(1f)) {
                            Text("Done")
                        }
                    }
                    if (canSnooze) {
                        OutlinedButton(onClick = onSnooze, modifier = Modifier.weight(1f)) {
                            Text("Snooze 5m")
                        }
                    }
                }
            }
        }
    }
}
