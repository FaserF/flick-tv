package de.faserf.videohub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfTvTokens

/**
 * Compact Launcher Home shelf composable for embedding `video_subscriptions` and
 * `video_recommended` rows directly on the Android TV / Desktop Home surface.
 */
@Composable
fun VideoHomeFeedRow(
    title: String,
    items: List<VideoHubItem>,
    onItemClick: (VideoHubItem) -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    onSeeAllClick: (() -> Unit)? = null,
    cardWidth: Dp = VideoHubDesign.HomeCardWidth,
    cardHeight: Dp = VideoHubDesign.HomeCardHeight,
    horizontalPadding: Dp = FaserfTvTokens.ShelfStartDp.dp,
) {
    if (items.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.OndemandVideo,
                    contentDescription = null,
                    tint = VideoHubDesign.AccentRed,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!badgeText.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(VideoHubDesign.PillRadius))
                            .background(VideoHubDesign.PillFill)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badgeText,
                            color = VideoHubDesign.AccentBlue,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            if (onSeeAllClick != null) {
                Surface(
                    onClick = onSeeAllClick,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(VideoHubDesign.PillRadius)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = VideoHubDesign.PillFill,
                        focusedContainerColor = FaserfTvTokens.FocusFill,
                        contentColor = Color.White,
                        focusedContentColor = FaserfTvTokens.FocusInverseText,
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = FaserfTvTokens.FocusScale),
                ) {
                    Text(
                        text = "Open Video",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items, key = { it.id }) { item ->
                VideoHomeCard(
                    item = item,
                    width = cardWidth,
                    height = cardHeight,
                    onClick = { onItemClick(item) },
                )
            }
        }
    }
}

@Composable
internal fun VideoHomeCard(
    item: VideoHubItem,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    proxyPreviewBaseUrl: String? = null,
) {
    var focused by remember(item.id) { mutableStateOf(false) }
    Column(
        modifier = modifier.width(width),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(VideoHubDesign.CardRadius)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = VideoHubDesign.CardFill,
                focusedContainerColor = FaserfDarkColors.Surface2,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, VideoHubDesign.CardBorder)),
                focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = FaserfTvTokens.FocusScale),
            modifier = Modifier
                .width(width)
                .height(height)
                .faserfFocus(
                    shape = RoundedCornerShape(VideoHubDesign.CardRadius),
                    onFocusChange = { focused = it },
                ),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (item.thumbnailUrl.isNotBlank()) {
                    val thumbCtx = LocalContext.current
                    AsyncImage(
                        model = remember(item.thumbnailUrl, thumbCtx) {
                            ImageRequest.Builder(thumbCtx).data(item.thumbnailUrl).size(480, 270).build()
                        },
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(FaserfDarkColors.Bg, FaserfDarkColors.Surface2),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                if (focused) {
                    InlineVideoFocusPreview(
                        focused = true,
                        videoUrlOrId = item.watchUrl.ifBlank { item.videoId.ifBlank { item.id } },
                        thumbnailUrl = item.thumbnailUrl.ifBlank { null },
                        proxyPreviewBaseUrl = proxyPreviewBaseUrl,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)),
                            ),
                        ),
                )

                val duration = item.formattedDuration
                if (duration.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (item.isLive) VideoHubDesign.LiveBadge else Color.Black.copy(alpha = 0.78f),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = duration,
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        Column(modifier = Modifier.padding(horizontal = 2.dp)) {
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.channelName.isNotBlank()) {
                Text(
                    text = item.channelName,
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
    }
}
