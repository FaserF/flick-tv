package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.ambilight.HaLightClient
import app.flick.tv.homeassistant.HaControl
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfig
import de.faserf.common.TuningConfigStore
import de.faserf.designsystem.glass.SkeletonEntityGrid
import de.faserf.designsystem.glass.SkeletonSyncBadge
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import kotlinx.coroutines.launch

private enum class HaFilter(val label: String) {
    Pinned("Pinned"),
    Active("Active"),
    Wohnzimmer("Wohnzimmer"),
    Lights("Lights"),
    Switches("Switches"),
    Scenes("Scenes"),
    All("All"),
    Hidden("Hidden"),
}

/**
 * TV-optimized Home Assistant control center backed by shared [HaLiveStateRepository]:
 * - Instant 0 ms cached/WebSocket entity display (zero full `/api/states` reloads on tab click)
 * - Optimistic D-Pad toggles with rollback on failure
 * - Shared-clock [SkeletonEntityGrid] on cold empty state + [SkeletonSyncBadge] during refresh
 */
@Composable
fun HomeAssistantTabScreen(
    configStore: EcosystemConfigStore,
    controls: List<HaControl>,
    onToggleControl: (HaControl) -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    ambilightEnabled: Boolean = false,
    onToggleAmbilight: () -> Unit = {},
    tuningStore: TuningConfigStore? = null,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onBackHome: () -> Unit,
    topContentInset: androidx.compose.ui.unit.Dp = 0.dp,
    haLiveRepo: HaLiveStateRepository? = null,
) {
    val cfg = configStore.current
    val tuning = tuningStore?.state?.collectAsState()?.value ?: TuningConfig()
    val pinnedSet = remember(tuning.haPinnedEntities) { HaEntityFilter.parseCsv(tuning.haPinnedEntities) }
    val hiddenSet = remember(tuning.haHiddenEntities) { HaEntityFilter.parseCsv(tuning.haHiddenEntities) }
    val scope = rememberCoroutineScope()
    val entryFocus = remember { FocusRequester() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = haLiveRepo ?: remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.haLiveRepo
            ?: HaLiveStateRepository()
    }
    val snap by repo.state.collectAsStateWithLifecycle()
    val liveEntities = snap.entities
    val loading = snap.isSyncing
    val lightClient = remember(configStore) { HaLightClient(configStore) }
    val lightVisualCache = remember(lightClient) { HaLightVisualCache(lightClient) }
    val lightVisuals by lightVisualCache.visuals.collectAsStateWithLifecycle()
    androidx.compose.runtime.DisposableEffect(lightClient) {
        onDispose { lightClient.close() }
    }
    var filter by remember { mutableStateOf(HaFilter.Pinned) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var optionsTarget by remember { mutableStateOf<HaLiveEntity?>(null) }

    LaunchedEffect(cfg.haUrl, cfg.haToken) {
        repo.configure(cfg.haUrl, cfg.haToken)
        repo.setForeground(true)
    }
    LaunchedEffect(refreshKey) {
        if (refreshKey > 0) repo.refreshNow()
    }
    LaunchedEffect(liveEntities.isNotEmpty()) {
        if (liveEntities.isNotEmpty() && filter == HaFilter.Pinned && liveEntities.none { it.entityId.lowercase() in pinnedSet }) {
            filter = HaFilter.Active
        }
    }
    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    val visibleFilters = remember(tuning.haShowHidden) {
        if (tuning.haShowHidden) HaFilter.entries else HaFilter.entries.filterNot { it == HaFilter.Hidden }
    }

    val filtered = remember(liveEntities, filter, tuning.haSyncedEntities, tuning.haPinnedEntities, tuning.haHiddenEntities, tuning.haShowHidden) {
        val domainFiltered = when (filter) {
            HaFilter.Pinned -> liveEntities.filter { it.entityId.lowercase() in pinnedSet || tuning.haSyncedEntities.isNotBlank() }
            HaFilter.Active -> liveEntities.filter { it.state == "on" || it.state == "playing" || it.state == "open" }
            HaFilter.Wohnzimmer -> liveEntities.filter {
                it.entityId.contains("wohnzimmer", true) || it.name.contains("wohnzimmer", true) || it.name.contains("living", true)
            }
            HaFilter.Lights -> liveEntities.filter { it.domain == "light" }
            HaFilter.Switches -> liveEntities.filter { it.domain == "switch" || it.domain == "cover" }
            HaFilter.Scenes -> liveEntities.filter { it.domain == "scene" || it.domain == "script" }
            HaFilter.All, HaFilter.Hidden -> liveEntities
        }
        HaEntityFilter.curate(
            items = domainFiltered,
            entityIdOf = { it.entityId },
            stateOf = { it.state },
            syncedCsv = tuning.haSyncedEntities,
            pinnedCsv = tuning.haPinnedEntities,
            hiddenCsv = tuning.haHiddenEntities,
            showHidden = tuning.haShowHidden,
            ignoreSyncedAllowlist = filter == HaFilter.All || filter == HaFilter.Hidden,
            onlyHidden = filter == HaFilter.Hidden,
        ).take(60)
    }
    val visibleLightIds = remember(filtered) {
        filtered.filter { it.domain == "light" }.map { it.entityId }
    }
    val lightStateFingerprint = remember(filtered) {
        filtered.filter { it.domain == "light" }.joinToString("|") { "${it.entityId}:${it.state}:${it.detail}" }
    }
    LaunchedEffect(visibleLightIds, lightStateFingerprint, refreshKey, cfg.haUrl) {
        if (cfg.haConfigured && visibleLightIds.isNotEmpty()) {
            lightVisualCache.refreshLights(visibleLightIds)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = topContentInset + 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Home Assistant", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    if (liveEntities.isNotEmpty()) "${liveEntities.count { it.state == "on" }} active · ${liveEntities.size} live entities"
                    else if (loading) "Syncing live entities…"
                    else "Control rooms, lights & scenes directly from your TV.",
                    color = Color(0xCCCBD5E1),
                    fontSize = 13.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonSyncBadge(syncing = loading && liveEntities.isNotEmpty(), label = if (snap.isConnected) "Live" else "Syncing")
                HaActionPill(
                    Icons.Default.Lightbulb,
                    if (ambilightEnabled) "Ambilight ON" else "Ambilight OFF",
                    onClick = onToggleAmbilight,
                )
                HaActionPill(Icons.Default.Refresh, "Refresh") { refreshKey++ }
                HaActionPill(Icons.Default.QrCode2, "QR Sign-In", onClick = onOpenQrLogin)
                Surface(
                    onClick = onOpenDashboard,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xDD38BDF8), contentColor = Color(0xFF020617), focusedContainerColor = Color.White, focusedContentColor = Color(0xFF020617)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Dashboard, null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.ui_kiosk_dashboard), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Room / Domain filter bar
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            visibleFilters.forEachIndexed { idx, f ->
                val active = f == filter
                Surface(
                    onClick = { filter = f },
                    modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) Color(0xCC38BDF8) else Color(0x440F172A),
                        contentColor = if (active) Color(0xFF020617) else Color(0xFFE2E8F0),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                    border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp))),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                ) {
                    Text(f.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            HaStatusDot("HA", cfg.haConfigured)
            HaStatusDot("MQTT", cfg.mqttConfigured)
            HaStatusDot("Media Hub", cfg.mediaHubConfigured)
        }

        if (filtered.isNotEmpty()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { it.entityId }) { entity ->
                    val isOn = entity.state == "on" || entity.state == "playing" || entity.state == "open"
                    val lightVisual = if (entity.domain == "light") lightVisuals[entity.entityId] else null
                    val lampColor = if (entity.domain == "light" && isOn) {
                        lightVisual?.composeColor ?: Color(0xFFFFCE96)
                    } else {
                        Color(0xFF38BDF8)
                    }
                    val icon = when (entity.domain) {
                        "light" -> Icons.Default.Lightbulb
                        "cover" -> Icons.Default.Blinds
                        "climate" -> Icons.Default.Thermostat
                        "scene", "script" -> Icons.Default.PlayArrow
                        else -> Icons.Default.PowerSettingsNew
                    }
                    Surface(
                        onClick = {
                            scope.launch {
                                val ok = repo.toggle(entity.entityId)
                                if (ok && entity.domain == "light") {
                                    lightVisualCache.applyOptimistic(entity.entityId, isOn = !isOn)
                                    lightVisualCache.refreshLights(listOf(entity.entityId))
                                } else if (ok && (entity.domain == "scene" || entity.domain == "script")) {
                                    refreshKey++
                                }
                            }
                        },
                        onLongClick = { optionsTarget = entity },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isOn) lampColor.copy(alpha = 0.28f) else Color(0x5C0F172A),
                            focusedContainerColor = if (isOn) lampColor.copy(alpha = 0.42f) else Color(0x991E293B),
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(BorderStroke(1.dp, if (isOn) lampColor.copy(alpha = 0.72f) else Color(0x28FFFFFF)), shape = RoundedCornerShape(18.dp)),
                            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(18.dp)),
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                        modifier = Modifier.height(114.dp),
                    ) {
                        val isPinned = entity.entityId.lowercase() in pinnedSet
                        val tileDetail = if (entity.domain == "light" && lightVisual != null && isOn) {
                            lightVisual.detailLabel
                        } else {
                            entity.detail
                        }
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(icon, null, tint = if (isOn) lampColor else Color(0xFF94A3B8), modifier = Modifier.size(22.dp))
                                    if (entity.domain == "light" && isOn) {
                                        Box(
                                            Modifier.size(9.dp).clip(CircleShape)
                                                .background(lampColor)
                                                .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape),
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    if (isPinned) {
                                        Icon(Icons.Default.PushPin, "Pinned", tint = Color(0xFF38BDF8), modifier = Modifier.size(13.dp))
                                    }
                                    Text(tileDetail, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (isOn) Color.White else Color(0xFF94A3B8))
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(entity.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entity.domain.replaceFirstChar { it.uppercase() }, color = Color(0xFF94A3B8), fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        } else if (controls.isNotEmpty()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(controls, key = { it.id }) { ctrl ->
                    val isOn = ctrl.state == "on"
                    Surface(
                        onClick = { onToggleControl(ctrl) },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = if (isOn) Color(0x4438BDF8) else Color(0x520F172A)),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(18.dp))),
                        modifier = Modifier.height(114.dp),
                    ) {
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Icon(if (ctrl.kind == "light") Icons.Default.Lightbulb else Icons.Default.PowerSettingsNew, null, tint = if (isOn) Color(0xFF38BDF8) else Color(0xFF94A3B8))
                            Text(ctrl.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else if (loading && liveEntities.isEmpty()) {
            SkeletonEntityGrid(columns = 4, count = 8, tileHeight = 114.dp, modifier = Modifier.weight(1f))
        } else {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x520F172A)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp)).padding(28.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "No matching Home Assistant entities in '${filter.label}'",
                        color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    )
                    Text(stringResource(R.string.ui_tile_long_press_hint), color = Color(0xFFCBD5E1), fontSize = 13.sp)
                }
            }
        }
    }

    // Long-press options modal: full Light Control Dialog for light.*, compact modal otherwise.
    optionsTarget?.let { target ->
        val isPinned = target.entityId.lowercase() in pinnedSet
        val isHidden = target.entityId.lowercase() in hiddenSet
        if (target.domain == "light") {
            HaLightControlDialog(
                target = target,
                visual = lightVisuals[target.entityId],
                isPinned = isPinned,
                isHidden = isHidden,
                canPinOrHide = tuningStore != null,
                onToggle = {
                    scope.launch {
                        val currentlyOn = lightVisuals[target.entityId]?.isOn ?: (target.state == "on")
                        if (repo.toggle(target.entityId)) {
                            lightVisualCache.applyOptimistic(target.entityId, isOn = !currentlyOn)
                            lightVisualCache.refreshLights(listOf(target.entityId))
                        }
                    }
                },
                onSetBrightness = { pct ->
                    scope.launch {
                        if (lightClient.setLightState(target.entityId, brightnessPct = pct, transitionSeconds = 1.5)) {
                            lightVisualCache.applyOptimistic(target.entityId, isOn = true, brightnessPct = pct)
                            val alSwitch = HaLightVisual.adaptiveLightingSwitchFor(target.entityId)
                            lightClient.setAdaptiveLightingManualControl(alSwitch, listOf(target.entityId), true)
                        }
                    }
                },
                onSetPreset = { rgb, kelvin ->
                    scope.launch {
                        if (target.entityId == "light.fernseher_leds") lightClient.setSwitch("switch.fernseher_leds_dreamview", false)
                        if (lightClient.setLightState(target.entityId, rgb = rgb, colorTempKelvin = kelvin, transitionSeconds = 2.0)) {
                            lightVisualCache.applyOptimistic(target.entityId, isOn = true, rgb = rgb, colorTempKelvin = kelvin)
                            val alSwitch = HaLightVisual.adaptiveLightingSwitchFor(target.entityId)
                            lightClient.setAdaptiveLightingManualControl(alSwitch, listOf(target.entityId), true)
                        }
                    }
                },
                onApplyScene = { mode ->
                    scope.launch {
                        if (mode == "off") {
                            listOf("light.stehlampe", "light.led_stehlampe", "light.fernseher_leds").forEach { id ->
                                lightClient.turnOffLight(id, transitionSeconds = 2.0)
                                lightVisualCache.applyOptimistic(id, isOn = false)
                            }
                        } else {
                            lightClient.callLightingContext(room = "wohnzimmer", mode = mode, transitionSeconds = 3, forceOverride = true)
                            lightVisualCache.refreshLights(listOf("light.stehlampe", "light.led_stehlampe", "light.fernseher_leds"))
                        }
                        refreshKey++
                    }
                    optionsTarget = null
                },
                onTogglePin = {
                    tuningStore?.update { cur -> cur.copy(haPinnedEntities = HaEntityFilter.toggleCsvEntry(cur.haPinnedEntities, target.entityId)) }
                    optionsTarget = null
                },
                onToggleHide = {
                    tuningStore?.update { cur -> cur.copy(haHiddenEntities = HaEntityFilter.toggleCsvEntry(cur.haHiddenEntities, target.entityId)) }
                    optionsTarget = null
                },
                onClose = { optionsTarget = null },
            )
        } else {
            Box(Modifier.fillMaxSize().background(Color(0xB8020617)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.fillMaxWidth(0.46f).clip(RoundedCornerShape(22.dp)).background(Color(0xEE0F172A))
                        .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(22.dp)).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(target.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${target.entityId} · ${target.state.uppercase()}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    HaActionPill(Icons.Default.PowerSettingsNew, if (target.domain == "scene" || target.domain == "script") "Activate" else "Toggle") {
                        scope.launch { repo.toggle(target.entityId); if (target.domain == "scene" || target.domain == "script") refreshKey++ }
                        optionsTarget = null
                    }
                    if (tuningStore != null) {
                        HaActionPill(Icons.Default.PushPin, if (isPinned) "Unpin from top" else "Pin to top") {
                            tuningStore.update { cur -> cur.copy(haPinnedEntities = HaEntityFilter.toggleCsvEntry(cur.haPinnedEntities, target.entityId)) }
                            optionsTarget = null
                        }
                        HaActionPill(Icons.Default.VisibilityOff, if (isHidden) "Show on TV" else "Hide from TV") {
                            tuningStore.update { cur -> cur.copy(haHiddenEntities = HaEntityFilter.toggleCsvEntry(cur.haHiddenEntities, target.entityId)) }
                            optionsTarget = null
                        }
                    }
                    HaActionPill(Icons.Default.Refresh, "Close") { optionsTarget = null }
                }
            }
        }
    }
}

@Composable
private fun HaActionPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x440F172A), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color(0xFF020617)),
        border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 13.sp)
        }
    }
}

@Composable
private fun HaStatusDot(label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).background(if (ok) Color(0xFF22C55E) else Color(0xFFF59E0B), CircleShape))
        Text(label, color = Color(0xFFCBD5E1), fontSize = 11.sp)
    }
}
