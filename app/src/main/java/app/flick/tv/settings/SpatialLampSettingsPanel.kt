// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import app.flick.tv.R
import de.faserf.ambilight.LampDistance
import de.faserf.ambilight.LampZone
import de.faserf.ambilight.RoomPresets
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.TuningConfigStore
import de.faserf.common.M3ExpressiveTokens

/**
 * TV D-Pad-friendly Spatial Lamp Config dialog for Wohnzimmer / Schlafzimmer / Custom presets.
 * Lets the user assign lamp zones, distance, hard min/max brightness, dynamic scaling, and night cap.
 */
@Composable
fun SpatialLampSettingsDialog(
    tuningStore: TuningConfigStore,
    availableLights: List<Pair<String, String>>,
    onClose: () -> Unit,
) {
    val tuning by tuningStore.state.collectAsState()
    val lamps = remember(tuning.ambilightRoomProfile, tuning.ambilightLampsJson) {
        RoomPresets.resolveLamps(tuning.ambilightRoomProfile, tuning.ambilightLampsJson)
    }
    var showAddPicker by remember { mutableStateOf(false) }

    fun saveLamps(next: List<SpatialLampSpec>, profile: String = tuning.ambilightRoomProfile) {
        tuningStore.update {
            it.copy(
                ambilightRoomProfile = profile,
                ambilightLampsJson = RoomPresets.encodeLamps(next.map(SpatialLampSpec::normalized)),
            )
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xD0020617)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF50F172A))
                .border(1.5.dp, Color(0x5538BDF8), RoundedCornerShape(24.dp))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(stringResource(R.string.spatial_lights_title), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.spatial_lights_subtitle), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                }
                SpatialPill(stringResource(R.string.spatial_close), onClick = onClose, icon = Icons.Default.Close)
            }

            // Room preset & global toggles
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(
                    "living_room" to stringResource(R.string.spatial_room_living),
                    "bedroom" to stringResource(R.string.spatial_room_bedroom),
                    "custom" to stringResource(R.string.spatial_room_custom),
                ).forEach { (id, label) ->
                    val active = tuning.ambilightRoomProfile.equals(id, ignoreCase = true)
                    SpatialChip(label, active) {
                        val preset = if (id == "custom") lamps else RoomPresets.forProfile(id)
                        tuningStore.update {
                            it.copy(
                                ambilightRoomProfile = id,
                                ambilightLampsJson = if (id == "custom") RoomPresets.encodeLamps(preset) else "",
                                ambilightAdaptiveLightingSwitch = RoomPresets.defaultAdaptiveLightingSwitch(id),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                SpatialChip(
                    stringResource(R.string.spatial_dynamic_state, stringResource(if (tuning.ambilightDynamicBrightness) R.string.spatial_on else R.string.spatial_off)),
                    tuning.ambilightDynamicBrightness,
                ) {
                    tuningStore.update { it.copy(ambilightDynamicBrightness = !it.ambilightDynamicBrightness) }
                }
                SpatialChip(
                    stringResource(R.string.spatial_auto_dark_state, stringResource(if (tuning.ambilightAutoTurnOnDark) R.string.spatial_on else R.string.spatial_off)),
                    tuning.ambilightAutoTurnOnDark,
                ) {
                    tuningStore.update { it.copy(ambilightAutoTurnOnDark = !it.ambilightAutoTurnOnDark) }
                }
                SpatialChip(stringResource(R.string.spatial_night_max, tuning.ambilightNightMaxBrightness), false) {
                    val next = if (tuning.ambilightNightMaxBrightness >= 80) 30 else tuning.ambilightNightMaxBrightness + 5
                    tuningStore.update { it.copy(ambilightNightMaxBrightness = next.coerceIn(15, 100)) }
                }
            }

            // Lamp list
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(lamps, key = { idx, l -> "${l.entityId}_$idx" }) { idx, lamp ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x661E293B))
                            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(lamp.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(lamp.entityId, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        SpatialChip(stringResource(if (lamp.enabled) R.string.spatial_on else R.string.spatial_off), lamp.enabled) {
                            saveLamps(lamps.toMutableList().apply { set(idx, lamp.copy(enabled = !lamp.enabled)) })
                        }
                        SpatialChip(stringResource(R.string.spatial_zone_fmt, lamp.zone.label), false) {
                            val zones = LampZone.entries
                            val next = zones[(zones.indexOf(lamp.zone) + 1) % zones.size]
                            saveLamps(lamps.toMutableList().apply { set(idx, lamp.copy(zone = next)) })
                        }
                        SpatialChip(stringResource(R.string.spatial_dist_fmt, lamp.distance.label), false) {
                            val dists = LampDistance.entries
                            val next = dists[(dists.indexOf(lamp.distance) + 1) % dists.size]
                            saveLamps(lamps.toMutableList().apply { set(idx, lamp.copy(distance = next)) })
                        }
                        SpatialChip(stringResource(R.string.spatial_min_fmt, lamp.minBrightnessPct), false) {
                            val nextMin = if (lamp.minBrightnessPct >= 50) 5 else lamp.minBrightnessPct + 5
                            saveLamps(lamps.toMutableList().apply { set(idx, lamp.copy(minBrightnessPct = nextMin).normalized()) })
                        }
                        SpatialChip(stringResource(R.string.spatial_max_fmt, lamp.maxBrightnessPct), false) {
                            val nextMax = if (lamp.maxBrightnessPct >= 100) lamp.minBrightnessPct else (lamp.maxBrightnessPct + 5).coerceAtMost(100)
                            saveLamps(lamps.toMutableList().apply { set(idx, lamp.copy(maxBrightnessPct = nextMax).normalized()) })
                        }
                        SpatialChip(stringResource(if (lamp.dynamicBrightness) R.string.spatial_dyn else R.string.spatial_fix), lamp.dynamicBrightness) {
                            saveLamps(lamps.toMutableList().apply { set(idx, lamp.copy(dynamicBrightness = !lamp.dynamicBrightness)) })
                        }
                        Surface(
                            onClick = { saveLamps(lamps.filterIndexed { i, _ -> i != idx }, profile = "custom") },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                            colors = ClickableSurfaceDefaults.colors(Color(0x44EF4444), Color.White, Color(0xFFEF4444), Color.White),
                        ) {
                            Icon(Icons.Default.Delete, stringResource(R.string.spatial_remove), modifier = Modifier.padding(8.dp).size(15.dp))
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SpatialPill(stringResource(R.string.spatial_add_lamp), onClick = { showAddPicker = !showAddPicker }, icon = Icons.Default.Add)
                SpatialChip(stringResource(R.string.spatial_reset_preset), false) {
                    val reset = RoomPresets.forProfile(tuning.ambilightRoomProfile)
                    saveLamps(reset, profile = tuning.ambilightRoomProfile)
                }
            }

            if (showAddPicker) {
                val unused = availableLights.filter { (id, _) -> lamps.none { it.entityId.equals(id, ignoreCase = true) } }.take(8)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    unused.forEach { (id, name) ->
                        SpatialChip(name.take(18), false) {
                            saveLamps(
                                lamps + SpatialLampSpec(id, name, LampZone.AMBIENT, LampDistance.MID, 15, 70, true),
                                profile = "custom",
                            )
                            showAddPicker = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpatialChip(label: String, highlighted: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (highlighted) Color(0xCC38BDF8) else Color(0x551E293B),
            contentColor = if (highlighted) M3ExpressiveTokens.SurfaceBase else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

@Composable
private fun SpatialPill(label: String, onClick: () -> Unit, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(Color(0x6638BDF8), Color.White, Color.White, M3ExpressiveTokens.SurfaceBase),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, null, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
