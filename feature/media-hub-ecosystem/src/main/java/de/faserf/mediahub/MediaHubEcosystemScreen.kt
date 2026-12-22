package de.faserf.mediahub

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.launch

/**
 * Hybrid Media Hub Virtual App screen:
 * - Native Compose TV rows for Jellyfin Continue Watching, Jellyfin IPTV & Seerr (zero Plex).
 * - Fallback WebView strictly for the Extension Store & provider OIDC login (`revera://auth-callback`).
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
    var tab by remember { mutableStateOf("native") }
    var jfItems by remember { mutableStateOf<List<EcosystemMediaItem>>(emptyList()) }
    var iptv by remember { mutableStateOf<List<IptvChannelItem>>(emptyList()) }
    var seerr by remember { mutableStateOf<List<SeerrDiscoverItem>>(emptyList()) }
    var statusMsg by remember { mutableStateOf("") }

    LaunchedEffect(configStore.current.mediaHubUrl) {
        jfItems = client.fetchJellyfinContinueWatching()
        iptv = client.fetchIptvChannels()
        seerr = client.fetchSeerrDiscover()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color(0xFF07070B))
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Media Hub", style = MaterialTheme.typography.headlineMedium, color = androidx.compose.ui.graphics.Color.White)
            Button(onClick = { tab = "native" }) { Text("Jellyfin / IPTV / Seerr") }
            Button(onClick = { tab = "webview" }) { Text("Extensions & Provider Login") }
            Button(onClick = onBack) { Text("Back") }
        }
        if (statusMsg.isNotBlank()) Text(statusMsg, color = androidx.compose.ui.graphics.Color(0xFF38BDF8))

        if (tab == "webview") {
            val url = configStore.current.mediaHubUrl
            if (url.isBlank()) {
                Text("Media Hub URL not yet discovered via MQTT/mDNS.", color = androidx.compose.ui.graphics.Color.White)
            } else {
                MediaHubFallbackWebView(url = url, modifier = Modifier.fillMaxSize())
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text("Jellyfin Continue Watching (${jfItems.size})", color = androidx.compose.ui.graphics.Color.White) }
                items(jfItems, key = { "jf_${it.id}" }) { itm ->
                    Button(onClick = { onPlayStream(itm.title, itm.streamUrl) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${itm.title} — ${itm.subtitle}")
                    }
                }
                item { Text("Jellyfin IPTV Live TV (${iptv.size})", color = androidx.compose.ui.graphics.Color.White) }
                items(iptv, key = { "ip_${it.id}" }) { ch ->
                    Button(onClick = { onPlayStream(ch.name, ch.streamUrl) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${ch.number} ${ch.name} — ${ch.currentProgram}")
                    }
                }
                item { Text("Seerr Discover & Request (${seerr.size})", color = androidx.compose.ui.graphics.Color.White) }
                items(seerr, key = { "sr_${it.id}" }) { s ->
                    Button(
                        onClick = {
                            scope.launch {
                                val ok = client.submitSeerrRequest(s)
                                statusMsg = if (ok) "Requested: ${s.title}" else "Request failed for ${s.title}"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("${s.title} (${s.mediaType})") }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { launchApp(context, configStore.current.smartTubePackage) }) { Text("Open SmartTube") }
                        Button(onClick = { launchApp(context, configStore.current.plezyPackage) }) { Text("Open Plezy") }
                    }
                }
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
                setBackgroundColor(Color.parseColor("#07070B"))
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
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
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
