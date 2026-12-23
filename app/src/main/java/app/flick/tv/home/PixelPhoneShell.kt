package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.components.MorphingPlayerSheetHost
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.phone.ImmersiveMiniPlayer
import de.faserf.mediahub.phone.ImmersivePlayerOverlay
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale

/**
 * 1:1 Pixel Launcher 17 Smartphone Home Shell:
 * - Edge-to-edge safe insets (`statusBarsPadding` + `displayCutoutPadding` + `navigationBarsPadding`)
 * - Borderless At a Glance header (date + subtle status + compact Media Hub Now Playing)
 * - Multi-page HorizontalPager 4x4 home grid with curated favorites & virtual apps
 * - Persistent 5-slot Hotseat dock (default: Phone, Messages, Chrome, Camera, Media Hub)
 * - Floating frosted QSB Search Pill with QR SSO & Gemini/Hermes AI button
 * - Vertical swipe-up gesture anywhere opens the fast-scrolling All Apps Drawer
 * - Long-press menu for Pin/Unpin Home & Hotseat, App Info, and Uninstall
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixelPhoneShell(
    apps: List<AppEntry>,
    configStore: EcosystemConfigStore,
    playbackController: FaserfPlaybackController? = null,
    onLaunchApp: (AppEntry) -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cfg = configStore.current
    val glassTier = remember(context) { FaserfGlassTier.detect(context) }
    var playerExpanded by remember { mutableStateOf(false) }
    var drawerOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var actionTarget by remember { mutableStateOf<AppEntry?>(null) }
    var dateLabel by remember { mutableStateOf(de.faserf.common.OsDateTimeFormat.formatShortDate(context, Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            dateLabel = de.faserf.common.OsDateTimeFormat.formatShortDate(context, Date())
            delay(30_000L)
        }
    }

    val hotseatApps = remember(apps, cfg.phoneHotseatPackages) { PixelPhoneDefaults.resolveHotseat(apps, cfg) }
    val homeApps = remember(apps, cfg.phoneHomePackages, hotseatApps) { PixelPhoneDefaults.resolveHomeApps(apps, cfg, hotseatApps) }
    val suggestedApps = remember(apps, hotseatApps) { PixelPhoneDefaults.resolveSuggested(apps, hotseatApps) }
    val pages = remember(homeApps) {
        val chunked = homeApps.chunked(16)
        if (chunked.isEmpty()) listOf(emptyList()) else chunked
    }
    // Page 0 = Native AppWidgets page (swipe left from Home Page 1), Page 1+ = Home app grid.
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { pages.size + 1 })
    val aiLabel = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Gemini" else "Hermes"
    var dragAccum by remember { mutableFloatStateOf(0f) }

    BackHandler(enabled = actionTarget != null || drawerOpen || playerExpanded) {
        when {
            actionTarget != null -> actionTarget = null
            drawerOpen -> {
                searchQuery = ""
                drawerOpen = false
            }
            playerExpanded -> playerExpanded = false
        }
    }

    MorphingPlayerSheetHost(
        expanded = playerExpanded && playbackController != null,
        onExpandedChange = { playerExpanded = it },
        modifier = modifier,
        backdrop = {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(drawerOpen) {
                if (!drawerOpen) {
                    detectVerticalDragGestures(
                        onDragStart = { dragAccum = 0f },
                        onDragEnd = { dragAccum = 0f },
                        onVerticalDrag = { _, dragAmount ->
                            dragAccum += dragAmount
                            if (dragAccum < -90f) {
                                dragAccum = 0f
                                drawerOpen = true
                            }
                        },
                    )
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // 1. Borderless Pixel At a Glance
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            dateLabel,
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Normal,
                        )
                        Text(
                            "${if (cfg.haConfigured) "● Home connected" else "Standalone"}  •  $aiLabel",
                            color = if (cfg.haConfigured) Color(0xFF6EE7B7) else Color(0xCCFFFFFF),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PhoneTopCircle(Icons.Default.Hub, "Media Hub", onOpenMediaHub)
                        PhoneTopCircle(Icons.Default.Settings, "Settings", onOpenSettings)
                    }
                }
                NowPlayingPill(onOpenMediaHub = onOpenMediaHub)
            }

            // 2. Multi-page Pixel 4x4 Workspace
            BoxWithConstraints(
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            ) {
                val safePagerHeight = maxHeight
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (safePagerHeight > 40.dp) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        ) { pageIdx ->
                            if (pageIdx == 0) {
                                val phoneCards = remember(apps, cfg) {
                                    de.faserf.common.SmartFeedEngine.buildLocalFeed(
                                        cfg = cfg,
                                        isPhone = true,
                                        installedPackages = apps.map { it.packageName }.toSet(),
                                    )
                                }
                                PixelPhoneWidgetsPage(
                                    cards = phoneCards,
                                    onOpenHa = {
                                        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                            app.flick.tv.EcosystemOverlay.LauncherThreeWay,
                                        )
                                    },
                                    onOpenMedia = onOpenMediaHub,
                                    onOpenRemote = {
                                        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                            app.flick.tv.EcosystemOverlay.TvRemote,
                                        )
                                    },
                                    onSnoozeAlert = { eid -> de.faserf.common.HaAlertInterpreter.snooze(eid) },
                                )
                            } else {
                                val pageItems = pages.getOrNull(pageIdx - 1).orEmpty()
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
                                ) {
                                    pageItems.chunked(4).forEach { row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                        ) {
                                            row.forEach { entry ->
                                                PixelAdaptiveIcon(
                                                    entry = entry,
                                                    showLabel = true,
                                                    onClick = { onLaunchApp(entry) },
                                                    onLongClick = { actionTarget = entry },
                                                )
                                            }
                                            repeat(4 - row.size) { Spacer(Modifier.size(74.dp)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Page indicator dots (first dot = Widgets page)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(pages.size + 1) { idx ->
                            val active = pagerState.currentPage == idx
                            Box(
                                Modifier
                                    .padding(horizontal = 4.dp)
                                    .size(if (active) 7.dp else 5.dp)
                                    .clip(CircleShape)
                                    .background(if (active) Color.White else Color(0x66FFFFFF)),
                            )
                        }
                    }
                }
            }

            // 3. Conditional ImmersiveMiniPlayer + Quick Glass Pill + Persistent 5-slot Hotseat + Floating Pixel QSB
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (playbackController != null) {
                    ImmersiveMiniPlayer(
                        controller = playbackController,
                        tier = glassTier,
                        onExpand = { playerExpanded = true },
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .background(Color(0x661E293B))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QuickGlassChip(Icons.Default.SettingsRemote, "TV Remote") {
                        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                            app.flick.tv.EcosystemOverlay.TvRemote,
                        )
                    }
                    if (cfg.haConfigured) {
                        QuickGlassChip(Icons.Default.Lightbulb, "Home") {
                            (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.openOverlay(
                                app.flick.tv.EcosystemOverlay.LauncherThreeWay,
                            )
                        }
                    }
                    QuickGlassChip(Icons.Default.AutoAwesome, aiLabel) {
                        DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    hotseatApps.forEach { entry ->
                        PixelAdaptiveIcon(
                            entry = entry,
                            showLabel = false,
                            onClick = { onLaunchApp(entry) },
                            onLongClick = { actionTarget = entry },
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .background(Color(0xB31E293B))
                        .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .padding(start = 16.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Default.Search,
                        "Search apps",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp).clickable { drawerOpen = true },
                    )
                    Text(
                        "Search apps & home",
                        color = Color(0xCCFFFFFF),
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f).clickable { drawerOpen = true },
                    )
                    Icon(
                        Icons.Default.QrCode2,
                        "QR Sign-In",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(21.dp).clickable(onClick = onOpenQrLogin),
                    )
                    Icon(
                        Icons.Default.Mic,
                        "Voice",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(21.dp).clickable {
                            DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes)
                        },
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable { DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            "AI ($aiLabel)",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // 4. All Apps Drawer
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it },
            exit = slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { it },
        ) {
            PixelPhoneDrawer(
                apps = apps,
                suggestedApps = suggestedApps,
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                onLaunch = { entry ->
                    searchQuery = ""
                    drawerOpen = false
                    onLaunchApp(entry)
                },
                onSmartAction = {
                    searchQuery = ""
                    drawerOpen = false
                    onOpenHermes()
                },
                onLongPress = { entry -> actionTarget = entry },
                onClose = {
                    searchQuery = ""
                    drawerOpen = false
                },
            )
        }

        // 5. Long-Press App Context Sheet
        actionTarget?.let { target ->
            val currentHotseat = hotseatApps.map { it.packageName }
            val currentHome = homeApps.map { it.packageName }
            val isHome = target.packageName in currentHome
            val isHotseat = target.packageName in currentHotseat
            PixelAppActionSheet(
                app = target,
                isPinnedHome = isHome,
                isPinnedHotseat = isHotseat,
                onToggleHome = {
                    val next = if (isHome) currentHome - target.packageName else currentHome + target.packageName
                    configStore.update { it.copy(phoneHomePackages = next.joinToString(",")) }
                },
                onToggleHotseat = {
                    val next = if (isHotseat) {
                        currentHotseat - target.packageName
                    } else {
                        (listOf(target.packageName) + currentHotseat).take(5)
                    }
                    configStore.update { it.copy(phoneHotseatPackages = next.joinToString(",")) }
                },
                onAppInfo = { PixelPhoneDefaults.openAppInfo(context, target.packageName) },
                onUninstall = { PixelPhoneDefaults.uninstallApp(context, target.packageName) },
                onDismiss = { actionTarget = null },
            )
        }
    }
        },
        sheet = {
            if (playbackController != null) {
                ImmersivePlayerOverlay(
                    controller = playbackController,
                    tier = glassTier,
                    onCollapse = { playerExpanded = false },
                )
            }
        },
    )
}

@Composable
private fun QuickGlassChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
            .background(Color(0x440F172A))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, label, tint = Color(0xFFE2E8F0), modifier = Modifier.size(14.dp))
        Text(label, color = Color(0xFFF1F5F9), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun PhoneTopCircle(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color(0x440F172A))
            .border(1.dp, Color(0x28FFFFFF), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}
