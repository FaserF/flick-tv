package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.SmartFeedCard

/**
 * Universal Smart Widget Cards shared cleanly across Android TV (D-Pad focusable)
 * and Pixel Phone (Touch clickable) without duplicating layout or data logic.
 */
@Composable
fun UniversalWidgetsGrid(
    cards: List<SmartFeedCard>,
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenRemote: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val alertCard = cards.firstOrNull { it.id == "ha_alert" }
    val calCard = cards.firstOrNull { it.id == "ha_calendar" }
    val weatherCard = cards.firstOrNull { it.id == "ha_weather" }
    val lightsCard = cards.firstOrNull { it.id == "ha_lights" }
    val mediaCard = cards.firstOrNull { it.id == "media_hub_smart" || it.id == "seerr_pick" }

    val cols = if (isPhone) 1 else 2
    val topPad = if (isPhone) 4.dp else 78.dp
    val horizPad = if (isPhone) 0.dp else 44.dp

    Column(
        modifier = modifier.fillMaxSize().padding(top = topPad, start = horizPad, end = horizPad),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!isPhone) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Universal Widgets", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Shared live widgets across Android TV & Phone — Smart Calendar, Actionable HA Alerts, Weather & Media.",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                )
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            item(key = "w_alerts") {
                UniversalWidgetCard(
                    badge = alertCard?.badge ?: "HOME ALERTS",
                    title = alertCard?.title ?: "Alles ruhig im Haus",
                    subtitle = alertCard?.subtitle ?: "Keine offenen Sicherheits-, Akku- oder Geräte-Hinweise.",
                    icon = Icons.Default.NotificationsActive,
                    accent = if (alertCard != null) Color(0xFFFB7185) else Color(0xFF34D399),
                    isPhone = isPhone,
                    actionLabel = if (alertCard != null) "2h Snooze" else "Open HA",
                    onAction = {
                        if (alertCard != null && alertCard.target.isNotBlank()) onSnoozeAlert(alertCard.target)
                        else onOpenHa()
                    },
                    onClick = onOpenHa,
                )
            }
            item(key = "w_calendar") {
                UniversalWidgetCard(
                    badge = calCard?.badge ?: "SMART CALENDAR",
                    title = calCard?.title ?: "Keine anstehenden Termine",
                    subtitle = calCard?.subtitle ?: "Müllabfuhr nach 09:00 wird automatisch ausgeblendet.",
                    icon = Icons.Default.CalendarMonth,
                    accent = Color(0xFFA78BFA),
                    isPhone = isPhone,
                    actionLabel = "Calendar",
                    onAction = onOpenHa,
                    onClick = onOpenHa,
                )
            }
            item(key = "w_weather_energy") {
                val energyInfo = lightsCard?.let { "${it.title} (${it.subtitle})" } ?: "Home Assistant live"
                UniversalWidgetCard(
                    badge = "WEATHER & HOME",
                    title = weatherCard?.title ?: "Live weather ready",
                    subtitle = listOfNotNull(weatherCard?.subtitle, energyInfo).joinToString("  •  "),
                    icon = Icons.Default.WbSunny,
                    accent = Color(0xFF38BDF8),
                    isPhone = isPhone,
                    actionLabel = "Lights",
                    onAction = onOpenHa,
                    onClick = onOpenHa,
                )
            }
            item(key = "w_media_remote") {
                UniversalWidgetCard(
                    badge = "MEDIA & REMOTE",
                    title = mediaCard?.title ?: "TV Remote & Media Hub",
                    subtitle = mediaCard?.subtitle ?: "Instant Tellyscope control, DJ Mix & IPTV.",
                    icon = if (isPhone) Icons.Default.SettingsRemote else Icons.Default.PlayArrow,
                    accent = Color(0xFF818CF8),
                    isPhone = isPhone,
                    actionLabel = if (isPhone) "Remote" else "Media Hub",
                    onAction = if (isPhone) onOpenRemote else onOpenMedia,
                    onClick = if (isPhone) onOpenRemote else onOpenMedia,
                )
            }
        }
    }
}

@Composable
private fun UniversalWidgetCard(
    badge: String,
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    isPhone: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    onClick: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
                    Text(badge, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(accent.copy(alpha = 0.18f))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(actionLabel, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Text(title, color = Color.White, fontSize = if (isPhone) 14.5.sp else 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color(0xFFCBD5E1), fontSize = if (isPhone) 11.5.sp else 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }

    if (isPhone) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x990F172A))
                .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(18.dp))
                .clickable(onClick = onClick),
        ) { content() }
    } else {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0xAA0F172A),
                focusedContainerColor = Color(0xDD1E293B),
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.30f)), shape = RoundedCornerShape(18.dp)),
                focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(18.dp)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
            modifier = Modifier.fillMaxWidth(),
        ) { content() }
    }
}
