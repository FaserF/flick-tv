package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Right-side frosted glass Notification Center drawer for TV & Phone:
 * displays actionable Home Assistant alerts (with 1-click Open HA & 2h Snooze),
 * filtered real calendar reminders, and live device notifications.
 */
@Composable
fun NotificationCenterDrawer(
    smartFeed: List<SmartFeedCard>,
    onOpenHa: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val closeRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { closeRequester.requestFocus() } }

    val alerts = remember(smartFeed) { smartFeed.filter { it.id == "ha_alert" } }
    val calendars = remember(smartFeed) { smartFeed.filter { it.id == "ha_calendar" } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99020617))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(400.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp))
                .background(Color(0xDC0B1221))
                .border(
                    width = 1.dp,
                    color = M3ExpressiveTokens.GlassHairline,
                    shape = RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp),
                )
                .clickable(enabled = false) {}
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Notifications, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.ui_notifications), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                Surface(
                    onClick = onDismiss,
                    modifier = Modifier.size(34.dp).focusRequester(closeRequester),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x33FFFFFF),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                    ),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Close, "Close", modifier = Modifier.size(16.dp))
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (alerts.isEmpty() && calendars.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0x441E293B))
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.NotificationsOff, null, tint = FaserfDarkColors.TextSubtle, modifier = Modifier.size(32.dp))
                            Text(stringResource(R.string.ui_all_caught_up), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.ui_no_ha_alerts), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                        }
                    }
                } else {
                    if (alerts.isNotEmpty()) {
                        item(key = "hdr_alerts") {
                            Text(stringResource(R.string.ui_ha_alerts_badge), color = M3ExpressiveTokens.AccentDanger, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        items(alerts, key = { it.id + it.target }) { card ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x551E293B))
                                    .border(1.dp, Color(0x55FB7185), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.NotificationsActive, null, tint = M3ExpressiveTokens.AccentDanger, modifier = Modifier.size(16.dp))
                                    Text(card.badge, color = M3ExpressiveTokens.AccentDanger, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(card.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(card.subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    DrawerActionChip("Open HA", onClick = { onDismiss(); onOpenHa() })
                                    DrawerActionChip("2h Snooze", onClick = { if (card.target.isNotBlank()) onSnoozeAlert(card.target) })
                                }
                            }
                        }
                    }
                    if (calendars.isNotEmpty()) {
                        item(key = "hdr_cal") {
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.ui_calendar_reminders), color = Color(0xFFA78BFA), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        items(calendars, key = { it.id }) { card ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x551E293B))
                                    .border(1.dp, Color(0x44A78BFA), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(Icons.Default.CalendarMonth, null, tint = Color(0xFFA78BFA), modifier = Modifier.size(18.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(card.badge, color = Color(0xFFA78BFA), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text(card.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                    Text(card.subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            DrawerActionChip(
                label = "Notification & QR Sign-In Settings",
                onClick = { onDismiss(); onOpenSettings() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DrawerActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x33FFFFFF),
            contentColor = Color.White,
            focusedContainerColor = M3ExpressiveTokens.AccentPrimary,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.5.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(10.dp)),
        ),
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
