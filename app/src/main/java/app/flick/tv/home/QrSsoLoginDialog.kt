package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaAuthManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URI
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Real TV SSO & QR Code sign-in modal:
 * - Uses `haPublicUrl` (e.g. Tailnet HTTPS domain) instead of internal LAN IP when configured
 * - Generates a fresh random 6-char pairing code & OAuth state on every open / "New Code" click
 * - Starts an ephemeral local [TvSsoCallbackServer] that receives the OAuth code, exchanges it
 *   for a real Home Assistant token, and offers a mobile fallback form for manual token entry
 */
@Composable
fun QrSsoLoginDialog(
    configStore: EcosystemConfigStore,
    onAuthenticated: (displayName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val auth = remember { HaAuthManager(configStore) }
    val context = LocalContext.current
    val cfg = configStore.current
    val scope = rememberCoroutineScope()
    var retryKey by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Starting secure pairing session…") }
    var userCode by remember { mutableStateOf("") }
    var targetHost by remember { mutableStateOf("") }
    var qrUrl by remember { mutableStateOf("") }
    var fallbackUrl by remember { mutableStateOf("") }
    var secondsLeft by remember { mutableIntStateOf(300) }
    var connectedUser by remember { mutableStateOf<String?>(null) }
    var activeServer by remember { mutableStateOf<TvSsoCallbackServer?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeServer?.close() }
    }

    val qrBitmap = remember(qrUrl) { QrBitmap.generate(qrUrl) }

    LaunchedEffect(retryKey, cfg.haUrl, cfg.haPublicUrl, cfg.mediaHubUrl, cfg.mediaHubPublicUrl) {
        activeServer?.close()
        activeServer = null
        connectedUser = null
        secondsLeft = 300

        val freshCode = auth.generatePairingCode()
        val pkce = auth.generatePkce()
        userCode = freshCode

        val haPublic = cfg.haPublicUrl.trimEnd('/').ifBlank { cfg.haUrl.trimEnd('/') }
        val haExchangeBase = cfg.haUrl.trimEnd('/').ifBlank { haPublic }
        val hubUrl = cfg.mediaHubUrl.trimEnd('/')

        // 1. Optional Media Hub TV pairing endpoint (if supported by backend)
        if (hubUrl.isNotBlank()) {
            val started = auth.startTvQrPairing(hubUrl)
            if (started.isSuccess) {
                val s = started.getOrThrow()
                val hubPublic = cfg.mediaHubPublicUrl.trimEnd('/').ifBlank { hubUrl }
                val rawApprove = s.approveUrl.ifBlank { "$hubPublic/pair?code=${s.userCode}" }
                val approveUrl = rewriteOriginIfNeeded(rawApprove, cfg.mediaHubPublicUrl)
                userCode = s.userCode.ifBlank { freshCode }
                targetHost = safeHost(approveUrl)
                qrUrl = approveUrl
                statusText = "Scan with your phone to sign in to Media Hub & Home Assistant"
                repeat(100) {
                    delay(3_000L)
                    secondsLeft = (secondsLeft - 3).coerceAtLeast(0)
                    val polled = auth.pollTvQrPairing(hubUrl, s.token).getOrNull()
                    if (polled != null) {
                        connectedUser = polled.displayName
                        statusText = "Signed in as ${polled.displayName}"
                        runCatching {
                            de.faserf.common.ServerBootstrapSyncClient.syncAndApply(
                                configStore = configStore,
                                tuningStore = null,
                                isTv = !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
                                force = false,
                            )
                        }
                        onAuthenticated(polled.displayName)
                        return@LaunchedEffect
                    }
                }
                statusText = "Code expired — press New Code to refresh"
                return@LaunchedEffect
            }
        }

        // 2. Direct Home Assistant OAuth2 SSO with ephemeral TV callback server (Tailnet-ready)
        if (haPublic.isNotBlank()) {
            targetHost = safeHost(haPublic)
            lateinit var server: TvSsoCallbackServer
            var computedAuthorizeUrl = ""
            server = TvSsoCallbackServer(
                expectedState = freshCode,
                pairingCode = freshCode,
                authorizeUrlProvider = { computedAuthorizeUrl },
                onCodeReceived = { code ->
                    scope.launch {
                        statusText = "Exchanging authorization code…"
                        val res = auth.exchangeAuthorizationCode(
                            haBaseUrl = haExchangeBase,
                            code = code,
                            clientId = server.baseUrl,
                            codeVerifier = pkce.verifier,
                        )
                        res.fold(
                            onSuccess = { session ->
                                connectedUser = session.displayName
                                statusText = "Signed in as ${session.displayName}"
                                runCatching {
                                    de.faserf.common.ServerBootstrapSyncClient.syncAndApply(
                                        configStore = configStore,
                                        tuningStore = null,
                                        isTv = !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
                                        force = false,
                                    )
                                }
                                onAuthenticated(session.displayName)
                            },
                            onFailure = { err ->
                                statusText = "Token exchange failed: ${err.message}"
                            },
                        )
                    }
                },
                onTokenSubmitted = { token, optionalUrl ->
                    scope.launch {
                        configStore.update { cur ->
                            cur.copy(
                                haToken = token,
                                haUrl = optionalUrl?.trimEnd('/') ?: cur.haUrl,
                            )
                        }
                        connectedUser = "Home Assistant"
                        statusText = "Token saved — Home Assistant connected"
                        runCatching {
                            de.faserf.common.ServerBootstrapSyncClient.syncAndApply(
                                configStore = configStore,
                                tuningStore = null,
                                isTv = !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
                                force = false,
                            )
                        }
                        onAuthenticated("Home Assistant")
                    }
                },
            )
            server.start()
            activeServer = server
            computedAuthorizeUrl = auth.buildAuthorizeUrl(
                haBaseUrl = haPublic,
                clientId = server.baseUrl,
                redirectUri = server.redirectUri,
                state = freshCode,
                codeChallenge = pkce.challenge,
            )
            fallbackUrl = server.baseUrl
            qrUrl = computedAuthorizeUrl
            statusText = "Scan with your phone to sign in via $targetHost"

            while (secondsLeft > 0 && connectedUser == null) {
                delay(1_000L)
                secondsLeft--
            }
            if (connectedUser == null) {
                statusText = "Session expired — press New Code to generate a fresh code"
                server.close()
            }
        } else {
            qrUrl = ""
            fallbackUrl = ""
            targetHost = ""
            statusText = "Set ha_public_url (or ha_url) in Settings or via ADB first."
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.87f), M3Theme.colorScheme.scrim.copy(alpha = 0.96f)))),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .width(800.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f))
                .border(1.dp, M3Theme.colorScheme.outlineVariant, RoundedCornerShape(28.dp))
                .padding(32.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(236.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    connectedUser != null -> Icon(Icons.Default.CheckCircle, "Connected", tint = M3ExpressiveTokens.AccentPositive, modifier = Modifier.size(96.dp))
                    qrBitmap != null -> Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "QR Sign-In",
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> Icon(Icons.Default.QrCode2, "QR", tint = M3Theme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(96.dp))
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(9.dp).background(if (connectedUser != null) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentPrimary, CircleShape))
                    Text(stringResource(R.string.ui_ha_sso_badge), color = M3ExpressiveTokens.AccentPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    if (targetHost.isNotBlank()) {
                        Text("· $targetHost", color = FaserfDarkColors.Info, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Text(stringResource(R.string.ui_sign_in_qr), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(statusText, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.5.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (userCode.isNotBlank()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(M3Theme.colorScheme.primary.copy(alpha = 0.20f))
                                .border(1.dp, M3Theme.colorScheme.primary.copy(alpha = 0.33f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(userCode, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        }
                    }
                    if (connectedUser == null && qrUrl.isNotBlank()) {
                        val mm = secondsLeft / 60
                        val ss = secondsLeft % 60
                        Text(
                            "Expires in %d:%02d".format(mm, ss),
                            color = if (secondsLeft < 45) M3ExpressiveTokens.AccentDanger else M3ExpressiveTokens.OnSurfaceSubtle,
                            fontSize = 11.sp,
                        )
                    }
                }
                if (fallbackUrl.isNotBlank() && connectedUser == null) {
                    Text(
                        "Manual token fallback: $fallbackUrl",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 10.5.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        onClick = { retryKey++ },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.AccentPrimary, contentColor = M3ExpressiveTokens.SurfaceBase, focusedContainerColor = Color.White, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.ui_new_code), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.33f), contentColor = M3Theme.colorScheme.onSurface, focusedContainerColor = M3Theme.colorScheme.primary, focusedContentColor = M3Theme.colorScheme.onPrimary),
                    ) {
                        Text(if (connectedUser != null) "Done" else "Close", fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                    }
                }
            }
        }
    }
}

private fun safeHost(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")

private fun rewriteOriginIfNeeded(url: String, publicOrigin: String): String {
    val cleanPublic = publicOrigin.trimEnd('/')
    if (cleanPublic.isBlank()) return url
    return runCatching {
        val parsed = URI(url)
        val pathAndQuery = buildString {
            append(parsed.rawPath.orEmpty())
            parsed.rawQuery?.let { append('?').append(it) }
        }
        "$cleanPublic$pathAndQuery"
    }.getOrDefault(url)
}
