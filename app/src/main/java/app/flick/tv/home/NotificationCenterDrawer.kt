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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SmartFeedCard
import de.faserf.common.notify.LauncherNotificationHub
import java.util.Locale
import kotlinx.coroutines.delay

private enum class NoticeFilter(val en: String, val de: String) {
    ALL("All", "Alle"),
    URGENT("Urgent", "Wichtig"),
    SMART_HOME("Home", "Zuhause"),
    MESSAGES("Messages", "Nachrichten"),
    CALENDAR("Calendar", "Kalender"),
}

/**
 * Google TV 16 / Android 18 Beta inspired floating frosted-glass Notification Center sheet,
 * backed directly by [LauncherNotificationHub.inbox] and Smart Feed HA/Calendar items.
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
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val german = remember(currentLocale) { currentLocale.language.startsWith("de") }
    LaunchedEffect(context) { LauncherNotificationHub.ensureInitialized(context) }

    val firstFilterFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val inboxItems by LauncherNotificationHub.inbox.items.collectAsState()
    var filter by remember { mutableStateOf(NoticeFilter.ALL) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        runCatching { firstFilterFocus.requestFocus() }
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val allAlerts = remember(smartFeed) { smartFeed.filter { it.id == "ha_alert" } }
    val allCalendars = remember(smartFeed) { smartFeed.filter { it.id == "ha_calendar" } }

    fun matchesFilter(tab: NoticeFilter, env: de.faserf.notify.NotificationEnvelope): Boolean = when (tab) {
        NoticeFilter.ALL -> true
        NoticeFilter.URGENT -> env.isUrgentOrCritical || env.cameraEntityId.isNotBlank()
        NoticeFilter.SMART_HOME -> env.topic.equals("smarthome", true) || env.liveCard != null
        NoticeFilter.MESSAGES -> env.isMessagingTopic
        NoticeFilter.CALENDAR -> env.topic.equals("calendar", true)
    }

    val countByFilter = remember(inboxItems, allAlerts, allCalendars) {
        NoticeFilter.entries.associateWith { tab ->
            val envCount = inboxItems.count { matchesFilter(tab, it) }
            val alertCount = if (tab == NoticeFilter.ALL || tab == NoticeFilter.URGENT || tab == NoticeFilter.SMART_HOME) allAlerts.size else 0
            val calCount = if (tab == NoticeFilter.ALL || tab == NoticeFilter.CALENDAR) allCalendars.size else 0
            envCount + alertCount + calCount
        }
    }

    val filteredNotices = remember(inboxItems, filter) { inboxItems.filter { matchesFilter(filter, it) } }
    val urgentNotices = remember(filteredNotices) { filteredNotices.filter { it.isUrgentOrCritical || it.cameraEntityId.isNotBlank() || it.liveCard != null } }
    val recentNotices = remember(filteredNotices) { filteredNotices.filterNot { it.isUrgentOrCritical || it.cameraEntityId.isNotBlank() || it.liveCard != null } }
    val alerts = remember(allAlerts, filter) {
        if (filter == NoticeFilter.ALL || filter == NoticeFilter.URGENT || filter == NoticeFilter.SMART_HOME) allAlerts else emptyList()
    }
    val calendars = remember(allCalendars, filter) {
        if (filter == NoticeFilter.ALL || filter == NoticeFilter.CALENDAR) allCalendars else emptyList()
    }
    val totalCount = countByFilter[NoticeFilter.ALL] ?: 0
    val sheetShape = RoundedCornerShape(28.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(M3Theme.colorScheme.scrim.copy(alpha = 0.47f))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(top = 16.dp, bottom = 16.dp, end = 16.dp)
                .width(476.dp)
                .fillMaxHeight()
                .clip(sheetShape)
                .background(
                    Brush.verticalGradient(
                        listOf(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.91f), M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.88f)),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.14f), sheetShape)
                .clickable(enabled = false) {}
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.18f))
                            .border(1.dp, M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.38f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Notifications, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                    }
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.ui_notifications),
                                color = Color.White,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (totalCount > 0) {
                                Text(
                                    totalCount.toString(),
                                    color = M3Theme.colorScheme.onPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(M3ExpressiveTokens.AccentPrimary)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            if (german) "Live-Mitteilungen & Smart Home" else "Live alerts & Smart Home",
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.sp,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (inboxItems.isNotEmpty()) {
                        DrawerIconCircleButton(
                            icon = Icons.Rounded.DeleteSweep,
                            contentDescription = if (german) "Alle löschen" else "Clear all",
                            onClick = { LauncherNotificationHub.dismissAll() },
                        )
                    }
                    DrawerIconCircleButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = if (german) "Einstellungen" else "Settings",
                        onClick = { onDismiss(); onOpenSettings() },
                    )
                    DrawerIconCircleButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = if (german) "Schließen" else "Close",
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(closeFocus),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NoticeFilter.entries.forEachIndexed { idx, tab ->
                    DrawerFilterChip(
                        label = if (german) tab.de else tab.en,
                        count = countByFilter[tab] ?: 0,
                        selected = filter == tab,
                        onClick = { filter = tab },
                        modifier = if (idx == 0) Modifier.focusRequester(firstFilterFocus) else Modifier,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (urgentNotices.isEmpty() && recentNotices.isEmpty() && alerts.isEmpty() && calendars.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 28.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(22.dp))
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.NotificationsOff, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(28.dp))
                            }
                            Text(stringResource(R.string.ui_all_caught_up), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.ui_no_ha_alerts), color = Color.White.copy(alpha = 0.62f), fontSize = 12.5.sp)
                        }
                    }
                } else {
                    if (urgentNotices.isNotEmpty()) {
                        item(key = "hdr_urgent") {
                            DrawerSectionHeader(
                                label = if (german) "Kritisch & Live" else "Critical & Live",
                                count = urgentNotices.size,
                                accent = M3ExpressiveTokens.AccentDanger,
                            )
                        }
                        items(urgentNotices, key = { "urg_${it.effectiveId}" }) { env ->
                            UnifiedEnvelopeCard(
                                envelope = env,
                                nowMs = nowMs,
                                german = german,
                                onOpenCamera = { title, eid -> onDismiss(); onOpenCamera(title, eid) },
                                onOpenHa = { onDismiss(); onOpenHa() },
                                onSnooze = { LauncherNotificationHub.snoozeTopic(env.effectiveSnoozeTopic) },
                                onDismiss = { LauncherNotificationHub.dismiss(env.effectiveId) },
                            )
                        }
                    }
                    if (alerts.isNotEmpty()) {
                        item(key = "hdr_alerts") {
                            DrawerSectionHeader(
                                label = stringResource(R.string.ui_ha_alerts_badge),
                                count = alerts.size,
                                accent = M3ExpressiveTokens.AccentDanger,
                            )
                        }
                        items(alerts, key = { "ha_${it.id}_${it.target}" }) { card ->
                            SmartFeedNoticeCard(
                                card = card,
                                isCalendar = false,
                                german = german,
                                onOpen = { onDismiss(); onOpenHa() },
                                onSnooze = card.target.takeIf { it.isNotBlank() }?.let { t -> { onSnoozeAlert(t) } },
                            )
                        }
                    }
                    if (recentNotices.isNotEmpty()) {
                        item(key = "hdr_recent") {
                            DrawerSectionHeader(
                                label = if (german) "Aktuell" else "Recent",
                                count = recentNotices.size,
                                accent = M3ExpressiveTokens.AccentPrimary,
                            )
                        }
                        items(recentNotices, key = { "rec_${it.effectiveId}" }) { env ->
                            UnifiedEnvelopeCard(
                                envelope = env,
                                nowMs = nowMs,
                                german = german,
                                onOpenCamera = { title, eid -> onDismiss(); onOpenCamera(title, eid) },
                                onOpenHa = { onDismiss(); onOpenHa() },
                                onSnooze = { LauncherNotificationHub.snoozeTopic(env.effectiveSnoozeTopic) },
                                onDismiss = { LauncherNotificationHub.dismiss(env.effectiveId) },
                            )
                        }
                    }
                    if (calendars.isNotEmpty()) {
                        item(key = "hdr_cal") {
                            DrawerSectionHeader(
                                label = stringResource(R.string.ui_calendar_reminders),
                                count = calendars.size,
                                accent = M3Theme.colorScheme.tertiary,
                            )
                        }
                        items(calendars, key = { "cal_${it.id}_${it.title}" }) { card ->
                            SmartFeedNoticeCard(
                                card = card,
                                isCalendar = true,
                                german = german,
                                onOpen = { onDismiss(); onOpenHa() },
                            )
                        }
                    }
                }
            }

            DrawerActionChip(
                label = if (german) "Benachrichtigungs- & Bildschirmschoner-Einstellungen" else "Notification & Screensaver Settings",
                icon = Icons.Rounded.Settings,
                onClick = { onDismiss(); onOpenSettings() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
