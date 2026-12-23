package de.faserf.launcherux

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig

/**
 * Granular Media Hub opt-out toggles (all enabled / auto by default).
 */
@Composable
fun MediaHubOptOutSettingsItems(
    configStore: EcosystemConfigStore,
    onNotice: (String) -> Unit,
) {
    val cfg by configStore.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaHubToggleRow(
            title = "Native Media Hub Integration",
            detail = if (cfg.mediaHubNativeEnabled) "ON · Native hub experience enabled" else "OFF · Hide native Media Hub features",
            icon = Icons.Default.GraphicEq,
        ) {
            val next = !cfg.mediaHubNativeEnabled
            configStore.update { it.copy(mediaHubNativeEnabled = next) }
            onNotice("Native Media Hub: ${if (next) "ON" else "OFF"}")
        }
        MediaHubToggleRow(
            title = "Media Hub Tab",
            detail = if (cfg.mediaHubTabEnabled) "ON · Shown in top navigation" else "OFF · Hidden from navigation",
            icon = Icons.Default.Tab,
        ) {
            val next = !cfg.mediaHubTabEnabled
            configStore.update { it.copy(mediaHubTabEnabled = next) }
            onNotice("Media Hub Tab: ${if (next) "ON" else "OFF"}")
        }
        MediaHubToggleRow(
            title = "Media Hub App Icon",
            detail = if (cfg.mediaHubIconEnabled) "ON · Visible in dock & launcher drawer" else "OFF · Hidden from dock & drawer",
            icon = Icons.Default.Apps,
        ) {
            val next = !cfg.mediaHubIconEnabled
            configStore.update { it.copy(mediaHubIconEnabled = next) }
            onNotice("Media Hub Icon: ${if (next) "ON" else "OFF"}")
        }
        MediaHubToggleRow(
            title = "Persistent Mini Player",
            detail = if (cfg.mediaHubMiniPlayerEnabled) "ON · Show now-playing bar across launcher" else "OFF · Hidden",
            icon = Icons.Default.PlayCircle,
        ) {
            val next = !cfg.mediaHubMiniPlayerEnabled
            configStore.update { it.copy(mediaHubMiniPlayerEnabled = next) }
            onNotice("Mini Player: ${if (next) "ON" else "OFF"}")
        }
        MediaHubToggleRow(
            title = "Screensaver Lyrics",
            detail = if (cfg.mediaHubScreensaverLyricsEnabled) "ON · Synced lyrics during playback dream" else "OFF · Artwork only",
            icon = Icons.Default.Lyrics,
        ) {
            val next = !cfg.mediaHubScreensaverLyricsEnabled
            configStore.update { it.copy(mediaHubScreensaverLyricsEnabled = next) }
            onNotice("Screensaver Lyrics: ${if (next) "ON" else "OFF"}")
        }
        MediaHubToggleRow(
            title = "Cover Art Ambilight",
            detail = if (cfg.mediaHubCoverAmbilightEnabled) "ON · Drive lights from album cover palette" else "OFF · Disabled",
            icon = Icons.Default.Lightbulb,
        ) {
            val next = !cfg.mediaHubCoverAmbilightEnabled
            configStore.update { it.copy(mediaHubCoverAmbilightEnabled = next) }
            onNotice("Cover Ambilight: ${if (next) "ON" else "OFF"}")
        }
        MediaHubToggleRow(
            title = "Video Player Mode",
            detail = "Current: ${videoModeLabel(cfg.mediaHubVideoPlayerMode)}  •  click to cycle",
            icon = Icons.Default.Tune,
        ) {
            val modes = FaserfRuntimeConfig.VALID_VIDEO_PLAYER_MODES
            val idx = modes.indexOf(cfg.mediaHubVideoPlayerMode).takeIf { it >= 0 } ?: 0
            val next = modes[(idx + 1) % modes.size]
            configStore.update { it.copy(mediaHubVideoPlayerMode = next) }
            onNotice("Video Player Mode: ${videoModeLabel(next)}")
        }
    }
}

private fun videoModeLabel(mode: String): String = when (mode) {
    "native_media3" -> "Native Media3"
    "jellyfin_client" -> "Jellyfin Client"
    else -> "Auto"
}

@Composable
private fun MediaHubToggleRow(
    title: String,
    detail: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x441E293B),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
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
                Text(detail, fontSize = 12.sp, color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
        }
    }
}
