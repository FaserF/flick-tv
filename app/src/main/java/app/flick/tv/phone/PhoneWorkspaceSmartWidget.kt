// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat
import java.util.Date

/**
 * Renders a declarative native [PhoneGridItem.SmartWidgetTile] directly inside the Phone grid
 * with zero OS permission requirements, plus silent/tap-to-bind helpers for OS AppWidgets.
 */
@Composable
fun SmartWidgetGridCard(
    tile: PhoneGridItem.SmartWidgetTile,
    isResizing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val eco = EcosystemConfigStore.get(context).current
    val nowPlaying by NowPlayingDreamBus.state.collectAsState()
    val meta = resolveSmartWidgetMeta(tile.widgetId, eco, nowPlaying?.title.orEmpty(), nowPlaying?.artist.orEmpty())
    val title = tile.titleOverride.ifBlank { meta.title }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(5.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0x990F172A))
            .border(
                width = if (isResizing) 2.dp else 1.dp,
                color = if (isResizing) MaterialTheme.colorScheme.primary else M3ExpressiveTokens.GlassHairline,
                shape = RoundedCornerShape(22.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = meta.icon,
                contentDescription = null,
                tint = meta.accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = if (tile.widgetId == "AT_A_GLANCE") OsDateTimeFormat.formatFullDate(context, Date()) else meta.subtitle,
            color = Color(0xCCFFFFFF),
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun UnboundOsWidgetPlaceholder(
    provider: String,
    onTapBind: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = provider.substringAfterLast('/').removePrefix(".").ifBlank { "OS Widget" }
    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onTapBind)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Widgets, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(
            text = "Tap to bind $label",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Attempts silent binding (succeeds automatically if ADB `appwidget grantbind` was granted). */
fun trySilentBindOsWidget(context: Context, host: AppWidgetHost, providerFlat: String): Int? {
    val comp = ComponentName.unflattenFromString(providerFlat.trim()) ?: return null
    val mgr = AppWidgetManager.getInstance(context)
    val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: return null
    val bound = runCatching { mgr.bindAppWidgetIdIfAllowed(id, comp) }.getOrDefault(false)
    return if (bound) id else {
        runCatching { host.deleteAppWidgetId(id) }
        null
    }
}

fun launchInteractiveWidgetBind(context: Context, host: AppWidgetHost, providerFlat: String) {
    val comp = ComponentName.unflattenFromString(providerFlat.trim()) ?: return
    val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: return
    val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, comp)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private data class SmartWidgetMeta(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
)

private fun resolveSmartWidgetMeta(
    widgetId: String,
    eco: de.faserf.common.FaserfRuntimeConfig,
    npTitle: String,
    npArtist: String,
): SmartWidgetMeta = when (widgetId.uppercase()) {
    "AT_A_GLANCE" -> SmartWidgetMeta("At a Glance", "Calendar, weather & smart alerts", Icons.Rounded.AutoAwesome, Color(0xFF93C5FD))
    "WEATHER" -> SmartWidgetMeta("Weather", "Live local forecast & alerts", Icons.Rounded.Cloud, Color(0xFF38BDF8))
    "DBF_DEPARTURES" -> SmartWidgetMeta(
        "Commute",
        eco.dbfFavoriteStations.ifBlank { "Live departures" },
        Icons.Rounded.Train,
        Color(0xFFF59E0B),
    )
    "HOME_CONTROLS" -> SmartWidgetMeta(
        "Home Controls",
        if (eco.haConfigured) "Home Assistant live controls" else "Connect Home Assistant",
        Icons.Rounded.Home,
        Color(0xFF34D399),
    )
    "MEDIA_NOW_PLAYING" -> SmartWidgetMeta(
        "Now Playing",
        if (npTitle.isNotBlank()) listOf(npTitle, npArtist).filter { it.isNotBlank() }.joinToString(" · ") else "Ready to play",
        Icons.Rounded.MusicNote,
        Color(0xFFA78BFA),
    )
    "JELLYFIN_PICKS" -> SmartWidgetMeta("Jellyfin Picks", "Continue watching & trending", Icons.Rounded.Movie, Color(0xFF60A5FA))
    "HERMES_AI" -> SmartWidgetMeta("Hermes AI", "Ask Jarvis or run routines", Icons.Rounded.AutoAwesome, Color(0xFFC084FC))
    "CALENDAR" -> SmartWidgetMeta("Calendar", "Upcoming schedule & timers", Icons.Rounded.CalendarMonth, Color(0xFFFB7185))
    "FINANCE_HUB" -> SmartWidgetMeta("Finance Hub", "Portfolio & watchlist summary", Icons.Rounded.Savings, Color(0xFF4ADE80))
    "PAPERLESS_NGX" -> SmartWidgetMeta("Paperless", "Recent inbox documents", Icons.Rounded.Description, Color(0xFF2DD4BF))
    "SHIELD_DNS", "PRIVATE_DNS" -> SmartWidgetMeta(
        "ShieldDNS",
        eco.shieldDnsDotHost.ifBlank { "Private DNS protection" },
        Icons.Rounded.Security,
        Color(0xFF22D3EE),
    )
    "OPENWRT" -> SmartWidgetMeta("OpenWrt", "Router telemetry & WoL", Icons.Rounded.Router, Color(0xFFFBBF24))
    "TAILSCALE" -> SmartWidgetMeta("Tailscale", "Encrypted mesh status", Icons.Rounded.Dns, Color(0xFF818CF8))
    "LIVE_UPDATES" -> SmartWidgetMeta("Live Updates", "Alerts, packages & timers", Icons.Rounded.NotificationsActive, Color(0xFFFB923C))
    "FLEET_STATUS" -> SmartWidgetMeta("Fleet Status", "TV, Desktop & Virtual Android", Icons.Rounded.Hub, Color(0xFF94A3B8))
    else -> SmartWidgetMeta(widgetId.replace('_', ' '), "Launcher Smart Widget", Icons.Rounded.Widgets, Color(0xFF93C5FD))
}

@Composable
internal fun WidgetResizeOverlay(
    spanX: Int,
    spanY: Int,
    onGrowX: () -> Unit,
    onShrinkX: () -> Unit,
    onGrowY: () -> Unit,
    onShrinkY: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xE60F172A))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ResizeChip(Icons.Rounded.Remove, onShrinkX)
        Text("W$spanX", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) // i18n-ignore
        ResizeChip(Icons.Rounded.Add, onGrowX)
        ResizeChip(Icons.Rounded.Remove, onShrinkY)
        Text("H$spanY", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) // i18n-ignore
        ResizeChip(Icons.Rounded.Add, onGrowY)
        ResizeChip(Icons.Rounded.Close, onRemove, tint = M3ExpressiveTokens.AccentDanger)
    }
}

@Composable
private fun ResizeChip(
    icon: ImageVector,
    onClick: () -> Unit,
    tint: Color = Color.White,
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color(0x33FFFFFF))
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
