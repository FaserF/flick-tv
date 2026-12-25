package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import app.flick.tv.ui.theme.FlickColors
import app.flick.tv.ui.theme.TvOverlayTheme
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

internal enum class AllAppsFilter(val label: String) {
    All("All"),
    Pinned("Pinned on Home"),
    Virtual("Integrated Apps"),
    Other("Not on Home"),
}

/**
 * Unified modern Android TV app drawer with filter chips, pinned badges & full long-press options.
 * Stays mounted underneath app menus, retaining the grid and its focus target.
 */
@Composable
internal fun AllAppsDrawer(
    state: HomeState,
    actions: HomeActions,
    scroll: LazyGridState,
    focusedApp: String?,
    onFocusedApp: (String) -> Unit,
    onPanel: (HomePanel) -> Unit,
    onClose: () -> Unit,
    isInteractive: () -> Boolean,
) {
    val interactive = isInteractive()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val pinnedPackages = remember(state.settings, state.apps) {
        HomePolicy.homeAppPackages(state.settings, state.apps).toSet()
    }
    var filter by remember { mutableStateOf(AllAppsFilter.All) }
    val filteredApps = remember(state.apps, pinnedPackages, filter) {
        when (filter) {
            AllAppsFilter.All -> state.apps
            AllAppsFilter.Pinned -> state.apps.filter { it.packageName in pinnedPackages }
            AllAppsFilter.Virtual -> state.apps.filter { VirtualAppCatalogueBuilder.isVirtualPackage(it.packageName) }
            AllAppsFilter.Other -> state.apps.filter { it.packageName !in pinnedPackages }
        }
    }
    val packages = remember(filteredApps) { filteredApps.map { it.packageName } }
    var lastFocusedIndex by remember { mutableIntStateOf(scroll.firstVisibleItemIndex) }
    val focusTarget = remember(packages, focusedApp, lastFocusedIndex) {
        drawerFocusTarget(packages, focusedApp, lastFocusedIndex)
    }
    var focusPending by remember { mutableStateOf(true) }
    var chipFocused by remember { mutableStateOf(false) }

    BackHandler(enabled = interactive, onBack = onClose)
    LaunchedEffect(interactive) {
        if (interactive && !chipFocused) focusPending = true
    }
    LaunchedEffect(packages) {
        if (!chipFocused) {
            val index = packages.indexOf(focusTarget)
            if (index >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                scroll.scrollToItem(index)
            }
        }
    }

    val focusedEntry = remember(filteredApps, focusTarget) {
        resolveFocusedDrawerApp(filteredApps, focusTarget)
    }

    TvOverlayTheme {
        Box(
            Modifier
                .fillMaxSize()
                // Pointer remotes must not click Home through the empty parts of this page.
                .pointerInput(Unit) { detectTapGestures(onTap = {}) },
        ) {
            AllAppsCoverBackdrop(app = focusedEntry, scrolling = scroll.isScrollInProgress)
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(start = 44.dp, end = 44.dp, top = 96.dp, bottom = 24.dp)
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.ui_all_apps),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "All installed & virtual TV apps. Long-press OK on any tile for options (Pin, Move, App info, Uninstall).",
                        color = Color(0xCCCBD5E1),
                        fontSize = 12.5.sp,
                    )
                }
                Text("${filteredApps.size} shown", color = FaserfDarkColors.Info, fontSize = 12.sp)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AllAppsFilter.entries.forEach { f ->
                    val count = when (f) {
                        AllAppsFilter.All -> state.apps.size
                        AllAppsFilter.Pinned -> state.apps.count { it.packageName in pinnedPackages }
                        AllAppsFilter.Virtual -> state.apps.count { VirtualAppCatalogueBuilder.isVirtualPackage(it.packageName) }
                        AllAppsFilter.Other -> state.apps.count { it.packageName !in pinnedPackages }
                    }
                    if (!shouldShowAllAppsChip(f, count)) return@forEach
                    val active = f == filter
                    Surface(
                        onClick = {
                            filter = f
                            focusPending = false
                        },
                        modifier = Modifier.onFocusChanged { chipFocused = it.isFocused },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (active) Color(0xCC38BDF8) else Color(0x440F172A),
                            contentColor = if (active) M3ExpressiveTokens.SurfaceBase else FaserfDarkColors.Text,
                            focusedContainerColor = Color.White,
                            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(999.dp)),
                        ),
                    ) {
                        val chipLabel = if (f == AllAppsFilter.Virtual) {
                            stringResource(R.string.all_apps_filter_integrated)
                        } else {
                            f.label
                        }
                        Text(
                            "$chipLabel ($count)",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            if (filteredApps.isEmpty()) {
                if (state.loading) {
                    de.faserf.designsystem.glass.SkeletonAppGrid(columns = 5, rows = 2, itemSize = 72.dp)
                } else {
                    Text(
                        "No apps match this filter",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FlickColors.Secondary,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(168.dp),
                    state = scroll,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp, start = 4.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    itemsIndexed(
                        filteredApps,
                        key = { _, app -> app.packageName },
                        contentType = { _, _ -> "tv_app_tile" },
                    ) { index, app ->
                        val isPinned = app.packageName in pinnedPackages
                        val focus = remember { FocusRequester() }
                        var placed by remember { mutableStateOf(false) }
                        if (focusPending && focusTarget == app.packageName) {
                            LaunchedEffect(placed, interactive, windowFocused) {
                                if (placed && interactive && windowFocused) {
                                    focus.requestFocus()
                                    focusPending = false
                                }
                            }
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box {
                                AppCard(
                                    app = app,
                                    compact = false,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f)
                                        .focusRequester(focus)
                                        .onPlaced { placed = true }
                                        .onFocusChanged {
                                            if (it.isFocused && interactive && windowFocused &&
                                                (!focusPending || focusTarget == app.packageName)
                                            ) {
                                                chipFocused = false
                                                lastFocusedIndex = index
                                                onFocusedApp(app.packageName)
                                            }
                                        },
                                    onClick = {
                                        if (isInteractive()) {
                                            lastFocusedIndex = index
                                            onFocusedApp(app.packageName)
                                            actions.launchApp(app)
                                        }
                                    },
                                    onLongClick = if (!HomePolicy.canManage(state.settings)) null else ({
                                        if (isInteractive()) {
                                            lastFocusedIndex = index
                                            onFocusedApp(app.packageName)
                                            onPanel(HomePanel.AppOptions(app, fromAllApps = true))
                                        }
                                    }),
                                )
                                if (isPinned) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(20.dp)
                                            .background(Color(0xDD38BDF8), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Default.PushPin, "Pinned", tint = M3ExpressiveTokens.SurfaceBase, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                            Text(
                                app.name,
                                color = FaserfDarkColors.Text,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun AllAppsCoverBackdrop(app: AppEntry?, scrolling: Boolean = false) {
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3020617)),
    ) {
        Crossfade(
            targetState = app,
            animationSpec = tween(180),
            label = "AllAppsCoverCrossfade",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            val artwork = current?.artwork
            val targetAlpha = allAppsBackdropAlpha(hasArtwork = artwork != null, isBanner = current?.artworkIsBanner == true)
            if (artwork != null && targetAlpha > 0f) {
                val glassTier = de.faserf.designsystem.glass.LocalFaserfGlassTier.current
                val blurSupported = !scrolling && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    glassTier != de.faserf.designsystem.glass.FaserfGlassTier.TV_TONAL_GLASS &&
                    glassTier != de.faserf.designsystem.glass.FaserfGlassTier.OLED_ZERO_BLUR
                val req = remember(current.packageName, artwork, current.artworkIsBanner, context) {
                    ImageRequest.Builder(context)
                        .data(artwork)
                        .size(320, 180)
                        .crossfade(false)
                        .allowHardware(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .build()
                }
                val artworkModifier = Modifier
                    .fillMaxSize()
                    .then(if (blurSupported) Modifier.blur(20.dp) else Modifier)
                    .alpha(targetAlpha)
                AsyncImage(
                    model = req,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = artworkModifier,
                )
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.0f to Color(0x99020617),
                    0.45f to Color(0x660B1221),
                    1.0f to Color(0xD9020617),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.68f to Color(0x40020617),
                        1.0f to Color(0x99020617),
                    ),
                    center = Offset(0f, 0f),
                    radius = 1800f,
                ),
            ),
        )
    }
}

/** Package identity survives reorder; removal selects the nearest remaining position. */
internal fun drawerFocusTarget(packages: List<String>, focusedPackage: String?, lastIndex: Int): String? {
    if (packages.isEmpty()) return null
    return focusedPackage?.takeIf { it in packages } ?: packages[lastIndex.coerceIn(0, packages.lastIndex)]
}

internal fun resolveFocusedDrawerApp(apps: List<AppEntry>, focusTarget: String?): AppEntry? {
    if (apps.isEmpty() || focusTarget == null) return null
    return apps.firstOrNull { it.packageName == focusTarget }
}

internal fun allAppsBackdropAlpha(hasArtwork: Boolean, isBanner: Boolean): Float {
    if (!hasArtwork) return 0f
    return if (isBanner) 0.28f else 0.20f
}
