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
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.SmartFeedCard
import de.faserf.common.M3ExpressiveTokens

/**
 * Clean TV modal displaying a scannable QR code for Smart Feed cards
 * (direct HA entity/calendar/lights, Jellyfin item, Seerr title, Media Hub, Hermes chat).
 */
@Composable
fun SmartFeedQrDialog(
    card: SmartFeedCard,
    onOpenPrimary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val qrBitmap = remember(card.qrUrl) { QrBitmap.generate(card.qrUrl) }
    val destinationLabel = remember(card.qrUrl) {
        runCatching {
            val u = android.net.Uri.parse(card.qrUrl)
            val path = buildString {
                if (!u.encodedPath.isNullOrBlank()) append(u.encodedPath)
                if (!u.encodedQuery.isNullOrBlank()) append("?${u.encodedQuery}")
                if (!u.encodedFragment.isNullOrBlank()) append("#${u.encodedFragment}")
            }
            path.take(54).ifBlank { u.host.orEmpty() }
        }.getOrDefault("")
    }
    Box(
        modifier = Modifier.fillMaxSize().background(M3Theme.colorScheme.scrim.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f))
                .border(1.dp, M3Theme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(card.badge, style = MaterialTheme.typography.labelSmall, color = M3ExpressiveTokens.AccentPrimary, fontWeight = FontWeight.Bold)
            Text(card.title, style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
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
                style = MaterialTheme.typography.bodySmall,
                color = M3ExpressiveTokens.OnSurfaceMuted,
                textAlign = TextAlign.Center,
            )
            if (destinationLabel.isNotBlank()) {
                Text(
                    destinationLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = M3ExpressiveTokens.OnSurfaceSubtle,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    onClick = onOpenPrimary,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = M3Theme.colorScheme.primary.copy(alpha = 0.87f),
                        contentColor = M3Theme.colorScheme.onPrimary,
                        focusedContainerColor = M3Theme.colorScheme.inverseSurface,
                    ),
                ) {
                    Text(stringResource(R.string.ui_open_on_tv), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                }
                Surface(
                    onClick = onDismiss,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = M3Theme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                        contentColor = M3Theme.colorScheme.onSurface,
                        focusedContainerColor = M3Theme.colorScheme.inverseSurface,
                        focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
                    ),
                ) {
                    Text(stringResource(R.string.ui_close), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                }
            }
        }
    }
}
