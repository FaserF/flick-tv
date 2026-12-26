// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sun.jna.Native
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.state.ActivePlaybackState
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopVideoSettings
import de.faserf.desktop.state.applyLiveMpvConf
import de.faserf.desktop.state.clearAbLoop
import de.faserf.desktop.state.cycleSubtitleTrack
import de.faserf.desktop.state.formatVideoTimestamp
import de.faserf.desktop.state.frameStep
import de.faserf.desktop.state.seekAbsolute
import de.faserf.desktop.state.selectAudioTrack
import de.faserf.desktop.state.selectQualityPreset
import de.faserf.desktop.state.selectSecondarySubtitleTrack
import de.faserf.desktop.state.selectShaderPreset
import de.faserf.desktop.state.selectSubtitleTrack
import de.faserf.desktop.state.setAbLoopPoint
import de.faserf.desktop.state.setAudioDelay
import de.faserf.desktop.state.setPlaybackSpeed
import de.faserf.desktop.state.setSleepTimer
import de.faserf.desktop.state.setSubtitleDelay
import de.faserf.desktop.state.toggleAudioVideoMode
import de.faserf.desktop.state.toggleDeinterlace
import de.faserf.desktop.state.togglePipMode
import de.faserf.desktop.state.toggleStatsOverlay
import java.awt.Canvas
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.util.Locale

private enum class ControlsSheetTab(val label: String) {
    QUALITY("Quality"),
    TRACKS("Audio & Subs"),
    VIDEO("Shaders & MPV"),
    TOOLS("Chapters & Tools"),
}

/** Side drawer inside [DesktopPlayerOverlay] for quality switching, dual subs, delays, shaders, live `mpv.conf`, chapters, A-B loop & sleep timer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopPlayerControlsSheet(
    playback: ActivePlaybackState,
    controller: DesktopAppController,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(ControlsSheetTab.QUALITY) }
    var mpvConfText by remember(playback.mpvConfDraft) { mutableStateOf(playback.mpvConfDraft.ifBlank { "hwdec=auto-safe\ninterpolation=no\ntarget-peak=auto" }) }

    GlassCard(modifier = modifier.width(410.dp).heightIn(max = 560.dp)) {
        Column(modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Player Controls", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onDismiss) { Text("Done") }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ControlsSheetTab.entries.forEach { t ->
                    ProviderPill(t.label, tab == t) { tab = t }
                }
            }
            HorizontalDivider(color = DesktopColors.Border)

            when (tab) {
                ControlsSheetTab.QUALITY -> {
                    Text("Stream Quality & Bitrate", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!playback.videoId.isNullOrBlank()) {
                            DesktopVideoSettings.QUALITY_OPTIONS.forEach { q ->
                                ProviderPill(q.uppercase(Locale.US), playback.qualityPreset.equals(q, true)) {
                                    controller.selectQualityPreset(q)
                                }
                            }
                        } else {
                            StreamQualityPreset.entries.forEach { preset ->
                                ProviderPill(preset.label, playback.qualityPreset.equals(preset.wireName, true)) {
                                    controller.selectQualityPreset(preset.wireName)
                                }
                            }
                        }
                    }
                    Text("Playback Speed (${"%.2fx".format(Locale.US, playback.speed)})", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0).forEach { sp ->
                            ProviderPill("${sp}x", kotlin.math.abs(playback.speed - sp) < 0.02) {
                                controller.setPlaybackSpeed(sp)
                            }
                        }
                    }
                }

                ControlsSheetTab.TRACKS -> {
                    Text("Audio Track", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill("Auto", playback.selectedAudioTrackId == null) { controller.selectAudioTrack(null) }
                        playback.audioTracks.forEach { trk ->
                            ProviderPill(trk.displayLabel, playback.selectedAudioTrackId == trk.id || trk.selected) {
                                controller.selectAudioTrack(trk.id)
                            }
                        }
                    }
                    Text("Primary Subtitle", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill("Off", playback.selectedSubTrackId == null) { controller.selectSubtitleTrack(null) }
                        playback.subtitleTracks.forEach { sub ->
                            ProviderPill(sub.displayLabel, playback.selectedSubTrackId == sub.id || sub.selected) {
                                controller.selectSubtitleTrack(sub.id)
                            }
                        }
                    }
                    Text("Secondary Subtitle (Dual Subs)", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill("Off", playback.secondarySubTrackId == null) { controller.selectSecondarySubtitleTrack(null) }
                        playback.subtitleTracks.forEach { sub ->
                            ProviderPill(sub.displayLabel, playback.secondarySubTrackId == sub.id) {
                                controller.selectSecondarySubtitleTrack(sub.id)
                            }
                        }
                    }
                    Text("Audio Delay: ${"%.2fs".format(Locale.US, playback.audioDelaySec)}", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = playback.audioDelaySec.toFloat(),
                        onValueChange = { controller.setAudioDelay(it.toDouble()) },
                        valueRange = -5f..5f,
                    )
                    Text("Subtitle Delay: ${"%.2fs".format(Locale.US, playback.subDelaySec)}", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = playback.subDelaySec.toFloat(),
                        onValueChange = { controller.setSubtitleDelay(it.toDouble()) },
                        valueRange = -5f..5f,
                    )
                }

                ControlsSheetTab.VIDEO -> {
                    Text("GLSL Shader Presets", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShaderPreset.entries.forEach { preset ->
                            ProviderPill(preset.label, playback.shaderPreset == preset) {
                                controller.selectShaderPreset(preset)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Deinterlace", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                        Switch(checked = playback.deinterlace, onCheckedChange = { controller.toggleDeinterlace() })
                    }
                    Text("Live mpv.conf Editor", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(
                        value = mpvConfText,
                        onValueChange = { mpvConfText = it },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { controller.applyLiveMpvConf(mpvConfText) }) {
                        Text("Apply mpv.conf Live")
                    }
                }

                ControlsSheetTab.TOOLS -> {
                    Text("Chapters (${playback.chapters.size})", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    if (playback.chapters.isEmpty()) {
                        Text("No chapters reported by stream", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            playback.chapters.forEach { ch ->
                                OutlinedButton(onClick = { controller.seekAbsolute(ch.timeSeconds) }) {
                                    Text("${formatVideoTimestamp(ch.timeSeconds)} ${ch.title}")
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = DesktopColors.Border)
                    Text("A-B Loop", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { controller.setAbLoopPoint(isStart = true) }) { Text("Set A") }
                        OutlinedButton(onClick = { controller.setAbLoopPoint(isStart = false) }) { Text("Set B") }
                        TextButton(onClick = controller::clearAbLoop) { Text("Clear") }
                    }
                    HorizontalDivider(color = DesktopColors.Border)
                    Text(
                        if (playback.sleepTimerMinutes > 0) "Sleep Timer (${playback.sleepTimerMinutes} min active)" else "Sleep Timer",
                        color = DesktopColors.Accent,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 15, 30, 45, 60).forEach { min ->
                            ProviderPill(if (min == 0) "Off" else "${min}m", playback.sleepTimerMinutes == min) {
                                controller.setSleepTimer(min)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** `true` when hosted by native `compose-dcomp-host`, where Skiko's AWT `LocalInteropContainer` is absent. */
internal val LocalDirectCompositionHost = staticCompositionLocalOf { false }

/** Optional child-HWND or `mpv_render_context` frame-sink provider registered by `compose-dcomp-host`. */
internal val LocalDcompVideoSink = staticCompositionLocalOf<(() -> Long)?> { null }

internal fun resolveNativeCanvasHwnd(canvas: Canvas): Long = runCatching {
    if (!canvas.isDisplayable) 0L else Native.getComponentID(canvas)
}.getOrDefault(0L)

@Composable
internal fun EmbeddedMpvVideoPlane(
    modifier: Modifier = Modifier,
    onHwndReady: (Long) -> Unit,
) {
    val isDcomp = LocalDirectCompositionHost.current
    val dcompSink = LocalDcompVideoSink.current
    if (isDcomp) {
        DisposableEffect(dcompSink) {
            val childHwnd = runCatching { dcompSink?.invoke() ?: 0L }.getOrDefault(0L)
            if (childHwnd != 0L) {
                DesktopLog.i("EmbeddedMpvVideoPlane") { "Attached DComp child video HWND=$childHwnd" }
                onHwndReady(childHwnd)
            } else {
                DesktopLog.i("EmbeddedMpvVideoPlane") { "DComp host active without child HWND; keeping inline mpv_render_context surface" }
            }
            onDispose {}
        }
        return
    }
    var reportedHwnd by remember { mutableStateOf(0L) }
    val canvas = remember {
        object : Canvas() {
            override fun addNotify() {
                super.addNotify()
                val hwnd = resolveNativeCanvasHwnd(this)
                if (hwnd != 0L && hwnd != reportedHwnd) {
                    reportedHwnd = hwnd
                    DesktopLog.i("EmbeddedMpvVideoPlane") { "Attached native video HWND=$hwnd" }
                    onHwndReady(hwnd)
                }
            }
        }.apply {
            background = java.awt.Color.BLACK
            addComponentListener(
                object : ComponentAdapter() {
                    override fun componentShown(e: ComponentEvent?) {
                        val hwnd = resolveNativeCanvasHwnd(this@apply)
                        if (hwnd != 0L && hwnd != reportedHwnd) {
                            reportedHwnd = hwnd
                            onHwndReady(hwnd)
                        }
                    }
                },
            )
        }
    }
    DisposableEffect(canvas) {
        onDispose { reportedHwnd = 0L }
    }
    SwingPanel(
        modifier = modifier,
        background = Color.Black,
        factory = { canvas },
    )
}

internal fun dispatchPlayerKeyAction(
    action: String,
    playback: ActivePlaybackState,
    controller: DesktopAppController,
    onToggleFullscreen: () -> Unit,
): Boolean {
    when (action) {
        "playPause" -> controller.togglePause()
        "seekBack10" -> controller.seekBy(-10.0)
        "seekForward10" -> controller.seekBy(10.0)
        "seekBack5", "seekBackward" -> controller.seekBy(-5.0)
        "seekForward5", "seekForward" -> controller.seekBy(5.0)
        "frameBack" -> controller.frameStep(forward = false)
        "frameForward" -> controller.frameStep(forward = true)
        "speedDown" -> controller.setPlaybackSpeed(playback.speed - 0.1)
        "speedUp" -> controller.setPlaybackSpeed(playback.speed + 0.1)
        "cycleSubtitles" -> controller.cycleSubtitleTrack()
        "toggleFullscreen" -> onToggleFullscreen()
        "toggleMute" -> controller.toggleMute()
        "volumeUp" -> controller.adjustVolume(5.0)
        "volumeDown" -> controller.adjustVolume(-5.0)
        "toggleStats" -> controller.toggleStatsOverlay()
        "togglePip" -> controller.togglePipMode()
        "setAbLoopA" -> controller.setAbLoopPoint(isStart = true)
        "setAbLoopB" -> controller.setAbLoopPoint(isStart = false)
        "toggleAudioVideo" -> controller.toggleAudioVideoMode()
        "subDelayDown" -> controller.setSubtitleDelay(playback.subDelaySec - 0.05)
        "subDelayUp" -> controller.setSubtitleDelay(playback.subDelaySec + 0.05)
        "audioDelayDown" -> controller.setAudioDelay(playback.audioDelaySec - 0.01)
        "audioDelayUp" -> controller.setAudioDelay(playback.audioDelaySec + 0.01)
        "closePlayer", "back" -> controller.stopPlayback()
        else -> return false
    }
    return true
}
