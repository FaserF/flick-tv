// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.designsystem.agy.ZeroGMascotView
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Gamified Tamagotchi Friendship Level (1..10) & unlockable hat wardrobe modal.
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
    val de = lang.startsWith("de", ignoreCase = true)
    val progress = if (soul.xpToNextLevel <= 0) 1f else (soul.xpIntoLevel.toFloat() / soul.xpToNextLevel).coerceIn(0f, 1f)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xF50E1422),
            border = BorderStroke(1.dp, Color(0x666D8DFF)),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ZeroGMascotView(
                        modifier = Modifier.size(72.dp),
                        mood = soul.mood,
                        hat = soul.equippedHat,
                        season = season,
                        weather = weather,
                        patrolAmplitude = 0.08f,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                        Text("Zero-G Buddy · Lv. ${soul.level}", color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(0xFF56B6C2),
                            trackColor = M3ExpressiveTokens.SurfaceContainerHigh,
                        )
                        Text(
                            "${soul.totalXp} XP · ⚡ ${soul.energy}% · ❤ ${soul.affection}%",
                            color = M3ExpressiveTokens.OnSurfaceSubtle,
                            fontSize = 11.sp,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onPet) { Text(if (de) "Streicheln (+12 XP)" else "Pet (+12 XP)", fontSize = 12.sp) }
                    OutlinedButton(onClick = onFeedCube) { Text(if (de) "Code-Cube (+25 XP)" else "Feed Cube (+25 XP)", fontSize = 12.sp) }
                }
                Text(if (de) "Hüte & Accessoires (Level 1–10)" else "Hats & Accessories (Lv. 1–10)", color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MascotHat.entries.forEach { hat ->
                        val unlocked = hat in soul.unlockedHats || hat.unlockLevel <= soul.level
                        val selected = hat == soul.equippedHat
                        Surface(
                            modifier = Modifier.clickable(enabled = unlocked) { onEquipHat(hat) },
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                selected -> Color(0xFF3B5BDB)
                                unlocked -> M3ExpressiveTokens.SurfaceContainerHigh
                                else -> M3ExpressiveTokens.SurfaceContainer
                            },
                            border = if (selected) BorderStroke(1.dp, FaserfDarkColors.Info) else null,
                        ) {
                            Text(
                                text = if (unlocked) hat.label(lang) else "🔒 Lv.${hat.unlockLevel}",
                                color = if (unlocked) Color(0xFFEEF2F9) else FaserfDarkColors.TextSubtle,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().background(Color.Transparent), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = onDismiss) { Text(if (de) "Fertig" else "Done", fontSize = 12.sp) }
                }
            }
        }
    }
}
