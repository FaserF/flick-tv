package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.*
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.common.M3ExpressiveTokens

internal sealed class HaTabFilter(val key: String, val label: String) {
    data object Pinned : HaTabFilter("pinned", "Pinned")
    data object Active : HaTabFilter("active", "Active")
    data class RoomGroup(val token: String) : HaTabFilter("room:$token", token.replaceFirstChar { it.uppercase() })
    data object Lights : HaTabFilter("lights", "Lights")
    data object Switches : HaTabFilter("switches", "Switches")
    data object Scenes : HaTabFilter("scenes", "Scenes")
    data object All : HaTabFilter("all", "All")
    data object Hidden : HaTabFilter("hidden", "Hidden")
}

internal val IGNORED_HA_GROUP_TOKENS = setOf("the", "my", "all", "smart", "main", "led", "tv", "light", "lamp", "switch", "plug", "sensor")

internal fun deriveHaRoomGroupFilters(entities: List<HaLiveEntity>): List<HaTabFilter.RoomGroup> {
    val counts = mutableMapOf<String, Int>()
    for (e in entities) {
        val token = e.name.trim().split(Regex("""[\s_\-]+""")).firstOrNull()?.lowercase().orEmpty()
        if (token.length >= 3 && token !in IGNORED_HA_GROUP_TOKENS && token.all { it.isLetter() }) {
            counts[token] = (counts[token] ?: 0) + 1
        }
    }
    return counts.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.take(3).map { HaTabFilter.RoomGroup(it.key) }
}

@Composable
internal fun HaEntityTile(
    entity: HaLiveEntity,
    lightVisual: HaLightVisual?,
    isPinned: Boolean,
    onToggle: () -> Unit,
    onAdjustBrightness: (Int) -> Unit,
    onLongClick: () -> Unit,
) {
    val isOn = entity.state == "on" || entity.state == "playing" || entity.state == "open"
    val isLight = entity.domain == "light"
    val lampColor = if (isLight && isOn) lightVisual?.composeColor ?: Color(0xFFFFCE96) else M3ExpressiveTokens.AccentPrimary
    val icon = when (entity.domain) {
        "light" -> Icons.Default.Lightbulb
        "cover" -> Icons.Default.Blinds
        "climate" -> Icons.Default.Thermostat
        "scene", "script" -> Icons.Default.PlayArrow
        else -> Icons.Default.PowerSettingsNew
    }
    Surface(
        onClick = onToggle,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isOn) lampColor.copy(alpha = 0.28f) else M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.36f),
            focusedContainerColor = if (isOn) lampColor.copy(alpha = 0.42f) else M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.60f),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (isOn) lampColor.copy(alpha = 0.72f) else M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(18.dp)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(18.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = Modifier.height(114.dp).then(
            if (isLight && isOn) Modifier.onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionLeft -> { onAdjustBrightness(-10); true }
                    Key.DirectionRight -> { onAdjustBrightness(10); true }
                    else -> false
                }
            } else Modifier,
        ),
    ) {
        val tileDetail = if (isLight && lightVisual != null && isOn) lightVisual.detailLabel else entity.detail
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(icon, null, tint = if (isOn) lampColor else M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(22.dp))
                    if (isLight && isOn) Box(Modifier.size(9.dp).clip(CircleShape).background(lampColor).border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isPinned) Icon(Icons.Default.PushPin, "Pinned", tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(13.dp))
                    Text(tileDetail, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (isOn) Color.White else M3ExpressiveTokens.OnSurfaceSubtle)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entity.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(entity.domain.replaceFirstChar { it.uppercase() }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp)
                }
                if (isLight && isOn) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.25f)).clickable { onAdjustBrightness(-10) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Remove, "Dim light", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        Box(Modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.25f)).clickable { onAdjustBrightness(10) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, "Brighten light", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HaActionPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.27f), M3Theme.colorScheme.onSurface, M3Theme.colorScheme.inverseSurface, M3Theme.colorScheme.inverseOnSurface),
        border = ClickableSurfaceDefaults.border(Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant), shape = RoundedCornerShape(999.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun HaStatusDot(label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).background(if (ok) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentWarning, CircleShape))
        Text(label, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.sp)
    }
}
