// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.MascotReaction
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.designsystem.agy.ZeroGMascotView

/**
 * M3 Expressive Tamagotchi Friendship Level (1..10) & unlockable hat wardrobe modal.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TamagotchiWardrobeSheet(
    soul: TamagotchiSoulState,
    season: ZeroGSeason,
    weather: ZeroGWeather,
    lang: String,
    onPet: () -> Unit,
    onFeedCube: () -> Unit,
    onEquipHat: (MascotHat) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val de = lang.startsWith("de", ignoreCase = true)
    var reaction by remember { mutableStateOf(MascotReaction.NONE) }
    var reactionNonce by remember { mutableIntStateOf(0) }
    val progress = if (soul.xpToNextLevel <= 0) 1f else (soul.xpIntoLevel.toFloat() / soul.xpToNextLevel).coerceIn(0f, 1f)
    val triggerPet = { reaction = MascotReaction.PET; reactionNonce++; onPet() }
    val triggerFeed = { reaction = MascotReaction.FEED; reactionNonce++; onFeedCube() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainerHigh,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ZeroGMascotView(
                        modifier = Modifier.size(72.dp).clickable(onClick = triggerPet),
                        mood = soul.mood,
                        hat = soul.equippedHat,
                        season = season,
                        weather = weather,
                        patrolAmplitude = 0.08f,
                        reaction = reaction,
                        reactionNonce = reactionNonce,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                        Text("Zero-G Buddy · Lv. ${soul.level}", color = cs.onSurface, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = cs.primary,
                            trackColor = cs.surfaceContainerHighest,
                        )
                        Text(
                            "${soul.totalXp} XP · Energy ${soul.energy}% · Affection ${soul.affection}%",
                            color = cs.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = triggerPet, modifier = Modifier.weight(1f)) { Text(if (de) "Streicheln +12" else "Pet (+12 XP)", maxLines = 1) }
                    OutlinedButton(onClick = triggerFeed, modifier = Modifier.weight(1f)) { Text(if (de) "Cube +25" else "Cube (+25)", maxLines = 1) }
                }
                Text(if (de) "Hüte & Accessoires (Level 1–10)" else "Hats & Accessories (Lv. 1–10)", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MascotHat.entries.forEach { hat ->
                        val unlocked = hat in soul.unlockedHats || hat.unlockLevel <= soul.level
                        val selected = hat == soul.equippedHat
                        Surface(
                            modifier = Modifier.clickable(enabled = unlocked) { onEquipHat(hat) },
                            shape = RoundedCornerShape(12.dp),
                            color = when {
                                selected -> cs.primaryContainer
                                unlocked -> cs.surfaceContainer
                                else -> cs.surfaceContainerLow
                            },
                            border = if (selected) BorderStroke(1.dp, cs.primary) else null,
                        ) {
                            Text(
                                text = if (unlocked) hat.label(lang) else "Lv.${hat.unlockLevel}",
                                color = if (unlocked) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.6f),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = onDismiss) { Text(if (de) "Fertig" else "Done") }
                }
            }
        }
    }
}
