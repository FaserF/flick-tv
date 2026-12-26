// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.phone.AtAGlanceCard
import app.flick.tv.phone.DiscoverAndSmartSpaceStore
import app.flick.tv.phone.LauncherShapeTokens
import app.flick.tv.phone.SmartSpaceAlignment
import app.flick.tv.phone.SmartSpaceProviderId
import app.flick.tv.phone.SmartSpaceSurfaceStyle
import app.flick.tv.weather.WeatherReading
import java.util.Locale

/**
 * Dedicated At a Glance (SmartSpace Pro) Overview & Quick-Customize ModalBottomSheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AtAGlanceOverviewSheet(
    cards: List<AtAGlanceCard>,
    weather: WeatherReading?,
    signals: DeviceSystemSignals,
    store: DiscoverAndSmartSpaceStore,
    onCardAction: (AtAGlanceCard) -> Unit,
    onOpenSmartHome: () -> Unit,
    onDismiss: () -> Unit,
    startInCustomize: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val german = remember(currentLocale) { currentLocale.language == "de" }
    val cfg by store.smartSpace.collectAsStateWithLifecycle()
    var customizeMode by remember { mutableStateOf(startInCustomize) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = LauncherShapeTokens.SheetTop,
        containerColor = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 340.dp, max = 640.dp)
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (customizeMode) {
                            if (german) "SmartSpace anpassen" else "Customize SmartSpace"
                        } else {
                            if (german) "Auf einen Blick" else "At a Glance"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    weather?.let { w ->
                        val hiLo = if (w.highTemp != null && w.lowTemp != null) " · H ${w.highTemp}° / T ${w.lowTemp}°" else ""
                        Text(
                            text = "${w.temperature}° · ${w.condition.label}$hiLo",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = { customizeMode = !customizeMode }) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = if (german) "Anpassen" else "Customize",
                        tint = if (customizeMode) cs.primary else cs.onSurfaceVariant,
                    )
                }
            }

            if (customizeMode) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Text(
                            if (german) "Oberflächenstil" else "Surface style",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SmartSpaceSurfaceStyle.entries.forEach { st ->
                                FilterChip(
                                    selected = cfg.surfaceStyle == st,
                                    onClick = { store.updateSmartSpace { it.copy(surfaceStyle = st) } },
                                    label = { Text(st.label(german)) },
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            if (german) "Ausrichtung" else "Alignment",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmartSpaceAlignment.entries.forEach { al ->
                                FilterChip(
                                    selected = cfg.alignment == al,
                                    onClick = { store.updateSmartSpace { it.copy(alignment = al) } },
                                    label = { Text(al.label(german)) },
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            if (german) "Max. Karten: ${cfg.maxCards}" else "Max cards: ${cfg.maxCards}",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        Slider(
                            value = cfg.maxCards.toFloat(),
                            onValueChange = { v -> store.updateSmartSpace { it.copy(maxCards = v.toInt()) } },
                            valueRange = 2f..8f,
                            steps = 5,
                        )
                    }
                    item {
                        Text(
                            if (german) "Schriftgröße: ${(cfg.fontScale * 100).toInt()}%" else "Text scale: ${(cfg.fontScale * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                        Slider(
                            value = cfg.fontScale,
                            onValueChange = { v -> store.updateSmartSpace { it.copy(fontScale = v) } },
                            valueRange = 0.85f..1.20f,
                        )
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(if (german) "Smart Home Status inline zeigen" else "Show Smart Home status inline", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = cfg.showSmartHomeInlineChip,
                                onCheckedChange = { on -> store.updateSmartSpace { it.copy(showSmartHomeInlineChip = on) } },
                            )
                        }
                    }
                    item {
                        Text(
                            if (german) "Datenquellen (Provider)" else "Data providers",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.primary,
                        )
                    }
                    items(SmartSpaceProviderId.entries, key = { it.name }) { provider ->
                        val active = provider in cfg.enabledProviders
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                store.updateSmartSpace { cur ->
                                    val next = if (active) cur.enabledProviders - provider else cur.enabledProviders + provider
                                    cur.copy(enabledProviders = next)
                                }
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(provider.label(german), style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = active,
                                onCheckedChange = { on ->
                                    store.updateSmartSpace { cur ->
                                        cur.copy(enabledProviders = if (on) cur.enabledProviders + provider else cur.enabledProviders - provider)
                                    }
                                },
                            )
                        }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(cards, key = { it.id }) { card ->
                        Surface(
                            onClick = { onDismiss(); onCardAction(card) },
                            shape = RoundedCornerShape(18.dp),
                            color = cs.surfaceContainerHigh,
                            border = BorderStroke(1.dp, if (card.isUrgent) cs.error.copy(alpha = 0.45f) else cs.outlineVariant.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(iconForKey(card.iconKey), null, tint = if (card.isUrgent) cs.error else cs.primary, modifier = Modifier.size(22.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(card.headline, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (card.subtitle.isNotBlank()) {
                                        Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    if (signals.batteryPct >= 0 || signals.nextAlarmLabel.isNotBlank() || signals.bluetoothDevices.isNotEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.surfaceContainerHigh.copy(alpha = 0.72f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (signals.batteryPct >= 0) {
                                        Text("🔋 ${signals.batteryPct}%${if (signals.isCharging) " ⚡" else ""}", style = MaterialTheme.typography.labelLarge)
                                    }
                                    if (signals.nextAlarmLabel.isNotBlank()) {
                                        Text("⏰ ${signals.nextAlarmLabel}", style = MaterialTheme.typography.labelLarge)
                                    }
                                    signals.bluetoothDevices.firstOrNull()?.let { bt ->
                                        Text("🎧 ${SmartSpaceCopy.btConnected(bt.name, bt.batteryPct)}", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Surface(
                            onClick = { onDismiss(); onOpenSmartHome() },
                            shape = RoundedCornerShape(18.dp),
                            color = cs.primaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Home, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp))
                                Text(
                                    if (german) "Smart Home Control Center öffnen" else "Open Smart Home Control Center",
                                    color = cs.onPrimaryContainer,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun iconForKey(key: String): ImageVector = when (key) {
    "warning" -> Icons.Rounded.Warning
    "alert" -> Icons.Rounded.NotificationsActive
    "live" -> Icons.Rounded.Bolt
    "calendar" -> Icons.Rounded.CalendarMonth
    "alarm", "timer" -> Icons.Rounded.Alarm
    "package" -> Icons.Rounded.LocalShipping
    "battery" -> Icons.Rounded.BatteryChargingFull
    "bluetooth" -> Icons.Rounded.Bluetooth
    "flashlight" -> Icons.Rounded.FlashlightOn
    "home" -> Icons.Rounded.Home
    "hermes", "digest" -> Icons.Rounded.AutoAwesome
    "news" -> Icons.Rounded.Newspaper
    "finance" -> Icons.Rounded.ShowChart
    else -> Icons.Rounded.Cloud
}
