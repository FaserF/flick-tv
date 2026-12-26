// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.home.PixelPhoneWidgetsPage
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

private enum class SmartHomeTab { PINNED, LIGHTS, CLIMATE, SCENES, AMBILIGHT, WIDGETS }

private val haHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(4, 5, java.util.concurrent.TimeUnit.MINUTES))
        .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}
private val jsonMedia = "application/json".toMediaType()

/** Touch-native Smart Home & Smart Widgets Control Center bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneSmartHomeSheet(
    cfg: FaserfRuntimeConfig,
    entities: List<HaLiveEntity>,
    onToggleEntity: (HaLiveEntity) -> Unit,
    onOpenFullHa: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMedia: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(SmartHomeTab.PINNED) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val tuning = remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.tuning?.current
    }
    val visibleEntities = remember(entities, tuning) {
        app.flick.tv.home.HaEntityFilter.curate(
            items = entities,
            entityIdOf = { it.entityId },
            stateOf = { it.state },
            syncedCsv = "",
            pinnedCsv = tuning?.haPinnedEntities.orEmpty(),
            hiddenCsv = tuning?.haHiddenEntities.orEmpty(),
            showHidden = tuning?.haShowHidden == true,
            excludedPatternsCsv = tuning?.haExcludedPatterns.orEmpty(),
            isHaHiddenOf = { it.hiddenBy.equals("user", ignoreCase = true) },
        )
    }
    val filtered = remember(visibleEntities, activeTab) {
        when (activeTab) {
            SmartHomeTab.PINNED -> visibleEntities.filter {
                it.domain in setOf("light", "switch", "climate", "scene", "media_player")
            }.take(16)
            SmartHomeTab.LIGHTS -> visibleEntities.filter { it.domain == "light" }
            SmartHomeTab.CLIMATE -> visibleEntities.filter { it.domain == "climate" }
            SmartHomeTab.SCENES -> visibleEntities.filter { it.domain == "scene" || it.domain == "script" }
            SmartHomeTab.AMBILIGHT -> visibleEntities.filter {
                it.domain == "light" && (
                    it.entityId.contains("ambi", true) ||
                        it.entityId.contains("strip", true) ||
                        it.entityId.contains("wled", true) ||
                        it.name.contains("ambi", true)
                    )
            }.ifEmpty { visibleEntities.filter { it.domain == "light" }.take(6) }
            SmartHomeTab.WIDGETS -> emptyList()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = LauncherShapeTokens.SheetTop,
        containerColor = Color(0xEB0B111E),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 380.dp, max = 620.dp)
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.phone_smarthome_sheet_title),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onDismiss(); onOpenFullHa() }
                        .padding(horizontal = 8.dp),
                ) {
                    Text(
                        text = "Home Assistant →",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val tabs = listOf(
                    SmartHomeTab.PINNED to R.string.phone_smarthome_tab_pinned,
                    SmartHomeTab.LIGHTS to R.string.phone_smarthome_tab_lights,
                    SmartHomeTab.CLIMATE to R.string.phone_smarthome_tab_climate,
                    SmartHomeTab.SCENES to R.string.phone_smarthome_tab_scenes,
                    SmartHomeTab.AMBILIGHT to R.string.phone_smarthome_tab_ambilight,
                    SmartHomeTab.WIDGETS to R.string.phone_smarthome_tab_widgets,
                )
                tabs.forEach { (tab, labelRes) ->
                    val active = tab == activeTab
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { activeTab = tab },
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            color = if (active) MaterialTheme.colorScheme.onPrimary else M3ExpressiveTokens.OnSurfaceMuted,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) MaterialTheme.colorScheme.primary else Color(0x2E1E293B))
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            if (activeTab == SmartHomeTab.WIDGETS) {
                PixelPhoneWidgetsPage(
                    onOpenHa = { onDismiss(); onOpenFullHa() },
                    onOpenMedia = { onDismiss(); onOpenMedia() },
                    onOpenHermes = { onDismiss(); onOpenHermes() },
                    modifier = Modifier.weight(1f),
                )
            } else if (!cfg.haConfigured && filtered.isEmpty()) {
                val haAvail = de.faserf.common.FeatureAvailabilityResolver.forFeature(cfg, "tab_home")
                val isDe = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0)?.language.equals("de", ignoreCase = true)
                app.flick.tv.ui.components.FeatureAvailabilityNoticeBanner(
                    availability = haAvail,
                    isGerman = isDe,
                    isTv = false,
                    onConfigure = { onDismiss(); onOpenFullHa() },
                )
            } else if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (cfg.haConfigured) "No matching Home Assistant entities" else stringResource(R.string.phone_connect_cta),
                        color = if (cfg.haConfigured) M3ExpressiveTokens.OnSurfaceSubtle else MaterialTheme.colorScheme.primary,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable(enabled = !cfg.haConfigured) { onDismiss(); onOpenFullHa() }.padding(12.dp),
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(filtered, key = { "${activeTab.name}_${it.entityId}" }) { entity ->
                        SmartEntityControlRow(
                            entity = entity,
                            onToggle = { onToggleEntity(entity) },
                            onSetBrightness = { bri ->
                                scope.launch {
                                    callHaService(
                                        cfg,
                                        "light",
                                        "turn_on",
                                        JSONObject().put("entity_id", entity.entityId).put("brightness", bri.coerceIn(1, 255)),
                                    )
                                }
                            },
                            onSetTemperature = { temp ->
                                scope.launch {
                                    callHaService(
                                        cfg,
                                        "climate",
                                        "set_temperature",
                                        JSONObject().put("entity_id", entity.entityId).put("temperature", temp),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartEntityControlRow(
    entity: HaLiveEntity,
    onToggle: () -> Unit,
    onSetBrightness: (Int) -> Unit,
    onSetTemperature: (Float) -> Unit,
) {
    val isOn = entity.state.equals("on", ignoreCase = true) || entity.state.equals("playing", ignoreCase = true)
    val icon = when (entity.domain) {
        "light" -> Icons.Rounded.Lightbulb
        "climate" -> Icons.Rounded.Thermostat
        "scene", "script" -> Icons.Rounded.AutoAwesome
        else -> Icons.Rounded.PowerSettingsNew
    }
    var briSlider by remember(entity.entityId, entity.brightness) {
        mutableFloatStateOf(if (entity.brightness in 0..255) entity.brightness.toFloat() else 180f)
    }
    val initialTemp = entity.currentTemp.replace(',', '.').toFloatOrNull() ?: 21f
    var targetTemp by remember(entity.entityId, entity.currentTemp) { mutableFloatStateOf(initialTemp) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isOn) Color(0x3338BDF8) else Color(0x801E293B),
        border = BorderStroke(1.dp, if (isOn) Color(0x6638BDF8) else Color(0x22FFFFFF)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(if (isOn) Color(0x4438BDF8) else Color(0x26FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = if (isOn) FaserfDarkColors.Info else M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(19.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(entity.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(entity.detail.ifBlank { entity.state.uppercase() }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.5.sp, maxLines = 1)
                }
                if (entity.domain == "scene" || entity.domain == "script") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onToggle),
                    ) {
                        Text(
                            text = "Run",
                            color = Color(0xFF082F49),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(FaserfDarkColors.Info)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Switch(checked = isOn, onCheckedChange = { onToggle() })
                }
            }

            if (entity.domain == "light" && isOn) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Palette, null, tint = FaserfDarkColors.Warn, modifier = Modifier.size(16.dp))
                    Slider(
                        value = briSlider,
                        onValueChange = { briSlider = it },
                        onValueChangeFinished = { onSetBrightness(briSlider.toInt()) },
                        valueRange = 1f..255f,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(briSlider * 100f / 255f).toInt()}%", color = FaserfDarkColors.Text, fontSize = 11.sp)
                }
            }

            if (entity.domain == "climate") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.phone_climate_target), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { targetTemp = (targetTemp - 0.5f).coerceAtLeast(10f); onSetTemperature(targetTemp) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease temp", tint = Color.White)
                    }
                    Text("%.1f°C".format(targetTemp), color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { targetTemp = (targetTemp + 0.5f).coerceAtMost(30f); onSetTemperature(targetTemp) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase temp", tint = Color.White)
                    }
                }
            }
        }
    }
}

private suspend fun callHaService(
    cfg: FaserfRuntimeConfig,
    domain: String,
    service: String,
    body: JSONObject,
): Boolean = withContext(Dispatchers.IO) {
    val base = cfg.haUrl.trimEnd('/')
    val tok = cfg.haToken.trim()
    if (base.isBlank() || tok.isBlank()) return@withContext false
    runCatching {
        val req = Request.Builder()
            .url("$base/api/services/$domain/$service")
            .header("Authorization", "Bearer $tok")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        haHttpClient.newCall(req).execute().use { it.isSuccessful }
    }.onFailure {
        FaserfLogger.w("PhoneSmartHomeSheet", "HA call $domain.$service failed", it)
    }.getOrDefault(false)
}
