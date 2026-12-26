package de.faserf.launcherux

import de.faserf.launcherux.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SmartMusicRecommendationEngine
import kotlinx.coroutines.launch

/**
 * Granular Media Hub opt-out toggles & OmniRoute AI music controls.
 */
@Composable
fun MediaHubOptOutSettingsItems(
    configStore: EcosystemConfigStore,
    onNotice: (String) -> Unit,
) {
    val cfg by configStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    var showOmniUrlDialog by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf("Idle") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaHubToggleRow("Native Media Hub Integration", toggleDetail(cfg.mediaHubNativeEnabled, "Native hub experience enabled", "Hide native Media Hub features"), Icons.Default.GraphicEq) {
            val next = !cfg.mediaHubNativeEnabled
            configStore.update { it.copy(mediaHubNativeEnabled = next) }
            onNotice("Native Media Hub: ${onOff(next)}")
        }
        MediaHubToggleRow("Media Hub Tab", toggleDetail(cfg.mediaHubTabEnabled, "Shown in top navigation", "Hidden from navigation"), Icons.Default.Tab) {
            val next = !cfg.mediaHubTabEnabled
            configStore.update { it.copy(mediaHubTabEnabled = next) }
            onNotice("Media Hub Tab: ${onOff(next)}")
        }
        MediaHubToggleRow("Media Hub App Icon", toggleDetail(cfg.mediaHubIconEnabled, "Visible in dock & launcher drawer", "Hidden from dock & drawer"), Icons.Default.Apps) {
            val next = !cfg.mediaHubIconEnabled
            configStore.update { it.copy(mediaHubIconEnabled = next) }
            onNotice("Media Hub Icon: ${onOff(next)}")
        }
        MediaHubToggleRow("Persistent Mini Player", toggleDetail(cfg.mediaHubMiniPlayerEnabled, "Show now-playing bar across launcher", "Hidden"), Icons.Default.PlayCircle) {
            val next = !cfg.mediaHubMiniPlayerEnabled
            configStore.update { it.copy(mediaHubMiniPlayerEnabled = next) }
            onNotice("Mini Player: ${onOff(next)}")
        }
        MediaHubToggleRow("Screensaver Lyrics", toggleDetail(cfg.mediaHubScreensaverLyricsEnabled, "Synced lyrics during playback dream", "Artwork only"), Icons.Default.Lyrics) {
            val next = !cfg.mediaHubScreensaverLyricsEnabled
            configStore.update { it.copy(mediaHubScreensaverLyricsEnabled = next) }
            onNotice("Screensaver Lyrics: ${onOff(next)}")
        }
        MediaHubToggleRow("Cover Art Ambilight", toggleDetail(cfg.mediaHubCoverAmbilightEnabled, "Drive lights from album cover palette", "Disabled"), Icons.Default.Lightbulb) {
            val next = !cfg.mediaHubCoverAmbilightEnabled
            configStore.update { it.copy(mediaHubCoverAmbilightEnabled = next) }
            onNotice("Cover Ambilight: ${onOff(next)}")
        }
        MediaHubToggleRow("Video Player Mode", "Current: ${videoModeLabel(cfg.mediaHubVideoPlayerMode)}  •  click to cycle", Icons.Default.Tune) {
            val modes = FaserfRuntimeConfig.VALID_VIDEO_PLAYER_MODES
            val next = modes[((modes.indexOf(cfg.mediaHubVideoPlayerMode).coerceAtLeast(0)) + 1) % modes.size]
            configStore.update { it.copy(mediaHubVideoPlayerMode = next) }
            onNotice("Video Player Mode: ${videoModeLabel(next)}")
        }
        MediaHubToggleRow("OmniRoute URL", cfg.omniRouteUrl.ifBlank { "Not configured · click to set" }, Icons.Default.AutoAwesome) {
            showOmniUrlDialog = true
        }
        MediaHubToggleRow("Model", "${cfg.omniRouteModel}  •  click to cycle", Icons.Default.Tune) {
            val presets = SmartMusicRecommendationEngine.MODEL_PRESETS
            val idx = presets.indexOf(cfg.omniRouteModel).takeIf { it >= 0 } ?: -1
            val next = presets[(idx + 1) % presets.size]
            configStore.update { it.copy(omniRouteModel = next) }
            onNotice("OmniRoute Model: $next")
        }
        MediaHubToggleRow("Sync OmniRoute to Media Hub", "Status: $syncStatus", Icons.Default.Sync) {
            syncStatus = "Syncing…"
            scope.launch {
                val ok = SmartMusicRecommendationEngine.syncOmniRouteToMediaHub(cfg)
                syncStatus = if (ok) "Synced" else "Unavailable (check URLs)"
                onNotice(if (ok) "OmniRoute synced to Media Hub" else "Sync skipped — check Media Hub & OmniRoute URLs")
            }
        }
    }

    if (showOmniUrlDialog) {
        OmniRouteUrlDialog(
            initialUrl = cfg.omniRouteUrl,
            onDismiss = { showOmniUrlDialog = false },
            onSave = { url ->
                configStore.update { it.copy(omniRouteUrl = url.trim().trimEnd('/')) }
                showOmniUrlDialog = false
                onNotice(if (url.isBlank()) "OmniRoute URL cleared" else "OmniRoute URL saved")
            },
        )
    }
}

@Composable
private fun OmniRouteUrlDialog(initialUrl: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var draft by remember { mutableStateOf(initialUrl) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.33f), RoundedCornerShape(16.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.ux_omniroute_url), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)).padding(12.dp),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) Text(stringResource(R.string.ux_omniroute_hint), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.53f), fontSize = 14.sp)
                        inner()
                    }
                },
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                MediaHubDialogBtn("Cancel", onClick = onDismiss)
                MediaHubDialogBtn("Save", primary = true) { onSave(draft) }
            }
        }
    }
}

@Composable
private fun MediaHubDialogBtn(label: String, primary: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) { Text(label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium) }
}

private fun onOff(enabled: Boolean): String = if (enabled) "ON" else "OFF"
private fun toggleDetail(enabled: Boolean, onText: String, offText: String): String = if (enabled) "ON · $onText" else "OFF · $offText"

private fun videoModeLabel(mode: String): String = when (mode) {
    "native_media3" -> "Native Media3"
    "jellyfin_client" -> "Jellyfin Client"
    else -> "Auto"
}

@Composable
private fun MediaHubToggleRow(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.27f),
            contentColor = Color.White,
            focusedContainerColor = MaterialTheme.colorScheme.primary,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
        }
    }
}
