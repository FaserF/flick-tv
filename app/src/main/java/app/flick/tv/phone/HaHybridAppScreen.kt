// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.FlickApplication
import app.flick.tv.R
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.haapps.HaAppBlueprint
import de.faserf.integration.haapps.HaAppBlueprintCatalog
import de.faserf.integration.haapps.HaAppBlueprintStore
import de.faserf.integration.haapps.HaAppEngine
import de.faserf.integration.haapps.HaAppLiveSnapshot
import de.faserf.integration.haapps.HaAppSource
import de.faserf.integrations.HaAuthenticatedPwaView
import de.faserf.pwaengine.PwaRegistryStore
import kotlinx.coroutines.launch

/**
 * Native-First Hybrid Shell for any HA Ingress, HA Custom Panel, HA Native, or PWA-backed app.
 * Designed for both Touch (Phone/Tablet) and D-Pad Remote (Android TV 11+ / Google TV 14).
 */
@Composable
fun HaHybridAppScreen(
    appId: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PredictiveBackHandler(enabled = true) { progressFlow ->
        try {
            progressFlow.collect { }
            onClose()
        } catch (_: CancellationException) {
            // Gesture cancelled; keep hybrid screen open.
        }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configStore = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem?.configStore }
    val haBridge = remember(configStore) {
        HaPanelAuthBridge(
            haBaseUrlProvider = { configStore?.current?.haUrl.orEmpty() },
            haTokenProvider = { configStore?.current?.haToken.orEmpty() },
        )
    }
    val engine = remember(haBridge, configStore) {
        HaAppEngine(haBridge = haBridge, haTokenProvider = { configStore?.current?.haToken.orEmpty() })
    }
    val blueprintStore = remember(context) { HaAppBlueprintStore(context) }

    var blueprint by remember(appId) {
        val merged = HaAppBlueprintCatalog.mergeBlueprints(
            userDefined = blueprintStore.loadUserBlueprints(),
            disabledIds = blueprintStore.loadDisabledIds(),
        )
        mutableStateOf(merged.firstOrNull { it.id == appId } ?: HaAppBlueprintCatalog.findBuiltIn(appId))
    }
    var snapshot by remember(appId) { mutableStateOf<HaAppLiveSnapshot?>(null) }
    var activeTab by remember(appId) { mutableIntStateOf(0) } // 0 = Native, 1 = Web UI / Ingress
    var refreshTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(appId, refreshTick) {
        loading = true
        val discovered = engine.fetchDiscoveredBlueprints().getOrDefault(emptyList())
        val merged = HaAppBlueprintCatalog.mergeBlueprints(
            discovered = discovered,
            userDefined = blueprintStore.loadUserBlueprints(),
        )
        val bp = merged.firstOrNull { it.id == appId } ?: blueprint
        blueprint = bp
        if (bp != null) {
            snapshot = engine.loadLiveSnapshot(bp)
        }
        loading = false
    }

    val bp = blueprint
    val launchSpec = remember(bp, configStore?.current?.haUrl) { bp?.let { engine.buildLaunchSpec(it) } }
    val matchingPwa = remember(bp) {
        if (bp == null || bp.pwaKeywords.isEmpty()) null
        else runCatching {
            PwaRegistryStore.ensureLoaded(context)
            PwaRegistryStore.apps.value.firstOrNull { pwa ->
                val hay = "${pwa.id} ${pwa.name} ${pwa.startUrl}".lowercase()
                bp.pwaKeywords.any { kw -> kw.isNotBlank() && hay.contains(kw.lowercase()) }
            }
        }.getOrNull()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bp?.title ?: appId,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = bp?.let { "${it.source.label} · ${snapshot?.kpis?.size ?: 0} KPIs" } ?: "HA Hybrid App",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            IconButton(onClick = { refreshTick++ }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
            }
        }

        val hasWebTab = launchSpec != null || matchingPwa != null
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                label = { Text(stringResource(R.string.ha_hybrid_native_overview)) },
            )
            if (hasWebTab) {
                FilterChip(
                    selected = activeTab == 1,
                    onClick = {
                        if (matchingPwa != null && launchSpec == null) {
                            PhoneCompanionBridge.launchPwaPath(context, matchingPwa.id, null)
                        } else {
                            activeTab = 1
                        }
                    },
                    label = { Text(if (bp?.source == HaAppSource.HA_INGRESS) "Ingress Web UI" else "Web UI / Panel") },
                )
            }
        }

        if (activeTab == 1 && launchSpec != null) {
            HaAuthenticatedPwaView(spec = launchSpec, modifier = Modifier.fillMaxSize(), onClose = { activeTab = 0 })
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                val kpis = snapshot?.kpis.orEmpty()
                if (kpis.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(stringResource(R.string.ha_hybrid_live_metrics), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    items(kpis, key = { it.label + it.value }) { kpi ->
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(kpi.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(kpi.value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    if (loading) "Loading Home Assistant entities..." else "No live HA entities matched yet",
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Prefix: ${bp?.entityMapping?.entityPrefix?.ifBlank { "none" } ?: "none"} · Connect Home Assistant or add a matching PWA URL in Settings.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                val controls = snapshot?.controls.orEmpty()
                if (controls.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(stringResource(R.string.ha_hybrid_quick_controls), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                    }
                    items(controls, key = { it.id }) { ctrl ->
                        Surface(
                            onClick = {
                                scope.launch {
                                    val res = engine.executeControl(ctrl)
                                    Toast.makeText(
                                        context,
                                        if (res.isSuccess) "Executed ${ctrl.label}" else "Failed: ${res.exceptionOrNull()?.message}",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    refreshTick++
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Bolt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                }
                                Text(ctrl.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                if (matchingPwa != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Button(
                            onClick = { PhoneCompanionBridge.launchPwaPath(context, matchingPwa.id, null) },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, null, modifier = Modifier.size(18.dp))
                            Text("  Open ${matchingPwa.name} PWA", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
