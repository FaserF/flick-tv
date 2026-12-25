// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.state.DesktopVideoParsers.parseAuth
import de.faserf.desktop.state.DesktopVideoParsers.parseComments
import de.faserf.desktop.state.DesktopVideoParsers.parseItems
import de.faserf.desktop.state.DesktopVideoParsers.parseLibrary
import de.faserf.desktop.state.DesktopVideoParsers.parseResolve
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** Pure-JVM controller for Desktop Video Hub over Media Hub Wave 2A `/api/v1/video/` endpoints. */
class DesktopVideoController(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val onPlayResolved: (
        title: String,
        streamUrl: String,
        startSeconds: Double,
        headers: Map<String, String>,
        speed: Double,
        preservePitch: Boolean,
        audioLanguage: String?,
        statsForNerds: Boolean,
        sponsorSegments: List<DesktopSponsorSegment>,
        audioStreamUrl: String?,
        videoId: String,
        audioOnly: Boolean,
    ) -> Unit,
    private val onSeekSeconds: (Double) -> Unit,
    private val onToast: (String) -> Unit,
    private val dataDir: Path = DesktopCache.dataDirectory(),
) {
    private val settingsFile: Path = dataDir.resolve("video-settings.json")
    private val _state = MutableStateFlow(DesktopVideoUiState(settings = loadLocalSettings()))
    val state: StateFlow<DesktopVideoUiState> = _state.asStateFlow()

    fun refreshAll() {
        loadFeed("for_you")
        refreshLibrary()
        refreshAuthStatus()
        syncSettingsFromServer()
        refreshHealth()
    }

    fun selectTab(tab: DesktopVideoTab) {
        _state.update { it.copy(activeTab = tab) }
        when (tab) {
            DesktopVideoTab.FOR_YOU ->
                if (_state.value.feedItems.isEmpty() || !_state.value.settings.disableAutoRefresh) loadFeed("for_you")
            DesktopVideoTab.SUBSCRIPTIONS -> {
                loadFeed("subscriptions")
                refreshLibrary()
            }
            DesktopVideoTab.WATCH_LATER,
            DesktopVideoTab.HISTORY,
            DesktopVideoTab.BOOKMARKS,
            -> refreshLibrary()
            else -> Unit
        }
    }

    fun loadFeed(kind: String = "for_you") {
        val base = cleanBase()
        if (base.isEmpty()) {
            _state.update { it.copy(statusMessage = "Configure Media Hub URL in Settings") }
            return
        }
        val normalizedKind = normalizeFeedKind(kind)
        scope.launch {
            _state.update { it.copy(isLoading = true, statusMessage = "") }
            runCatching {
                val json = getJson("$base/api/v1/video/feed?kind=${enc(normalizedKind)}&limit=30")
                parseItems(json.optJSONArray("items"))
            }.onSuccess { items ->
                _state.update { it.copy(feedItems = items, isLoading = false) }
            }.onFailure { err ->
                DesktopLog.w(TAG, err) { "Video feed failed" }
                _state.update { it.copy(isLoading = false, statusMessage = "Feed unavailable: ${err.message}") }
            }
        }
    }

    fun search(query: String) {
        val q = query.trim()
        _state.update { it.copy(searchQuery = query, activeTab = DesktopVideoTab.SEARCH) }
        val base = cleanBase()
        if (q.isEmpty() || base.isEmpty()) return
        scope.launch {
            _state.update { it.copy(isLoading = true, statusMessage = "") }
            runCatching {
                val json = getJson("$base/api/v1/video/search?q=${enc(q)}&limit=30")
                parseItems(json.optJSONArray("items"))
            }.onSuccess { items ->
                _state.update { it.copy(searchResults = items, isLoading = false) }
            }.onFailure { err ->
                DesktopLog.w(TAG, err) { "Video search failed" }
                _state.update { it.copy(isLoading = false, statusMessage = "Search failed: ${err.message}") }
            }
        }
    }

    fun playItem(
        item: DesktopVideoItem,
        startSeconds: Double = 0.0,
        qualityOverride: String? = null,
        audioOnly: Boolean = false,
    ) {
        val settings = _state.value.settings
        val base = cleanBase()
        if (base.isEmpty()) {
            val fallbackUrl = item.watchUrl.ifBlank { "https://www.youtube.com/watch?v=${item.videoId}" }
            onPlayResolved(
                item.displayTitle(settings.deArrowEnabled),
                fallbackUrl,
                startSeconds,
                emptyMap(),
                settings.playbackSpeed,
                settings.preservePitch,
                if (settings.forceOriginalAudio) "orig,en" else null,
                settings.statsForNerds,
                emptyList(),
                null,
                item.videoId,
                audioOnly,
            )
            return
        }
        scope.launch {
            _state.update { it.copy(isLoading = true, statusMessage = "Resolving stream...") }
            runCatching {
                val url = buildResolveUrl(base, item.videoId, settings, qualityOverride, audioOnly)
                val json = getJson(url)
                parseResolve(json, item)
            }.onSuccess { res ->
                val targetUrl = when {
                    audioOnly && res.audioStreamUrl.isNotBlank() -> res.audioStreamUrl
                    res.streamUrl.isNotBlank() -> res.streamUrl
                    res.watchUrl.isNotBlank() -> res.watchUrl
                    else -> "https://www.youtube.com/watch?v=${item.videoId}"
                }
                val adaptiveAudio = if (!audioOnly && res.audioStreamUrl.isNotBlank() && res.audioStreamUrl != targetUrl) {
                    res.audioStreamUrl
                } else {
                    null
                }
                val title = if (settings.deArrowEnabled && res.deArrowTitle.isNotBlank()) res.deArrowTitle else res.title.ifBlank { item.title }
                val lang = if (settings.forceOriginalAudio) res.audioLanguage.ifBlank { "orig" } else res.audioLanguage.ifBlank { null }
                _state.update { it.copy(activeVideo = res, isLoading = false, statusMessage = "", activeSponsorNotice = "") }
                onPlayResolved(
                    title,
                    targetUrl,
                    startSeconds,
                    res.headers,
                    settings.playbackSpeed,
                    settings.preservePitch,
                    lang,
                    settings.statsForNerds,
                    res.sponsorSegments,
                    adaptiveAudio,
                    item.videoId,
                    audioOnly,
                )
                if (!settings.incognito) recordHistory(item)
                loadComments(item.videoId)
                loadStoryboardPreview(item.videoId)
            }.onFailure { err ->
                DesktopLog.w(TAG, err) { "Video resolve failed for ${item.videoId}" }
                _state.update { it.copy(isLoading = false, statusMessage = "Resolve failed: ${err.message}") }
                onToast("Could not resolve video: ${err.message}")
            }
        }
    }

    fun switchQuality(quality: String, currentPositionSec: Double) {
        val active = _state.value.activeVideo ?: return
        updateSettings { it.copy(preferredQuality = quality) }
        playItem(
            item = DesktopVideoItem(active.videoId, active.videoId, active.title, active.deArrowTitle, active.channelName),
            startSeconds = currentPositionSec,
            qualityOverride = quality,
        )
    }

    fun loadStoryboardPreview(videoId: String) {
        val base = cleanBase()
        if (base.isEmpty() || videoId.isBlank()) return
        scope.launch {
            runCatching {
                val json = getJson("$base/api/v1/video/preview?id=${enc(videoId)}")
                val arr = json.optJSONArray("frames") ?: json.optJSONArray("fallbackFrameUrls") ?: JSONArray()
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.onSuccess { frames ->
                if (frames.isNotEmpty()) {
                    _state.update { s -> s.copy(activeVideo = s.activeVideo?.copy(storyboardFrames = frames)) }
                }
            }.onFailure { err -> DesktopLog.d(TAG) { "Preview frames unavailable: ${err.message}" } }
        }
    }

    fun loadComments(videoId: String) {
        val base = cleanBase()
        if (base.isEmpty() || videoId.isBlank()) return
        scope.launch {
            runCatching {
                val json = getJson("$base/api/v1/video/comments?id=${enc(videoId)}&limit=30")
                parseComments(json.optJSONArray("comments") ?: json.optJSONArray("items"))
            }.onSuccess { list -> _state.update { it.copy(comments = list) } }
                .onFailure { err -> DesktopLog.d(TAG) { "Comments unavailable: ${err.message}" } }
        }
    }

    fun toggleCommentsExpanded() = _state.update { it.copy(commentsExpanded = !it.commentsExpanded) }
    fun toggleChaptersExpanded() = _state.update { it.copy(chaptersExpanded = !it.chaptersExpanded) }
    fun seekToChapter(sec: Double) = onSeekSeconds(sec.coerceAtLeast(0.0))
    fun setSponsorNotice(notice: String) = _state.update { it.copy(activeSponsorNotice = notice) }
    fun setSettingsDialogOpen(open: Boolean) = _state.update { it.copy(settingsDialogOpen = open) }
    fun toggleDeArrow() = updateSettings { it.copy(deArrowEnabled = !it.deArrowEnabled) }
    fun toggleRyd() = updateSettings { it.copy(rydEnabled = !it.rydEnabled) }

    fun updateSettings(transform: (DesktopVideoSettings) -> DesktopVideoSettings) {
        val next = transform(_state.value.settings).normalized()
        _state.update { it.copy(settings = next) }
        saveLocalSettings(next)
        pushSettingsToServer(next)
    }

    fun syncSettingsFromServer() {
        val base = cleanBase()
        if (base.isEmpty()) return
        scope.launch {
            runCatching { DesktopVideoSettings.fromJson(getJson("$base/api/v1/video/settings")) }
                .onSuccess { remote ->
                    _state.update { it.copy(settings = remote) }
                    saveLocalSettings(remote)
                }.onFailure { err -> DesktopLog.d(TAG) { "Video settings sync skipped: ${err.message}" } }
        }
    }

    private fun pushSettingsToServer(settings: DesktopVideoSettings) {
        val base = cleanBase()
        if (base.isEmpty()) return
        scope.launch {
            runCatching { sendJson("PUT", "$base/api/v1/video/settings", settings.toJson()) }
                .onFailure { err -> DesktopLog.d(TAG) { "Video settings push failed: ${err.message}" } }
        }
    }

    fun refreshRuntimeConfig() {
        val base = cleanBase()
        if (base.isEmpty()) return
        scope.launch {
            runCatching { getJson("$base/api/v1/video/config") }
                .onSuccess { cfg ->
                    val summary = "engine=${cfg.optString("engine", "hub")} v=${cfg.optString("version", "?")}"
                    _state.update { it.copy(runtimeConfigSummary = summary) }
                    onToast("Video config refreshed ($summary)")
                }.onFailure { err -> onToast("Config refresh failed: ${err.message}") }
        }
    }

    fun refreshHealth() {
        val base = cleanBase()
        if (base.isEmpty()) return
        scope.launch {
            runCatching { getJson("$base/api/v1/video/health") }
                .onSuccess { j ->
                    _state.update {
                        it.copy(
                            health = DesktopVideoHealth(
                                ok = j.optBoolean("ok", true),
                                engine = j.optString("engine", "media-hub"),
                                version = j.optString("version", ""),
                                message = j.optString("status", j.optString("message", "healthy")),
                            ),
                        )
                    }
                }.onFailure { err ->
                    _state.update { it.copy(health = DesktopVideoHealth(ok = false, message = err.message.orEmpty())) }
                }
        }
    }

    fun refreshAuthStatus() {
        val base = cleanBase()
        if (base.isEmpty()) return
        scope.launch {
            runCatching { parseAuth(getJson("$base/api/v1/video/auth/status")) }
                .onSuccess { auth -> _state.update { it.copy(authStatus = auth) } }
                .onFailure { err -> DesktopLog.d(TAG) { "Auth status check failed: ${err.message}" } }
        }
    }

    fun triggerAuthAction(action: String) {
        val base = cleanBase()
        if (base.isEmpty()) {
            onToast("Configure Media Hub URL first")
            return
        }
        val normalizedAction = normalizeAuthAction(action)
        scope.launch {
            val payload = JSONObject()
                .put("action", normalizedAction)
                .put("sync_across_devices", _state.value.settings.syncAuthAcrossDevices)
            runCatching { parseAuth(sendJson("POST", "$base/api/v1/video/auth/sync", payload)) }
                .onSuccess { auth ->
                    _state.update { it.copy(authStatus = auth) }
                    onToast(auth.statusMessage.ifBlank { "Auth $normalizedAction complete" })
                }.onFailure { err -> onToast("Auth sync failed: ${err.message}") }
        }
    }

    fun refreshLibrary() {
        val base = cleanBase()
        if (base.isEmpty()) return
        scope.launch {
            runCatching { parseLibrary(getJson("$base/api/v1/video/library")) }
                .onSuccess { lib -> _state.update { it.copy(library = lib) } }
                .onFailure { err -> DesktopLog.d(TAG) { "Library refresh failed: ${err.message}" } }
        }
    }

    fun toggleWatchLater(item: DesktopVideoItem) {
        val exists = _state.value.library.watchLater.any { it.videoId == item.videoId }
        _state.update { s ->
            val next = if (exists) s.library.watchLater.filterNot { it.videoId == item.videoId } else listOf(item) + s.library.watchLater
            s.copy(library = s.library.copy(watchLater = next))
        }
        mutateLibrary(if (exists) "DELETE" else "PUT", "watch_later", item.toJson())
        onToast(if (exists) "Removed from Watch Later" else "Added to Watch Later")
    }

    fun toggleSubscription(item: DesktopVideoItem) {
        val key = item.channelId.ifBlank { item.channelName }
        val exists = _state.value.library.subscriptions.any { it.channelId.ifBlank { it.channelName } == key }
        _state.update { s ->
            val next = if (exists) s.library.subscriptions.filterNot { it.channelId.ifBlank { it.channelName } == key } else listOf(item) + s.library.subscriptions
            s.copy(library = s.library.copy(subscriptions = next))
        }
        mutateLibrary(if (exists) "DELETE" else "PUT", "subscriptions", item.toJson())
    }

    fun addBookmark(videoId: String, title: String, positionSec: Double, note: String = "") {
        val bm = DesktopVideoBookmark(UUID.randomUUID().toString(), videoId, title, positionSec.coerceAtLeast(0.0), note, Instant.now().toString())
        _state.update { s -> s.copy(library = s.library.copy(bookmarks = listOf(bm) + s.library.bookmarks)) }
        mutateLibrary(
            "PUT",
            "bookmarks",
            JSONObject().put("id", bm.id).put("video_id", bm.videoId).put("title", bm.title).put("position_sec", bm.positionSec).put("note", bm.note),
        )
        onToast("Bookmarked at ${formatVideoTimestamp(positionSec)}")
    }

    fun removeBookmark(id: String) {
        _state.update { s -> s.copy(library = s.library.copy(bookmarks = s.library.bookmarks.filterNot { it.id == id })) }
        mutateLibrary("DELETE", "bookmarks", JSONObject().put("id", id))
    }

    fun addToQueue(item: DesktopVideoItem) {
        if (_state.value.queue.any { it.videoId == item.videoId }) return
        _state.update { it.copy(queue = it.queue + item) }
        onToast("Queued: ${item.displayTitle(_state.value.settings.deArrowEnabled)}")
    }

    fun removeFromQueue(videoId: String) = _state.update { it.copy(queue = it.queue.filterNot { q -> q.videoId == videoId }) }
    fun clearQueue() = _state.update { it.copy(queue = emptyList()) }
    fun playNextInQueue() {
        val next = _state.value.queue.firstOrNull() ?: return
        removeFromQueue(next.videoId)
        playItem(next)
    }

    private fun recordHistory(item: DesktopVideoItem) {
        _state.update { s -> s.copy(library = s.library.copy(history = (listOf(item) + s.library.history.filterNot { it.videoId == item.videoId }).take(100))) }
        mutateLibrary("PUT", "history", item.toJson())
    }

    private fun mutateLibrary(method: String, listName: String, body: JSONObject) {
        val base = cleanBase().ifEmpty { return }
        scope.launch {
            runCatching { sendJson(method, "$base/api/v1/video/library", JSONObject().put("list", listName).put("item", body)) }
                .onFailure { err -> DesktopLog.d(TAG) { "Library $method $listName failed: ${err.message}" } }
        }
    }

    private fun cleanBase(): String = baseUrlProvider().trim().trimEnd('/')
    private suspend fun getJson(url: String): JSONObject = requestJson("GET", url, null)
    private suspend fun sendJson(method: String, url: String, payload: JSONObject): JSONObject = requestJson(method, url, payload)

    private suspend fun requestJson(method: String, url: String, payload: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).apply {
            tokenProvider().trim().takeIf(String::isNotEmpty)?.let { header("Authorization", "Bearer $it") }
        }
        val req = if (payload == null) builder.get().build() else builder.method(method, payload.toString().toRequestBody(JSON_MEDIA)).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body?.string().orEmpty().let { if (it.isBlank()) JSONObject() else JSONObject(it) }
        }
    }

    private fun loadLocalSettings(): DesktopVideoSettings = runCatching {
        if (Files.isRegularFile(settingsFile)) DesktopVideoSettings.fromJson(JSONObject(Files.readString(settingsFile))) else DesktopVideoSettings()
    }.getOrDefault(DesktopVideoSettings())

    private fun saveLocalSettings(settings: DesktopVideoSettings) {
        runCatching {
            DesktopCache.createPrivateDirectories(dataDir)
            Files.writeString(settingsFile, settings.toJson().toString(2))
        }.onFailure { err -> DesktopLog.w(TAG, err) { "Failed to persist video settings" } }
    }

    companion object {
        private const val TAG = "DesktopVideoController"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)

        fun normalizeFeedKind(raw: String): String = DesktopVideoParsers.normalizeFeedKind(raw)
        fun normalizeAuthAction(raw: String): String = DesktopVideoParsers.normalizeAuthAction(raw)
        fun qualityToMaxHeight(quality: String, prefer4k: Boolean = true): Int = DesktopVideoParsers.qualityToMaxHeight(quality, prefer4k)
        fun buildResolveUrl(baseUrl: String, videoId: String, settings: DesktopVideoSettings, qualityOverride: String? = null, audioOnly: Boolean = false): String =
            DesktopVideoParsers.buildResolveUrl(baseUrl, videoId, settings, qualityOverride, audioOnly)
    }
}
