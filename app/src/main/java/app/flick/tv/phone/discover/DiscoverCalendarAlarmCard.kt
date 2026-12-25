// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.common.CalendarEventItem
import de.faserf.common.OsDateTimeFormat
import java.util.Date

/**
 * Combined Android + HA Calendar agenda, next Alarm pill, and Quick-Add event shortcut.
 */
@Composable
internal fun DiscoverCalendarAlarmCard(
    events: List<CalendarEventItem>,
    nextAlarmLabel: String,
    german: Boolean,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    if (events.isEmpty() && nextAlarmLabel.isBlank()) return
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.clickable {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { Toast.makeText(ctx, if (german) "Keine Kalender-App verfügbar" else "No calendar app available", Toast.LENGTH_SHORT).show() }
                    },
                ) {
                    Icon(Icons.Rounded.CalendarMonth, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Text(if (german) "Agenda & Wecker" else "Agenda & Alarm", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (nextAlarmLabel.isNotBlank()) {
                        Surface(
                            onClick = {
                                runCatching { ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    .onFailure { Toast.makeText(ctx, if (german) "Keine Uhr-App verfügbar" else "No clock app available", Toast.LENGTH_SHORT).show() }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = cs.primaryContainer.copy(alpha = 0.7f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.Alarm, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(13.dp))
                                Text(nextAlarmLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onFailure { Toast.makeText(ctx, if (german) "Terminerstellung nicht verfügbar" else "Calendar insert unavailable", Toast.LENGTH_SHORT).show() }
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = if (german) "Termin erstellen" else "Add event", tint = cs.primary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            events.take(4).forEach { ev ->
                val timeStr = if (ev.isAllDay) (if (german) "Ganztägig" else "All day") else OsDateTimeFormat.formatTime(ctx, Date(ev.startEpochMs))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { Toast.makeText(ctx, if (german) "Keine Kalender-App verfügbar" else "No calendar app available", Toast.LENGTH_SHORT).show() }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(shape = RoundedCornerShape(10.dp), color = cs.surfaceContainerHighest) {
                        Text(timeStr, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = cs.primary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ev.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (ev.location.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(Icons.Rounded.Place, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(12.dp))
                                Text(ev.location, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
