package de.faserf.mediahub

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens

@Composable
internal fun MediaRowHeader(title: String, meta: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(meta, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
    }
}

@Composable
internal fun CinemaWideCard(
    title: String,
    subtitle: String,
    imageUrl: String,
    progress: Float,
    badge: String,
    meta: String = "",
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.GlassFill),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        modifier = modifier.width(228.dp).aspectRatio(16f / 9f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (imageUrl.isNotBlank()) {
                val ctx = LocalContext.current
                AsyncImage(
                    model = remember(imageUrl, ctx) { ImageRequest.Builder(ctx).data(imageUrl).size(456, 256).build() },
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.62f).background(Brush.verticalGradient(listOf(Color.Transparent, M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.93f)))))
            Text(badge, fontSize = 8.5.sp, color = M3ExpressiveTokens.SurfaceBase, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopStart).padding(7.dp).background(M3ExpressiveTokens.AccentPrimary, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            if (meta.isNotBlank()) {
                Text(meta, fontSize = 8.5.sp, color = M3ExpressiveTokens.AccentWarning, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(7.dp).background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.80f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                if (subtitle.isNotBlank()) Text(subtitle, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress > 0.01f && progress < 1f) {
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f), CircleShape)) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(M3ExpressiveTokens.AccentPrimary, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SeerrPosterTile(item: SeerrDiscoverItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.GlassFill),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(14.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(14.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        modifier = modifier.width(136.dp).aspectRatio(2f / 3f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (item.posterUrl.isNotBlank()) {
                val ctx = LocalContext.current
                AsyncImage(
                    model = remember(item.posterUrl, ctx) { ImageRequest.Builder(ctx).data(item.posterUrl).size(272, 408).build() },
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.55f).background(Brush.verticalGradient(listOf(Color.Transparent, M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.93f)))))
            val chipLabel = seerrStatusLabel(item.status)
            val chipColor = when (item.status) { 5 -> M3ExpressiveTokens.AccentPositive; 2, 3 -> M3ExpressiveTokens.AccentWarning; else -> M3ExpressiveTokens.AccentPrimary }
            Text(chipLabel, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = M3ExpressiveTokens.SurfaceBase, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(chipColor, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
            if (item.rating.isNotBlank()) {
                Text("★ ${item.rating}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = M3ExpressiveTokens.AccentWarning, modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.80f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 2.dp))
            }
            Text(item.title, color = Color.White, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
    }
}

@Composable
internal fun LiveChannelTile(ch: IptvChannelItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.width(216.dp).height(76.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.GlassFill, focusedContainerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.60f)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(14.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(14.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ch.logoUrl.isNotBlank()) {
                val ctx = LocalContext.current
                AsyncImage(
                    model = remember(ch.logoUrl, ctx) { ImageRequest.Builder(ctx).data(ch.logoUrl).size(120, 120).build() },
                    contentDescription = ch.name,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Fit,
                )
            }
            Column(Modifier.weight(1f)) {
                Text("${ch.number} ${ch.name}".trim(), color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(ch.currentProgram.ifBlank { "Live TV" }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun PlayerTile(title: String, subtitle: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.GlassFill, focusedContainerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.60f)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(14.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(14.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        modifier = Modifier.width(178.dp).height(70.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(36.dp).background(accent.copy(alpha = 0.22f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Column {
                Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

internal fun launchTvApp(context: Context, pkg: String) {
    val intent = context.packageManager.getLeanbackLaunchIntentForPackage(pkg)
        ?: context.packageManager.getLaunchIntentForPackage(pkg)
        ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
