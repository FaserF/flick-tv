// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import de.faserf.hamqtt.LiveUpdateNotification
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale
import de.faserf.designsystem.tokens.FaserfDarkColors

private val HeaderShadow = Shadow(color = Color(0xBB000000), offset = Offset(0f, 1.5f), blurRadius = 6f)

/**
 * Expressive SmartSpace Header:
 * - Date + Weather pill (with HA `weather.*` entity fallback when standalone weather is null)
 * - Merged live context row: Google Calendar (`CalendarContract.Instances`) + HA `calendar.*`,
 *   active lights/climate summary, OR interactive `"Connect Smart Home & Hermes →"` CTA
 * - Android 16/18 Promoted Ongoing Live Update chips (from [LauncherNotificationListenerService])
 */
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
    var timeLabel by remember { mutableStateOf(java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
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
                timeLabel = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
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
        val haCalCount = haEntities.count { it.domain == "calendar" && it.state.equals("on", true) }
        calendarSummary = LocalCalendarAndContactsProvider.summarizeCombinedCalendar(
            context = context,
            locale = Locale.getDefault(),
        )
        if (calendarSummary == null && haCalCount > 0) {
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

    val liveUpdates by LauncherNotificationListenerService.liveUpdates.collectAsStateWithLifecycle()
    val haWeather = remember(haEntities) {
        haEntities.firstOrNull { it.domain == "weather" && it.state.isNotBlank() && it.state != "unavailable" }
    }
    val lightsOnCount = remember(haEntities) {
        haEntities.count { it.domain == "light" && it.state.equals("on", ignoreCase = true) }
    }
    val climateEntity = remember(haEntities) {
        haEntities.firstOrNull { it.domain == "climate" && it.currentTemp.isNotBlank() }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenAtAGlance)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (clockStyle) {
                PhoneClockStyle.PIXEL_LARGE -> {
                    Text(
                        text = timeLabel,
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 46.sp,
                            fontWeight = FontWeight.Light,
                            shadow = HeaderShadow,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = dateLabel,
                        style = TextStyle(
                            color = Color(0xE6FFFFFF),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            shadow = HeaderShadow,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PhoneClockStyle.COMPACT -> Text(
                    text = "$dateLabel · $timeLabel",
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        shadow = HeaderShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PhoneClockStyle.AT_A_GLANCE -> Text(
                    text = dateLabel,
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Normal,
                        shadow = HeaderShadow,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (weather != null) {
                    Icon(
                        imageVector = weather.icon,
                        contentDescription = weather.condition.label,
                        tint = Color(0xFFBAE6FD),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "${weather.temperature}°C",
                        style = TextStyle(color = Color(0xFFE0F2FE), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, shadow = HeaderShadow),
                    )
                } else if (haWeather != null) {
                    Icon(
                        imageVector = Icons.Rounded.Cloud,
                        contentDescription = haWeather.state,
                        tint = Color(0xFFBAE6FD),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = haWeather.currentTemp.ifBlank { haWeather.state.replaceFirstChar { it.uppercase() } },
                        style = TextStyle(color = Color(0xFFE0F2FE), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, shadow = HeaderShadow),
                        maxLines = 1,
                    )
                }

                if (calendarSummary != null) {
                    val cal = calendarSummary!!
                    Text("·", color = Color(0x99FFFFFF), fontSize = 13.sp)
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = if (cal.isUrgent) Color(0xFFFB923C) else Color(0xFFC4B5FD),
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = cal.primaryTitle,
                        style = TextStyle(
                            color = if (cal.isUrgent) Color(0xFFFED7AA) else Color(0xFFF1F5F9),
                            fontSize = 13.sp,
                            fontWeight = if (cal.isUrgent) FontWeight.SemiBold else FontWeight.Medium,
                            shadow = HeaderShadow,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (haConfigured) {
                    if (weather != null || haWeather != null) {
                        Text("·", color = Color(0x99FFFFFF), fontSize = 13.sp)
                    }
                    if (lightsOnCount > 0) {
                        Icon(Icons.Rounded.Lightbulb, null, tint = Color(0xFFFDE047), modifier = Modifier.size(14.dp))
                        Text(
                            text = "$lightsOnCount",
                            style = TextStyle(color = Color(0xFFFEF08A), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, shadow = HeaderShadow),
                        )
                    }
                    if (climateEntity != null) {
                        Icon(Icons.Rounded.Thermostat, null, tint = FaserfDarkColors.Info, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${climateEntity.currentTemp}°",
                            style = TextStyle(color = Color(0xFFE0F2FE), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, shadow = HeaderShadow),
                        )
                    }
                    if (lightsOnCount == 0 && climateEntity == null) {
                        Text(
                            text = "● $aiLabel",
                            style = TextStyle(color = Color(0xFF6EE7B7), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, shadow = HeaderShadow),
                            maxLines = 1,
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.phone_connect_cta),
                        color = Color(0xFFBAE6FD),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x660F172A))
                            .border(1.dp, Color(0x447DD3FC), RoundedCornerShape(999.dp))
                            .clickable { (onOpenSetup ?: onOpenAtAGlance).invoke() }
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }

        if (liveUpdates.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                liveUpdates.take(3).forEach { chip ->
                    PromotedLiveChip(chip)
                }
            }
        }

        extraPill?.invoke()
        PhoneContinuityCard()
    }
}

@Composable
private fun PromotedLiveChip(chip: LiveUpdateNotification) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xA60F172A))
            .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(16.dp))
            .clickable {
                runCatching { chip.contentIntent?.send() }
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(Icons.Rounded.Bolt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
            Text(
                text = chip.title,
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (chip.text.isNotBlank()) {
                Text(
                    text = "· ${chip.text}",
                    color = Color(0xB3E2E8F0),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        chip.progress?.let { p ->
            LinearProgressIndicator(
                progress = { p },
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color(0x33FFFFFF),
            )
        }
    }
}
