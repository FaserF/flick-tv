// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.ui.components.TvAction
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.icons.FlickIcons
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.designsystem.glass.SkeletonAppRow
import de.faserf.designsystem.glass.SkeletonMediaRow
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.plugin.PluginShelf
import de.faserf.videohub.VideoHomeFeedRow
import de.faserf.videohub.VideoHubItem

internal data class FlickHomeRowContext(
    val state: HomeState,
    val actions: HomeActions,
    val child: Boolean,
    val appsEmpty: Boolean,
    val displayedApps: List<AppEntry>,
    val moving: String?,
    val moveOrder: List<String>,
    val lastTopAction: String,
    val activeRowKey: String,
    val isIdle: Boolean,
    val fontScale: Float,
    val backgroundEnabled: Boolean,
    val rowStartPad: Dp,
    val smartFeed: List<SmartFeedCard>,
    val smartFeedRotateSeconds: Int,
    val smartFeedInlineQr: Boolean,
    val jellyfinRecs: List<JellyfinRecItem>,
    val seerrTrending: List<SeerrDiscoverItem>,
    val videoSubscriptions: List<VideoHubItem>,
    val videoRecommended: List<VideoHubItem>,
    val tvInputs: List<TvInputItem>,
    val appsScroll: LazyListState,
    val tvInputsScroll: LazyListState,
    val continueScroll: LazyListState,
    val jellyfinRecsScroll: LazyListState,
    val seerrHomeScroll: LazyListState,
    val channelScroll: LazyListState,
    val homeFocus: (id: String, startBoundary: Boolean, endBoundary: Boolean, rowKey: String?, itemIndex: Int) -> Modifier,
    val onActiveRowChange: (String) -> Unit,
    val onOpenPanel: (HomePanel) -> Unit,
    val onSaveMove: () -> Unit,
    val onSmartFeedClick: (SmartFeedCard) -> Unit,
    val onSmartFeedLongPressQr: (SmartFeedCard) -> Unit,
    val onSmartFeedQuickAction: (SmartFeedCard, SmartFeedAction) -> Unit,
    val onContinueFocus: (SeerrWallpaperItem?) -> Unit,
    val onJellyfinRecClick: (JellyfinRecItem) -> Unit,
    val onSeerrItemClick: (SeerrDiscoverItem) -> Unit,
    val onVideoItemClick: (VideoHubItem) -> Unit,
    val onOpenVideoHub: () -> Unit,
    val pluginShelves: List<PluginShelf> = emptyList(),
    val onOpenPluginLink: (String) -> Unit = {},
    val pluginQuickBar: (@androidx.compose.runtime.Composable () -> Unit)? = null,
)

/**
 * Renders every configured Home row as a first-class independent [LazyColumn] entry,
 * including `"seerr_trending"`, `"video_subscriptions"`, and `"video_recommended"`.
 */
internal fun LazyListScope.renderFlickHomeRows(
    orderedRows: List<String>,
    ctx: FlickHomeRowContext,
) {
    val profile = HomePolicy.profile(ctx.state.settings)
    orderedRows.forEach { rowKey ->
        val isRowActive = ctx.activeRowKey == rowKey
        val rowStyle = resolveRowVisualStyle(isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
        val rowAlpha = rowStyle.alpha
        val headerSizeSp = rowStyle.headerSizeSp
        val headerAlpha = rowStyle.headerAlpha
        val appWidth = rowStyle.appTileWidthDp.dp
        val mediaWidth = rowStyle.mediaCardWidthDp.dp
        val rowVPad = rowStyle.verticalPaddingDp.dp
        val headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium

        when (rowKey) {
            "smart_feed" -> if (!ctx.child && ctx.smartFeed.isNotEmpty()) {
                item(key = "smart-feed") {
                    val feedTargetAlpha = when {
                        ctx.activeRowKey == "your_apps" -> 0.06f
                        isRowActive && !ctx.isIdle -> 1f
                        ctx.isIdle -> 0.25f
                        else -> 0.65f
                    }
                    val al by animateFloatAsState(feedTargetAlpha, tween(220), label = "feedAlpha")
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.graphicsLayer { alpha = al }.onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("smart_feed") },
                    ) {
                        Text(stringResource(R.string.tv_row_smart_feed), fontSize = (15 * ctx.fontScale).sp, color = Color.White.copy(alpha = 0.90f), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                        SmartFeedHeroRow(
                            cards = ctx.smartFeed,
                            rotateSeconds = ctx.smartFeedRotateSeconds,
                            inlineQrEnabled = ctx.smartFeedInlineQr,
                            enabled = ctx.backgroundEnabled,
                            rowFocused = isRowActive && !ctx.isIdle,
                            bodyModifier = { _ -> ctx.homeFocus("feed:hero", true, false, "smart_feed", 0) },
                            miniModifier = { index, card -> ctx.homeFocus("feed:${card.id}", index == 0, index == ctx.smartFeed.lastIndex, "smart_feed", index) },
                            onPrimaryClick = ctx.onSmartFeedClick,
                            onLongPressQr = ctx.onSmartFeedLongPressQr,
                            onQuickAction = ctx.onSmartFeedQuickAction,
                            isIdle = ctx.isIdle,
                        )
                    }
                }
            }
            "your_apps" -> item(key = "apps-dock") {
                val animRowAlpha by animateFloatAsState(rowAlpha, tween(180, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized), label = "appsRowAlpha")
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.graphicsLayer { alpha = animRowAlpha }.padding(vertical = rowVPad)
                        .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("your_apps") },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = ctx.rowStartPad, end = TvLayout.SafeHorizontal),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.tv_row_your_apps), fontSize = headerSizeSp.sp, fontWeight = headerWeight, color = Color.White.copy(alpha = headerAlpha))
                        if (!ctx.child && ctx.state.settings.showHomeAssistant && ctx.state.haConfiguration.configured) {
                            TvAction(
                                label = "Home Assistant",
                                icon = FlickIcons.HomeAssistant,
                                enabled = ctx.backgroundEnabled,
                                modifier = ctx.homeFocus("home-assistant", false, ctx.lastTopAction == "home-assistant", "your_apps", 0),
                                onClick = { ctx.onOpenPanel(HomePanel.HomeAssistantControls) },
                            )
                        }
                    }
                    LazyRow(
                        state = ctx.appsScroll,
                        modifier = Modifier.fillMaxWidth().horizontalFadingEdges(ctx.appsScroll, startFade = 56.dp, endFade = 40.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(start = ctx.rowStartPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
                    ) {
                        itemsIndexed(
                            ctx.displayedApps,
                            key = { _, app -> app.packageName },
                            contentType = { _, _ -> "app_card" },
                        ) { index, app ->
                            AppCard(
                                app,
                                enabled = ctx.backgroundEnabled,
                                tileWidth = appWidth,
                                focusedScale = rowStyle.cardFocusedScale,
                                showFocusedLabel = isRowActive && !ctx.isIdle,
                                modifier = ctx.homeFocus("app:${app.packageName}", index == 0, ctx.child && index == ctx.displayedApps.lastIndex, "your_apps", index),
                                compact = ctx.state.settings.compactTiles,
                                moving = ctx.moving == app.packageName,
                                onClick = { if (ctx.moving != null) ctx.onSaveMove() else ctx.actions.launchApp(app) },
                                onLongClick = { ctx.onOpenPanel(HomePanel.AppOptions(app)) },
                            )
                        }
                        if (!ctx.child) item(key = "all-apps") {
                            TvFocusSurface(
                                onClick = { ctx.onOpenPanel(HomePanel.AllApps) },
                                enabled = ctx.backgroundEnabled,
                                focusedScale = rowStyle.cardFocusedScale,
                                focusedBorderColor = Color.White,
                                focusedBorderWidth = 2.5.dp,
                                focusedGlowColor = Color(0x6638BDF8),
                                focusedGlowElevation = 14.dp,
                                modifier = ctx.homeFocus("all-apps", ctx.displayedApps.isEmpty(), true, "your_apps", ctx.displayedApps.size).width(appWidth).aspectRatio(16f / 9f),
                            ) {
                                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.Apps, "All apps", Modifier.size(28.dp))
                                    Text(stringResource(R.string.ui_all_apps), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    if (shouldShowColdStartSkeleton(ctx.state.loading, !ctx.appsEmpty)) SkeletonAppRow(count = 7, tileWidth = appWidth, horizontalPadding = ctx.rowStartPad)
                    if (!ctx.state.loading && ctx.child && ctx.displayedApps.isEmpty()) {
                        Text(stringResource(R.string.ui_no_allowed_apps), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                    }
                }
            }
            "tv_inputs" -> if (!ctx.child && ctx.tvInputs.isNotEmpty()) {
                item(key = "tv-inputs") {
                    val animRowAlpha by animateFloatAsState(rowAlpha, tween(180, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized), label = "inputsRowAlpha")
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.graphicsLayer { alpha = animRowAlpha }.padding(vertical = rowVPad)
                            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("tv_inputs") },
                    ) {
                        Text(stringResource(R.string.tv_row_inputs), fontSize = headerSizeSp.sp, fontWeight = headerWeight, color = Color.White.copy(alpha = headerAlpha), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                        TvInputsRow(
                            inputs = ctx.tvInputs,
                            scrollState = ctx.tvInputsScroll,
                            startPad = ctx.rowStartPad,
                            enabled = ctx.backgroundEnabled,
                            tileWidth = appWidth,
                            focusedScale = rowStyle.cardFocusedScale,
                            itemModifier = { idx, input -> ctx.homeFocus("tv_input:${input.id}", idx == 0, idx == ctx.tvInputs.lastIndex, "tv_inputs", idx) },
                        )
                    }
                }
            }
            "continue_watching" -> if (!ctx.child && ctx.state.settings.showContinue) {
                if (ctx.state.continueItems.isNotEmpty()) {
                    item(key = "continue-watching") {
                        MediaContinueRow("Continue watching", ctx.state.continueItems, "show:", "continue_watching", ctx.continueScroll, rowAlpha, rowVPad, headerSizeSp, headerWeight, headerAlpha, mediaWidth, rowStyle.cardFocusedScale, ctx)
                    }
                } else if (shouldShowColdStartSkeleton(ctx.state.loading, hasItems = false)) {
                    item(key = "continue-watching-skeleton") {
                        SkeletonMediaRow(count = 5, cardWidth = mediaWidth, horizontalPadding = ctx.rowStartPad, modifier = Modifier.padding(vertical = rowVPad))
                    }
                }
            }
            "jellyfin_recs" -> if (!ctx.child && ctx.jellyfinRecs.isNotEmpty()) {
                item(key = "jellyfin-recs") {
                    var selectedPreset by remember { mutableStateOf("all") }
                    val filteredRecs = remember(ctx.jellyfinRecs, selectedPreset) {
                        EveningQuickPresets.filterItems(ctx.jellyfinRecs, selectedPreset)
                    }
                    val animRowAlpha by animateFloatAsState(rowAlpha, tween(180, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized), label = "jfRowAlpha")
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.graphicsLayer { alpha = animRowAlpha }.padding(vertical = rowVPad)
                            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("jellyfin_recs") },
                    ) {
                        Text(stringResource(R.string.tv_row_for_you_jellyfin), fontSize = headerSizeSp.sp, fontWeight = headerWeight, color = Color.White.copy(alpha = headerAlpha), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                        EveningQuickPickerRow(
                            selectedPresetId = selectedPreset, startPad = ctx.rowStartPad, enabled = ctx.backgroundEnabled,
                            onSelectPreset = { selectedPreset = if (it == EveningQuickPresets.SURPRISE_ID) it else if (selectedPreset == it) "all" else it },
                            onOpenDigestItem = ctx.onJellyfinRecClick,
                        )
                        if (filteredRecs.isNotEmpty()) {
                            JellyfinRecsRow(
                                items = filteredRecs, scrollState = ctx.jellyfinRecsScroll, startPad = ctx.rowStartPad,
                                enabled = ctx.backgroundEnabled, cardWidth = mediaWidth, focusedScale = rowStyle.cardFocusedScale,
                                itemModifier = { idx, rec -> ctx.homeFocus("jfrec:${rec.id}", idx == 0, idx == filteredRecs.lastIndex, "jellyfin_recs", idx) },
                                onFocused = ctx.onContinueFocus, onClick = ctx.onJellyfinRecClick,
                            )
                        } else {
                            Text(stringResource(R.string.evening_empty_filter), fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                        }
                    }
                }
            }
            "seerr_trending" -> if (!ctx.child && ctx.seerrTrending.isNotEmpty()) {
                item(key = "seerr-trending") {
                    val seerrCtx = androidx.compose.ui.platform.LocalContext.current
                    val seerrScope = rememberCoroutineScope()
                    val seerrStore = remember(seerrCtx) { de.faserf.common.EcosystemConfigStore.get(seerrCtx) }
                    var dismissedIds by remember { mutableStateOf(emptySet<String>()) }
                    val visibleSeerr = remember(ctx.seerrTrending, dismissedIds) { ctx.seerrTrending.filterNot { "${it.mediaType}:${it.id}" in dismissedIds } }
                    val animRowAlpha by animateFloatAsState(rowAlpha, tween(180, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized), label = "seerrRowAlpha")
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.graphicsLayer { alpha = animRowAlpha }.padding(vertical = rowVPad)
                            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("seerr_trending") },
                    ) {
                        Text(stringResource(R.string.tv_row_trending_seerr), fontSize = headerSizeSp.sp, fontWeight = headerWeight, color = Color.White.copy(alpha = headerAlpha), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                        SeerrHomeRow(
                            items = visibleSeerr, scrollState = ctx.seerrHomeScroll, startPad = ctx.rowStartPad,
                            enabled = ctx.backgroundEnabled, cardWidth = mediaWidth, focusedScale = rowStyle.cardFocusedScale,
                            itemModifier = { idx, s -> ctx.homeFocus("seerr:${s.mediaType}:${s.id}", idx == 0, idx == visibleSeerr.lastIndex, "seerr_trending", idx) },
                            onFocused = ctx.onContinueFocus, onClick = ctx.onSeerrItemClick,
                            onDismiss = { item ->
                                dismissedIds = dismissedIds + "${item.mediaType}:${item.id}"
                                seerrScope.launch { EveningQuickPresets.dismissItem(seerrStore, "seerr:${item.mediaType}:${item.id}") }
                            },
                        )
                    }
                }
            }
            "video_subscriptions" -> if (!ctx.child && ctx.videoSubscriptions.isNotEmpty()) {
                item(key = "video-subscriptions") {
                    VideoHomeFeedRow(
                        title = "Subscriptions · Video",
                        items = ctx.videoSubscriptions,
                        onItemClick = ctx.onVideoItemClick,
                        onSeeAllClick = ctx.onOpenVideoHub,
                        badgeText = "SUBS",
                        cardWidth = mediaWidth,
                        horizontalPadding = ctx.rowStartPad,
                        modifier = Modifier.graphicsLayer { alpha = rowAlpha }.padding(vertical = rowVPad)
                            .then(ctx.homeFocus("video:sub:row", true, false, "video_subscriptions", 0))
                            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("video_subscriptions") },
                    )
                }
            }
            "video_recommended" -> if (!ctx.child && ctx.videoRecommended.isNotEmpty()) {
                item(key = "video-recommended") {
                    VideoHomeFeedRow(
                        title = "Recommended · Video",
                        items = ctx.videoRecommended,
                        onItemClick = ctx.onVideoItemClick,
                        onSeeAllClick = ctx.onOpenVideoHub,
                        badgeText = "FOR YOU",
                        cardWidth = mediaWidth,
                        horizontalPadding = ctx.rowStartPad,
                        modifier = Modifier.graphicsLayer { alpha = rowAlpha }.padding(vertical = rowVPad)
                            .then(ctx.homeFocus("video:rec:row", true, false, "video_recommended", 0))
                            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("video_recommended") },
                    )
                }
            }
            "channels" -> if (!ctx.child && ctx.state.settings.showContinue && ctx.state.previewChannels.isNotEmpty()) {
                ctx.state.previewChannels.forEachIndexed { chIdx, ch ->
                    item(key = "preview-channel-${ch.id}") {
                        val chScroll = if (chIdx == 0) ctx.channelScroll else androidx.compose.foundation.lazy.rememberLazyListState()
                        MediaContinueRow(ch.displayName, ch.items, "channel:${ch.id}:", "channels", chScroll, rowAlpha, rowVPad, headerSizeSp, headerWeight, headerAlpha, mediaWidth, rowStyle.cardFocusedScale, ctx, isChannel = true)
                    }
                }
            }
        }
    }
    if (!ctx.child) {
        item(key = "music-continue-row") {
            val localCtx = androidx.compose.ui.platform.LocalContext.current
            val ecoStore = androidx.compose.runtime.remember(localCtx) { de.faserf.common.EcosystemConfigStore.get(localCtx) }
            val ecoCfg by ecoStore.state.collectAsState()
            if (ecoCfg.modularNav.homeMusicRowEnabled) {
                val player = androidx.compose.runtime.remember(localCtx) {
                    de.faserf.mediahub.controller.FaserfPlaybackController.getOrCreate(localCtx, ecoStore)
                }
                val ui by player.uiState.collectAsState()
                val shelfTracks = androidx.compose.runtime.remember(ui.libraryTracks, ui.queue) {
                    (ui.queue + ui.libraryTracks).distinctBy { "${it.source}:${it.id}" }.take(14)
                }
                if (shelfTracks.isNotEmpty()) {
                    val musicActive = ctx.activeRowKey == "music_continue"
                    val musicStyle = resolveRowVisualStyle(musicActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.graphicsLayer { alpha = musicStyle.alpha }.padding(vertical = musicStyle.verticalPaddingDp.dp)
                            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange("music_continue") },
                    ) {
                        Text(stringResource(R.string.tv_row_music), fontSize = musicStyle.headerSizeSp.sp, fontWeight = if (musicActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium, color = Color.White.copy(alpha = musicStyle.headerAlpha), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
                        MusicContinueHomeRow(
                            tracks = shelfTracks,
                            startPad = ctx.rowStartPad,
                            cardWidth = musicStyle.mediaCardWidthDp.dp * 0.85f,
                            itemModifier = { idx, track -> ctx.homeFocus("music:${track.source}:${track.id}", idx == 0, idx == shelfTracks.lastIndex, "music_continue", idx) },
                            onPlayTrack = { track -> player.playTrack(track, shelfTracks) },
                        )
                    }
                }
            }
        }
    }
    if (profile.child) return
    ctx.pluginQuickBar?.let { bar ->
        item(key = "plugin-quick-bar") { bar() }
    }
    if (ctx.pluginShelves.isNotEmpty()) {
        item(key = "plugin-shelves") {
            app.flick.tv.PluginShelvesSection(
                shelves = ctx.pluginShelves,
                isTv = true,
                horizontalPadding = ctx.rowStartPad,
                onOpenDeepLink = ctx.onOpenPluginLink,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun MediaContinueRow(
    title: String,
    items: List<ContinueItem>,
    keyPrefix: String,
    rowKey: String,
    scrollState: LazyListState,
    rowAlpha: Float,
    rowVPad: Dp,
    headerSizeSp: Float,
    headerWeight: FontWeight,
    headerAlpha: Float,
    mediaWidth: Dp,
    focusedScale: Float,
    ctx: FlickHomeRowContext,
    isChannel: Boolean = false,
) {
    val animRowAlpha by animateFloatAsState(rowAlpha, tween(180, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized), label = "contRowAlpha")
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.graphicsLayer { alpha = animRowAlpha }.padding(vertical = rowVPad)
            .onFocusChanged { if (it.hasFocus) ctx.onActiveRowChange(rowKey) },
    ) {
        Text(title, fontSize = headerSizeSp.sp, fontWeight = headerWeight, color = Color.White.copy(alpha = headerAlpha), modifier = Modifier.padding(horizontal = ctx.rowStartPad))
        LazyRow(
            state = scrollState,
            modifier = Modifier.fillMaxWidth().horizontalFadingEdges(scrollState, startFade = 56.dp, endFade = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(start = ctx.rowStartPad, end = TvLayout.SafeHorizontal, top = 12.dp, bottom = 14.dp),
        ) {
            itemsIndexed(
                items,
                key = { _, item -> if (isChannel) "${keyPrefix}${item.id}" else item.id },
                contentType = { _, _ -> if (isChannel) "channel_card" else "continue_card" },
            ) { idx, item ->
                ContinueCard(
                    item, enabled = ctx.backgroundEnabled, cardWidth = mediaWidth, focusedScale = focusedScale,
                    modifier = ctx.homeFocus("$keyPrefix${item.id}", idx == 0, idx == items.lastIndex, rowKey, idx),
                    onFocused = if (isChannel) ({}) else ctx.onContinueFocus,
                    onClick = { ctx.actions.openContinue(item) },
                    onLongClick = { ctx.onOpenPanel(HomePanel.ContinueOptions(item)) },
                )
            }
        }
    }
}
