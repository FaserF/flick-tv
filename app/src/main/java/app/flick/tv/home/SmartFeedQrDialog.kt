package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import android.graphics.Bitmap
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.home.QrBitmap
import de.faserf.common.SmartFeedCard
import de.faserf.common.M3ExpressiveTokens

/**
 * Clean TV modal displaying a scannable QR code for Smart Feed cards
 * (Home Assistant dashboard, Seerr item, Media Hub, Hermes Hub).
 */
@Composable
fun SmartFeedQrDialog(
    card: SmartFeedCard,
    onOpenPrimary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val qrBitmap = remember(card.qrUrl) { QrBitmap.generate(card.qrUrl) }
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xC8020617)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF00F172A))
                .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(24.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(card.badge, color = M3ExpressiveTokens.AccentPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(card.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = "QR code for ${card.title}",
                    filterQuality = FilterQuality.None,
                    modifier = Modifier
                        .size(188.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(12.dp),
                )
            }
            Text(
                card.qrCaption.ifBlank { card.subtitle },
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    onClick = onOpenPrimary,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0xDD38BDF8),
                        contentColor = M3ExpressiveTokens.SurfaceBase,
                        focusedContainerColor = Color.White,
                    ),
                ) {
                    Text(stringResource(R.string.ui_open_on_tv), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                }
                Surface(
                    onClick = onDismiss,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x44FFFFFF),
                        contentColor = Color.White,
                        focusedContainerColor = Color.White,
                        focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                    ),
                ) {
                    Text(stringResource(R.string.ui_close), fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                }
            }
        }
    }
}
