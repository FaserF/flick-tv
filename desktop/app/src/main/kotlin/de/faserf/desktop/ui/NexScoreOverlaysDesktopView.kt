// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.faserf.desktop.state.DesktopNexScoreRules
import de.faserf.desktop.state.NexScoreAwardPopup
import kotlin.random.Random

/** Celebratory confetti strip displayed when a match session finishes. */
@Composable
internal fun WinnerConfettiOverlay(winnerName: String, onDismiss: () -> Unit) {
    val particles = remember(winnerName) {
        val rng = Random(winnerName.hashCode())
        val colors = listOf(Color(0xFFFACC15), Color(0xFF38BDF8), Color(0xFF34D399), Color(0xFFF43F5E), Color(0xFFA78BFA))
        List(36) { Triple(rng.nextFloat(), rng.nextFloat(), colors[it % colors.size]) }
    }
    Box(
        modifier = Modifier.fillMaxWidth().height(72.dp).background(Color(0xFF1E293B), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(72.dp)) {
            particles.forEach { (fx, fy, color) ->
                drawCircle(color = color, radius = 5f, center = Offset(fx * size.width, fy * size.height))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Winner: $winnerName!", color = Color(0xFFFACC15), fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

/** Modal dialog summarizing XP, level-up, daily cap, quests, and newly unlocked achievements. */
@Composable
internal fun GameEndAwardDialog(popup: NexScoreAwardPopup, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (popup.leveledUp) "Level Up! Level ${popup.newLevel}" else "Match Awards",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = DesktopColors.Accent,
                )
                Text("${popup.playerName} earned +${popup.xpEarned} XP", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                if (popup.cappedByDailyLimit) {
                    Text(
                        "Daily 3-level cap reached. Achievement and quest XP are permanently preserved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesktopColors.Warning,
                    )
                }
                if (popup.quests.isNotEmpty()) {
                    Text("Quests Completed: ${popup.quests.joinToString(", ")}", color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
                }
                if (popup.achievements.isNotEmpty()) {
                    Text("Achievements Unlocked: ${popup.achievements.joinToString(", ")}", color = Color(0xFFFACC15), style = MaterialTheme.typography.bodySmall)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss) { Text("Awesome!") }
                }
            }
        }
    }
}

/** In-app Sudoku tutorial dialog explaining standard and variant rules plus controls. */
@Composable
internal fun SudokuTutorialDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sudoku Tutorial", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = DesktopColors.TextPrimary)
                Text("• Fill every row, column, and box with unique digits (1–9 or 1–6).", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Text("• Diagonal X: Both main diagonals must also contain every digit once.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Text("• Hyper Windoku: Four shaded 3×3 inner windows must contain 1–9.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Text("• Notes Mode toggles pencil candidates without counting mistakes.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Text("• Time Attack races against the countdown timer; Zen removes pressure.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Text("• Co-op / Vs-Bots uses SudokuMultiplayerEngine with per-cell color attribution.", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss) { Text("Got It") }
                }
            }
        }
    }
}

/** In-app concise rules help modal for any NexScore game. */
@Composable
internal fun RulesHelpDialog(gameId: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Rules: ${gameId.replace('_', ' ').uppercase()}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = DesktopColors.TextPrimary)
                Text(DesktopNexScoreRules.rulesFor(gameId), style = MaterialTheme.typography.bodyMedium, color = DesktopColors.TextMuted)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}
