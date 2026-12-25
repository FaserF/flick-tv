// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.weather.WeatherCondition
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import kotlin.math.roundToInt

/**
 * Rich Weather & 12h Forecast Bento card (Open-Meteo extended data + HA fallback).
 */
@Composable
internal fun DiscoverWeatherBentoCard(
    weather: WeatherReading?,
    locationName: String,
    german: Boolean,
    compact: Boolean,
    haWeatherFallback: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    if (weather == null && haWeatherFallback.isBlank()) return
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.horizontalGradient(listOf(cs.primary.copy(alpha = 0.14f), Color.Transparent)))
                .padding(horizontal = 16.dp, vertical = if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
        ) {
            if (weather != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(weather.icon, null, tint = cs.primary, modifier = Modifier.size(if (compact) 32.dp else 40.dp))
                        Column {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${weather.temperature}°",
                                    style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface,
                                )
                                Text(
                                    text = weather.condition.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 3.dp),
                                )
                            }
                            val sub = buildList {
                                if (locationName.isNotBlank()) add(locationName)
                                if (weather.apparentTemp != null) add(if (german) "Gefühlt ${weather.apparentTemp}°" else "Feels ${weather.apparentTemp}°")
                                if (weather.highTemp != null && weather.lowTemp != null) add("H ${weather.highTemp}° · ${weather.lowTemp}°")
                            }.joinToString(" · ")
                            if (sub.isNotBlank()) {
                                Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    weather.precipProbNextHour?.takeIf { it > 0 }?.let { prob ->
                        Surface(shape = RoundedCornerShape(999.dp), color = cs.primaryContainer.copy(alpha = 0.72f)) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.WaterDrop, null, tint = cs.primary, modifier = Modifier.size(13.dp))
                                Text("$prob%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
                            }
                        }
                    }
                }

                if (weather.derivedWarning.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(cs.errorContainer.copy(alpha = 0.65f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Warning, null, tint = cs.error, modifier = Modifier.size(16.dp))
                        Text(weather.derivedWarning, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = cs.onErrorContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (!compact && weather.hourlySlots.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        weather.hourlySlots.take(12).forEach { slot ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = cs.surfaceContainerHighest.copy(alpha = 0.55f),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(slot.hourLabel, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                    Icon(
                                        imageVector = when (slot.condition) {
                                            WeatherCondition.Clear -> Icons.Rounded.WbSunny
                                            WeatherCondition.Rain, WeatherCondition.Drizzle -> Icons.Rounded.Grain
                                            else -> Icons.Rounded.Cloud
                                        },
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text("${slot.temperature}°", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                                    if (slot.precipProbPct >= 10) {
                                        Text("${slot.precipProbPct}%", style = MaterialTheme.typography.labelSmall, color = cs.primary)
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    weather.windKmh?.let { MiniMetricPill(Icons.Rounded.Air, "$it km/h") }
                    weather.humidityPct?.let { MiniMetricPill(Icons.Rounded.WaterDrop, "$it%") }
                    weather.uvIndex?.let { MiniMetricPill(Icons.Rounded.WbSunny, "UV ${it.roundToInt()}") }
                    weather.aqiEuropean?.let { MiniMetricPill(Icons.Rounded.Cloud, "AQI $it") }
                    weather.sunriseIso.substringAfter('T', "").take(5).takeIf { it.isNotBlank() }?.let {
                        MiniMetricPill(Icons.Rounded.WbTwilight, "↑$it")
                    }
                    weather.sunsetIso.substringAfter('T', "").take(5).takeIf { it.isNotBlank() }?.let {
                        MiniMetricPill(Icons.Rounded.WbTwilight, "↓$it")
                    }
                }
            } else {
                Text(haWeatherFallback, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
            }
        }
    }
}

@Composable
private fun MiniMetricPill(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(999.dp), color = cs.surfaceContainerHighest.copy(alpha = 0.6f)) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = cs.onSurface)
        }
    }
}
