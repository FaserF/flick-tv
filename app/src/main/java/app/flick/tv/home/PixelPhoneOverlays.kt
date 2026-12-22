package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dock
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import de.faserf.common.M3ExpressiveTokens

/**
 * Pixel Launcher 17-style long-press app action menu (Pin/Unpin Home, Pin/Unpin Hotseat,
 * App Info, Uninstall).
 */
@Composable
fun PixelAppActionSheet(
    app: AppEntry,
    isPinnedHome: Boolean,
    isPinnedHotseat: Boolean,
    onToggleHome: () -> Unit,
    onToggleHotseat: () -> Unit,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99020617))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                .background(Color(0xF5111827))
                .border(1.dp, M3ExpressiveTokens.GlassHairlineStrong, RoundedCornerShape(M3ExpressiveTokens.RadiusXl))
                .clickable(enabled = false) {}
                .padding(vertical = 18.dp, horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(app.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
            ActionSheetRow(
                icon = Icons.Default.PushPin,
                label = if (isPinnedHome) "Remove from Home" else "Add to Home",
                onClick = { onToggleHome(); onDismiss() },
            )
            ActionSheetRow(
                icon = Icons.Default.Dock,
                label = if (isPinnedHotseat) "Remove from Dock" else "Pin to Dock",
                onClick = { onToggleHotseat(); onDismiss() },
            )
            if (!app.packageName.startsWith("virtual.")) {
                ActionSheetRow(
                    icon = Icons.Default.Info,
                    label = "App info",
                    onClick = { onAppInfo(); onDismiss() },
                )
            }
            if (app.canUninstall && !app.packageName.startsWith("virtual.")) {
                ActionSheetRow(
                    icon = Icons.Default.Delete,
                    label = "Uninstall",
                    tint = M3ExpressiveTokens.AccentDanger,
                    onClick = { onUninstall(); onDismiss() },
                )
            }
        }
    }
}

@Composable
private fun ActionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusMd))
            .background(Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
