// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.phone.discover.DiscoverAiFleetHubCard
import app.flick.tv.phone.discover.DiscoverCalendarAlarmCard
import app.flick.tv.phone.discover.DiscoverCustomApiCard
import app.flick.tv.phone.discover.DiscoverDeviceMonitorCard
import app.flick.tv.phone.discover.DiscoverFinanceTransitPackagesCard
import app.flick.tv.phone.discover.DiscoverHubTab
import app.flick.tv.phone.discover.DiscoverHubTabBar
import app.flick.tv.phone.discover.DiscoverMediaContinuitySection
import app.flick.tv.phone.discover.DiscoverMiniDeckSlice
import app.flick.tv.phone.discover.DiscoverNewsFeedSection
import app.flick.tv.phone.discover.DiscoverQuickInterestsSheet
import app.flick.tv.phone.discover.DiscoverSmartHomeProSection
import app.flick.tv.phone.discover.DiscoverStudioSheet
import app.flick.tv.phone.discover.DiscoverTopCommandBar
import app.flick.tv.phone.discover.DiscoverWeatherBentoCard
import app.flick.tv.phone.discover.NEWS_FILTER_FOR_YOU
import app.flick.tv.phone.discover.NewsArticleReaderSheet
import app.flick.tv.phone.discover.NewsPersonalizationEngine
import app.flick.tv.phone.discover.NewsPersonalizationStore
import app.flick.tv.phone.discover.modulesForDiscoverTab
import app.flick.tv.phone.smartspace.SystemSignalsCollector
import app.flick.tv.weather.WeatherReading
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.CalendarEventItem
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.JellyfinRecItem
import de.faserf.common.intelligence.CustomApiCardResult
import de.faserf.common.intelligence.CustomApiWebhookCardClient
import de.faserf.common.intelligence.FinanceQuote
import de.faserf.common.intelligence.FinanceWatchlistClient
import de.faserf.common.news.GoogleNewsRssEngine
import de.faserf.common.news.NewsArticle
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hermesjarvis.HermesInsight
import de.faserf.hermesjarvis.HermesIntelligenceClient
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

/** Kept for source compatibility with callers referencing MinusOneMode. */
enum class MinusOneMode { BENTO, BRIEFING, GOOGLE }

private const val DISCOVER_CACHE_PREFS = "discover_plus_feed_cache_v1"
private const val K_NEWS_CACHE = "news_cache_json"
private const val K_FINANCE_CACHE = "finance_cache_json"

/**
 * Modular, offline-first, Material 3 Expressive Discover+ Minus-One Hub (Pager Page 0).
 * Supports 10 toggleable/reorderable modules, native Google News & Custom RSS with in-app reader,
 * Smart Home Pro panel, Extended Weather Forecast, Calendar/Alarm, Device Monitor, Finance/Packages,
 * Custom APIs, Pull-to-Refresh, and the in-screen Discover+ Studio editor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneMinusOneDashboard(
    metrics: AdaptiveViewportMetrics,
    playbackController: FaserfPlaybackController?,
    haEntities: List<HaLiveEntity>,
    videoItems: List<VideoHubItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    onToggleHaEntity: (HaLiveEntity) -> Unit,
    onOpenMusic: () -> Unit,
    onOpenVideoItem: (VideoHubItem) -> Unit,
    onOpenJellyfinItem: (JellyfinRecItem) -> Unit,
    onRequestHandoff: (UniversalHandoffPayload) -> Unit,
    onOpenHomeAssistant: () -> Unit,
    modifier: Modifier = Modifier,
    unifiedContinue: List<de.faserf.cinema.state.UnifiedContinueEntry> = emptyList(),
    ecoConfig: FaserfRuntimeConfig? = null,
    weather: WeatherReading? = null,
    onOpenHermes: (() -> Unit)? = null,
    onConfigureSection: ((String) -> Unit)? = null,
    onHideUnavailable: (() -> Unit)? = null,
    agentsCard: (@Composable () -> Unit)? = null,
    pluginShelvesSlot: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val german = remember(currentLocale) { currentLocale.language == "de" }
    val bentoCols = metrics.bentoColumns.coerceIn(1, 3)
    val store = remember(context) { DiscoverAndSmartSpaceStore.get(context) }
    val personalizationStore = remember(context) { NewsPersonalizationStore.get(context) }
    val affinityProfile by personalizationStore.profile.collectAsStateWithLifecycle()
    val discoverCfg by store.discover.collectAsStateWithLifecycle()
    val phonePrefs by PhoneLauncherPrefsStore.get(context).state.collectAsStateWithLifecycle()
    val liveUpdates by LauncherNotificationListenerService.liveUpdates.collectAsStateWithLifecycle()

    var showStudio by remember { mutableStateOf(false) }
    var showQuickInterests by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableStateOf(DiscoverHubTab.FOR_YOU) }
    var readerArticle by remember { mutableStateOf<NewsArticle?>(null) }
    var configurePrompt by remember { mutableStateOf<de.faserf.common.FeatureAvailability?>(null) }
    var selectedNewsFilter by remember { mutableStateOf(NEWS_FILTER_FOR_YOU) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var isRefreshing by remember { mutableStateOf(false) }
    var flashlightOn by remember { mutableStateOf(false) }

    // Instant warm-start from local offline caches
    val cachePrefs = remember(context) { context.getSharedPreferences(DISCOVER_CACHE_PREFS, Context.MODE_PRIVATE) }
    var newsArticles by remember {
        mutableStateOf(
            cachePrefs.getString(K_NEWS_CACHE, null)
                ?.let { GoogleNewsRssEngine.decodeCacheJson(it).second }
                .orEmpty(),
        )
    }
    var newsLoading by remember { mutableStateOf(false) }
    var financeQuotes by remember {
        mutableStateOf(
            cachePrefs.getString(K_FINANCE_CACHE, null)
                ?.let { FinanceWatchlistClient.decodeCacheJson(it).second }
                .orEmpty(),
        )
    }
    var customApiResults by remember { mutableStateOf<List<CustomApiCardResult>>(emptyList()) }
    var calendarEvents by remember { mutableStateOf<List<CalendarEventItem>>(emptyList()) }
    var briefings by remember { mutableStateOf<List<HermesInsight>>(emptyList()) }

    val signals = remember(refreshNonce, liveUpdates, flashlightOn) {
        SystemSignalsCollector.collect(context, liveUpdates, flashlightOn)
    }

    // Opt-in zero-leak fetches: disabled modules make 0 network requests.
    LaunchedEffect(
        refreshNonce,
        discoverCfg.enabledModules,
        discoverCfg.newsTopics,
        discoverCfg.newsCustomQueries,
        discoverCfg.customRssFeeds,
        discoverCfg.mutedNewsSources,
        discoverCfg.newsLanguageOverride,
    ) {
        if (DiscoverModuleId.GOOGLE_NEWS in discoverCfg.enabledModules) {
            val cachedRaw = cachePrefs.getString(K_NEWS_CACHE, null)
            val cacheFresh = cachedRaw != null && refreshNonce == 0 &&
                (System.currentTimeMillis() - GoogleNewsRssEngine.decodeCacheJson(cachedRaw).first < GoogleNewsRssEngine.DEFAULT_CACHE_TTL_MS)
            if (!cacheFresh || newsArticles.isEmpty()) {
                newsLoading = true
                val fetched = GoogleNewsRssEngine.fetchFeeds(
                    topics = discoverCfg.newsTopics,
                    customQueries = discoverCfg.newsCustomQueries,
                    customFeeds = discoverCfg.customRssFeeds,
                    mutedSources = discoverCfg.mutedNewsSources,
                    locale = currentLocale,
                    languageOverride = discoverCfg.newsLanguageOverride,
                    ecoConfig = ecoConfig,
                )
                if (fetched.isNotEmpty()) {
                    newsArticles = fetched
                    cachePrefs.edit().putString(K_NEWS_CACHE, GoogleNewsRssEngine.encodeCacheJson(fetched)).apply()
                }
                newsLoading = false
            }
        }
    }

    LaunchedEffect(refreshNonce, discoverCfg.enabledModules, discoverCfg.financeTickers) {
        if (DiscoverModuleId.FINANCE_TRANSIT_PACKAGES in discoverCfg.enabledModules && discoverCfg.financeTickers.isNotEmpty()) {
            val fetched = FinanceWatchlistClient.fetchQuotes(discoverCfg.financeTickers)
            if (fetched.isNotEmpty()) {
                financeQuotes = fetched
                cachePrefs.edit().putString(K_FINANCE_CACHE, FinanceWatchlistClient.encodeCacheJson(fetched)).apply()
            }
        }
    }

    LaunchedEffect(refreshNonce, discoverCfg.enabledModules, discoverCfg.customApiCards) {
        if (DiscoverModuleId.PLUGINS_CUSTOM_API in discoverCfg.enabledModules && discoverCfg.customApiCards.isNotEmpty()) {
            customApiResults = CustomApiWebhookCardClient.fetchAll(discoverCfg.customApiCards)
        }
    }

    LaunchedEffect(refreshNonce, discoverCfg.enabledModules) {
        if (DiscoverModuleId.CALENDAR_ALARM in discoverCfg.enabledModules) {
            calendarEvents = LocalCalendarAndContactsProvider.loadUpcomingEvents(context, horizonDays = 3)
        }
    }

    LaunchedEffect(refreshNonce, ecoConfig?.haUrl, ecoConfig?.hermesUrl, discoverCfg.enabledModules) {
        if (DiscoverModuleId.AI_FLEET_HUB in discoverCfg.enabledModules && ecoConfig != null && (briefings.isEmpty() || refreshNonce > 0)) {
            briefings = listOf(HermesIntelligenceClient.fetchAutoBriefing(ecoConfig, JSONObject(), false))
        }
        isRefreshing = false
    }

    val deckFlow = remember(playbackController) {
        playbackController?.uiState?.map { ui ->
            DiscoverMiniDeckSlice(
                trackId = ui.track?.id.orEmpty(), title = ui.track?.title.orEmpty(), artist = ui.track?.artist.orEmpty(),
                artworkUrl = ui.track?.artworkUrl.orEmpty(), uri = ui.track?.uri.orEmpty(), durationMs = ui.durationMs,
                isPlaying = ui.isPlaying, shuffle = ui.shuffle, queueIds = ui.queue.map { it.id },
            )
        }?.distinctUntilChanged()
    }
    val deck by (deckFlow?.collectAsStateWithLifecycle(initialValue = DiscoverMiniDeckSlice())
        ?: remember { mutableStateOf(DiscoverMiniDeckSlice()) })

    val haWeather = remember(haEntities) {
        haEntities.firstOrNull { it.domain == "weather" && it.state.isNotBlank() && it.state != "unavailable" }
            ?.let { "${it.currentTemp} ${it.state.replaceFirstChar(Char::uppercase)}".trim() }.orEmpty()
    }
    val compact = discoverCfg.density == DiscoverDensity.COMPACT
    val orderedModules = remember(discoverCfg.moduleOrder, discoverCfg.enabledModules) {
        discoverCfg.orderedEnabledModules()
    }
    val tabModules = remember(selectedTab, orderedModules) {
        modulesForDiscoverTab(selectedTab, orderedModules)
    }
    val forYouArticles = remember(newsArticles, affinityProfile) {
        NewsPersonalizationEngine.rankForYou(newsArticles, affinityProfile)
    }
    val displayedArticles = if (selectedNewsFilter == NEWS_FILTER_FOR_YOU) forYouArticles else newsArticles

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            isRefreshing = true
            refreshNonce++
            scope.launch { kotlinx.coroutines.delay(900L); isRefreshing = false }
        },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "discover_top_bar") {
                DiscoverTopCommandBar(
                    german = german,
                    onSearch = { launchGoogleSearch(context) },
                    onVoice = { launchGoogleVoiceSearch(context) },
                    onLens = { PhoneSystemActions.openGoogleLens(context) },
                    onAiPrompt = { onOpenHermes?.invoke() ?: PhoneSystemActions.openGoogleAiSearch(context) },
                    onOpenStudio = { showStudio = true },
                )
            }

            item(key = "discover_hub_tabs") {
                DiscoverHubTabBar(
                    selected = selectedTab,
                    german = german,
                    onSelect = { selectedTab = it },
                )
            }

            if (tabModules.isEmpty()) {
                item(key = "discover_empty_tab") {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = if (german) "Keine Module in diesem Tab aktiviert." else "No modules enabled in this tab.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = { showStudio = true }) {
                                Text(if (german) "Studio öffnen" else "Open Studio")
                            }
                        }
                    }
                }
            }

            items(tabModules, key = { it.name }) { mod ->
                when (mod) {
                    DiscoverModuleId.LIVE_UPDATES -> if (phonePrefs.liveUpdatesEnabled && liveUpdates.isNotEmpty()) {
                        PhoneLiveUpdatesStrip(liveUpdates = liveUpdates)
                    }
                    DiscoverModuleId.WEATHER_BENTO -> DiscoverWeatherBentoCard(
                        weather = weather,
                        locationName = "",
                        german = german,
                        compact = compact,
                        haWeatherFallback = haWeather,
                        onClick = { PhoneSystemActions.openWebSearch(context, if (german) "Wetter" else "Weather") },
                    )
                    DiscoverModuleId.SMART_HOME_PRO -> {
                        val haAvail = ecoConfig?.let { de.faserf.common.FeatureAvailabilityResolver.forFeature(it, "tab_home") }
                        if (haAvail != null && !haAvail.available && ecoConfig.hideUnavailableFeatures) {
                            // Hidden per user preference.
                        } else if (haAvail != null && !haAvail.available) {
                            Surface(
                                onClick = { configurePrompt = haAvail },
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = app.flick.tv.ui.components.FEATURE_DISABLED_ALPHA),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(if (german) "Smart Home" else "Smart Home", style = MaterialTheme.typography.titleSmall)
                                    app.flick.tv.ui.components.FeatureUnavailableBadge(hint = haAvail.localizedHint(german))
                                }
                            }
                        } else {
                            DiscoverSmartHomeProSection(
                                entities = haEntities,
                                pinnedEntityIds = discoverCfg.pinnedHaEntityIds,
                                pinnedSceneIds = discoverCfg.pinnedSceneIds,
                                cols = bentoCols,
                                german = german,
                                onToggleEntity = onToggleHaEntity,
                                onOpenFullSmartHome = onOpenHomeAssistant,
                            )
                        }
                    }
                    DiscoverModuleId.CALENDAR_ALARM -> DiscoverCalendarAlarmCard(
                        events = calendarEvents,
                        nextAlarmLabel = signals.nextAlarmLabel,
                        german = german,
                    )
                    DiscoverModuleId.AI_FLEET_HUB -> {
                        val aiAvail = ecoConfig?.let { de.faserf.common.FeatureAvailabilityResolver.forFeature(it, "tab_agents") }
                        if (aiAvail != null && !aiAvail.available && ecoConfig.hideUnavailableFeatures) {
                            // Hidden per user preference.
                        } else if (aiAvail != null && !aiAvail.available) {
                            Surface(
                                onClick = { configurePrompt = aiAvail },
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = app.flick.tv.ui.components.FEATURE_DISABLED_ALPHA),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(if (german) "KI & Assistent" else "AI & Assistant", style = MaterialTheme.typography.titleSmall)
                                    app.flick.tv.ui.components.FeatureUnavailableBadge(hint = aiAvail.localizedHint(german))
                                }
                            }
                        } else {
                            DiscoverAiFleetHubCard(
                                briefings = briefings,
                                german = german,
                                agentsCard = agentsCard,
                                onOpenHermes = { onOpenHermes?.invoke() ?: onOpenHomeAssistant() },
                            )
                        }
                    }
                    DiscoverModuleId.GOOGLE_NEWS -> DiscoverNewsFeedSection(
                        articles = displayedArticles,
                        bookmarkedArticles = discoverCfg.bookmarkedArticles,
                        topics = discoverCfg.newsTopics,
                        customQueries = discoverCfg.newsCustomQueries,
                        selectedFilter = selectedNewsFilter,
                        isLoading = newsLoading,
                        german = german,
                        compact = compact,
                        onSelectFilter = { selectedNewsFilter = it },
                        onOpenArticle = { art ->
                            personalizationStore.recordRead(art)
                            readerArticle = art
                        },
                        onToggleBookmark = { art ->
                            store.toggleBookmark(art)
                            personalizationStore.recordBookmark(art)
                        },
                        onShareArticle = { art ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, art.title)
                                putExtra(Intent.EXTRA_TEXT, "${art.title}\n${art.url}")
                            }
                            runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                .onFailure { Toast.makeText(context, if (german) "Teilen nicht verfügbar" else "Share unavailable", Toast.LENGTH_SHORT).show() }
                        },
                        onMuteSource = { src ->
                            store.muteNewsSource(src)
                            personalizationStore.recordMute(src)
                            newsArticles = GoogleNewsRssEngine.filterAndDedupe(newsArticles, discoverCfg.mutedNewsSources + src)
                        },
                        likedUrls = affinityProfile.likedUrls,
                        dislikedUrls = affinityProfile.dislikedUrls,
                        onToggleLike = { art ->
                            val liked = personalizationStore.toggleLike(art)
                            Toast.makeText(
                                context,
                                if (liked) (if (german) "Mehr davon in Für dich" else "More like this in For You")
                                else (if (german) "Bewertung entfernt" else "Feedback removed"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onToggleDislike = { art ->
                            val disliked = personalizationStore.toggleDislike(art)
                            Toast.makeText(
                                context,
                                if (disliked) (if (german) "Weniger davon in Für dich" else "Less like this in For You")
                                else (if (german) "Bewertung entfernt" else "Feedback removed"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onOpenInterests = { showQuickInterests = true },
                    )
                    DiscoverModuleId.MEDIA_CONTINUITY -> DiscoverMediaContinuitySection(
                        deck = deck,
                        playbackController = playbackController,
                        videoItems = videoItems,
                        jellyfinRecs = jellyfinRecs,
                        german = german,
                        onOpenMusic = onOpenMusic,
                        onOpenVideoItem = onOpenVideoItem,
                        onOpenJellyfinItem = onOpenJellyfinItem,
                        onRequestHandoff = onRequestHandoff,
                    )
                    DiscoverModuleId.DEVICE_MONITOR -> DiscoverDeviceMonitorCard(
                        signals = signals,
                        german = german,
                        onToggleFlashlight = { flashlightOn = SystemSignalsCollector.toggleFlashlight(context, flashlightOn) },
                    )
                    DiscoverModuleId.FINANCE_TRANSIT_PACKAGES -> DiscoverFinanceTransitPackagesCard(
                        quotes = financeQuotes,
                        packages = signals.packageDeliveries,
                        german = german,
                    )
                    DiscoverModuleId.PLUGINS_CUSTOM_API -> DiscoverCustomApiCard(
                        results = customApiResults,
                        pluginShelvesSlot = pluginShelvesSlot,
                    )
                }
            }
        }
    }

    if (showStudio) {
        DiscoverStudioSheet(store = store, haEntities = haEntities, german = german, onDismiss = { showStudio = false })
    }
    if (showQuickInterests) {
        DiscoverQuickInterestsSheet(store = store, german = german, onDismiss = { showQuickInterests = false })
    }
    configurePrompt?.let { target ->
        app.flick.tv.ui.components.ConfigureFeaturePromptDialog(
            availability = target,
            isGerman = german,
            isTv = false,
            onConfigureNow = { sec -> onConfigureSection?.invoke(sec) ?: onOpenHomeAssistant() },
            onToggleHideUnavailable = { onHideUnavailable?.invoke() },
            onDismiss = { configurePrompt = null },
        )
    }
    readerArticle?.let { art ->
        val isBookmarked = discoverCfg.bookmarkedArticles.any { it.url == art.url }
        NewsArticleReaderSheet(
            article = art, isBookmarked = isBookmarked, german = german, ecoConfig = ecoConfig,
            isLiked = art.url in affinityProfile.likedUrls, isDisliked = art.url in affinityProfile.dislikedUrls,
            onToggleLike = { val ok = personalizationStore.toggleLike(art); Toast.makeText(context, if (ok) (if (german) "Mehr davon" else "More like this") else (if (german) "Entfernt" else "Removed"), Toast.LENGTH_SHORT).show() },
            onToggleDislike = { val ok = personalizationStore.toggleDislike(art); Toast.makeText(context, if (ok) (if (german) "Weniger davon" else "Less like this") else (if (german) "Entfernt" else "Removed"), Toast.LENGTH_SHORT).show() },
            onToggleBookmark = { store.toggleBookmark(art); personalizationStore.recordBookmark(art) },
            onMuteSource = { src -> store.muteNewsSource(src); personalizationStore.recordMute(src); newsArticles = GoogleNewsRssEngine.filterAndDedupe(newsArticles, discoverCfg.mutedNewsSources + src); readerArticle = null },
            onDismiss = { readerArticle = null },
        )
    }
}
