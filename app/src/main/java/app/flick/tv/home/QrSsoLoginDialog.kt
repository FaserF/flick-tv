package app.flick.tv.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.hometext.HomeTextSetup
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaAuthManager
import kotlinx.coroutines.delay

/**
 * Unified QR Code / Home Assistant SSO Login modal:
 * Pairs Home Assistant, Media Hub, and Hermes in one scan using `HaAuthManager`
 * (TV QR pairing with live polling + HA OAuth authorize fallback QR).
 */
@Composable
fun QrSsoLoginDialog(
    configStore: EcosystemConfigStore,
    onAuthenticated: (displayName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val auth = remember { HaAuthManager(configStore) }
    val cfg = configStore.current
    var retryKey by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Starting secure pairing session…") }
    var userCode by remember { mutableStateOf("") }
    var approveUrl by remember { mutableStateOf("") }
    var pairToken by remember { mutableStateOf("") }
    var connectedUser by remember { mutableStateOf<String?>(null) }

    val qrBitmap = remember(approveUrl) {
        if (approveUrl.isBlank()) null
        else runCatching {
            val pixels = HomeTextSetup.qrPixels(approveUrl)
            Bitmap.createBitmap(pixels, HomeTextSetup.QR_SIZE, HomeTextSetup.QR_SIZE, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    LaunchedEffect(retryKey, cfg.mediaHubUrl, cfg.haUrl) {
        connectedUser = null
        val hubUrl = cfg.mediaHubUrl.trimEnd('/')
        if (hubUrl.isNotBlank()) {
            val started = auth.startTvQrPairing(hubUrl)
            if (started.isSuccess) {
                val s = started.getOrThrow()
                pairToken = s.token
                userCode = s.userCode
                approveUrl = s.approveUrl.ifBlank { "$hubUrl/pair?code=${s.userCode}" }
                statusText = "Scan with your phone to sign in to HA, Media Hub & Hermes"
                repeat(60) {
                    delay(3_000L)
                    val polled = auth.pollTvQrPairing(hubUrl, pairToken).getOrNull()
                    if (polled != null) {
                        connectedUser = polled.displayName
                        statusText = "Signed in as ${polled.displayName}"
                        onAuthenticated(polled.displayName)
                        return@LaunchedEffect
                    }
                }
                statusText = "Pairing code expired — press Refresh to generate a new one"
                return@LaunchedEffect
            }
        }
        val haBase = cfg.haUrl.trimEnd('/')
        if (haBase.isNotBlank()) {
            val pkce = auth.generatePkce()
            approveUrl = auth.buildAuthorizeUrl(
                haBaseUrl = haBase,
                clientId = "$haBase/",
                redirectUri = auth.callbackUri("de.fabiseitz.launcher"),
                state = "tv_sso",
                codeChallenge = pkce.challenge,
            )
            userCode = "HA-SSO"
            statusText = "Scan to authenticate via Home Assistant SSO"
        } else {
            approveUrl = ""
            statusText = "Set your Home Assistant or Media Hub URL in Settings first."
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xDD0B1628), Color(0xF5020617)))),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .width(780.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0x880F172A))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(28.dp))
                .padding(36.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(240.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    connectedUser != null -> Icon(Icons.Default.CheckCircle, "Connected", tint = Color(0xFF16A34A), modifier = Modifier.size(96.dp))
                    qrBitmap != null -> Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "QR Sign-In", modifier = Modifier.fillMaxSize())
                    else -> Icon(Icons.Default.QrCode2, "QR", tint = Color(0xFF334155), modifier = Modifier.size(96.dp))
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(9.dp).background(if (connectedUser != null) Color(0xFF22C55E) else Color(0xFF38BDF8), CircleShape))
                    Text("UNIFIED SIGN-IN", color = Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text("Sign in with QR / HA SSO", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(statusText, color = Color(0xFFCBD5E1), fontSize = 13.sp)
                if (userCode.isNotBlank()) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x3338BDF8))
                            .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(12.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(userCode, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        onClick = { retryKey++ },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF020617), focusedContainerColor = Color.White),
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                            Text("New Code", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x551E293B), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color(0xFF020617)),
                    ) {
                        Text(if (connectedUser != null) "Done" else "Close", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                    }
                }
            }
        }
    }
}
