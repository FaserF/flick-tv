// SPDX-License-Identifier: MIT
package de.faserf.integrations.virtualandroid

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.faserf.common.EcosystemConfigStore
import de.faserf.integration.HaPanelAuthBridge
import kotlinx.coroutines.launch

/**
 * Hybrid M3 Expressive Virtual Android screen:
 * collapsible native status/action bar + embedded persistent-cookie PWA WebView
 * + bottom sheets for App Launcher, Notification Inbox, Quick Controls & Clipboard Sync.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VirtualAndroidScreen(
    configStore: EcosystemConfigStore,
    initialPackage: String? = null,
    initialTab: String? = null,
    onOpenMailHub: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by configStore.state.collectAsState()
    val client = remember(cfg.virtualAndroidUrl, cfg.virtualAndroidApiToken) {
        VirtualAndroidApiClient({ cfg.virtualAndroidUrl }, { cfg.virtualAndroidApiToken })
    }
    val haBridge = remember(cfg.haUrl, cfg.haPublicUrl, cfg.haToken) {
        HaPanelAuthBridge({ cfg.haUrl.ifBlank { cfg.haPublicUrl } }, { cfg.haToken })
    }

    var status by remember { mutableStateOf<VirtualAndroidStatus?>(null) }
    var apps by remember { mutableStateOf<List<VirtualAndroidApp>>(emptyList()) }
    var notifications by remember { mutableStateOf<List<VirtualAndroidNotification>>(emptyList()) }
    var mailBadge by remember { mutableStateOf<VirtualAndroidMailHubBadge?>(null) }
    var fullscreen by remember { mutableStateOf(false) }
    var showAppsSheet by remember { mutableStateOf(initialTab == "apps") }
    var showNotifSheet by remember { mutableStateOf(initialTab == "notifications") }
    var showControlsSheet by remember { mutableStateOf(initialTab == "controls") }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun refreshMetadata() {
        if (!client.isConfigured()) return
        scope.launch {
            client.fetchStatus().onSuccess { status = it }
            client.fetchApps().onSuccess { apps = it }
            val allow = VirtualAndroidFilters.parseAllowlist(cfg.virtualAndroidNotificationAllowlist)
            client.fetchNotifications(allow.ifEmpty { null }).onSuccess { notifications = it }
            if (cfg.virtualAndroidMailHubBadgeEnabled && haBridge.isReady()) {
                mailBadge = VirtualAndroidConnector.fetchMailHubBadge(haBridge)
            }
        }
    }

    LaunchedEffect(cfg.virtualAndroidUrl, cfg.virtualAndroidApiToken, initialPackage) {
        if (!initialPackage.isNullOrBlank() && client.isConfigured()) {
            client.launchApp(initialPackage)
        }
        refreshMetadata()
    }

    val url = client.baseUrl()
    if (!cfg.virtualAndroidEnabled || url.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Virtual Android is disabled", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text(
                    "Enable Virtual Android and set your server URL in Settings → Servers.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(visible = !fullscreen) {
                Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.background) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(start = 6.dp, end = 6.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    when (status?.adbConnected) {
                                        true -> MaterialTheme.colorScheme.secondary
                                        false -> MaterialTheme.colorScheme.error
                                        null -> MaterialTheme.colorScheme.tertiary
                                    },
                                ),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Virtual Android",
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Text(
                                text = status?.foregroundLabel?.ifBlank { "Online" } ?: "PWA",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (mailBadge != null && onOpenMailHub != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (mailBadge!!.keepaliveAlert) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clickable { onOpenMailHub() },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.Mail, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                    Text(mailBadge!!.label, style = MaterialTheme.typography.labelSmall, color = Color.White)
                                }
                            }
                        }
                        IconButton(onClick = { showAppsSheet = true; refreshMetadata() }) {
                            Icon(Icons.Rounded.Apps, contentDescription = "Apps", tint = Color.White)
                        }
                        IconButton(onClick = { showNotifSheet = true; refreshMetadata() }) {
                            BadgedBox(
                                badge = {
                                    if (notifications.isNotEmpty()) {
                                        Badge { Text(notifications.size.coerceAtMost(99).toString()) }
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Notifications, contentDescription = "Notifications", tint = Color.White)
                            }
                        }
                        IconButton(onClick = { showControlsSheet = true }) {
                            Icon(Icons.Rounded.Tune, contentDescription = "Controls", tint = Color.White)
                        }
                        IconButton(onClick = { webViewRef?.reload(); refreshMetadata() }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reload", tint = Color.White)
                        }
                        IconButton(onClick = { fullscreen = true }) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen", tint = Color.White)
                        }
                        if (onClose != null) {
                            IconButton(onClick = onClose) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                            }
                        }
                    }
                }
            }
            if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#0A0F1A"))
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.databaseEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        settings.mediaPlaybackRequiresUserGesture = false
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, pageUrl: String?) {
                                super.onPageFinished(view, pageUrl)
                                CookieManager.getInstance().flush()
                            }
                        }
                        setOnKeyListener { _, keyCode, event ->
                            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN && canGoBack()) {
                                goBack()
                                true
                            } else {
                                false
                            }
                        }
                        loadUrl(url)
                        webViewRef = this
                    }
                },
                onRelease = { it.stopLoading(); it.destroy(); if (webViewRef === it) webViewRef = null },
            )
        }

        if (fullscreen) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clickable { fullscreen = false },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.67f),
            ) {
                Icon(
                    Icons.Rounded.FullscreenExit,
                    contentDescription = "Exit fullscreen",
                    tint = Color.White,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }

    if (showAppsSheet) {
        VirtualAndroidAppsSheet(
            apps = apps,
            onDismiss = { showAppsSheet = false },
            onLaunch = { app ->
                showAppsSheet = false
                scope.launch {
                    client.launchApp(app.packageName)
                        .onSuccess {
                            Toast.makeText(context, "Launched ${app.label}", Toast.LENGTH_SHORT).show()
                            refreshMetadata()
                        }
                        .onFailure { Toast.makeText(context, "Launch failed: ${it.message}", Toast.LENGTH_SHORT).show() }
                }
            },
        )
    }

    if (showNotifSheet) {
        VirtualAndroidNotificationsSheet(
            notifications = notifications,
            onDismiss = { showNotifSheet = false },
            onOpenApp = { pkg ->
                showNotifSheet = false
                scope.launch { client.launchApp(pkg); refreshMetadata() }
            },
            onDismissRemote = { notif ->
                scope.launch {
                    client.dismissNotification(notif.key)
                    notifications = notifications.filterNot { it.key == notif.key }
                }
            },
        )
    }

    if (showControlsSheet) {
        VirtualAndroidControlsSheet(
            onDismiss = { showControlsSheet = false },
            onAction = { action ->
                scope.launch {
                    client.sendAction(action)
                        .onFailure { Toast.makeText(context, "Action failed: ${it.message}", Toast.LENGTH_SHORT).show() }
                }
            },
            onPushClipboard = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                } else {
                    scope.launch {
                        client.setClipboard(text)
                            .onSuccess { Toast.makeText(context, "Sent to Virtual Android", Toast.LENGTH_SHORT).show() }
                            .onFailure { Toast.makeText(context, "Clipboard failed: ${it.message}", Toast.LENGTH_SHORT).show() }
                    }
                }
            },
            onPullClipboard = {
                scope.launch {
                    client.getClipboard()
                        .onSuccess { remote ->
                            if (remote.isBlank()) {
                                Toast.makeText(context, "Remote clipboard is empty", Toast.LENGTH_SHORT).show()
                            } else {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Virtual Android", remote))
                                Toast.makeText(context, "Copied from Virtual Android", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .onFailure { Toast.makeText(context, "Fetch failed: ${it.message}", Toast.LENGTH_SHORT).show() }
                }
            },
        )
    }
}
