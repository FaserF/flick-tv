// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.faserf.shorts.ShortProvider

/**
 * Isolated opt-in login dialog for Instagram Reels & TikTok.
 * Captures session cookies into [EncryptedProviderSessionVault] only on user confirmation
 * and clears temporary WebView cookie state afterwards.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProviderLoginWebViewSheet(
    provider: ShortProvider,
    onCookiesCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val loginUrl = when (provider) {
        ShortProvider.INSTAGRAM -> "https://www.instagram.com/accounts/login/"
        ShortProvider.TIKTOK -> "https://www.tiktok.com/login"
        ShortProvider.YOUTUBE -> "https://accounts.google.com/"
    }
    val cookieDomain = when (provider) {
        ShortProvider.INSTAGRAM -> "https://www.instagram.com"
        ShortProvider.TIKTOK -> "https://www.tiktok.com"
        ShortProvider.YOUTUBE -> "https://www.youtube.com"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                    Text(
                        text = "${provider.displayName} Login",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Button(
                        onClick = {
                            val cm = CookieManager.getInstance()
                            val cookies = cm.getCookie(cookieDomain).orEmpty()
                            if (cookies.isNotBlank()) onCookiesCaptured(cookies)
                            cookies.split(';').forEach { pair ->
                                val name = pair.substringBefore('=').trim()
                                if (name.isNotEmpty()) {
                                    cm.setCookie(cookieDomain, "$name=; Max-Age=0; Path=/")
                                }
                            }
                            cm.flush()
                            onDismiss()
                        },
                    ) {
                        Text("Save")
                    }
                }
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean = false
                            }
                            loadUrl(loginUrl)
                        }
                    },
                    onRelease = { it.stopLoading(); it.destroy() },
                )
            }
        }
    }
}
