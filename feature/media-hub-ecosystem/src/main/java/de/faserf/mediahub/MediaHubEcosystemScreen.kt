package de.faserf.mediahub

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Web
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.launch

private enum class MediaHubSubTab(val label: String, val icon: ImageVector) {
    Discover("Discover", Icons.Default.Movie),
    Iptv("Live TV / IPTV", Icons.Default.LiveTv),
    Seerr("Seerr Requests", Icons.Default.AutoAwesome),
    Audio("Audio & DJ Mix", Icons.Default.GraphicEq),
    Extensions("Extensions", Icons.Default.Web),
}

/**
 * Google TV-OS caliber Media Hub screen:
 * - Native carousels for Jellyfin Continue Watching, IPTV Live TV, Seerr 2:3 posters.
 * - Native Revera Audio Engine controls (Crossfade 0-12s, DJ AutoMix, Gapless Preload, Normalize).
 * - Fallback WebView strictly for Extension Store & OIDC provider login.
 */
@Composable
fun MediaHubEcosystemScreen(
    configStore: EcosystemConfigStore,
    onPlayStream: (title: String, url: String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { MediaHubEcosystemClient(configStore) }
    var tab by remember { mutableStateOf(MediaHubSubTab.Discover) }
    var jfItems by remember { mutableStateOf<List<EcosystemMediaItem>>(emptyList()) }
    var iptv by remember { mutableStateOf<List<IptvChannelItem>>(emptyList()) }
    var seerr by remember { mutableStateOf<List<SeerrDiscoverItem>>(emptyList()) }
    var audioPrefs by remember {
        mutableStateOf(
            MediaHubAudioPrefs(
                crossfadeSeconds = configStore.current.crossfadeSeconds,
                djMixEnabled = configStore.current.djMixEnabled,
                gaplessPreload = configStore.current.gaplessPreload,
                normalizeVolume = configStore.current.normalizeVolume,
            ),
        )
    }
    var statusMsg by remember { mutableStateOf("") }

    LaunchedEffect(configStore.current.mediaHubUrl) {
        jfItems = client.fetchJellyfinContinueWatching()
        iptv = client.fetchIptvChannels()
        seerr = client.fetchSeerrDiscover()
        client.fetchAudioPrefs()?.let { audioPrefs = it }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = 84.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Movies & TV", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("Jellyfin, Live TV / IPTV, Seerr requests & Revera Audio Engine (Crossfade & DJ AutoMix).", color = Color(0xCCCBD5E1), fontSize = 13.sp)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MediaHubSubTab.entries.forEach { t ->
                val active = tab == t
                Surface(
                    onClick = { tab = t },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) Color(0xFF38BDF8) else Color(0x551E293B),
                        contentColor = if (active) Color(0xFF020617) else Color(0xFFE2E8F0),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(t.icon, null, modifier = Modifier.size(16.dp))
                        Text(t.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Box(Modifier.weight(1f))
            if (statusMsg.isNotBlank()) {
                Text(statusMsg, color = Color(0xFF38BDF8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        AnimatedContent(
            targetState = tab,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            modifier = Modifier.weight(1f),
            label = "MediaHubTab",
        ) { current ->
            when (current) {
                MediaHubSubTab.Discover -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    item {
                        SectionHeader("Continue Watching (Jellyfin)", "${jfItems.size} items")
                        if (jfItems.isEmpty()) {
                            EmptyStateCard("No Jellyfin Continue Watching items yet. Verify Media Hub Edge & Jellyfin URL in Settings.")
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                                items(jfItems, key = { it.id }) { itm ->
                                    MediaPosterWideCard(
                                        title = itm.title,
                                        subtitle = itm.subtitle,
                                        imageUrl = itm.imageUrl,
                                        progress = itm.progress,
                                        badge = "JELLYFIN",
                                        onClick = { onPlayStream(itm.title, itm.streamUrl) },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        SectionHeader("Quick Launch", "Native TV Players")
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            QuickAppCard("SmartTube", "Ad-free YouTube TV", Icons.Default.PlayArrow, Color(0xFFEF4444)) {
                                launchApp(context, configStore.current.smartTubePackage)
                            }
                            QuickAppCard("Plezy", "Direct Play Media Client", Icons.Default.Tv, Color(0xFFF59E0B)) {
                                launchApp(context, configStore.current.plezyPackage)
                            }
                            QuickAppCard("Audio & DJ Mix", "Crossfade ${audioPrefs.crossfadeSeconds}s · ${if (audioPrefs.djMixEnabled) "DJ On" else "DJ Off"}", Icons.Default.QueueMusic, Color(0xFF38BDF8)) {
                                tab = MediaHubSubTab.Audio
                            }
                        }
                    }
                }
                MediaHubSubTab.Iptv -> LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item { SectionHeader("Jellyfin IPTV Live TV", "${iptv.size} channels") }
                    if (iptv.isEmpty()) {
                        item { EmptyStateCard("No IPTV channels returned from Media Hub yet. Ensure Live TV tuner is enabled in Jellyfin.") }
                    } else {
                        items(iptv.chunked(3)) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                row.forEach { ch ->
                                    IptvChannelCard(ch, Modifier.weight(1f)) { onPlayStream(ch.name, ch.streamUrl) }
                                }
                                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                MediaHubSubTab.Seerr -> LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item { SectionHeader("Seerr Trending & Requests", "${seerr.size} titles") }
                    if (seerr.isEmpty()) {
                        item { EmptyStateCard("No Seerr items yet. Configure Seerr URL & API key in Media Hub Edge or Settings.") }
                    } else {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                                items(seerr, key = { it.id }) { s ->
                                    SeerrPosterCard(s) {
                                        scope.launch {
                                            val ok = client.submitSeerrRequest(s)
                                            statusMsg = if (ok) "Requested: ${s.title}" else "Request failed: ${s.title}"
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                MediaHubSubTab.Audio -> AudioMixPanel(
                    prefs = audioPrefs,
                    onUpdate = { next ->
                        audioPrefs = next
                        scope.launch {
                            val synced = client.pushAudioPrefs(next)
                            statusMsg = if (synced) "Synced to Media Hub" else "Saved locally"
                        }
                    },
                )
                MediaHubSubTab.Extensions -> {
                    val url = configStore.current.mediaHubUrl
                    if (url.isBlank()) EmptyStateCard("Media Hub URL not yet discovered via MQTT/mDNS.")
                    else MediaHubFallbackWebView(url = url, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)))
                }
            }
        }
    }
}

@Composable
private fun AudioMixPanel(prefs: MediaHubAudioPrefs, onUpdate: (MediaHubAudioPrefs) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionHeader("Revera Audio Engine", "Crossfade, DJ AutoMix & Gapless Sync")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AudioSettingCard(
                title = "Crossfade Duration",
                value = "${prefs.crossfadeSeconds}s",
                subtitle = "Press OK to cycle (0s / 2s / 4s / 6s / 8s / 12s)",
                accent = Color(0xFF38BDF8),
                modifier = Modifier.weight(1f),
            ) {
                val steps = listOf(0, 2, 4, 6, 8, 12)
                val next = steps[(steps.indexOf(prefs.crossfadeSeconds) + 1) % steps.size]
                onUpdate(prefs.copy(crossfadeSeconds = next))
            }
            AudioSettingCard(
                title = "DJ AutoMix",
                value = if (prefs.djMixEnabled) "Active" else "Off",
                subtitle = "Smart BPM & energy-matched transitions",
                accent = if (prefs.djMixEnabled) Color(0xFF22C55E) else Color(0xFF64748B),
                modifier = Modifier.weight(1f),
            ) {
                onUpdate(prefs.copy(djMixEnabled = !prefs.djMixEnabled))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AudioSettingCard(
                title = "Gapless Preload",
                value = if (prefs.gaplessPreload) "Enabled" else "Off",
                subtitle = "Prefetch next track before current track ends",
                accent = if (prefs.gaplessPreload) Color(0xFF2DD4BF) else Color(0xFF64748B),
                modifier = Modifier.weight(1f),
            ) {
                onUpdate(prefs.copy(gaplessPreload = !prefs.gaplessPreload))
            }
            AudioSettingCard(
                title = "Volume Normalization",
                value = if (prefs.normalizeVolume) "Enabled" else "Off",
                subtitle = "Keep consistent loudness across albums & mixes",
                accent = if (prefs.normalizeVolume) Color(0xFF818CF8) else Color(0xFF64748B),
                modifier = Modifier.weight(1f),
            ) {
                onUpdate(prefs.copy(normalizeVolume = !prefs.normalizeVolume))
            }
        }
    }
}

@Composable
private fun AudioSettingCard(title: String, value: String, subtitle: String, accent: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xAA0F172A), focusedContainerColor = Color(0xFF1E293B)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.25f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = Color(0xFF94A3B8), fontSize = 12.sp)
            Text(value, color = accent, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFFCBD5E1), fontSize = 12.sp, maxLines = 2)
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Medium)
        Text(count, color = Color(0xFF7DD3FC), fontSize = 12.sp, modifier = Modifier.background(Color(0x3338BDF8), RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

@Composable
private fun EmptyStateCard(text: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x520F172A)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp)).padding(20.dp),
    ) { Text(text, color = Color(0xFFCBD5E1), fontSize = 13.sp) }
}

@Composable
private fun MediaPosterWideCard(title: String, subtitle: String, imageUrl: String, progress: Float, badge: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF0F172A)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = Modifier.width(240.dp).aspectRatio(16f / 9f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (imageUrl.isNotBlank()) AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.6f).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE020617)))))
            Text(badge, fontSize = 10.sp, color = Color(0xFF020617), fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0xFF38BDF8), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                if (subtitle.isNotBlank()) Text(subtitle, color = Color(0xFFCBD5E1), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress > 0f && progress < 1f) {
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f), CircleShape)) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color(0xFF38BDF8), CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
private fun IptvChannelCard(ch: IptvChannelItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(84.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xAA0F172A), focusedContainerColor = Color(0xFF1E293B)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ch.logoUrl.isNotBlank()) AsyncImage(model = ch.logoUrl, contentDescription = ch.name, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
            Column(Modifier.weight(1f)) {
                Text("${ch.number}  ${ch.name}", color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(ch.currentProgram.ifBlank { "Live TV" }, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SeerrPosterCard(item: SeerrDiscoverItem, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF0F172A)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = Modifier.width(150.dp).aspectRatio(2f / 3f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (item.posterUrl.isNotBlank()) AsyncImage(model = item.posterUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.45f).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE020617)))))
            val chipLabel = when (item.status) { 5 -> "AVAILABLE"; 2, 3 -> "REQUESTED"; else -> "REQUEST" }
            val chipColor = when (item.status) { 5 -> Color(0xFF22C55E); 2, 3 -> Color(0xFFF59E0B); else -> Color(0xFF38BDF8) }
            Text(chipLabel, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF020617), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(chipColor, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
            Text(item.title, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
    }
}

@Composable
private fun QuickAppCard(title: String, subtitle: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xAA0F172A), focusedContainerColor = Color(0xFF1E293B)),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, accent), shape = RoundedCornerShape(14.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = Modifier.width(240.dp).height(88.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(accent.copy(alpha = 0.2f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(24.dp))
            }
            Column {
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun launchApp(context: android.content.Context, pkg: String) {
    val intent = context.packageManager.getLeanbackLaunchIntentForPackage(pkg)
        ?: context.packageManager.getLaunchIntentForPackage(pkg)
        ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MediaHubFallbackWebView(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.parseColor("#07070B"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun openExternalAuth(authUrl: String) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                    },
                    "ReveraNative",
                )
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val reqUri = request?.url ?: return false
                        if (reqUri.path?.contains("/oidc/authorize") == true) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, reqUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            return true
                        }
                        return false
                    }
                }
                loadUrl(url)
            }
        },
    )
}
