// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Train
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.feature.integrations.R
import de.faserf.integration.transit.NearbyTransitStation
import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

@Composable
fun DbfDeparturesScreen(
    baseUrl: String,
    station: String,
    favoriteStations: String = "",
    defaultWalkMinutes: Int = 5,
    autoLocationEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val german = remember(context) { context.resources.configuration.locales[0]?.language == "de" }
    val client = remember(baseUrl) { DbfApiClient(baseUrlProvider = { baseUrl }) }
    val safeDefaultWalk = remember(defaultWalkMinutes) { defaultWalkMinutes.coerceIn(1, 45) }
    val configuredEntries = remember(favoriteStations, station, safeDefaultWalk) {
        TransitLocationResolver.parseStationConfigs(favoriteStations.ifBlank { station }, safeDefaultWalk)
    }
    val canUseLocation = remember(context, autoLocationEnabled) {
        autoLocationEnabled && hasLocationPermission(context)
    }

    var activeStation by remember {
        mutableStateOf(configuredEntries.firstOrNull()?.name ?: station.trim())
    }
    var activeWalkMinutes by remember {
        mutableIntStateOf(configuredEntries.firstOrNull()?.walkMinutes ?: safeDefaultWalk)
    }
    var gpsStation by remember { mutableStateOf<NearbyTransitStation?>(null) }
    var gpsSelected by remember { mutableStateOf(false) }
    var gpsLoading by remember { mutableStateOf(false) }
    var groupByDirection by remember { mutableStateOf(false) }
    var hideUnreachable by remember { mutableStateOf(false) }
    var board by remember { mutableStateOf<DbfStationBoard?>(null) }

    LaunchedEffect(configuredEntries, station) {
        if (gpsSelected && gpsStation != null) return@LaunchedEffect
        val matched = configuredEntries.firstOrNull { it.name.equals(activeStation, ignoreCase = true) }
        val fallback = matched ?: configuredEntries.firstOrNull()
        if (fallback != null) {
            activeStation = fallback.name
            activeWalkMinutes = fallback.walkMinutes
        } else {
            activeStation = station.trim()
            activeWalkMinutes = safeDefaultWalk
        }
    }

    LaunchedEffect(baseUrl, activeStation) {
        board = if (activeStation.isNotBlank()) {
            client.fetchDepartures(activeStation, limit = 15).getOrNull()
        } else {
            null
        }
    }

    val requestNearestGps: () -> Unit = {
        if (canUseLocation && !gpsLoading) {
            val loc = resolveLastKnownLocation(context)
            if (loc != null) {
                gpsLoading = true
                scope.launch {
                    val nearest = client.fetchNearbyStations(loc.latitude, loc.longitude, safeDefaultWalk)
                        .getOrNull()
                        ?.firstOrNull()
                    if (nearest != null) {
                        gpsStation = nearest
                        activeStation = nearest.name
                        activeWalkMinutes = nearest.walkMinutes
                        gpsSelected = true
                    }
                    gpsLoading = false
                }
            }
        }
    }

    val rawList = board?.departures.orEmpty()
    val filteredList = remember(rawList, activeWalkMinutes, hideUnreachable, german) {
        if (!hideUnreachable) {
            rawList
        } else {
            rawList.filter { dep ->
                TransitLocationResolver.computeWalkAdvice(
                    dep.toTransitDeparture(),
                    activeWalkMinutes,
                    german,
                ).reachability != TransitReachability.UNREACHABLE
            }
        }
    }
    val directionGroups = remember(filteredList, groupByDirection, german) {
        if (!groupByDirection) {
            emptyList()
        } else {
            val transitDeps = filteredList.map(DbfDeparture::toTransitDeparture)
            val buckets = HashMap<TransitDeparture, ArrayDeque<DbfDeparture>>()
            filteredList.forEachIndexed { idx, dep ->
                buckets.getOrPut(transitDeps[idx]) { ArrayDeque() }.addLast(dep)
            }
            TransitLocationResolver.groupByDirection(transitDeps, german).map { group ->
                val resolvedDeps = group.departures.mapNotNull { td -> buckets[td]?.removeFirstOrNull() }
                group to resolvedDeps
            }
        }
    }

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = ColorCyan,
    ) {
        FaserfVirtualAppShell(
            title = activeStation.ifBlank { stringResource(R.string.int_dbf_title) },
            accentColor = ColorCyan,
            isTv = isTv,
            onBack = { onBack?.invoke() },
            transparentBackground = true,
        ) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
        item {
            BoardHeader(
                station = activeStation.ifBlank { stringResource(R.string.int_dbf_title) },
                count = filteredList.size,
                walkMinutes = activeWalkMinutes,
                distanceMeters = if (gpsSelected) gpsStation?.distanceMeters else null,
                german = german,
            ) {
                val resolvedName = board?.station.orEmpty().ifBlank { activeStation }
                val stateJson = JSONObject()
                    .put("station", activeStation)
                    .put("stationName", resolvedName)
                    .put("receiverDashboard", true)
                    .toString()
                UniversalHandoffBridgeHost.instance?.requestHandoff(
                    UniversalHandoffPayload(
                        HandoffContentKind.VIRTUAL_APP,
                        activeStation.ifBlank { "Departures" },
                        virtualAppId = "dbf",
                        virtualAppRoute = "faserf-app://dbf",
                        virtualAppStateJson = stateJson,
                    ),
                    activeStation.ifBlank { "Departures" },
                )
            }
        }

        if (configuredEntries.size > 1 || gpsStation != null || canUseLocation) {
            item {
                FaserfGlassChipRow {
                    configuredEntries.forEach { entry ->
                        FaserfGlassChip(
                            label = entry.name,
                            selected = !gpsSelected && activeStation.equals(entry.name, ignoreCase = true),
                            accentColor = ColorCyan,
                            onClick = {
                                gpsSelected = false
                                activeStation = entry.name
                                activeWalkMinutes = entry.walkMinutes
                            },
                        )
                    }
                    if (canUseLocation || gpsStation != null) {
                        val gpsLabel = buildGpsChipLabel(gpsStation, gpsLoading, german)
                        FaserfGlassChip(
                            label = gpsLabel,
                            selected = gpsSelected,
                            icon = Icons.Rounded.MyLocation,
                            accentColor = ColorOnTime,
                            enabled = !gpsLoading,
                            onClick = requestNearestGps,
                        )
                    }
                }
            }
        }

        if (rawList.isNotEmpty()) {
            item {
                FaserfGlassChipRow {
                    FaserfGlassChip(
                        label = if (german) "Alle" else "All",
                        selected = !groupByDirection,
                        accentColor = ColorCyan,
                        onClick = { groupByDirection = false },
                    )
                    FaserfGlassChip(
                        label = if (german) "Nach Richtung" else "By Direction",
                        selected = groupByDirection,
                        accentColor = ColorCyan,
                        onClick = { groupByDirection = true },
                    )
                    FaserfGlassChip(
                        label = if (german) "Nur erreichbare" else "Hide unreachable",
                        selected = hideUnreachable,
                        icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                        accentColor = ColorOnTime,
                        onClick = { hideUnreachable = !hideUnreachable },
                    )
                }
            }
        }

        when {
            rawList.isEmpty() -> {
                item {
                    val emptySubtitle = when {
                        activeStation.isBlank() && german -> "Bitte einen Lieblingsbahnhof in den Einstellungen konfigurieren."
                        activeStation.isBlank() -> "Configure a favorite station in Settings to see live departures."
                        german -> "Aktuell konnten keine Live-Abfahrten für $activeStation geladen werden."
                        else -> "No live departures could be loaded for $activeStation right now."
                    }
                    FaserfEmptyStateCard(
                        title = stringResource(R.string.int_dbf_no_departures),
                        subtitle = emptySubtitle,
                        icon = Icons.Rounded.Train,
                        accentColor = ColorCyan,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            filteredList.isEmpty() -> {
                item {
                    val subtitle = if (german) {
                        "Keine erreichbaren Abfahrten bei $activeWalkMinutes Min. Fußweg."
                    } else {
                        "No reachable departures with a $activeWalkMinutes min walk."
                    }
                    FaserfEmptyStateCard(
                        title = if (german) "Alle Abfahrten zu knapp" else "All departures unreachable",
                        subtitle = subtitle,
                        icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                        accentColor = ColorMinor,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            groupByDirection -> {
                directionGroups.forEach { (group, deps) ->
                    item(key = "dir_${group.directionLabel}") {
                        DirectionGroupHeader(group = group, german = german)
                    }
                    itemsIndexed(
                        items = deps,
                        key = { idx, it -> "g_${group.directionLabel}_${idx}_${it.train}_${it.scheduledDeparture}_${it.destination}" },
                    ) { _, dep ->
                        DepartureGlassCard(dep = dep, walkMinutes = activeWalkMinutes, german = german)
                    }
                }
            }
            else -> {
                itemsIndexed(
                    items = filteredList,
                    key = { idx, it -> "${idx}_${it.train}_${it.scheduledDeparture}_${it.destination}" },
                ) { _, dep ->
                    DepartureGlassCard(dep = dep, walkMinutes = activeWalkMinutes, german = german)
                }
            }
        }
            }
        }
    }
}

private fun buildGpsChipLabel(
    gpsStation: NearbyTransitStation?,
    loading: Boolean,
    german: Boolean,
): String = when {
    loading -> if (german) "Suche GPS…" else "Locating…"
    gpsStation != null && gpsStation.distanceMeters > 0 -> {
        val dist = if (gpsStation.distanceMeters >= 1000) {
            String.format(Locale.ROOT, "%.1f km", gpsStation.distanceMeters / 1000.0)
        } else {
            "${gpsStation.distanceMeters} m"
        }
        "${gpsStation.name} ($dist)"
    }
    gpsStation != null -> gpsStation.name
    else -> if (german) "GPS Nächster" else "GPS Nearest"
}
