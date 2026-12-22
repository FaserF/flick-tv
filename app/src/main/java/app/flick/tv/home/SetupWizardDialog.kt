package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore

/**
 * Optional 3-step first-run Setup Wizard:
 * 1. Welcome
 * 2. Optional Unified QR / HA SSO Login (HA + Media Hub + Hermes + Backup access)
 * 3. Optional Backup Restore from Media Hub
 */
@Composable
fun SetupWizardDialog(
    configStore: EcosystemConfigStore,
    onOpenQrLogin: () -> Unit,
    onRestoreBackup: () -> Unit,
    onFinish: () -> Unit,
) {
    var step by remember { mutableIntStateOf(0) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xEE0B1628), Color(0xFA020617)))),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(720.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0x880F172A))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(28.dp))
                .padding(36.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(3) { idx ->
                    Box(
                        Modifier
                            .size(width = if (idx == step) 28.dp else 8.dp, height = 8.dp)
                            .background(if (idx <= step) Color(0xFF38BDF8) else Color(0x44FFFFFF), CircleShape),
                    )
                }
            }
            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
                label = "WizardStep",
            ) { s ->
                when (s) {
                    0 -> WizardBody(
                        icon = Icons.Default.Home,
                        title = "Welcome to Smart Home Launcher",
                        body = "Your Google TV home, Media Hub, Hermes Agent & Home Assistant in one fast, glassmorphic launcher. Click sounds are off by default (opt-in in Settings).",
                    )
                    1 -> WizardBody(
                        icon = Icons.Default.QrCode2,
                        title = "Sign In (Optional)",
                        body = "Scan once with your phone to pair Home Assistant, Media Hub & Hermes together. Third-party providers like Spotify are connected once inside Media Hub → Extensions.",
                    )
                    else -> WizardBody(
                        icon = Icons.Default.CloudDownload,
                        title = "Restore Backup (Optional)",
                        body = "Already used Smart Home Launcher on another TV or before a reinstall? Restore your layout, profiles & wallpapers from Media Hub, or start fresh with the default 13-app layout.",
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                when (step) {
                    0 -> PrimaryPill("Get Started") { step = 1 }
                    1 -> {
                        SecondaryPill("Skip") { step = 2 }
                        PrimaryPill("Sign In with QR / HA SSO") { onOpenQrLogin(); step = 2 }
                    }
                    else -> {
                        SecondaryPill("Start Fresh") {
                            configStore.update { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                        PrimaryPill("Restore Latest Backup") {
                            onRestoreBackup()
                            configStore.update { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardBody(icon: ImageVector, title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(54.dp).background(Color(0x3338BDF8), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(28.dp))
        }
        Text(title, style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(body, color = Color(0xFFCBD5E1), fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun PrimaryPill(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF020617), focusedContainerColor = Color.White),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
}

@Composable
private fun SecondaryPill(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x551E293B), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color(0xFF020617)),
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
    }
}
