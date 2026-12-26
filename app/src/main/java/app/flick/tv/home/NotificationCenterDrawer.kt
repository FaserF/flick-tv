// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SmartFeedCard
import de.faserf.common.notify.LauncherNotificationHub
import de.faserf.designsystem.tokens.FaserfDarkColors

private enum class NoticeFilter(val label: String) {
    ALL("All"),
    URGENT("Urgent"),
    SMART_HOME("Home & Timers"),
    MESSAGES("Messages"),
    CALENDAR("Calendar"),
}

/**
 * Right-side frosted Liquid-Glass Notification Center drawer backed directly by
 * [LauncherNotificationHub.inbox] (synced bi-directionally with HA & Screensavers).
 */
@Composable
fun NotificationCenterDrawer(
    smartFeed: List<SmartFeedCard>,
    onOpenHa: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    onOpenCamera: (title: String, entityId: String) -> Unit = { _, _ -> onOpenHa() },
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    LaunchedEffect(context) { LauncherNotificationHub.ensureInitialized(context) }
    val closeRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { closeRequester.requestFocus() } }

    val inboxItems by LauncherNotificationHub.inbox.items.collectAsState()
    var filter by remember { mutableStateOf(NoticeFilter.ALL) }

    val filteredNotices = remember(inboxItems, filter) {
        inboxItems.filter { env ->
            when (filter) {
                NoticeFilter.ALL -> true
                NoticeFilter.URGENT -> env.isUrgentOrCritical || env.cameraEntityId.isNotBlank()
                NoticeFilter.SMART_HOME -> env.topic.equals("smarthome", true) || env.liveCard != null
                NoticeFilter.MESSAGES -> env.isMessagingTopic
                NoticeFilter.CALENDAR -> env.topic.equals("calendar", true)
            }
        }
    }
    val alerts = remember(smartFeed, filter) {
        if (filter == NoticeFilter.ALL || filter == NoticeFilter.URGENT || filter == NoticeFilter.SMART_HOME) {
            smartFeed.filter { it.id == "ha_alert" }
        } else emptyList()
    }
    val calendars = remember(smartFeed, filter) {
        if (filter == NoticeFilter.ALL || filter == NoticeFilter.CALENDAR) {
            smartFeed.filter { it.id == "ha_calendar" }
        } else emptyList()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99020617))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(420.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp))
                .background(Color(0xE00B1221))
                .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp))
                .clickable(enabled = false) {}
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Notifications, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.ui_notifications), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (inboxItems.isNotEmpty()) {
                        DrawerActionChip("Clear All", onClick = { LauncherNotificationHub.dismissAll() })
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
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NoticeFilter.entries.forEach { tab ->
                    DrawerFilterChip(tab.label, selected = filter == tab) { filter = tab }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (filteredNotices.isEmpty() && alerts.isEmpty() && calendars.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x441E293B)).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.NotificationsOff, null, tint = FaserfDarkColors.TextSubtle, modifier = Modifier.size(32.dp))
                            Text(stringResource(R.string.ui_all_caught_up), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.ui_no_ha_alerts), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                        }
                    }
                } else {
                    if (filteredNotices.isNotEmpty()) {
                        items(filteredNotices, key = { "env_${it.effectiveId}" }) { env ->
                            UnifiedEnvelopeCard(
                                envelope = env,
                                onOpenCamera = { title, eid -> onDismiss(); onOpenCamera(title, eid) },
                                onOpenHa = { onDismiss(); onOpenHa() },
                                onSnooze = { LauncherNotificationHub.snoozeTopic(env.effectiveSnoozeTopic) },
                                onDismiss = { LauncherNotificationHub.dismiss(env.effectiveId) },
                            )
                        }
                    }
                    if (alerts.isNotEmpty()) {
                        item(key = "hdr_alerts") {
                            Text(stringResource(R.string.ui_ha_alerts_badge), color = M3ExpressiveTokens.AccentDanger, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        items(alerts, key = { it.id + it.target }) { card ->
                            Column(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x551E293B))
                                    .border(1.dp, Color(0x55FB7185), RoundedCornerShape(14.dp)).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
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
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x551E293B))
                                    .border(1.dp, Color(0x44A78BFA), RoundedCornerShape(14.dp)).padding(14.dp),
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
                label = "Notification & Screensaver Settings",
                onClick = { onDismiss(); onOpenSettings() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
