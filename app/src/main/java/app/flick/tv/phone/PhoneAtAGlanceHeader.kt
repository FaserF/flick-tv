// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.CalendarContract
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.R
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.SmartCalendarSummary
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.controller.FaserfPlaybackController
import java.util.Date
import java.util.Locale

private val HeaderShadow = Shadow(color = Color(0xBB000000), offset = Offset(0f, 1.5f), blurRadius = 6f)

/**
 * 1:1+ Google Pixel 18 Swipeable SmartSpace (At a Glance):
 * - Editorial borderless typography with intelligent priority ranking
 * - HorizontalPager carousel with tiny Pixel dots when 2+ context cards are active
 * - Direct 1-tap contextual actions (Calendar, PendingIntent, Smart Home, Hermes, Weather)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneAtAGlanceHeader(
    weather: WeatherReading?,
    haConfigured: Boolean,
    aiLabel: String,
    playbackController: FaserfPlaybackController?,
    onExpandPlayer: () -> Unit,
    onOpenAtAGlance: () -> Unit,
    modifier: Modifier = Modifier,
    haEntities: List<HaLiveEntity> = emptyList(),
    onOpenSetup: (() -> Unit)? = null,
    extraPill: (@Composable () -> Unit)? = null,
    clockStyle: PhoneClockStyle = PhoneClockStyle.AT_A_GLANCE,
) {
    val context = LocalContext.current
    var dateLabel by remember { mutableStateOf(OsDateTimeFormat.formatShortDate(context, Date())) }
    var timeLabel by remember { mutableStateOf(OsDateTimeFormat.formatTime(context, Date())) }
    var calendarSummary by remember { mutableStateOf<SmartCalendarSummary?>(null) }

    DisposableEffect(context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val now = Date()
                dateLabel = OsDateTimeFormat.formatShortDate(context, now)
                timeLabel = OsDateTimeFormat.formatTime(context, now)
            }
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    LaunchedEffect(haEntities.size) {
        calendarSummary = LocalCalendarAndContactsProvider.summarizeCombinedCalendar(context = context, locale = Locale.getDefault())
        if (calendarSummary == null) {
            val calEntity = haEntities.firstOrNull { it.domain == "calendar" && it.state.equals("on", true) }
            if (calEntity != null) {
                calendarSummary = SmartCalendarSummary(
                    primaryTitle = calEntity.detail.ifBlank { calEntity.name },
                    primaryDetail = calEntity.name,
                    badge = "HA",
                    accentHex = "#818CF8",
                )
            }
        }
    }

    val phonePrefs by PhoneLauncherPrefsStore.get(context).state.collectAsStateWithLifecycle()
    val rawLiveUpdates by LauncherNotificationListenerService.liveUpdates.collectAsStateWithLifecycle()
    val liveUpdates = if (phonePrefs.liveUpdatesEnabled) rawLiveUpdates else emptyList()
    val haWeather = remember(haEntities) {
        haEntities.firstOrNull { it.domain == "weather" && it.state.isNotBlank() && it.state != "unavailable" }
    }
    val lightsOnCount = remember(haEntities) {
        haEntities.count { it.domain == "light" && it.state.equals("on", ignoreCase = true) }
    }
    val climateEntity = remember(haEntities) {
        haEntities.firstOrNull { it.domain == "climate" && it.currentTemp.isNotBlank() }
    }
    val tempLabel = weather?.let { "${it.temperature}°C" }
        ?: haWeather?.currentTemp?.ifBlank { haWeather.state.replaceFirstChar { c -> c.uppercase() } }.orEmpty()
    val condLabel = weather?.condition?.label.orEmpty()

    val eco = remember(context) { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem }
    val agyStateFlow = remember(eco) { eco?.agyController?.state }
    val agyAlerts = agyStateFlow?.collectAsStateWithLifecycle()?.value?.snapshot?.attentionCount ?: 0

    val cards = remember(dateLabel, timeLabel, tempLabel, condLabel, haConfigured, lightsOnCount, climateEntity, aiLabel, calendarSummary, liveUpdates, agyAlerts) {
        AtAGlanceIntelligenceEngine.buildCards(
            AtAGlanceInput(
                dateLabel = dateLabel,
                timeLabel = timeLabel,
                weatherTempLabel = tempLabel,
                weatherConditionLabel = condLabel,
                haConfigured = haConfigured,
                agyPendingApprovals = agyAlerts,
                lightsOnCount = lightsOnCount,
                climateTempLabel = climateEntity?.let { "${it.currentTemp}°" }.orEmpty(),
                aiStatusLabel = aiLabel,
                calendarTitle = calendarSummary?.primaryTitle.orEmpty(),
                calendarDetail = calendarSummary?.primaryDetail.orEmpty(),
                calendarIsUrgent = calendarSummary?.isUrgent == true,
                liveUpdates = liveUpdates.map {
                    val primaryAct = it.actions.firstOrNull()
                    AtAGlanceLiveInput(
                        key = it.key,
                        title = it.title,
                        text = it.text,
                        progress = it.progress,
                        pendingIntent = it.contentIntent,
                        shortCriticalText = it.shortCriticalText,
                        appLabel = it.appLabel,
                        isPromoted = it.isPromoted,
                        progressIndeterminate = it.progressIndeterminate,
                        primaryActionTitle = primaryAct?.title.orEmpty(),
                        primaryActionIntent = primaryAct?.pendingIntent,
                    )
                },
            ),
        )
    }

    val pagerState = rememberPagerState(pageCount = { cards.size.coerceAtLeast(1) })
    val onCardTap: (AtAGlanceCard) -> Unit = { card ->
        when (card.actionKind) {
            AtAGlanceActionKind.OPEN_PENDING_INTENT -> runCatching { card.pendingIntent?.send() }.onFailure { onOpenAtAGlance() }
            AtAGlanceActionKind.OPEN_CALENDAR -> runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { onOpenAtAGlance() }
            AtAGlanceActionKind.OPEN_SMART_HOME, AtAGlanceActionKind.OPEN_HERMES, AtAGlanceActionKind.OPEN_AT_A_GLANCE -> onOpenAtAGlance()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (clockStyle == PhoneClockStyle.PIXEL_LARGE) {
            Text(
                text = timeLabel,
                style = TextStyle(color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Light, shadow = HeaderShadow),
                maxLines = 1,
                modifier = Modifier.clickable(onClick = onOpenAtAGlance).padding(horizontal = 4.dp),
            )
        }

        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            val card = cards.getOrNull(page) ?: return@HorizontalPager
            SmartSpaceCardRow(
                card = card,
                weather = weather,
                clockStyle = clockStyle,
                timeLabel = timeLabel,
                onClick = { onCardTap(card) },
            )
        }

        if (cards.size > 1) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(cards.size) { idx ->
                    val active = pagerState.currentPage == idx
                    Box(
                        modifier = Modifier
                            .height(4.dp)
                            .width(if (active) 14.dp else 4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (active) 0.92f else 0.36f)),
                    )
                }
            }
        }

        if (!haConfigured && onOpenSetup != null) {
            Text(
                text = stringResource(R.string.phone_connect_cta),
                color = Color(0xFFBAE6FD),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .clip(LauncherShapeTokens.Pill)
                    .background(Color(0x660F172A))
                    .border(1.dp, Color(0x447DD3FC), LauncherShapeTokens.Pill)
                    .clickable(onClick = onOpenSetup)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }

        extraPill?.invoke()
        app.flick.tv.notifications.AiDigestSummaryPill(
            onClick = {
                (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.AiNotificationHub())
            },
        )
        PhoneContinuityCard()
    }
}

@Composable
private fun SmartSpaceCardRow(
    card: AtAGlanceCard,
    weather: WeatherReading?,
    clockStyle: PhoneClockStyle,
    timeLabel: String,
    onClick: () -> Unit,
) {
    val headlineSize = when (clockStyle) {
        PhoneClockStyle.COMPACT -> 19.sp
        PhoneClockStyle.PIXEL_LARGE -> 20.sp
        PhoneClockStyle.AT_A_GLANCE -> 25.sp
    }
    val iconTint = when {
        card.isUrgent -> Color(0xFFFDBA74)
        card.kind == AtAGlanceCardKind.LIVE_UPDATE -> MaterialTheme.colorScheme.primary
        card.kind == AtAGlanceCardKind.SMART_HOME -> Color(0xFFFDE047)
        else -> Color(0xFFBAE6FD)
    }
    val iconVec = when (card.iconKey) {
        "warning" -> Icons.Rounded.Warning
        "alert" -> Icons.Rounded.NotificationsActive
        "live" -> Icons.Rounded.Bolt
        "calendar" -> Icons.Rounded.CalendarMonth
        "home" -> Icons.Rounded.Home
        "hermes" -> Icons.Rounded.AutoAwesome
        "weather" -> weather?.icon ?: Icons.Rounded.Cloud
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LauncherShapeTokens.Group)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = if (clockStyle == PhoneClockStyle.COMPACT && card.kind == AtAGlanceCardKind.DATE_WEATHER) {
                "${card.headline} · $timeLabel"
            } else card.headline,
            style = TextStyle(color = Color.White, fontSize = headlineSize, fontWeight = FontWeight.Normal, shadow = HeaderShadow),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (card.subtitle.isNotBlank() || iconVec != null || card.chipLabel.isNotBlank() || card.actionLabel.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (iconVec != null) {
                    Icon(iconVec, contentDescription = null, tint = iconTint, modifier = Modifier.size(15.dp))
                }
                if (card.chipLabel.isNotBlank()) {
                    Text(
                        text = card.chipLabel,
                        color = Color(0xFF0F172A),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(LauncherShapeTokens.Pill)
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
                if (card.subtitle.isNotBlank()) {
                    Text(
                        text = card.subtitle,
                        style = TextStyle(
                            color = if (card.isUrgent) Color(0xFFFED7AA) else Color(0xFFE0F2FE),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            shadow = HeaderShadow,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (card.actionLabel.isNotBlank() && card.secondaryPendingIntent != null) {
                    Text(
                        text = card.actionLabel,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(LauncherShapeTokens.Pill)
                            .background(Color(0x660F172A))
                            .border(1.dp, Color(0x55FFFFFF), LauncherShapeTokens.Pill)
                            .clickable { runCatching { card.secondaryPendingIntent.send() } }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        when {
            card.progress != null -> {
                LinearProgressIndicator(
                    progress = { card.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(0.60f).height(3.dp).clip(LauncherShapeTokens.Pill),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color(0x33FFFFFF),
                )
            }
            card.progressIndeterminate -> {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(0.60f).height(3.dp).clip(LauncherShapeTokens.Pill),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color(0x33FFFFFF),
                )
            }
        }
    }
}
