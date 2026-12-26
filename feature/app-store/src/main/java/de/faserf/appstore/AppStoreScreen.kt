// SPDX-License-Identifier: MIT
package de.faserf.appstore

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.MaterialTheme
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.components.FaserfGlassSearchBar
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.glass.GlassSurface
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
    embedded: Boolean = false,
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

    val accent = M3ExpressiveTokens.AccentPrimary
    val bottomInset = LocalBottomBarInsetDp.current
    val containerModifier = if (embedded) {
        modifier.fillMaxSize()
    } else {
        modifier.fillMaxSize().background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceBase, M3ExpressiveTokens.SurfaceContainerLow))).padding(16.dp)
    }
    Column(modifier = containerModifier) {
        if (!embedded) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compact = maxWidth < 460.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Storefront, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.app_store_title),
                                color = M3ExpressiveTokens.OnSurface,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val modeRes = if (plugin.currentConfig().isGplayApiPermitted) R.string.app_store_mode_direct else R.string.app_store_mode_standard
                            Text(
                                stringResource(modeRes),
                                color = M3ExpressiveTokens.OnSurfaceMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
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
                            Icon(Icons.Default.Cast, contentDescription = "Handoff Store", tint = accent)
                        }
                        if (compact) {
                            IconButton(onClick = { showTosDialog = true }) {
                                Icon(Icons.Default.Security, contentDescription = stringResource(R.string.app_store_power_user_api), tint = M3ExpressiveTokens.OnSurface)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    updates = plugin.checkAllUpdates()
                                    statusMessage = resources.getString(R.string.app_store_updates_checked, updates.size)
                                }
                            }) {
                                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.app_store_refresh), tint = M3ExpressiveTokens.OnSurface)
                            }
                        } else {
                            OutlinedButton(onClick = { showTosDialog = true }) {
                                Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.app_store_power_user_api), maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    updates = plugin.checkAllUpdates()
                                    statusMessage = resources.getString(R.string.app_store_updates_checked, updates.size)
                                }
                            }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.app_store_refresh), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        val visibleTabs = remember(isMorpheActive) { StoreTab.entries.filter { it != StoreTab.MORPHE || isMorpheActive } }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FaserfGlassChipRow(modifier = Modifier.weight(1f)) {
                visibleTabs.forEach { tab ->
                    val tabLabel = stringResource(tab.labelRes)
                    FaserfGlassChip(
                        label = if (tab == StoreTab.UPDATES && updates.isNotEmpty()) "$tabLabel (${updates.size})" else tabLabel,
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        accentColor = accent,
                    )
                }
            }
            if (embedded) {
                IconButton(onClick = { showTosDialog = true }) {
                    Icon(
                        Icons.Default.Security,
                        contentDescription = stringResource(R.string.app_store_power_user_api),
                        tint = if (plugin.currentConfig().isGplayApiPermitted) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.OnSurfaceMuted,
                    )
                }
                IconButton(onClick = {
                    scope.launch {
                        updates = plugin.checkAllUpdates()
                        statusMessage = resources.getString(R.string.app_store_updates_checked, updates.size)
                    }
                }) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.app_store_refresh),
                        tint = M3ExpressiveTokens.OnSurface,
                    )
                }
            }
        }

        if (statusMessage.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(statusMessage, color = M3ExpressiveTokens.AccentPositive, fontSize = 12.sp)
        }

        Spacer(Modifier.height(12.dp))

        when (activeTab) {
            StoreTab.FEATURED -> FeaturedTabContent(featuredApps, bottomInset = bottomInset, accent = accent, onSelect = { selectedApp = it })
            StoreTab.CATEGORIES -> {
                FaserfGlassChipRow(modifier = Modifier.fillMaxWidth()) {
                    FaserfGlassChip(label = stringResource(R.string.app_store_all), selected = selectedCategory == null, onClick = { selectedCategory = null }, accentColor = accent)
                    StoreCategory.entries.forEach { cat ->
                        FaserfGlassChip(label = cat.label, selected = selectedCategory == cat, onClick = { selectedCategory = cat }, accentColor = accent)
                    }
                }
                Spacer(Modifier.height(12.dp))
                AppListColumn(featuredApps, bottomInset = bottomInset, accent = accent, onSelect = { selectedApp = it })
            }
            StoreTab.UPDATES -> UpdatesTabContent(updates, bottomInset = bottomInset) { notice ->
                scope.launch {
                    val res = plugin.install(InstallRequest(notice.appId, notice.backend, notice.title, downloadUrl = notice.downloadUrl))
                    statusMessage = "${notice.title}: ${res.message}"
                }
            }
            StoreTab.SEARCH -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FaserfGlassSearchBar(query = searchQuery, onQueryChange = { searchQuery = it }, onSubmit = { scope.launch { searchResults = plugin.searchCatalog(searchQuery) } }, placeholder = stringResource(R.string.app_store_search_placeholder), accentColor = accent, modifier = Modifier.weight(1f))
                    Button(onClick = { scope.launch { searchResults = plugin.searchCatalog(searchQuery) } }) {
                        Text(stringResource(R.string.app_store_search_action), maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(12.dp))
                AppListColumn(searchResults, bottomInset = bottomInset, accent = accent, onSelect = { selectedApp = it })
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
