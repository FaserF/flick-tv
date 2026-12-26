// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import de.faserf.common.FaserfLogger
import de.faserf.notify.EscalationPreset
import de.faserf.notify.EscalationTier
import de.faserf.notify.escalation.EscalationEngine
import de.faserf.shorts.OnDeviceShortVectorEngine
import de.faserf.shorts.ShortEngagementEvent
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortFeedRanker
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortPlaybackMode
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortUrlParser
import de.faserf.shorts.ShortsRemoteVectorClient
import de.faserf.shortshub.providers.EncryptedProviderSessionVault
import de.faserf.shortshub.providers.InstagramReelsAdapter
import de.faserf.shortshub.providers.TikTokShortsAdapter
import de.faserf.shortshub.providers.YouTubeShortsAdapter
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.auth.LocalVideoLibraryStore
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.wellbeing.CommitmentLockEvaluator
import de.faserf.wellbeing.PolicyChangeResult
import de.faserf.wellbeing.WellbeingEngine
import de.faserf.wellbeing.WellbeingGateDecision
import de.faserf.wellbeing.WellbeingJsonCodec
import de.faserf.wellbeing.WellbeingPolicy
import de.faserf.wellbeing.WellbeingPreset
import de.faserf.wellbeing.WellbeingUsageSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Central orchestrator for the Phone-only Shorts Virtual App.
 * Connects YouTube (100% native), Instagram Reels & TikTok (hybrid), on-device 256-dim
 * vector personalization, optional PG18 `pgvector` hub sync, and the opt-in Wellbeing engine.
 */
class ShortsHubController(
    private val storageDir: File,
    private val innerTube: InnerTubeClient,
    private val sessionVault: EncryptedProviderSessionVault,
    private val hasYouTubeVaultAuth: () -> Boolean,
    private val localVideoLibrary: LocalVideoLibraryStore? = null,
    private val hermesUrlProvider: () -> String = { "" },
    private val hermesTokenProvider: () -> String = { "" },
    private val mediaHubUrlProvider: () -> String = { "" },
    private val mediaHubTokenProvider: () -> String = { "" },
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val vectorEngine = OnDeviceShortVectorEngine()
    val wellbeingEngine = WellbeingEngine()
    private val ranker = ShortFeedRanker(vectorEngine)
    private val remoteClient = ShortsRemoteVectorClient()

    val youtubeAdapter = YouTubeShortsAdapter(innerTube, hasYouTubeVaultAuth)
    val instagramAdapter = InstagramReelsAdapter(sessionVault, remoteClient, mediaHubUrlProvider, mediaHubTokenProvider)
    val tiktokAdapter = TikTokShortsAdapter(sessionVault, remoteClient, mediaHubUrlProvider, mediaHubTokenProvider)

    private val vectorFile = File(storageDir, "shorts_vector_profile_v1.json")
    private val wellbeingFile = File(storageDir, "shorts_wellbeing_v1.json")
    private val libraryFile = File(storageDir, "shorts_library_v1.json")
    private val settingsFile = File(storageDir, "shorts_settings_v1.json")

    private val rawPool = ConcurrentHashMap<String, ShortItem>()
    private val seenKeys = ConcurrentHashMap.newKeySet<String>()
    private val loadFeedMutex = Mutex()
    @Volatile private var nextYtCursor = ""
    @Volatile private var currentItemStartedMs = 0L

    private val _uiState = MutableStateFlow(ShortsHubUiState())
    val uiState: StateFlow<ShortsHubUiState> = _uiState.asStateFlow()

    init {
        storageDir.mkdirs()
        loadPersistedState()
    }

    fun evaluateEntryGate() {
        val now = nowMsProvider()
        val s = _uiState.value
        val (effectivePolicy, resolvedUsage) = CommitmentLockEvaluator.resolvePendingIfMature(s.policy, s.usage, now)
        val rolled = wellbeingEngine.rolloverDayIfNeeded(resolvedUsage, now)
        val decision = wellbeingEngine.evaluateEntry(effectivePolicy, rolled, now, startDelayCompleted = s.startDelayCompleted)
        _uiState.update { it.copy(policy = effectivePolicy, usage = rolled, gateDecision = decision, providerStatuses = buildStatuses(it.settings)) }
        if (effectivePolicy != s.policy || rolled != s.usage) persistWellbeing()
    }

    fun completeStartDelay() {
        _uiState.update { it.copy(startDelayCompleted = true) }
        evaluateEntryGate()
    }

    fun dismissMicroBreakOrBatch() {
        val resetEsc = EscalationEngine.initial(EscalationPreset.SHORTS_AGGRESSIVE)
        _uiState.update {
            it.copy(
                usage = wellbeingEngine.resetBatchCounter(it.usage),
                escalationSpec = resetEsc,
                gateDecision = WellbeingGateDecision.Allowed(dopamineSaturation = wellbeingEngine.calculateDopamineSaturation(it.policy, it.usage.sessionWatchedSec)),
            )
        }
        persistWellbeing()
    }

    fun grantWellbeingExtension() {
        val now = nowMsProvider()
        _uiState.update {
            val nextEsc = EscalationEngine.snooze(it.escalationSpec)
            val nextUsage = if (nextEsc.tier == EscalationTier.CRITICAL_OVERLAY) {
                it.usage
            } else {
                wellbeingEngine.grantExtension(it.policy, it.usage, now)
            }
            val nextGate = wellbeingEngine.evaluateEntry(it.policy, nextUsage, now, startDelayCompleted = true)
            it.copy(
                usage = nextUsage,
                escalationSpec = nextEsc,
                gateDecision = nextGate,
                statusBanner = if (nextEsc.tier == EscalationTier.CRITICAL_OVERLAY) {
                    "Snooze cap reached — hold to dismiss break required"
                } else {
                    it.statusBanner
                },
            )
        }
        persistWellbeing()
        syncWellbeingToHubAsync()
    }

    fun onWatchTick(deltaSec: Long = 1L) {
        val now = nowMsProvider()
        _uiState.update { s ->
            if (s.gateDecision !is WellbeingGateDecision.Allowed) return@update s
            val nextUsage = wellbeingEngine.recordWatchTick(s.policy, s.usage, deltaSec, now)
            val nextGate = wellbeingEngine.evaluateEntry(s.policy, nextUsage, now, startDelayCompleted = true)
            val nextEsc = if (nextGate !is WellbeingGateDecision.Allowed) {
                EscalationEngine.escalate(s.escalationSpec)
            } else {
                s.escalationSpec
            }
            s.copy(usage = nextUsage, gateDecision = nextGate, escalationSpec = nextEsc)
        }
        if (_uiState.value.usage.watchedSecToday % 10L == 0L) persistWellbeing()
    }

    fun applyPreset(preset: WellbeingPreset) {
        requestPolicyChange(preset.toPolicy())
    }

    fun requestPolicyChange(proposed: WellbeingPolicy): PolicyChangeResult {
        val now = nowMsProvider()
        val result = CommitmentLockEvaluator.evaluateChange(_uiState.value.policy, proposed, now)
        when (result) {
            is PolicyChangeResult.AppliedImmediately -> {
                _uiState.update { it.copy(policy = result.policy, usage = it.usage.copy(pendingPolicyChange = null), statusBanner = "Wellbeing updated") }
                evaluateEntryGate()
            }
            is PolicyChangeResult.DeferredByCommitmentLock -> {
                _uiState.update { it.copy(usage = it.usage.copy(pendingPolicyChange = result.pending), statusBanner = "Commitment Lock active — change scheduled") }
            }
        }
        persistWellbeing()
        syncWellbeingToHubAsync()
        return result
    }

    fun cancelPendingPolicyChange() {
        _uiState.update { it.copy(usage = it.usage.copy(pendingPolicyChange = null), statusBanner = "Scheduled change cancelled") }
        persistWellbeing()
    }

    fun updateSettings(transform: (ShortsSettings) -> ShortsSettings) {
        _uiState.update { s ->
            val next = transform(s.settings)
            s.copy(settings = next, providerStatuses = buildStatuses(next))
        }
        persistSettings()
    }

    fun completeOnboarding(selectedTopics: List<String>, importLocalYouTubeSeed: Boolean) {
        vectorEngine.applyOnboardingInterests(selectedTopics)
        if (importLocalYouTubeSeed) seedFromLocalVideoLibrary()
        updateSettings { it.copy(onboardingCompleted = true, localVideoSeedEnabled = importLocalYouTubeSeed) }
        refreshInspection()
        persistVector()
        scope.launch { loadFeed(reset = true) }
    }

    fun seedFromLocalVideoLibrary() {
        val store = localVideoLibrary ?: return
        runCatching {
            val snap = store.snapshot()
            val subs = snap.subscribedChannels.map { it.channelName.ifBlank { it.title } }
            val recent = snap.watchHistory.take(30).map { it.title }
            vectorEngine.seedFromLocalVideoLibrary(subs, recent)
            refreshInspection()
            persistVector()
        }.onFailure { FaserfLogger.w(TAG, "Local seed import failed: ${it.message}", it) }
    }

    fun setFilter(filter: ShortFeedFilter) {
        _uiState.update { it.copy(filter = filter, activeIndex = 0) }
        rerankFeed()
        if (_uiState.value.feed.size < 3) scope.launch { loadFeed(reset = false) }
    }

    suspend fun loadFeed(reset: Boolean = false) {
        if (!loadFeedMutex.tryLock()) return
        try {
            _uiState.update { it.copy(isLoadingFeed = true, errorMessage = "") }
            if (reset) nextYtCursor = ""
            val anon = _uiState.value.settings.anonymousYouTubeMode
            val seeds = vectorEngine.topSeedTopics(limit = 4)
            val (ytItems, ytNext) = runCatching { youtubeAdapter.fetchFeed(seeds, nextYtCursor, anon) }
                .getOrDefault(emptyList<ShortItem>() to "")
            val igDeferred = scope.async { runCatching { instagramAdapter.fetchFeed(seeds, "", anon).first }.getOrDefault(emptyList()) }
            val ttDeferred = scope.async { runCatching { tiktokAdapter.fetchFeed(seeds, "", anon).first }.getOrDefault(emptyList()) }
            nextYtCursor = ytNext
            ytItems.forEach { rawPool[it.itemKey] = it }
            igDeferred.await().forEach { rawPool[it.itemKey] = it }
            ttDeferred.await().forEach { rawPool[it.itemKey] = it }
            rerankFeed()
            _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) }
            val first = _uiState.value.feed.firstOrNull()
            if (first != null && !first.isPlayableNatively) resolveItemStream(first)
        } finally {
            _uiState.update { it.copy(isLoadingFeed = false) }
            loadFeedMutex.unlock()
        }
    }

    suspend fun openByUrlOrId(rawUrlOrId: String, providerHint: String? = null) {
        val parsed = ShortUrlParser.parse(rawUrlOrId)
        val targetProvider = parsed?.provider ?: ShortProvider.fromId(providerHint) ?: ShortProvider.YOUTUBE
        val resolved = when (targetProvider) {
            ShortProvider.YOUTUBE -> youtubeAdapter.resolveByUrlOrId(rawUrlOrId, _uiState.value.settings.anonymousYouTubeMode)
            ShortProvider.INSTAGRAM -> instagramAdapter.resolveByUrlOrId(rawUrlOrId, _uiState.value.settings.anonymousYouTubeMode)
            ShortProvider.TIKTOK -> tiktokAdapter.resolveByUrlOrId(rawUrlOrId, _uiState.value.settings.anonymousYouTubeMode)
        } ?: return
        rawPool[resolved.itemKey] = resolved
        _uiState.update { s ->
            val rest = s.feed.filterNot { it.itemKey == resolved.itemKey }
            s.copy(feed = listOf(resolved) + rest, activeIndex = 0, providerStatuses = buildStatuses(s.settings))
        }
    }

    suspend fun resolveItemStream(item: ShortItem): ShortItem? {
        if (item.isPlayableNatively && item.streamUrl.isNotBlank()) return item
        val resolved = when (item.provider) {
            ShortProvider.YOUTUBE -> youtubeAdapter.resolveByUrlOrId(item.externalId, _uiState.value.settings.anonymousYouTubeMode)
            ShortProvider.INSTAGRAM -> instagramAdapter.resolveByUrlOrId(item.canonicalUrl, _uiState.value.settings.anonymousYouTubeMode)
            ShortProvider.TIKTOK -> tiktokAdapter.resolveByUrlOrId(item.canonicalUrl, _uiState.value.settings.anonymousYouTubeMode)
        } ?: return null
        rawPool[resolved.itemKey] = resolved
        _uiState.update { s -> s.copy(feed = s.feed.map { if (it.itemKey == resolved.itemKey) resolved else it }) }
        return resolved
    }

    fun onPageChanged(newIndex: Int, previousWatchMs: Long) {
        val s = _uiState.value
        val prevItem = s.feed.getOrNull(s.activeIndex)
        val now = nowMsProvider()
        if (prevItem != null && prevItem.itemKey != s.feed.getOrNull(newIndex)?.itemKey) {
            val watchedMs = previousWatchMs.takeIf { it > 0L } ?: (if (currentItemStartedMs > 0L) now - currentItemStartedMs else 0L)
            recordSignal(ShortEngagementEvent(item = prevItem, watchDurationMs = watchedMs, timestampMs = now))
            seenKeys += prevItem.itemKey
            val nextUsage = wellbeingEngine.recordItemCompleted(s.policy, s.usage, now)
            val gate = wellbeingEngine.evaluateItemTransition(s.policy, nextUsage, now)
            _uiState.update { it.copy(usage = nextUsage, gateDecision = gate, historyItems = (listOf(prevItem) + it.historyItems.filterNot { h -> h.itemKey == prevItem.itemKey }).take(100)) }
            persistWellbeing()
            persistLibrary()
        }
        currentItemStartedMs = now
        _uiState.update { it.copy(activeIndex = newIndex.coerceIn(0, (it.feed.size - 1).coerceAtLeast(0))) }
        val current = _uiState.value.feed.getOrNull(newIndex)
        if (current != null) scope.launch { resolveItemStream(current) }
        val nextItem = _uiState.value.feed.getOrNull(newIndex + 1)
        if (nextItem != null) scope.launch { resolveItemStream(nextItem) }
        if (newIndex >= _uiState.value.feed.size - 4) scope.launch { loadFeed(reset = false) }
    }

    suspend fun search(query: String) {
        val clean = query.trim()
        _uiState.update { it.copy(searchQuery = clean, isSearching = clean.isNotBlank()) }
        if (clean.isEmpty()) {
            _uiState.update { it.copy(discoverResults = emptyList(), isSearching = false) }
            return
        }
        val anon = _uiState.value.settings.anonymousYouTubeMode
        val hits = buildList {
            ShortUrlParser.parse(clean)?.let { parsed ->
                val resolved = when (parsed.provider) {
                    ShortProvider.YOUTUBE -> youtubeAdapter.resolveByUrlOrId(clean, anon)
                    ShortProvider.INSTAGRAM -> instagramAdapter.resolveByUrlOrId(clean, anon)
                    ShortProvider.TIKTOK -> tiktokAdapter.resolveByUrlOrId(clean, anon)
                }
                if (resolved != null) add(resolved)
            }
            addAll(runCatching { youtubeAdapter.search(clean, anonymousMode = anon).first }.getOrDefault(emptyList()))
        }.distinctBy { it.itemKey }
        hits.forEach { rawPool[it.itemKey] = it }
        _uiState.update { it.copy(discoverResults = hits, isSearching = false) }
    }

    fun toggleLike(item: ShortItem) {
        val wasLiked = item.itemKey in _uiState.value.likedIds
        _uiState.update { s ->
            val nextLiked = if (wasLiked) s.likedIds - item.itemKey else s.likedIds + item.itemKey
            s.copy(likedIds = nextLiked, dislikedIds = s.dislikedIds - item.itemKey)
        }
        if (!wasLiked) recordSignal(ShortEngagementEvent(item = item, liked = true, timestampMs = nowMsProvider()))
        persistLibrary()
    }

    fun toggleDislike(item: ShortItem) {
        val was = item.itemKey in _uiState.value.dislikedIds
        _uiState.update { s ->
            s.copy(dislikedIds = if (was) s.dislikedIds - item.itemKey else s.dislikedIds + item.itemKey, likedIds = s.likedIds - item.itemKey)
        }
        if (!was) recordSignal(ShortEngagementEvent(item = item, disliked = true, timestampMs = nowMsProvider()))
        persistLibrary()
    }

    fun toggleSave(item: ShortItem) {
        val was = item.itemKey in _uiState.value.savedIds
        _uiState.update { s ->
            val nextSaved = if (was) s.savedIds - item.itemKey else s.savedIds + item.itemKey
            val nextList = if (was) s.savedItems.filterNot { it.itemKey == item.itemKey } else listOf(item) + s.savedItems.filterNot { it.itemKey == item.itemKey }
            s.copy(savedIds = nextSaved, savedItems = nextList)
        }
        if (!was) recordSignal(ShortEngagementEvent(item = item, saved = true, timestampMs = nowMsProvider()))
        persistLibrary()
    }

    fun toggleSubscribe(creatorId: String) {
        if (creatorId.isBlank()) return
        _uiState.update { s ->
            val next = if (creatorId in s.subscribedCreators) s.subscribedCreators - creatorId else s.subscribedCreators + creatorId
            s.copy(subscribedCreators = next)
        }
        persistLibrary()
    }

    fun markLessLikeThis(item: ShortItem) {
        recordSignal(ShortEngagementEvent(item = item, lessLikeThis = true, timestampMs = nowMsProvider()))
        _uiState.update { s -> s.copy(feed = s.feed.filterNot { it.itemKey == item.itemKey }, statusBanner = "Showing less like this") }
    }

    fun blockTopic(item: ShortItem, topic: String) {
        recordSignal(ShortEngagementEvent(item = item, blockedTopic = topic, timestampMs = nowMsProvider()))
        rerankFeed()
    }

    fun blockCreator(item: ShortItem) {
        recordSignal(ShortEngagementEvent(item = item, blockedCreator = true, timestampMs = nowMsProvider()))
        rerankFeed()
    }

    fun boostTopic(topic: String) { vectorEngine.boostTopic(topic); refreshInspection(); persistVector() }
    fun muteTopic(topic: String, block: Boolean = false) { vectorEngine.muteTopic(topic, block); refreshInspection(); persistVector(); rerankFeed() }
    fun unblockTopic(topic: String) { vectorEngine.unblockTopic(topic); refreshInspection(); persistVector() }
    fun resetVectorProfile() { vectorEngine.resetProfile(); refreshInspection(); persistVector() }
    fun clearHistory() { _uiState.update { it.copy(historyItems = emptyList()) }; persistLibrary() }
    fun saveProviderCookies(provider: ShortProvider, cookieHeader: String) { sessionVault.saveCookies(provider, cookieHeader); _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) } }
    fun logoutProvider(provider: ShortProvider) { sessionVault.clearProvider(provider); _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) } }

    fun loadComments(item: ShortItem) {
        if (item.provider != ShortProvider.YOUTUBE || item.commentsContinuation.isBlank()) {
            _uiState.update { it.copy(commentsOpenForItemKey = item.itemKey, comments = emptyList(), isLoadingComments = false) }
            return
        }
        _uiState.update { it.copy(commentsOpenForItemKey = item.itemKey, isLoadingComments = true) }
        scope.launch {
            val (list, _) = runCatching { innerTube.fetchComments(item.commentsContinuation) }.getOrDefault(emptyList<VideoComment>() to "")
            _uiState.update { it.copy(comments = list, isLoadingComments = false) }
        }
    }

    fun closeComments() { _uiState.update { it.copy(commentsOpenForItemKey = null) } }
    fun clearBanner() { _uiState.update { it.copy(statusBanner = "") } }

    fun recordSignal(event: ShortEngagementEvent) {
        vectorEngine.recordEngagement(event)
        refreshInspection()
        persistVector()
        if (_uiState.value.settings.pgVectorSyncEnabled && hermesUrlProvider().isNotBlank()) {
            scope.launch {
                val delta = if (event.lessLikeThis) -1.4f else if (event.liked || event.saved) 1.0f else if (event.watchDurationMs < 2000L) -0.65f else 0.4f
                remoteClient.sendSignal(hermesUrlProvider(), hermesTokenProvider(), "default", event, delta)
            }
        }
    }

    private fun rerankFeed() {
        val ranked = ranker.rank(rawPool.values.toList(), filter = _uiState.value.filter, seenItemKeys = seenKeys, limit = 40)
        _uiState.update { it.copy(feed = ranked) }
    }

    private fun refreshInspection() { _uiState.update { it.copy(inspection = vectorEngine.inspectProfile()) } }

    private fun buildStatuses(settings: ShortsSettings) = mapOf(
        ShortProvider.YOUTUBE to youtubeAdapter.status(settings.anonymousYouTubeMode),
        ShortProvider.INSTAGRAM to instagramAdapter.status(settings.anonymousYouTubeMode),
        ShortProvider.TIKTOK to tiktokAdapter.status(settings.anonymousYouTubeMode),
    )

    private fun syncWellbeingToHubAsync() {
        if (!_uiState.value.settings.pgVectorSyncEnabled || hermesUrlProvider().isBlank()) return
        val s = _uiState.value
        scope.launch {
            remoteClient.syncWellbeingState(
                hubBaseUrl = hermesUrlProvider(),
                token = hermesTokenProvider(),
                profileId = "default",
                policyJson = WellbeingJsonCodec.encodePolicy(s.policy),
                usageJson = WellbeingJsonCodec.encodeUsage(s.usage),
            )
        }
    }

    private fun loadPersistedState() {
        runCatching { if (vectorFile.exists()) vectorEngine.loadFromJson(vectorFile.readText(Charsets.UTF_8)) }
        val wbObj = runCatching { if (wellbeingFile.exists()) JSONObject(wellbeingFile.readText(Charsets.UTF_8)) else null }.getOrNull()
        val policy = wbObj?.optString("policy")?.takeIf { it.isNotBlank() }?.let(WellbeingJsonCodec::decodePolicy) ?: WellbeingPolicy()
        val usage = wbObj?.optString("usage")?.takeIf { it.isNotBlank() }?.let(WellbeingJsonCodec::decodeUsage) ?: WellbeingUsageSnapshot()
        val stObj = runCatching { if (settingsFile.exists()) JSONObject(settingsFile.readText(Charsets.UTF_8)) else null }.getOrNull()
        val settings = if (stObj != null) ShortsSettings(
            anonymousYouTubeMode = stObj.optBoolean("anonymousYouTubeMode", false),
            semanticEmbeddingsEnabled = stObj.optBoolean("semanticEmbeddingsEnabled", false),
            pgVectorSyncEnabled = stObj.optBoolean("pgVectorSyncEnabled", false),
            localVideoSeedEnabled = stObj.optBoolean("localVideoSeedEnabled", true),
            sponsorBlockEnabled = stObj.optBoolean("sponsorBlockEnabled", true),
            onboardingCompleted = stObj.optBoolean("onboardingCompleted", false),
            mutedByDefault = stObj.optBoolean("mutedByDefault", false),
        ) else ShortsSettings()
        val libObj = runCatching { if (libraryFile.exists()) JSONObject(libraryFile.readText(Charsets.UTF_8)) else null }.getOrNull()
        val liked = libObj?.optJSONArray("liked").toStringSet()
        val saved = libObj?.optJSONArray("saved").toStringSet()
        val subs = libObj?.optJSONArray("subs").toStringSet()
        _uiState.update {
            it.copy(
                policy = policy, usage = wellbeingEngine.rolloverDayIfNeeded(usage, nowMsProvider()),
                settings = settings, likedIds = liked, savedIds = saved, subscribedCreators = subs,
                inspection = vectorEngine.inspectProfile(), providerStatuses = buildStatuses(settings),
            )
        }
        evaluateEntryGate()
    }

    private fun persistVector() = runCatching { vectorFile.writeText(vectorEngine.toJson(), Charsets.UTF_8) }
    private fun persistWellbeing() = runCatching {
        val s = _uiState.value
        val obj = JSONObject().put("policy", WellbeingJsonCodec.encodePolicy(s.policy)).put("usage", WellbeingJsonCodec.encodeUsage(s.usage))
        wellbeingFile.writeText(obj.toString(), Charsets.UTF_8)
    }
    private fun persistSettings() = runCatching {
        val st = _uiState.value.settings
        val obj = JSONObject().put("anonymousYouTubeMode", st.anonymousYouTubeMode).put("semanticEmbeddingsEnabled", st.semanticEmbeddingsEnabled)
            .put("pgVectorSyncEnabled", st.pgVectorSyncEnabled).put("localVideoSeedEnabled", st.localVideoSeedEnabled)
            .put("sponsorBlockEnabled", st.sponsorBlockEnabled).put("onboardingCompleted", st.onboardingCompleted).put("mutedByDefault", st.mutedByDefault)
        settingsFile.writeText(obj.toString(), Charsets.UTF_8)
    }
    private fun persistLibrary() = runCatching {
        val s = _uiState.value
        val obj = JSONObject().put("liked", JSONArray(s.likedIds.toList())).put("saved", JSONArray(s.savedIds.toList())).put("subs", JSONArray(s.subscribedCreators.toList()))
        libraryFile.writeText(obj.toString(), Charsets.UTF_8)
    }

    private fun JSONArray?.toStringSet(): Set<String> = if (this == null) emptySet() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }.toSet()

    companion object { private const val TAG = "ShortsHubController" }
}
