// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.homeassistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.delay
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Payload emitted when Home Assistant triggers a doorbell press, person detection,
 * or security camera alert for non-intrusive top-right TV PiP display.
 */
data class TvCameraPipAlert(
    val id: String,
    val title: String,
    val cameraEntityId: String,
    val snapshotUrl: String = "",
    val confirmActionLabel: String? = null,
    val confirmActionService: String? = null,
    val autoDismissSeconds: Int = 25,
)

/**
 * Floating Tonal-Glass top-right camera PiP overlay for Android TV.
 * Never kills active playback; critical actions require explicit two-step confirmation.
 */
@Composable
fun TvDoorbellCameraPipOverlay(
    alert: TvCameraPipAlert?,
    onDismiss: () -> Unit,
    onExpandFullscreen: (String) -> Unit,
    onRunConfirmedAction: (TvCameraPipAlert) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var awaitingConfirm by remember(alert?.id) { mutableStateOf(false) }

    LaunchedEffect(alert?.id, alert?.autoDismissSeconds) {
        val active = alert ?: return@LaunchedEffect
        if (active.autoDismissSeconds > 0) {
            delay(active.autoDismissSeconds * 1000L)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = alert != null,
        enter = fadeIn(FaserfMotion.fastTween()) + slideInHorizontally(FaserfMotion.containerMorph()) { it / 2 },
        exit = fadeOut(FaserfMotion.fastTween()) + slideOutHorizontally(FaserfMotion.predictiveBack()) { it / 2 },
        modifier = modifier,
    ) {
        val active = alert ?: return@AnimatedVisibility
        Surface(
            modifier = Modifier
                .width(340.dp)
                .padding(20.dp),
            shape = RoundedCornerShape(22.dp),
            colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = Color(0xEC0F172A)),
            border = Border(BorderStroke(1.5.dp, Color(0x66FBBF24)), shape = RoundedCornerShape(22.dp)),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = FaserfDarkColors.Warn,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = active.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(M3ExpressiveTokens.SurfaceBase),
                    contentAlignment = Alignment.Center,
                ) {
                    if (active.snapshotUrl.isNotBlank()) {
                        AsyncImage(
                            model = active.snapshotUrl,
                            contentDescription = active.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(172.dp),
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Videocam,
                            contentDescription = null,
                            tint = Color(0x66CBD5E1),
                            modifier = Modifier.size(42.dp),
                        )
                    }
                    Text(
                        text = "LIVE PiP",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xCCDC2626))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PipActionChip(
                        label = "Full",
                        icon = Icons.Rounded.Fullscreen,
                        onClick = { onExpandFullscreen(active.cameraEntityId) },
                        modifier = Modifier.weight(1f),
                    )
                    if (!active.confirmActionLabel.isNullOrBlank()) {
                        PipActionChip(
                            label = if (awaitingConfirm) "Confirm?" else active.confirmActionLabel,
                            icon = null,
                            highlight = awaitingConfirm,
                            onClick = {
                                if (awaitingConfirm) {
                                    awaitingConfirm = false
                                    onRunConfirmedAction(active)
                                } else {
                                    awaitingConfirm = true
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    PipActionChip(
                        label = "Hide",
                        icon = Icons.Rounded.Close,
                        onClick = onDismiss,
                        modifier = Modifier.weight(0.9f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PipActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (highlight) Color(0xCCDC2626) else Color(0x24FFFFFF),
            focusedContainerColor = Color(0xFFE8EAED),
            contentColor = Color.White,
            focusedContentColor = M3ExpressiveTokens.SurfaceContainer,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            }
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
