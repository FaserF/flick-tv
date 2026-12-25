// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.FaserfEcosystemHost
import coil.compose.AsyncImage
import de.faserf.cinema.state.UnifiedContinueEntry
import de.faserf.cinema.ui.DiscoverTab
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.TasteScorer
import de.faserf.recommendation.UserTasteSummary
import de.faserf.streaming.StreamingTitle
import de.faserf.videohub.VideoHubItem

data class CrossProviderForYouCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val providerTag: String,
    val imageUrl: String?,
    val score: Double,
    val kind: String, // cinema | video | streaming | live
    val serverId: String = "",
    val payloadId: String = "",
    val progress: Float = 0f,
)

/**
 * Pure JVM-testable cross-provider `For You` ranker powered by `:core:recommendation-core`'s
 * [TasteScorer], blending Cinema Continue/NextUp, Video Hub, Streaming Hub, and Live TV.
 */
internal fun rankCrossProviderForYou(
    continueEntries: List<UnifiedContinueEntry>,
    videoItems: List<VideoHubItem>,
    streamingTitles: List<StreamingTitle>,
    taste: UserTasteSummary = UserTasteSummary(),
    badgeMappingSpec: String = de.faserf.common.JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
): List<CrossProviderForYouCard> {
    val cards = mutableListOf<CrossProviderForYouCard>()

    continueEntries.take(10).forEach { entry ->
        val cand = RecommendationCandidate(
            id = entry.id,
            title = entry.title,
            mediaType = entry.mediaType,
            year = entry.year,
            rating = if (entry.progress > 0f) 8.4 else 7.6,
            isLocalLibrary = true,
            metadataSource = "cinema",
        )
        val scored = TasteScorer.score(cand, taste)
        val boost = if (entry.progress > 0f) 18.0 else 8.0
        cards.add(
            CrossProviderForYouCard(
                id = "cinema_${entry.id}",
                title = entry.title,
                subtitle = entry.subtitle.ifBlank { "Cinema" },
                providerTag = de.faserf.common.JellyfinLibraryBadgeMapper.resolveJellyfinBadge(entry.libraryName, badgeMappingSpec),
                imageUrl = entry.imageUrl.takeIf { it.isNotBlank() },
                score = scored.score + boost,
                kind = "cinema",
                serverId = entry.serverId,
                payloadId = entry.id,
                progress = entry.progress,
            ),
        )
    }

    videoItems.take(8).forEachIndexed { idx, vid ->
        val cand = RecommendationCandidate(
            id = vid.videoId.ifBlank { vid.id },
            title = vid.title,
            mediaType = "video",
            rating = 7.4 - (idx * 0.1),
            metadataSource = "video",
        )
        val scored = TasteScorer.score(cand, taste)
        cards.add(
            CrossProviderForYouCard(
                id = "video_${vid.videoId.ifBlank { vid.id }}",
                title = vid.title,
                subtitle = vid.channelName.orEmpty().ifBlank { "YouTube" },
                providerTag = "VIDEO",
                imageUrl = vid.thumbnailUrl,
                score = scored.score + 4.0,
                kind = "video",
                payloadId = vid.videoId.ifBlank { vid.id },
            ),
        )
    }

    streamingTitles.take(8).forEach { st ->
        val cand = RecommendationCandidate(
            id = st.id,
            title = st.title,
            mediaType = st.contentType.wireName,
            year = st.year,
            rating = st.rating ?: 7.5,
            metadataSource = st.service.id,
        )
        val scored = TasteScorer.score(cand, taste)
        cards.add(
            CrossProviderForYouCard(
                id = "stream_${st.id}",
                title = st.title,
                subtitle = st.service.displayName,
                providerTag = st.service.displayName.uppercase(),
                imageUrl = st.backdropUrl ?: st.posterUrl,
                score = scored.score + if (st.isInProgress) 12.0 else 2.0,
                kind = "streaming",
                payloadId = st.id,
            ),
        )
    }

    return cards.distinctBy { it.title.trim().lowercase() }.sortedByDescending { it.score }.take(18)
}

@Composable
internal fun UnifiedMediaForYouTab(
    ecosystem: FaserfEcosystemHost,
    isTv: Boolean,
    onOpenCinemaItem: (MediaItem) -> Unit,
    onPlayCinemaItem: (MediaItem, String?) -> Unit,
    onOpenCinemaById: (itemId: String, serverId: String) -> Unit,
    onOpenVideoId: (String) -> Unit,
    onOpenStreamingTab: () -> Unit,
    onConnectServer: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val continueEntries by ecosystem.unifiedContinueRepo.entries.collectAsStateWithLifecycle()
    val videoUi by ecosystem.videoHubController.uiState.collectAsStateWithLifecycle()
    val streamUi by ecosystem.pluginRuntime.streamingHubController.state.collectAsStateWithLifecycle()

    val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
    val crossRanked = remember(continueEntries, videoUi.recommendedItems, videoUi.subscriptionItems, streamUi.allMerged, ecoCfg.jellyfinLibraryBadgeMappings) {
        rankCrossProviderForYou(
            continueEntries = continueEntries,
            videoItems = (videoUi.subscriptionItems + videoUi.recommendedItems).distinctBy { it.videoId.ifBlank { it.id } },
            streamingTitles = streamUi.allMerged,
            badgeMappingSpec = ecoCfg.jellyfinLibraryBadgeMappings,
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (crossRanked.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "For You · Cross-Provider Picks",
                    color = FaserfDarkColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(crossRanked, key = { it.id }) { card ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = FaserfDarkColors.Surface2,
                            modifier = Modifier
                                .width(196.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    when (card.kind) {
                                        "cinema" -> onOpenCinemaById(card.payloadId, card.serverId)
                                        "video" -> onOpenVideoId(card.payloadId)
                                        "streaming" -> onOpenStreamingTab()
                                    }
                                },
                        ) {
                            Column {
                                Box(modifier = Modifier.fillMaxWidth().height(98.dp).background(FaserfDarkColors.Surface3)) {
                                    if (!card.imageUrl.isNullOrBlank()) {
                                        AsyncImage(model = card.imageUrl, contentDescription = card.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(5.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(androidx.compose.ui.graphics.Color(0xB8020617))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(card.providerTag, color = androidx.compose.ui.graphics.Color(0xFFF1F5F9), fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                    if (card.progress > 0.01f) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .fillMaxWidth()
                                                .height(3.dp)
                                                .background(androidx.compose.ui.graphics.Color(0x66000000)),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(card.progress.coerceIn(0f, 1f))
                                                    .height(3.dp)
                                                    .background(androidx.compose.ui.graphics.Color(0xFF818CF8)),
                                            )
                                        }
                                    }
                                }
                                Row(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                                    Column {
                                        Text(card.title, color = FaserfDarkColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(card.subtitle, color = FaserfDarkColors.TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            DiscoverTab(
                coordinator = ecosystem.cinemaCoordinator,
                onOpenItem = onOpenCinemaItem,
                onPlayItem = onPlayCinemaItem,
                isTv = isTv,
                onConnectServer = onConnectServer,
                onOpenDownloads = onOpenDownloads,
                hideContinueWatching = crossRanked.any { it.kind == "cinema" },
            )
        }
    }
}
