package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import coil.compose.AsyncImage
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SmartFeedEngine
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyRowItems
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * True Pixel Launcher 17-inspired Smartphone Home Shell:
 * - At a Glance (Smartspace) header (date, weather, active Media Hub/Now Playing)
 * - 4x5 Home App Grid (with Virtual Apps: Launcher, Media Hub, HA, Hermes)
 * - 5-icon persistent Hotseat dock
 * - Bottom frosted glass QSB Search Pill (Search, Mic, QR/SSO, configurable Gemini/Hermes AI button)
 * - Slide-up All Apps Drawer with predicted row + alphabetical grid
 */
@Composable
fun PixelPhoneShell(
    apps: List<AppEntry>,
    configStore: EcosystemConfigStore,
    onLaunchApp: (AppEntry) -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cfg = configStore.current
    var drawerOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var dateLabel by remember { mutableStateOf(SimpleDateFormat("EEEE, d MMM", Locale.getDefault()).format(Date())) }
    var timeLabel by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            dateLabel = SimpleDateFormat("EEEE, d MMM", Locale.getDefault()).format(Date())
            timeLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(15_000L)
        }
    }
    val gridApps = remember(apps) { apps.take(16) }
    val hotseatApps = remember(apps) { apps.take(5) }
    val predictedApps = remember(apps) { apps.take(4) }
    val installedPkgs = remember(apps) { apps.map { it.packageName }.toSet() }
    val smartCards = remember(cfg, installedPkgs) { SmartFeedEngine.buildLocalFeed(cfg, isPhone = true, installedPackages = installedPkgs) }
    val filteredDrawerApps = remember(apps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) apps else apps.filter { it.name.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
    }
    val aiLabel = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Gemini" else "Hermes"

    Box(modifier = modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // 1. At a Glance (Smartspace) + Quick Status
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(dateLabel, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "$timeLabel  •  ${if (cfg.haConfigured) "HA Connected" else "Standalone"}  •  AI: $aiLabel",
                            color = Color(0xCCCBD5E1),
                            fontSize = 13.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PhoneGlassCircle(Icons.Default.Hub, "Media Hub", onOpenMediaHub)
                        PhoneGlassCircle(Icons.Default.Settings, "Settings", onOpenSettings)
                    }
                }
                NowPlayingPill(onOpenMediaHub = onOpenMediaHub)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lazyRowItems(smartCards, key = { it.id }) { card ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                                .background(M3ExpressiveTokens.GlassFill)
                                .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                                .clickable {
                                    when (card.actionType) {
                                        "tab_media" -> onOpenMediaHub()
                                        "tab_hermes" -> onOpenHermes()
                                        "qr_login" -> onOpenQrLogin()
                                        "settings" -> onOpenSettings()
                                        "app" -> apps.firstOrNull { it.packageName == card.target }?.let(onLaunchApp)
                                        else -> onOpenHermes()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(card.badge, color = M3ExpressiveTokens.AccentPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Text(card.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // 2. 4-Column Home Grid
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f).padding(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(gridApps, key = { it.packageName }) { entry ->
                    PhoneAppIcon(entry) { onLaunchApp(entry) }
                }
            }

            // 3. Hotseat (5-icon dock) + Bottom QSB Search Pill with AI button
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0x440F172A))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(24.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    hotseatApps.forEach { entry ->
                        PhoneAppIcon(entry, showLabel = false) { onLaunchApp(entry) }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x880F172A))
                        .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp),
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
                        "Search apps & home…",
                        color = Color(0xFFCBD5E1),
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f).clickable { drawerOpen = true },
                    )
                    Icon(
                        Icons.Default.Apps,
                        "App drawer",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(22.dp).clickable { drawerOpen = true },
                    )
                    Icon(
                        Icons.Default.QrCode2,
                        "QR SSO Sign-In",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(22.dp).clickable { onOpenQrLogin() },
                    )
                    Icon(
                        Icons.Default.Mic,
                        "Voice",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(22.dp).clickable {
                            DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes)
                        },
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF38BDF8))
                            .clickable { DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.AutoAwesome, "AI ($aiLabel)", tint = Color(0xFF020617), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // 4. Slide-up All Apps Drawer with real-time search & predicted top row
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xF00B1220), Color(0xFA020617))))
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("All Apps (${filteredDrawerApps.size})", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    PhoneGlassCircle(Icons.Default.Close, "Close") { searchQuery = ""; drawerOpen = false }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x661E293B))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Search, null, tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                    Box(Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) Text("Filter installed apps…", color = Color(0xFF94A3B8), fontSize = 14.sp)
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            cursorBrush = SolidColor(Color(0xFF38BDF8)),
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(Icons.Default.Close, "Clear", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp).clickable { searchQuery = "" })
                    }
                }
                if (searchQuery.isBlank() && predictedApps.isNotEmpty()) {
                    Text("Suggested", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusLg))
                            .background(M3ExpressiveTokens.GlassFillSubtle)
                            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusLg))
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        predictedApps.forEach { entry ->
                            PhoneAppIcon(entry) {
                                searchQuery = ""
                                drawerOpen = false
                                onLaunchApp(entry)
                            }
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(filteredDrawerApps, key = { "drawer_${it.packageName}" }) { entry ->
                        PhoneAppIcon(entry) {
                            searchQuery = ""
                            drawerOpen = false
                            onLaunchApp(entry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneAppIcon(entry: AppEntry, showLabel: Boolean = true, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x551E293B))
                .border(BorderStroke(1.dp, Color(0x28FFFFFF)), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.artwork != null) {
                AsyncImage(
                    model = entry.artwork,
                    contentDescription = entry.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(entry.name.take(1).uppercase(), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (showLabel) {
            Text(
                entry.name,
                color = Color.White,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(68.dp),
            )
        }
    }
}

@Composable
private fun PhoneGlassCircle(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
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
