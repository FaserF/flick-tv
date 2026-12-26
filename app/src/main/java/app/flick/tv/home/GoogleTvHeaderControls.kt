package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun HeaderNowPlayingPill(
    title: String,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onCastClick: (() -> Unit)? = null,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.25f),
                contentColor = Color.White,
                focusedContainerColor = Color.White.copy(alpha = 0.40f),
                focusedContentColor = Color.White,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(0.8.dp, Color.White.copy(alpha = 0.20f)), shape = CircleShape),
                focusedBorder = Border(BorderStroke(1.2.dp, Color.White), shape = CircleShape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            modifier = Modifier.height(34.dp).widthIn(max = 152.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (isPlaying) Icons.Default.MusicNote else Icons.Default.Pause,
                    contentDescription = "Open Now Playing",
                    tint = if (isPlaying) FaserfDarkColors.Info else Color.White.copy(alpha = 0.86f),
                    modifier = Modifier.size(15.dp),
                )
                Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onCastClick != null) {
            MinimalIconButton(icon = Icons.Default.Cast, desc = "Cast to device", onClick = onCastClick)
        }
    }
}

@Composable
internal fun MinimalIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color.White.copy(alpha = 0.86f),
            focusedContainerColor = Color.White.copy(alpha = 0.20f),
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.40f)), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        modifier = Modifier.size(38.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(20.dp))
        }
    }
}
