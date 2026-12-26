// SPDX-License-Identifier: MIT
package de.faserf.appstore

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.appstore.feature.R
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.FaserfLogger
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassSearchBar
import de.faserf.updater.MorphePortalSource
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class StoreTab(val labelRes: Int) {
    FEATURED(R.string.app_store_tab_featured),
    CATEGORIES(R.string.app_store_tab_categories),
    UPDATES(R.string.app_store_tab_updates),
    SEARCH(R.string.app_store_tab_search),
    MORPHE(R.string.app_store_tab_morphe),
}

/**
 * Google TV-style native App Store screen supporting D-Pad focus, Touch interaction,
 * Featured shelves, Categories, Updates, Search, App Detail dialog (with explicit
 * Google Play Store handoff), deep-link [initialAppId], and Power-User `gplayapi` ToS opt-in.
 */
@Composable
fun AppStoreScreen(
    plugin: AppStorePlugin,
    onAcceptGplayTos: () -> Unit = {},
    initialAppId: String? = null,
    morphePortalUrl: String = "",
    morpheFeedToken: String = "",
    morpheClient: MorphePortalSource = remember { MorphePortalSource() },
    isMorpheActive: Boolean = MorpheAppStoreClient.isMorphePluginActive(),
    onInstallMorpheApp: ((MorpheAppEntry) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(StoreTab.FEATURED) }
    var selectedCategory by remember { mutableStateOf<StoreCategory?>(null) }
    var featuredApps by remember { mutableStateOf<List<StoreAppListing>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<StoreAppListing>>(emptyList()) }
    var updates by remember { mutableStateOf<List<StoreUpdateNotice>>(emptyList()) }
    var selectedApp by remember { mutableStateOf<StoreAppListing?>(null) }
    var showTosDialog by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    val tosAcceptedMsg = stringResource(R.string.app_store_tos_accepted_status)
    val playUnavailableMsg = stringResource(R.string.app_store_play_unavailable)

    LaunchedEffect(selectedCategory) {
        featuredApps = plugin.standard.featured(category = selectedCategory, limit = 24)
    }

    LaunchedEffect(initialAppId) {
        val targetId = initialAppId?.trim().orEmpty()
        if (targetId.isNotEmpty()) {
            selectedApp = plugin.standard.details(targetId)
                ?: CuratedStoreCatalog.findById(targetId)
                ?: StoreAppListing(id = targetId, title = targetId, backend = StoreBackend.PLAY_MARKET)
        }
    }

    LaunchedEffect(activeTab) {
        if (activeTab == StoreTab.UPDATES) {
            updates = plugin.checkAllUpdates()
        }
    }

    val bg = Brush.verticalGradient(listOf(Color(0xFF0A0F1C), Color(0xFF10192D)))
    Column(modifier = modifier.fillMaxSize().background(bg).padding(20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Storefront, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(28.dp))
                Column {
                    Text(stringResource(R.string.app_store_title), color = Color(0xFFEEF2F9), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    val modeRes = if (plugin.currentConfig().isGplayApiPermitted) R.string.app_store_mode_direct else R.string.app_store_mode_standard
                    Text(stringResource(modeRes), color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    val stateJson = JSONObject()
                        .put("initialTab", "apps")
                        .put("subTab", activeTab.name.lowercase())
                        .put("initialAppId", selectedApp?.id.orEmpty())
                        .toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(
                            kind = HandoffContentKind.VIRTUAL_APP,
                            title = selectedApp?.title ?: "App Store",
                            virtualAppId = "store",
                            virtualAppRoute = "faserf-app://store",
                            virtualAppStateJson = stateJson,
                        ),
                        selectedApp?.title ?: "App Store",
                    )
                }) {
                    Icon(Icons.Default.Cast, contentDescription = "Handoff Store", tint = Color(0xFF7DD3FC))
                }
                OutlinedButton(onClick = { showTosDialog = true }) {
                    Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.app_store_power_user_api))
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        updates = plugin.checkAllUpdates()
                        statusMessage = resources.getString(R.string.app_store_updates_checked, updates.size)
                    }
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.app_store_refresh))
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        val visibleTabs = remember(isMorpheActive) { StoreTab.entries.filter { it != StoreTab.MORPHE || isMorpheActive } }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visibleTabs) { tab ->
                val tabLabel = stringResource(tab.labelRes)
                FaserfGlassChip(label = if (tab == StoreTab.UPDATES && updates.isNotEmpty()) "$tabLabel (${updates.size})" else tabLabel, selected = activeTab == tab, onClick = { activeTab = tab }, accentColor = Color(0xFF38BDF8))
            }
        }

        if (statusMessage.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(statusMessage, color = Color(0xFF56B6C2), fontSize = 12.sp)
        }

        Spacer(Modifier.height(14.dp))

        when (activeTab) {
            StoreTab.FEATURED -> FeaturedTabContent(featuredApps, onSelect = { selectedApp = it })
            StoreTab.CATEGORIES -> {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FaserfGlassChip(label = stringResource(R.string.app_store_all), selected = selectedCategory == null, onClick = { selectedCategory = null }, accentColor = Color(0xFF38BDF8))
                    }
                    items(StoreCategory.entries) { cat ->
                        FaserfGlassChip(label = cat.label, selected = selectedCategory == cat, onClick = { selectedCategory = cat }, accentColor = Color(0xFF38BDF8))
                    }
                }
                Spacer(Modifier.height(12.dp))
                AppListColumn(featuredApps, onSelect = { selectedApp = it })
            }
            StoreTab.UPDATES -> UpdatesTabContent(updates) { notice ->
                scope.launch {
                    val res = plugin.install(InstallRequest(notice.appId, notice.backend, notice.title, downloadUrl = notice.downloadUrl))
                    statusMessage = "${notice.title}: ${res.message}"
                }
            }
            StoreTab.SEARCH -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FaserfGlassSearchBar(query = searchQuery, onQueryChange = { searchQuery = it }, onSubmit = { scope.launch { searchResults = plugin.searchCatalog(searchQuery) } }, placeholder = stringResource(R.string.app_store_search_placeholder), accentColor = Color(0xFF38BDF8), modifier = Modifier.weight(1f))
                    Button(onClick = { scope.launch { searchResults = plugin.searchCatalog(searchQuery) } }) {
                        Text(stringResource(R.string.app_store_search_action))
                    }
                }
                Spacer(Modifier.height(12.dp))
                AppListColumn(searchResults, onSelect = { selectedApp = it })
            }
            StoreTab.MORPHE -> MorpheAppStoreTab(
                portalBaseUrl = morphePortalUrl, feedToken = morpheFeedToken, portalSource = morpheClient,
                onStatusMessage = { statusMessage = it },
                onInstallApp = onInstallMorpheApp ?: { entry -> scope.launch { statusMessage = "${entry.appName}: ${plugin.install(InstallRequest(entry.packageName.ifBlank { entry.appName }, StoreBackend.GITHUB_RELEASES, entry.appName, versionName = entry.versionName, downloadUrl = entry.downloadUrl)).message}" }; Unit },
            )
        }
    }

    selectedApp?.let { app ->
        val isPlayInstalled = remember(context) { isGooglePlayInstalled(context) }
        AppDetailDialog(
            app = app,
            showOpenInPlay = isPlayInstalled && PlayMarketUriBuilder.isValidPackageId(app.id),
            onDismiss = { selectedApp = null },
            onOpenInPlay = {
                if (!openInGooglePlay(context, app.id)) statusMessage = playUnavailableMsg
            },
            onInstall = {
                scope.launch {
                    val detailed = plugin.standard.details(app.id) ?: app
                    val res = plugin.install(
                        InstallRequest(
                            appId = detailed.id,
                            backend = detailed.backend,
                            title = detailed.title,
                            versionCode = detailed.versionCode,
                            versionName = detailed.versionName,
                            downloadUrl = detailed.downloadUrl,
                        ),
                    )
                    statusMessage = "${detailed.title}: ${res.message}"
                    selectedApp = null
                }
            },
        )
    }

    if (showTosDialog) {
        GplayTosDialog(
            alreadyPermitted = plugin.currentConfig().isGplayApiPermitted,
            onDismiss = { showTosDialog = false },
            onAccept = {
                onAcceptGplayTos()
                showTosDialog = false
                statusMessage = tosAcceptedMsg
            },
        )
    }
}

private fun isGooglePlayInstalled(context: Context): Boolean = runCatching {
    context.packageManager.getPackageInfo("com.android.vending", 0)
    true
}.getOrDefault(false)

private fun openInGooglePlay(context: Context, packageId: String): Boolean {
    val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse(PlayMarketUriBuilder.detailsUri(packageId))).apply {
        setPackage("com.android.vending")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
        context.startActivity(marketIntent)
        true
    }.onFailure { err ->
        FaserfLogger.d("AppStoreScreen", "market:// Play launch failed for $packageId: ${err.message}")
    }.getOrElse {
        runCatching {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(PlayMarketUriBuilder.detailsWebUrl(packageId))).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
            true
        }.onFailure { err ->
            FaserfLogger.w("AppStoreScreen", "Play web fallback failed for $packageId", err)
        }.getOrDefault(false)
    }
}

@Composable
private fun FeaturedTabContent(apps: List<StoreAppListing>, onSelect: (StoreAppListing) -> Unit) {
    val spotlight = apps.filter { it.featured }.ifEmpty { apps }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(stringResource(R.string.app_store_spotlight), color = Color(0xFFCBD5E1), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(spotlight, key = { it.id }) { app ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF131D33),
                        border = BorderStroke(1.dp, Color(0x3338BDF8)),
                        modifier = Modifier.width(240.dp).clickable { onSelect(app) },
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AppIconBadge(app)
                                Column(Modifier.weight(1f)) {
                                    Text(app.title, color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.backend.displayName, color = Color(0xFF38BDF8), fontSize = 11.sp)
                                }
                            }
                            Text(app.summary, color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(if (app.isInstalled) stringResource(R.string.app_store_installed) else app.category.label, color = Color(0xFF34D399), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        item { Text(stringResource(R.string.app_store_all_available), color = Color(0xFFCBD5E1), fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        items(apps, key = { "row_${it.id}" }) { app -> AppListRow(app, onSelect) }
    }
}

@Composable
private fun AppListColumn(apps: List<StoreAppListing>, onSelect: (StoreAppListing) -> Unit) {
    if (apps.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.Center) {
            FaserfEmptyStateCard(title = stringResource(R.string.app_store_no_apps_found), icon = Icons.Default.Storefront, accentColor = Color(0xFF38BDF8), compact = true)
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(apps, key = { it.id }) { app -> AppListRow(app, onSelect) }
    }
}

@Composable
private fun AppListRow(app: StoreAppListing, onSelect: (StoreAppListing) -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E1628),
        border = BorderStroke(1.dp, Color(0x2294A3B8)),
        modifier = Modifier.fillMaxWidth().clickable { onSelect(app) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                AppIconBadge(app)
                Column(Modifier.weight(1f)) {
                    Text(app.title, color = Color(0xFFEEF2F9), fontWeight = FontWeight.SemiBold)
                    Text("${app.developer} · ${app.backend.displayName}", color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                text = stringResource(
                    when {
                        app.hasUpdate -> R.string.app_store_update
                        app.isInstalled -> R.string.app_store_installed
                        else -> R.string.app_store_get
                    },
                ),
                color = if (app.hasUpdate) Color(0xFFFBBF24) else Color(0xFF38BDF8),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun UpdatesTabContent(updates: List<StoreUpdateNotice>, onUpdate: (StoreUpdateNotice) -> Unit) {
    if (updates.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.Center) {
            FaserfEmptyStateCard(title = stringResource(R.string.app_store_up_to_date), icon = Icons.Default.SystemUpdate, accentColor = Color(0xFF34D399), compact = true)
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(updates, key = { "${it.backend.wireName}_${it.appId}" }) { u ->
            Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF0E1628), border = BorderStroke(1.dp, Color(0x33FBBF24))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = Color(0xFFFBBF24))
                        Column {
                            Text(u.title, color = Color(0xFFEEF2F9), fontWeight = FontWeight.SemiBold)
                            Text("${u.currentVersion.ifBlank { stringResource(R.string.app_store_installed) }} → ${u.availableVersion} · ${u.detail}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                    }
                    Button(onClick = { onUpdate(u) }) { Text(stringResource(R.string.app_store_update)) }
                }
            }
        }
    }
}

@Composable
private fun AppIconBadge(app: StoreAppListing) {
    if (!app.iconUrl.isNullOrBlank()) {
        AsyncImage(model = app.iconUrl, contentDescription = app.title, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
    } else {
        Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E3A8A)), contentAlignment = Alignment.Center) {
            Text(app.title.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@Composable
private fun AppDetailDialog(
    app: StoreAppListing,
    showOpenInPlay: Boolean,
    onDismiss: () -> Unit,
    onOpenInPlay: () -> Unit,
    onInstall: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.app_store_package_label, app.id), fontSize = 12.sp, color = Color(0xFF94A3B8))
                Text(stringResource(R.string.app_store_developer_source, app.developer.ifBlank { stringResource(R.string.app_store_unknown) }, app.backend.displayName), fontSize = 12.sp)
                if (app.versionName.isNotBlank()) Text(stringResource(R.string.app_store_version_label, app.versionName), fontSize = 12.sp)
                val installedVersion = app.installedVersionName
                if (installedVersion != null) Text(stringResource(R.string.app_store_installed_version_label, installedVersion), fontSize = 12.sp, color = Color(0xFF34D399))
                Spacer(Modifier.height(4.dp))
                Text(app.description.ifBlank { app.summary }, fontSize = 13.sp)
                if (showOpenInPlay) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = onOpenInPlay, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.app_store_open_in_play))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onInstall) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(
                        when {
                            app.hasUpdate -> R.string.app_store_update
                            app.isInstalled -> R.string.app_store_open_reinstall
                            else -> R.string.app_store_install
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.app_store_close)) } },
    )
}

@Composable
private fun GplayTosDialog(alreadyPermitted: Boolean, onDismiss: () -> Unit, onAccept: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.app_store_tos_title)) },
        text = { Text(stringResource(if (alreadyPermitted) R.string.app_store_tos_active else R.string.app_store_tos_body), fontSize = 13.sp) },
        confirmButton = {
            if (!alreadyPermitted) Button(onClick = onAccept) { Text(stringResource(R.string.app_store_tos_accept)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.app_store_close)) } },
    )
}
