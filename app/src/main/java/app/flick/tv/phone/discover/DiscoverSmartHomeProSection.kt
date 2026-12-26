// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DoorFront
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SolarPower
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.common.intelligence.HaEntitySnapshot
import de.faserf.common.intelligence.SmartHomeAlertAnalyzer
import de.faserf.common.intelligence.SmartHomeAlertSeverity
import de.faserf.designsystem.launcher.ExpressiveBentoEntityTile
import de.faserf.ecosystem.ha.HaLiveEntity
import java.util.Calendar

private enum class ShDomainFilter { ALL, LIGHTS, CLIMATE, COVERS, MEDIA }

/**
 * Smart Home Pro panel inside Discover+:
 * - Active security/window/appliance alert strip
 * - Live PV/Grid/Climate telemetry row
 * - Domain filter chips
 * - 1-tap Scenes & Routines horizontal bar
 * - Pinned favorites (with intelligent time-of-day auto fallback)
 */
@Composable
internal fun DiscoverSmartHomeProSection(
    entities: List<HaLiveEntity>,
    pinnedEntityIds: List<String>,
    pinnedSceneIds: List<String>,
    cols: Int,
    german: Boolean,
    onToggleEntity: (HaLiveEntity) -> Unit,
    onOpenFullSmartHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    if (entities.isEmpty()) return
    var filter by remember { mutableStateOf(ShDomainFilter.ALL) }

    val analysis = remember(entities, german) {
        val snaps = entities.map { HaEntitySnapshot(it.entityId, it.domain, it.name, it.state, it.detail, it.currentTemp, it.brightness) }
        SmartHomeAlertAnalyzer.analyze(snaps, Calendar.getInstance().get(Calendar.HOUR_OF_DAY), german = german, maxFavorites = if (cols >= 3) 6 else 4)
    }
    val scenes = remember(entities, pinnedSceneIds) {
        val allScenes = entities.filter { it.domain == "scene" || it.domain == "script" }
        val pinned = pinnedSceneIds.mapNotNull { id -> allScenes.firstOrNull { it.entityId == id } }
        (pinned + allScenes.filterNot { it.entityId in pinnedSceneIds }).take(8)
    }
    val shownEntities = remember(entities, pinnedEntityIds, analysis, filter) {
        val byId = entities.associateBy { it.entityId }
        val base = when (filter) {
            ShDomainFilter.ALL -> {
                val pinned = pinnedEntityIds.mapNotNull { byId[it] }
                if (pinned.isNotEmpty()) pinned else analysis.recommendedEntityIds.mapNotNull { byId[it] }
            }
            ShDomainFilter.LIGHTS -> entities.filter { it.domain == "light" }
            ShDomainFilter.CLIMATE -> entities.filter { it.domain == "climate" }
            ShDomainFilter.COVERS -> entities.filter { it.domain == "cover" }
            ShDomainFilter.MEDIA -> entities.filter { it.domain == "media_player" }
        }
        base.take(if (cols >= 3) 6 else 4)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpenFullSmartHome).padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.Home, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Text(
                    if (german) "Smart Home Live" else "Smart Home Live",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (german) "Alle" else "See all", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }

        // Security / Window / Appliance Alerts
        if (analysis.alerts.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                analysis.alerts.take(4).forEach { alert ->
                    val isCrit = alert.severity == SmartHomeAlertSeverity.CRITICAL
                    Surface(
                        onClick = onOpenFullSmartHome,
                        shape = RoundedCornerShape(14.dp),
                        color = if (isCrit) cs.errorContainer.copy(alpha = 0.72f) else cs.tertiaryContainer.copy(alpha = 0.65f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                if (isCrit) Icons.Rounded.Warning else Icons.Rounded.DoorFront,
                                null,
                                tint = if (isCrit) cs.error else cs.tertiary,
                                modifier = Modifier.size(15.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    alert.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isCrit) cs.onErrorContainer else cs.onTertiaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (alert.detail.isNotBlank()) {
                                    Text(
                                        alert.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = (if (isCrit) cs.onErrorContainer else cs.onTertiaryContainer).copy(alpha = 0.82f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live Energy / Climate telemetry chips
        if (analysis.pvWatts != null || analysis.powerWatts != null || analysis.avgClimateTemp != null || analysis.lightsOnCount > 0) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                analysis.pvWatts?.let { TelemetryChip(Icons.Rounded.SolarPower, "PV ${it}W", Color(0xFF34D399)) }
                analysis.powerWatts?.let { TelemetryChip(Icons.Rounded.Bolt, "${it}W", cs.primary) }
                analysis.batterySocPct?.let { TelemetryChip(Icons.Rounded.Bolt, "SoC $it%", Color(0xFF60A5FA)) }
                analysis.avgClimateTemp?.let { TelemetryChip(Icons.Rounded.Thermostat, "${"%.1f".format(it)}°C", Color(0xFFFB923C)) }
                if (analysis.lightsOnCount > 0) {
                    TelemetryChip(Icons.Rounded.Lightbulb, if (german) "${analysis.lightsOnCount} an" else "${analysis.lightsOnCount} on", Color(0xFFF59E0B))
                }
            }
        }

        // Domain filter chips
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShDomainFilter.entries.forEach { f ->
                val label = when (f) {
                    ShDomainFilter.ALL -> if (german) "Favoriten" else "Favorites"
                    ShDomainFilter.LIGHTS -> if (german) "Licht" else "Lights"
                    ShDomainFilter.CLIMATE -> if (german) "Klima" else "Climate"
                    ShDomainFilter.COVERS -> if (german) "Rolladen" else "Covers"
                    ShDomainFilter.MEDIA -> if (german) "Medien" else "Media"
                }
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(label) })
            }
        }

        // 1-Tap Scenes & Routines
        if (scenes.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                scenes.forEach { sc ->
                    Surface(
                        onClick = { onToggleEntity(sc) },
                        shape = RoundedCornerShape(999.dp),
                        color = cs.secondaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(15.dp))
                            Text(sc.name, style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Grid rows of entity tiles
        val rowCount = if (cols >= 3) 3 else 2
        shownEntities.chunked(rowCount).forEach { rowItems ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowItems.forEach { entity ->
                    val isOn = entity.state.equals("on", true) || entity.state.equals("playing", true) || entity.state.equals("open", true)
                    val icon = when (entity.domain) {
                        "light" -> Icons.Rounded.Lightbulb
                        "climate" -> Icons.Rounded.Thermostat
                        else -> Icons.Rounded.PowerSettingsNew
                    }
                    var scrub by remember(entity.entityId, entity.brightness) {
                        mutableFloatStateOf(if (entity.brightness in 0..255) entity.brightness / 255f else 0.7f)
                    }
                    ExpressiveBentoEntityTile(
                        title = entity.name,
                        subtitle = entity.detail.ifBlank { entity.state.uppercase() },
                        isActive = isOn,
                        accentColor = if (entity.domain == "light") Color(0xFFF59E0B) else cs.primary,
                        onToggle = { onToggleEntity(entity) },
                        scrubValue = if (entity.domain == "light" && isOn) scrub else null,
                        onScrubChange = if (entity.domain == "light" && isOn) ({ scrub = it }) else null,
                        icon = { Icon(icon, null, tint = if (isOn) Color.White else cs.onSurfaceVariant, modifier = Modifier.size(19.dp)) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size < rowCount) {
                    repeat(rowCount - rowItems.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun TelemetryChip(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(999.dp), color = cs.surfaceContainerHigh.copy(alpha = 0.85f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        }
    }
}
