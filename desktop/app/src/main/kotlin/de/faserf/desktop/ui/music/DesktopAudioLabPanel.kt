// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.audio.DesktopDspScenes
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.ProviderPill

/** Desktop Audio Lab DSP drawer: 10-band EQ, 24 FX scenes, LUFS normalization, vocal suppress, stereo width, AutoMix & A-B loop. */
@Composable
fun DesktopAudioLabPanel(
    music: DesktopMusicController,
    onApplyMpvProps: (Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val st by music.state.collectAsState()
    val cfg = st.audioLab

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(DesktopColors.SurfaceElevated)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(tr("desk_audio_lab_title"), color = DesktopColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)

        Text("24 FX Scenes", color = DesktopColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopDspScenes.ALL.forEach { scene ->
                ProviderPill(scene.name, cfg.activeSceneId == scene.id) {
                    onApplyMpvProps(music.applyFxScene(scene.id))
                }
            }
        }

        cfg.bands.forEachIndexed { idx, band ->
            val label = if (band.frequencyHz >= 1000f) "${(band.frequencyHz / 1000f).toInt()}k" else "${band.frequencyHz.toInt()}"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = DesktopColors.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(end = 8.dp))
                Slider(
                    value = band.gainDb,
                    onValueChange = { g ->
                        val props = music.updateAudioLab { cur ->
                            cur.copy(bands = cur.bands.mapIndexed { i, b -> if (i == idx) b.copy(gainDb = g) else b })
                        }
                        onApplyMpvProps(props)
                    },
                    valueRange = -12f..12f,
                    modifier = Modifier.weight(1f),
                )
                Text("${"%.1f".format(band.gainDb)}dB", color = DesktopColors.AccentSecondary, fontSize = 10.sp)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("desk_vocal_suppress"), color = DesktopColors.TextPrimary, fontSize = 12.sp)
            Switch(
                checked = cfg.vocalSuppress,
                onCheckedChange = { v -> onApplyMpvProps(music.updateAudioLab { it.copy(vocalSuppress = v) }) },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("AutoMix & Crossfade (${cfg.crossfadeSeconds}s)", color = DesktopColors.TextPrimary, fontSize = 12.sp)
            Switch(
                checked = cfg.autoMixEnabled,
                onCheckedChange = { v -> onApplyMpvProps(music.updateAudioLab { it.copy(autoMixEnabled = v, crossfadeSeconds = if (v) 6 else 4) }) },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-18, -14, -11).forEach { lufs ->
                Button(onClick = { onApplyMpvProps(music.updateAudioLab { it.copy(lufsTarget = lufs) }) }) {
                    Text("$lufs LUFS", fontSize = 11.sp)
                }
            }
            Button(onClick = { onApplyMpvProps(music.updateAudioLab { it.copy(abLoopStartSec = null, abLoopEndSec = null) }) }) {
                Text(tr("desk_clear_ab"), fontSize = 11.sp)
            }
        }
    }
}
