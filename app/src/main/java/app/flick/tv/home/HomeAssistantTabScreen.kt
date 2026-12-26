package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.*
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * TV- & touch-friendly Home Assistant control center backed by shared [HaLiveStateRepository]:
 * - Zero HTTP storms: light visuals hydrate directly from live WebSocket/cached entities
 * - Dynamic room/group filter chips inferred from entity friendly names
 * - D-Pad Left/Right & touch brightness quick adjustment on light tiles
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
    topContentInset: Dp = 0.dp,
    haLiveRepo: HaLiveStateRepository? = null,
) {
    val cfg = configStore.current
    val tuning = tuningStore?.state?.collectAsState()?.value ?: TuningConfig()
    val pinnedSet = remember(tuning.haPinnedEntities) { HaEntityFilter.parseCsv(tuning.haPinnedEntities) }
    val hiddenSet = remember(tuning.haHiddenEntities) { HaEntityFilter.parseCsv(tuning.haHiddenEntities) }
    val scope = rememberCoroutineScope()
    val entryFocus = remember { FocusRequester() }
    val context = LocalContext.current
    val repo = haLiveRepo ?: remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.haLiveRepo ?: HaLiveStateRepository()
    }
    val snap by repo.state.collectAsStateWithLifecycle()
    val liveEntities = snap.entities
    val loading = snap.isSyncing
    val lightClient = remember(configStore) { HaLightClient(configStore) }
    val lightVisualCache = remember(lightClient) { HaLightVisualCache(lightClient) }
    val lightVisuals by lightVisualCache.visuals.collectAsStateWithLifecycle()
    DisposableEffect(lightClient) { onDispose { lightClient.close() } }

    var filter by remember { mutableStateOf<HaTabFilter>(HaTabFilter.Pinned) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var optionsTarget by remember { mutableStateOf<HaLiveEntity?>(null) }

    val configuredLamps = remember(tuning.ambilightRoomProfile, tuning.ambilightLampsJson) {
        de.faserf.ambilight.RoomPresets.resolveLamps(tuning.ambilightRoomProfile, tuning.ambilightLampsJson)
    }
    var showSpatialConfig by remember { mutableStateOf(false) }
    var showExclusionConfig by remember { mutableStateOf(false) }
    var showPcOmniDesk by remember { mutableStateOf(false) }
    var showGoogleHomeSource by remember { mutableStateOf(false) }
    val pcPeers = remember { mutableStateOf<List<ConnectedPcEndpoint>>(emptyList()) }
    val ecosystemHost = remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
    }

    LaunchedEffect(cfg.haUrl, cfg.haToken) { repo.configure(cfg.haUrl, cfg.haToken); repo.setForeground(true) }
    LaunchedEffect(refreshKey) { if (refreshKey > 0) repo.refreshNow() }
    LaunchedEffect(liveEntities) {
        lightVisualCache.syncFromEntities(liveEntities)
        val visibleOnLights = liveEntities.filter { it.domain == "light" && it.state == "on" }.map { it.entityId }
        if (visibleOnLights.isNotEmpty() && cfg.haConfigured) {
            lightVisualCache.hydrateVisibleColors(visibleOnLights)
        }
    }
    LaunchedEffect(liveEntities.isNotEmpty()) {
        if (liveEntities.isNotEmpty() && filter == HaTabFilter.Pinned && liveEntities.none { it.entityId.lowercase() in pinnedSet }) {
            filter = HaTabFilter.Active
        }
    }
    LaunchedEffect(onBindFocusAction) { onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } } }
    LaunchedEffect(optionsTarget?.entityId) {
        val target = optionsTarget ?: return@LaunchedEffect
        if (target.domain == "light" && cfg.haConfigured) lightVisualCache.refreshSingle(target.entityId)
    }

    val adaptiveSwitches = remember(liveEntities) {
        liveEntities.filter { it.domain == "switch" && it.entityId.startsWith("switch.adaptive_lighting_", true) }.map { it.entityId }
    }
    val roomFilters = remember(liveEntities) { deriveHaRoomGroupFilters(liveEntities) }
    val visibleFilters = remember(roomFilters, tuning.haShowHidden) {
        buildList {
            add(HaTabFilter.Pinned); add(HaTabFilter.Active); addAll(roomFilters)
            add(HaTabFilter.Lights); add(HaTabFilter.Switches); add(HaTabFilter.Scenes); add(HaTabFilter.All)
            if (tuning.haShowHidden) add(HaTabFilter.Hidden)
        }
    }
    val filtered = remember(liveEntities, filter, tuning.haSyncedEntities, tuning.haPinnedEntities, tuning.haHiddenEntities, tuning.haExcludedPatterns, tuning.haShowHidden) {
        val domainFiltered = when (val f = filter) {
            HaTabFilter.Pinned -> liveEntities.filter { it.entityId.lowercase() in pinnedSet || tuning.haSyncedEntities.isNotBlank() }
            HaTabFilter.Active -> liveEntities.filter { it.state == "on" || it.state == "playing" || it.state == "open" }
            is HaTabFilter.RoomGroup -> liveEntities.filter { it.name.contains(f.token, true) || it.entityId.contains(f.token, true) }
            HaTabFilter.Lights -> liveEntities.filter { it.domain == "light" }
            HaTabFilter.Switches -> liveEntities.filter { it.domain == "switch" || it.domain == "cover" }
            HaTabFilter.Scenes -> liveEntities.filter { it.domain == "scene" || it.domain == "script" }
            HaTabFilter.All, HaTabFilter.Hidden -> liveEntities
        }
        HaEntityFilter.curate(
            items = domainFiltered,
            entityIdOf = { it.entityId },
            stateOf = { it.state },
            syncedCsv = tuning.haSyncedEntities,
            pinnedCsv = tuning.haPinnedEntities,
            hiddenCsv = tuning.haHiddenEntities,
            showHidden = tuning.haShowHidden,
            ignoreSyncedAllowlist = filter == HaTabFilter.All || filter == HaTabFilter.Hidden,
            onlyHidden = filter == HaTabFilter.Hidden,
            excludedPatternsCsv = tuning.haExcludedPatterns,
            isHaHiddenOf = { it.hiddenBy.equals("user", ignoreCase = true) },
        ).take(60)
    }

    fun adjustLightBrightness(entity: HaLiveEntity, deltaPct: Int) {
        val spec = configuredLamps.firstOrNull { it.entityId.equals(entity.entityId, ignoreCase = true) }
        val minBri = spec?.minBrightnessPct ?: 10
        val maxBri = spec?.maxBrightnessPct ?: 100
        val current = lightVisuals[entity.entityId]?.brightnessPct ?: if (entity.state == "on") 50 else minBri
        val nextPct = (current + deltaPct).coerceIn(minBri, maxBri)
        lightVisualCache.applyOptimistic(entity.entityId, isOn = true, brightnessPct = nextPct)
        scope.launch {
            if (lightClient.setLightState(entity.entityId, brightnessPct = nextPct, transitionSeconds = 0.4)) {
                HaLightVisual.adaptiveLightingSwitchFor(entity.entityId, adaptiveSwitches)?.let { sw ->
                    lightClient.setAdaptiveLightingManualControl(sw, listOf(entity.entityId), true)
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(start = 44.dp, end = 44.dp, top = topContentInset + 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (showGoogleHomeSource && cfg.googleHomeEnabled) "Google Home & Gemini" else "Home Assistant",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    when {
                        showGoogleHomeSource && cfg.googleHomeEnabled -> "Rooms, Matter commissioning, and Gemini for Home."
                        liveEntities.isNotEmpty() -> "${liveEntities.count { it.state == "on" }} active · ${liveEntities.size} live entities"
                        loading -> "Syncing live entities…"
                        else -> "Control rooms, lights & scenes directly from your TV."
                    },
                    color = M3Theme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (cfg.googleHomeEnabled && ecosystemHost != null) {
                    HaActionPill(
                        Icons.Default.Home,
                        if (showGoogleHomeSource) "Home Assistant" else "Google Home",
                    ) { showGoogleHomeSource = !showGoogleHomeSource }
                }
                SkeletonSyncBadge(syncing = loading && liveEntities.isNotEmpty(), label = if (snap.isConnected) "Live" else "Syncing")
                HaActionPill(Icons.Default.Lightbulb, if (ambilightEnabled) "Ambilight ON" else "Ambilight OFF", onClick = onToggleAmbilight)
                if (tuningStore != null) {
                    HaActionPill(Icons.Default.Tune, "Lampen") { showSpatialConfig = true }
                    HaActionPill(Icons.Default.VisibilityOff, "Exclusions") { showExclusionConfig = true }
                }
                HaActionPill(Icons.Default.Computer, "PC & OmniDesk") { showPcOmniDesk = true }
                HaActionPill(Icons.Default.Refresh, "Refresh") { refreshKey++ }
                HaActionPill(Icons.Default.QrCode2, "QR Sign-In", onClick = onOpenQrLogin)
                Surface(
                    onClick = onOpenDashboard,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(M3Theme.colorScheme.primary.copy(alpha = 0.87f), M3Theme.colorScheme.onPrimary, M3Theme.colorScheme.inverseSurface, M3Theme.colorScheme.inverseOnSurface),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Dashboard, null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.ui_kiosk_dashboard), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (!cfg.haConfigured) {
            app.flick.tv.ui.components.FeatureAvailabilityNoticeBanner(
                availability = de.faserf.common.FeatureAvailabilityResolver.forFeature(cfg, "tab_home"),
                isGerman = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0)?.language.equals("de", ignoreCase = true),
                isTv = true,
                onConfigure = { onOpenSettings() },
                onHideUnavailable = {
                    configStore.update { it.copy(hideUnavailableFeatures = true) }
                    configStore.markLocalOverride("hide_unavailable_features")
                },
            )
        }
        if (showGoogleHomeSource && cfg.googleHomeEnabled && ecosystemHost != null) {
            val locale = cfg.appLanguage.takeIf { it != "system" } ?: "en"
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                de.faserf.googlehome.GoogleHomeScreen(
                    driver = ecosystemHost.pluginRuntime.googleHomeRelayDriver,
                    controller = ecosystemHost.pluginRuntime.geminiForHomeController,
                    isTv = true,
                    locale = locale,
                )
            }
        } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(visibleFilters, key = { _, f -> f.key }) { idx, f ->
                    val active = f.key == filter.key
                    Surface(
                        onClick = { filter = f },
                        modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (active) M3Theme.colorScheme.primary.copy(alpha = 0.80f) else M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.27f),
                            contentColor = if (active) M3Theme.colorScheme.onPrimary else M3Theme.colorScheme.onSurface,
                            focusedContainerColor = M3Theme.colorScheme.inverseSurface, focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
                        ),
                        border = ClickableSurfaceDefaults.border(Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(999.dp))),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                    ) {
                        Text(f.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                    }
                }
            }
            HaStatusDot("HA", cfg.haConfigured); HaStatusDot("MQTT", cfg.mqttConfigured); HaStatusDot("Media Hub", cfg.mediaHubConfigured)
        }

        when {
            filtered.isNotEmpty() -> LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { it.entityId }) { entity ->
                    HaEntityTile(
                        entity = entity,
                        lightVisual = if (entity.domain == "light") lightVisuals[entity.entityId] else null,
                        isPinned = entity.entityId.lowercase() in pinnedSet,
                        onToggle = {
                            val isOn = entity.state == "on" || entity.state == "playing" || entity.state == "open"
                            scope.launch {
                                val ok = repo.toggle(entity.entityId)
                                if (ok && entity.domain == "light") lightVisualCache.applyOptimistic(entity.entityId, isOn = !isOn)
                                else if (ok && (entity.domain == "scene" || entity.domain == "script")) refreshKey++
                            }
                        },
                        onAdjustBrightness = { delta -> adjustLightBrightness(entity, delta) },
                        onLongClick = { optionsTarget = entity },
                    )
                }
            }
            controls.isNotEmpty() -> LazyVerticalGrid(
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
                        colors = ClickableSurfaceDefaults.colors(containerColor = if (isOn) M3Theme.colorScheme.primary.copy(alpha = 0.27f) else M3ExpressiveTokens.GlassFill),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(18.dp))),
                        modifier = Modifier.height(114.dp),
                    ) {
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Icon(if (ctrl.kind == "light") Icons.Default.Lightbulb else Icons.Default.PowerSettingsNew, null, tint = if (isOn) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceSubtle)
                            Text(ctrl.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            loading && liveEntities.isEmpty() -> SkeletonEntityGrid(columns = 4, count = 8, tileHeight = 114.dp, modifier = Modifier.weight(1f))
            else -> Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M3ExpressiveTokens.GlassFill).border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(18.dp)).padding(28.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No matching Home Assistant entities in '${filter.label}'", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.ui_tile_long_press_hint), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.sp)
                }
            }
        }
        }
    }

    optionsTarget?.let { target ->
        val isPinned = target.entityId.lowercase() in pinnedSet
        val isHidden = target.entityId.lowercase() in hiddenSet
        if (target.domain == "light") {
            val groupToken = target.name.trim().split(Regex("""[\s_\-]+""")).firstOrNull()?.lowercase().orEmpty()
            val relatedLights = liveEntities.filter {
                it.domain == "light" && (it.entityId == target.entityId || (groupToken.length >= 3 && groupToken !in IGNORED_HA_GROUP_TOKENS && it.name.contains(groupToken, true)))
            }.map { it.entityId }.ifEmpty { listOf(target.entityId) }
            val targetSpec = configuredLamps.firstOrNull { it.entityId.equals(target.entityId, ignoreCase = true) }
            HaLightControlDialog(
                target = target,
                visual = lightVisuals[target.entityId],
                isPinned = isPinned,
                isHidden = isHidden,
                canPinOrHide = tuningStore != null,
                minBrightnessPct = targetSpec?.minBrightnessPct ?: 10,
                maxBrightnessPct = targetSpec?.maxBrightnessPct ?: 100,
                onToggle = {
                    scope.launch {
                        val currentlyOn = lightVisuals[target.entityId]?.isOn ?: (target.state == "on")
                        if (repo.toggle(target.entityId)) lightVisualCache.applyOptimistic(target.entityId, isOn = !currentlyOn)
                    }
                },
                onSetBrightness = { pct ->
                    val clamped = pct.coerceIn(targetSpec?.minBrightnessPct ?: 10, targetSpec?.maxBrightnessPct ?: 100)
                    scope.launch {
                        if (lightClient.setLightState(target.entityId, brightnessPct = clamped, transitionSeconds = 1.0)) {
                            lightVisualCache.applyOptimistic(target.entityId, isOn = true, brightnessPct = clamped)
                            HaLightVisual.adaptiveLightingSwitchFor(target.entityId, adaptiveSwitches)?.let { sw ->
                                lightClient.setAdaptiveLightingManualControl(sw, listOf(target.entityId), true)
                            }
                        }
                    }
                },
                onSetPreset = { rgb, kelvin ->
                    scope.launch {
                        if (lightClient.setLightState(target.entityId, rgb = rgb, colorTempKelvin = kelvin, transitionSeconds = 1.5)) {
                            lightVisualCache.applyOptimistic(target.entityId, isOn = true, rgb = rgb, colorTempKelvin = kelvin)
                            HaLightVisual.adaptiveLightingSwitchFor(target.entityId, adaptiveSwitches)?.let { sw ->
                                lightClient.setAdaptiveLightingManualControl(sw, listOf(target.entityId), true)
                            }
                        }
                    }
                },
                onApplyScene = { mode ->
                    scope.launch {
                        val room = tuning.ambilightRoomProfile.takeIf {
                            it == "bedroom" || it == "living_room" || it == "schlafzimmer" || it == "wohnzimmer"
                        } ?: "living_room"
                        val usedScript = mode != "off" && lightClient.callLightingContext(room, mode, transitionSeconds = 2, forceOverride = true)
                        if (!usedScript) {
                            relatedLights.forEach { id ->
                                val spec = configuredLamps.firstOrNull { it.entityId.equals(id, ignoreCase = true) }
                                val minB = spec?.minBrightnessPct ?: 10
                                val maxB = spec?.maxBrightnessPct ?: 100
                                when (mode) {
                                    "off" -> { lightClient.turnOffLight(id, 1.5); lightVisualCache.applyOptimistic(id, isOn = false) }
                                    "cinema" -> {
                                        val b = 22.coerceIn(minB, maxB)
                                        lightClient.setLightState(id, brightnessPct = b, colorTempKelvin = 2200, transitionSeconds = 1.5)
                                        lightVisualCache.applyOptimistic(id, true, b, colorTempKelvin = 2200)
                                    }
                                    "tv_idle" -> {
                                        val b = 45.coerceIn(minB, maxB)
                                        lightClient.setLightState(id, brightnessPct = b, colorTempKelvin = 2700, transitionSeconds = 1.5)
                                        lightVisualCache.applyOptimistic(id, true, b, colorTempKelvin = 2700)
                                    }
                                    else -> {
                                        val b = 80.coerceIn(minB, maxB)
                                        lightClient.setLightState(id, brightnessPct = b, colorTempKelvin = 3500, transitionSeconds = 1.5)
                                        lightVisualCache.applyOptimistic(id, true, b, colorTempKelvin = 3500)
                                    }
                                }
                            }
                        }
                        refreshKey++
                    }
                    optionsTarget = null
                },
                onTogglePin = { tuningStore?.update { it.copy(haPinnedEntities = HaEntityFilter.toggleCsvEntry(it.haPinnedEntities, target.entityId)) }; optionsTarget = null },
                onToggleHide = { tuningStore?.update { it.copy(haHiddenEntities = HaEntityFilter.toggleCsvEntry(it.haHiddenEntities, target.entityId)) }; optionsTarget = null },
                onClose = { optionsTarget = null },
            )
        } else {
            Box(Modifier.fillMaxSize().background(M3Theme.colorScheme.scrim.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.fillMaxWidth(0.46f).clip(RoundedCornerShape(22.dp)).background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.93f))
                        .border(1.dp, M3Theme.colorScheme.primary.copy(alpha = 0.27f), RoundedCornerShape(22.dp)).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(target.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${target.entityId} · ${target.state.uppercase()}", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
                    HaActionPill(Icons.Default.PowerSettingsNew, if (target.domain == "scene" || target.domain == "script") "Activate" else "Toggle") {
                        scope.launch { repo.toggle(target.entityId); if (target.domain == "scene" || target.domain == "script") refreshKey++ }
                        optionsTarget = null
                    }
                    if (tuningStore != null) {
                        HaActionPill(Icons.Default.PushPin, if (isPinned) "Unpin from top" else "Pin to top") {
                            tuningStore.update { it.copy(haPinnedEntities = HaEntityFilter.toggleCsvEntry(it.haPinnedEntities, target.entityId)) }; optionsTarget = null
                        }
                        HaActionPill(Icons.Default.VisibilityOff, if (isHidden) "Show on TV" else "Hide from TV") {
                            tuningStore.update { it.copy(haHiddenEntities = HaEntityFilter.toggleCsvEntry(it.haHiddenEntities, target.entityId)) }; optionsTarget = null
                        }
                    }
                    HaActionPill(Icons.Default.Close, "Close") { optionsTarget = null }
                }
            }
        }
    }

    if (showSpatialConfig && tuningStore != null) {
        app.flick.tv.settings.SpatialLampSettingsDialog(
            tuningStore = tuningStore,
            availableLights = liveEntities.filter { it.domain == "light" }.map { it.entityId to it.name },
            onClose = { showSpatialConfig = false },
        )
    }

    if (showExclusionConfig && tuningStore != null) {
        app.flick.tv.settings.HaExclusionListDialog(
            tuningStore = tuningStore,
            configStore = configStore,
            onClose = { showExclusionConfig = false },
        )
    }

    if (showPcOmniDesk) {
        ConnectedPcOmniDeskSheet(
            configStore = configStore,
            discoveredEndpoints = pcPeers.value,
            onClose = { showPcOmniDesk = false },
        )
    }
}
