// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.appstore.AppStoreScreen
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.googlehome.GoogleHomeScreen
import de.faserf.messaginghub.MessagingInboxScreen
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.streaminghub.StreamingHubScreen
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Compact horizontal shelf renderer for native plugin-contributed [PluginShelf]s
 * (`streaming-hub`, `messaging-hub`, `app-store`, `google-home`).
 */
@Composable
fun PluginShelvesSection(
    shelves: List<PluginShelf>,
    isTv: Boolean,
    horizontalPadding: Dp = 12.dp,
    onOpenDeepLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nonEmpty = shelves.filter { it.items.isNotEmpty() }
    if (nonEmpty.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        nonEmpty.forEach { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = shelf.title,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = if (isTv) 16.sp else 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = horizontalPadding),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = horizontalPadding),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shelf.items.take(12), key = { "${shelf.id}:${it.id}" }) { item ->
                        PluginShelfCard(
                            item = item,
                            isTv = isTv,
                            isSquareIcon = shelf.id == "app_store_featured",
                            onClick = { item.deepLink?.takeIf { it.isNotBlank() }?.let(onOpenDeepLink) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginShelfCard(item: PluginShelfItem, isTv: Boolean, isSquareIcon: Boolean = false, onClick: () -> Unit) {
    val hasImage = !item.imageUrl.isNullOrBlank()
    val cardW = if (isTv) 188.dp else if (hasImage) 156.dp else 168.dp
    val imgH = if (isTv) 104.dp else 84.dp
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = Color(0xBA0F172A),
        border = BorderStroke(1.dp, Color(0x24FFFFFF)),
        modifier = Modifier.width(cardW),
    ) {
        Column {
            if (hasImage) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(imgH)
                        .background(Color(if (isSquareIcon) 0xFF111827 else 0xFF1E293B)),
                ) {
                    if (isSquareIcon) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(if (isTv) 62.dp else 52.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        ) {
                            AsyncImage(
                                model = item.imageUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        AsyncImage(
                            model = item.imageUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        item.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                            Text(
                                text = badge,
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xC8020617))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (hasImage) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                item.subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isSquareIcon || !hasImage) {
                    item.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                        Text(
                            text = badge,
                            color = if (badge.equals("ACTIVE", ignoreCase = true)) FaserfDarkColors.Info else Color(0xD9E2E8F0),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (badge.equals("ACTIVE", ignoreCase = true)) Color(0x2E38BDF8) else Color(0x22FFFFFF))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Quick-launch strip for Streaming Hub, App Store, Messages (hidden in Kids mode), and Google Home.
 */
@Composable
internal fun PluginOverlayQuickBar(
    ecoCfg: FaserfRuntimeConfig,
    isKidsMode: Boolean,
    horizontalPadding: Dp = 12.dp,
    onOpenOverlay: (EcosystemOverlay) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (ecoCfg.streamingHubEnabled) {
            QuickHubPill(stringResource(R.string.vapp_streaming_hub_long), Icons.Rounded.PlayCircle) { onOpenOverlay(EcosystemOverlay.StreamingHub) }
        }
        if (ecoCfg.appStoreEnabled) {
            QuickHubPill(stringResource(R.string.vapp_store_long), Icons.Rounded.Apps) { onOpenOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "apps")) }
        }
        if (ecoCfg.messagingHubEnabled && !isKidsMode) {
            QuickHubPill(stringResource(R.string.vapp_messaging_hub_long), Icons.Rounded.Chat) { onOpenOverlay(EcosystemOverlay.MessagingHub()) }
        }
        if (ecoCfg.googleHomeEnabled) {
            QuickHubPill(stringResource(R.string.vapp_google_home_long), Icons.Rounded.Home) { onOpenOverlay(EcosystemOverlay.GoogleHome()) }
        }
    }
}

@Composable
private fun QuickHubPill(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xB80F172A))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = FaserfDarkColors.Info, modifier = Modifier.size(16.dp))
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * Shared overlay renderer for the 4 native plugin screens (`StreamingHub`, `AppStore`,
 * `MessagingHub` with Kids-profile gate, and `GoogleHome`).
 */
@Composable
internal fun PluginFeatureOverlayHost(
    title: String,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().background(M3ExpressiveTokens.SurfaceBase)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = stringResource(R.string.overlay_back), tint = Color.White)
            }
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

@Composable
internal fun PluginOverlayScreenRouter(
    target: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val runtime = ecosystem.pluginRuntime
    androidx.compose.runtime.LaunchedEffect(target) {
        val label = target::class.simpleName.orEmpty()
        de.faserf.common.handoff.UniversalHandoffBridgeHost.instance?.reportActiveContext(label.lowercase(), label)
    }
    when (target) {
        EcosystemOverlay.StreamingHub -> PluginFeatureOverlayHost(stringResource(R.string.vapp_streaming_hub_long), ecosystem, ecoCfg, isTv, onBack) {
            StreamingHubScreen(controller = runtime.streamingHubController, isTv = isTv)
        }
        is EcosystemOverlay.MessagingHub -> PluginFeatureOverlayHost(stringResource(R.string.vapp_messaging_hub_long), ecosystem, ecoCfg, isTv, onBack) {
            val osThreads by runtime.messagingOsDriver.threadsFlow.collectAsState()
            val relayThreads by runtime.messagingRelayDriver.threadsFlow.collectAsState()
            val revealedIds by runtime.messagingHubPlugin.revealedThreadIds.collectAsState()
            val threads = if (osThreads.isNotEmpty() || relayThreads.isNotEmpty() || revealedIds.isNotEmpty()) runtime.messagingThreads() else emptyList()
            val kidsBlocked = runtime.isMessagingKidsBlocked()
            MessagingInboxScreen(
                threads = threads,
                isTvMode = isTv,
                isKidsBlocked = kidsBlocked,
                enableInlineReply = !kidsBlocked,
                initialThreadId = target.initialThreadId,
                onContactsPermissionGranted = { runtime.messagingOsDriver.refreshDeviceContext() },
                onRevealThread = { id -> runtime.messagingHubPlugin.revealThread(id) },
                onSendReply = { id, text ->
                    scope.launch {
                        val res = runtime.messagingHubPlugin.executeAction("reply", mapOf("thread_id" to id, "text" to text))
                        onMessage(res.message)
                    }
                },
                onMarkRead = { id ->
                    scope.launch { runtime.messagingHubPlugin.executeAction("mark_read", mapOf("thread_id" to id)) }
                },
                onOpenConversation = { id ->
                    scope.launch { runtime.messagingHubPlugin.executeAction("open", mapOf("thread_id" to id)) }
                },
            )
        }
        is EcosystemOverlay.GoogleHome -> PluginFeatureOverlayHost(stringResource(R.string.vapp_google_home_long), ecosystem, ecoCfg, isTv, onBack) {
            val locale = ecoCfg.appLanguage.takeIf { it != "system" } ?: "en"
            GoogleHomeScreen(
                driver = runtime.googleHomeRelayDriver,
                controller = runtime.geminiForHomeController,
                isTv = isTv,
                locale = locale,
                initialFocusId = target.initialFocusId,
                initialKind = target.initialKind,
            )
        }
        else -> Unit
    }
}

internal fun dispatchPluginDeepLink(context: android.content.Context, ecosystem: FaserfEcosystemHost, rawUri: String) {
    val clean = rawUri.trim()
    if (clean.isEmpty()) return
    if (clean.startsWith("faserf-app://", ignoreCase = true)) {
        ecosystem.handleIncomingIntent(Intent(Intent.ACTION_VIEW, Uri.parse(clean)))
        return
    }
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { FaserfLogger.w("PluginShelves", "Failed opening plugin link '$clean'", it) }
}
