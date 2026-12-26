package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.AudioLabDefaults
import de.faserf.mediahub.controller.FaserfPlaybackController
import androidx.compose.ui.platform.LocalContext
import de.faserf.mediahub.controller.PerDeviceAudioProfileStore
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediahub.controller.MediaHubDspEngine
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider
import de.faserf.mediahub.controller.applyAutoEqProfile
import de.faserf.mediahub.controller.applyDspScene
import de.faserf.mediahub.controller.importAutoEqText
import de.faserf.mediahub.controller.setAbLoopPoint
import de.faserf.mediahub.controller.setAmoledBlack
import de.faserf.mediahub.controller.setEndOfTrackSleepTimer
import de.faserf.mediahub.controller.setPureMusicMode
import de.faserf.mediahub.controller.updateAudioLab
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Extended 10-band EQ sliders, LUFS target, Vocal Suppression, Pitch/Speed link,
 * A-B Loop, SponsorBlock, Spectral badge, per-device Audio Profile & AMOLED toggle.
 */
@Composable
fun AudioLabExtendedControls(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    val cfg = ui.audioLab
    val ctx = LocalContext.current
    val activeRoute = androidx.compose.runtime.remember(ctx) { PerDeviceAudioProfileStore.detectActiveRoute(ctx) }
    var showAutoEqImport by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var autoEqText by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var autoEqImportResult by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }

    if (showAutoEqImport) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAutoEqImport = false },
            title = { Text("Import AutoEq Parametric EQ") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = autoEqText,
                        onValueChange = { autoEqText = it },
                        label = { Text("Paste AutoEq ParametricEQ.txt") },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (autoEqImportResult.isNotBlank()) {
                        Text(autoEqImportResult, color = FaserfDarkColors.Ok, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val count = controller.importAutoEqText(autoEqText)
                    autoEqImportResult = if (count > 0) "Imported $count filter band(s)" else "No valid AutoEq filters found"
                    if (count > 0) showAutoEqImport = false
                }) { Text("Import") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showAutoEqImport = false }) { Text("Cancel") }
            },
        )
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = PerDeviceAudioProfileStore.formatSpectralBadge(ui.spectralReport, ui.codecBadge),
            color = FaserfDarkColors.Ok,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(M3ExpressiveTokens.AccentPositive.copy(alpha = 0.12f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        Text(stringResource(R.string.media_eq_10_band), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
        cfg.bands.forEachIndexed { idx, band ->
            val label = if (band.frequencyHz >= 1000f) "${(band.frequencyHz / 1000f).toInt()}k" else "${band.frequencyHz.toInt()}"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.sp, modifier = Modifier.padding(end = 6.dp))
                Slider(
                    value = band.gainDb,
                    onValueChange = { v -> controller.updateAudioLab { it.withBandGain(idx, v) } },
                    valueRange = -12f..12f,
                    modifier = Modifier.weight(1f),
                )
                Text("${"%.1f".format(band.gainDb)}dB", color = M3ExpressiveTokens.AccentPrimary, fontSize = 10.sp)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.media_lufs_target), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AudioLabDefaults.LUFS_TARGETS.forEach { target ->
                    val sel = cfg.lufsTarget == target
                    Text(
                        "$target",
                        color = if (sel) M3ExpressiveTokens.SurfaceBase else Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.SurfaceContainerHigh)
                            .clickable { controller.updateAudioLab { it.copy(lufsTarget = target) } }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.media_vocal_suppress), color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.vocalSuppress, onCheckedChange = { v -> controller.updateAudioLab { it.copy(vocalSuppress = v) } })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.media_sponsorblock_skip), color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.sponsorBlockEnabled, onCheckedChange = { v -> controller.updateAudioLab { it.copy(sponsorBlockEnabled = v) } })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Pitch: ${"%.0f".format(cfg.pitchSemitones)} st (Link Speed)", color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.linkPitchSpeed, onCheckedChange = { v -> controller.updateAudioLab { it.copy(linkPitchSpeed = v) } })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Set A ${cfg.abLoop.startMs?.div(1000)?.let { "(${it}s)" }.orEmpty()}",
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { controller.setAbLoopPoint(startMs = ui.positionMs) }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Text(
                "Set B ${cfg.abLoop.endMs?.div(1000)?.let { "(${it}s)" }.orEmpty()}",
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { controller.setAbLoopPoint(endMs = ui.positionMs) }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Text(
                "Clear A-B",
                color = M3ExpressiveTokens.OnSurfaceSubtle,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.SurfaceContainer)
                    .clickable { controller.setAbLoopPoint(clear = true) }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        Text("DSP Scenes (24)", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(MediaHubDspEngine.DSP_SCENES.size) { idx ->
                val scene = MediaHubDspEngine.DSP_SCENES[idx]
                val sel = cfg.dspSceneId.equals(scene.id, ignoreCase = true)
                Text(
                    scene.name,
                    color = if (sel) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (sel) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.applyDspScene(scene.id) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("AutoEq Headphones", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
            Text(
                "Import Text",
                color = M3ExpressiveTokens.AccentPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { showAutoEqImport = true }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(MediaHubDspEngine.AUTO_EQ_PROFILES.size) { idx ->
                val prof = MediaHubDspEngine.AUTO_EQ_PROFILES[idx]
                val sel = cfg.autoEqProfileId.equals(prof.id, ignoreCase = true)
                Text(
                    "${prof.brand} ${prof.modelName}",
                    color = if (sel) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (sel) FaserfDarkColors.Ok else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.applyAutoEqProfile(prof.id) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Text("Karaoke (${MediaHubDspEngine.formatKaraokeLabel(OnnxAudioSeparationProvider.resolveMode(cfg.karaokeMode))})", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KaraokeMode.entries.forEach { mode ->
                val eff = OnnxAudioSeparationProvider.resolveMode(mode)
                val sel = cfg.karaokeMode == mode
                Text(
                    MediaHubDspEngine.formatKaraokeLabel(eff),
                    color = if (sel) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (sel) FaserfDarkColors.Info else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.updateAudioLab { it.copy(karaokeMode = mode, vocalSuppress = mode != KaraokeMode.OFF) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Bit-Perfect USB DAC Bypass", color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.bitPerfectUsb, onCheckedChange = { v -> controller.updateAudioLab { it.copy(bitPerfectUsb = v) } })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Hardware Offload (No DSP)", color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.hardwareOffload, onCheckedChange = { v -> controller.updateAudioLab { it.copy(hardwareOffload = v) } })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Soft-Knee Peak Limiter", color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.softLimiterEnabled, onCheckedChange = { v -> controller.updateAudioLab { it.copy(softLimiterEnabled = v) } })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Pause When Muted", color = Color.White, fontSize = 12.sp)
            Switch(checked = cfg.pauseWhenMuted, onCheckedChange = { v -> controller.updateAudioLab { it.copy(pauseWhenMuted = v) } })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Pure Music Mode (Hide Videos)", color = Color.White, fontSize = 12.sp)
            Switch(checked = ui.pureMusicMode, onCheckedChange = { controller.setPureMusicMode(it) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Sleep At End Of Track", color = Color.White, fontSize = 12.sp)
            Switch(checked = ui.sleepTimerEndOfTrack, onCheckedChange = { controller.setEndOfTrackSleepTimer(it) })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                activeRoute.label, // i18n-ignore
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.25f))
                    .clickable {
                        PerDeviceAudioProfileStore.loadProfile(ctx, activeRoute)?.let { prof ->
                            controller.updateAudioLab { cur ->
                                cur.copy(
                                    bands = cur.bands.mapIndexed { i, b -> b.copy(gainDb = prof.eqGainsDb.getOrElse(i) { 0f }) },
                                    lufsTarget = prof.lufsTarget,
                                    speedRate = prof.speedRate,
                                    pitchSemitones = prof.pitchSemitones,
                                )
                            }
                        } ?: PerDeviceAudioProfileStore.saveProfile(ctx, activeRoute, cfg)
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Text(
                if (ui.amoledBlack) "AMOLED: ON" else "AMOLED: OFF", // i18n-ignore
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { controller.setAmoledBlack(!ui.amoledBlack) }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
