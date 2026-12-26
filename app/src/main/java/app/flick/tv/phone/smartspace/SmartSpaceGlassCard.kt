// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.DirectionsTransit
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import app.flick.tv.phone.AtAGlanceCard
import app.flick.tv.phone.AtAGlanceCardKind
import app.flick.tv.phone.LauncherShapeTokens
import app.flick.tv.phone.PhoneClockStyle
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon

/**
 * Full-width Liquid Glass Smart Card for At a Glance (SmartSpace Pro):
 * crisp leading icon badge, contextual headline + briefing insight line,
 * optional snooze action on secondary cards, and inline tappable telemetry chips.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SmartSpaceGlassCard(
    card: AtAGlanceCard,
    weather: WeatherReading?,
    clockStyle: PhoneClockStyle,
    timeLabel: String,
    fontScale: Float,
    palette: SmartSpacePalette,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onChipClick: (SmartSpaceTelemetryChip) -> Unit,
    onDismissCard: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(24.dp)
    val dedupSubtitle = if (card.subtitle.isNotBlank() && card.chips.isNotEmpty()) {
        val chipLabels = card.chips.map { it.label.trim().lowercase() }.toSet()
        card.subtitle.split('·').map { it.trim() }
            .filter { part -> part.isNotEmpty() && part.lowercase() !in chipLabels }
            .joinToString(" · ")
    } else {
        card.subtitle
    }
    val headlineText = if (clockStyle == PhoneClockStyle.COMPACT && card.kind == AtAGlanceCardKind.DATE_WEATHER) {
        "${card.headline} · $timeLabel"
    } else {
        card.headline
    }
    val iconVec = resolveSmartSpaceIcon(card.iconKey, weather)
    val badgeBg = when {
        card.isUrgent -> palette.urgentTint.copy(alpha = 0.20f)
        card.kind == AtAGlanceCardKind.HERMES_AGY || card.kind == AtAGlanceCardKind.AI_DIGEST ->
            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        else -> palette.primaryText.copy(alpha = 0.14f)
    }
    val badgeFg = if (card.isUrgent) palette.urgentTint else palette.iconTint
    val glassBg = palette.containerColor.takeIf { it != Color.Transparent }
        ?: MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
    val borderColor = palette.borderColor.takeIf { it != Color.Transparent }
        ?: palette.primaryText.copy(alpha = 0.18f)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = cardShape,
        color = glassBg,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(badgeBg),
                ) {
                    Icon(
                        imageVector = iconVec,
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AnimatedContent(
                        targetState = headlineText,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "smartspace_headline",
                    ) { text ->
                        Text(
                            text = text,
                            color = palette.primaryText,
                            fontSize = (18.0f * fontScale).sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (dedupSubtitle.isNotBlank() || card.chipLabel.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (card.chipLabel.isNotBlank()) {
                                Text(
                                    text = card.chipLabel,
                                    color = palette.chipFg,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(LauncherShapeTokens.Pill)
                                        .background(palette.chipBg)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                            if (dedupSubtitle.isNotBlank()) {
                                Text(
                                    text = dedupSubtitle,
                                    color = if (card.isUrgent) palette.urgentTint else palette.secondaryText,
                                    fontSize = (12.5f * fontScale).sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                if (card.actionLabel.isNotBlank()) {
                    Text(
                        text = card.actionLabel,
                        color = palette.chipFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(LauncherShapeTokens.Pill)
                            .background(palette.chipBg)
                            .clickable { card.secondaryPendingIntent?.let { runCatching { it.send() } } ?: onClick() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                } else if (card.dismissible && onDismissCard != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(palette.primaryText.copy(alpha = 0.08f))
                            .clickable(onClick = onDismissCard),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Snooze card",
                            tint = palette.secondaryText,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }

            if (card.progress != null || card.progressIndeterminate) {
                if (card.progress != null) {
                    LinearProgressIndicator(
                        progress = { card.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(LauncherShapeTokens.Pill),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = palette.primaryText.copy(alpha = 0.20f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(LauncherShapeTokens.Pill),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = palette.primaryText.copy(alpha = 0.20f),
                    )
                }
            }

            if (card.chips.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    card.chips.forEach { chip ->
                        InlineTelemetryChipView(
                            chip = chip,
                            palette = palette,
                            onClick = { onChipClick(chip) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineTelemetryChipView(
    chip: SmartSpaceTelemetryChip,
    palette: SmartSpacePalette,
    onClick: () -> Unit,
) {
    val bg = if (chip.isWarning) Color(0x38F59E0B) else palette.primaryText.copy(alpha = 0.11f)
    val border = if (chip.isWarning) Color(0x66F59E0B) else palette.primaryText.copy(alpha = 0.16f)
    val fg = if (chip.isWarning) Color(0xFFFCD34D) else palette.primaryText.copy(alpha = 0.92f)

    Row(
        modifier = Modifier
            .clip(LauncherShapeTokens.Pill)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = resolveSmartSpaceIcon(chip.iconKey, null),
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(13.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = chip.label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun resolveSmartSpaceIcon(iconKey: String, weather: WeatherReading?): ImageVector = when (iconKey) {
    "warning" -> Icons.Rounded.Warning
    "alert" -> Icons.Rounded.NotificationsActive
    "notifications" -> Icons.Rounded.Notifications
    "live", "bolt" -> Icons.Rounded.Bolt
    "calendar" -> Icons.Rounded.CalendarMonth
    "alarm", "timer" -> Icons.Rounded.Alarm
    "package" -> Icons.Rounded.LocalShipping
    "battery" -> Icons.Rounded.BatteryAlert
    "battery_charging" -> Icons.Rounded.BatteryChargingFull
    "bluetooth" -> Icons.Rounded.Bluetooth
    "flashlight" -> Icons.Rounded.FlashlightOn
    "transit" -> Icons.Rounded.DirectionsTransit
    "airplane" -> Icons.Rounded.AirplanemodeActive
    "home" -> Icons.Rounded.Home
    "thermostat" -> Icons.Rounded.DeviceThermostat
    "hermes", "digest" -> Icons.Rounded.AutoAwesome
    "media" -> Icons.Rounded.MusicNote
    "news" -> Icons.Rounded.Newspaper
    "finance" -> Icons.Rounded.ShowChart
    "morning" -> Icons.Rounded.WbTwilight
    "night" -> Icons.Rounded.Bedtime
    "weather" -> weather?.icon ?: Icons.Rounded.WbSunny
    else -> Icons.Rounded.Cloud
}
