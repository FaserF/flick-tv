// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import android.content.ComponentName
import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.UnifiedMediaCredentials
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoExtractorRouter
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLibrarySnapshot
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.auth.LocalVideoLibraryStore
import de.faserf.videoengine.auth.SharedPrefsVideoKeyValueStore
import de.faserf.videoengine.auth.VideoAuthVault
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.videohub.offline.VideoDownloadWorker
import java.io.File

/**
 * Primary gateway uniting `:core:video-engine` native InnerTube/MediaHub/Piped extraction,
 * encrypted OAuth Device-Code vault with cross-device sync, local library storage, offline
 * downloads, and fallback delegation to [AndroidVideoHubBridgeGateway].
 */
class NativeVideoHubGateway(
    context: Context,
    private val configStore: EcosystemConfigStore,
    notificationListenerComponent: ComponentName? = null,
    private val mediaHubUrlProvider: () -> String = { configStore.current.mediaHubUrl },
    private val mediaHubTokenProvider: () -> String = { configStore.current.mediaHubToken },
) : VideoHubBridgeGateway {
    private val appContext = context.applicationContext
    private val externalBridge = AndroidVideoHubBridgeGateway(
        context = appContext,
        notificationListenerComponent = notificationListenerComponent,
        mediaHubUrlProvider = mediaHubUrlProvider,
        mediaHubTokenProvider = mediaHubTokenProvider,
    )
    val runtimeConfigStore = RuntimeExtractorConfigStore(File(appContext.filesDir, "video_extractor_config.json"))
    val authVault = VideoAuthVault(SharedPrefsVideoKeyValueStore.createEncrypted(appContext, "faserf_video_oauth_vault"))
    val libraryStore = LocalVideoLibraryStore(SharedPrefsVideoKeyValueStore.createEncrypted(appContext, "faserf_video_library"))
    private val innerTubeClient = InnerTubeClient(
        configStore = runtimeConfigStore,
        accessTokenProvider = { authVault.currentSession()?.accessToken.orEmpty() },
    )
    val extractorRouter = VideoExtractorRouter(
        configStore = runtimeConfigStore,
        innerTube = innerTubeClient,
        mediaHubUrlProvider = mediaHubUrlProvider,
        mediaHubTokenProvider = mediaHubTokenProvider,
    )

    init {
        val synced = configStore.current.youtubeOAuthJson
        if (authVault.currentSession() == null && synced.isNotBlank()) authVault.importSyncJson(synced)
    }

    override fun discoverBackends(): List<InstalledVideoBackend> = externalBridge.discoverBackends()
    override fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend? = externalBridge.resolveBackend(preferredTierOrPkg)
    override suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf> = externalBridge.loadShelves(backend)
    override suspend fun loadFallbackShelves(): List<VideoFeedShelf> = externalBridge.loadFallbackShelves()
    override fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean = externalBridge.triggerSilentRefresh(backend)
    override suspend fun searchProvider(backend: InstalledVideoBackend, query: String): List<VideoSearchResult> = externalBridge.searchProvider(backend, query)
    override suspend fun searchFallback(query: String): List<VideoSearchResult> = externalBridge.searchFallback(query)
    override fun launchPlayVideo(
        backend: InstalledVideoBackend,
        urlOrId: String,
        startSeconds: Long,
        finishOnEnded: Boolean,
        incognito: Boolean,
        addToQueue: Boolean,
    ): Boolean = externalBridge.launchPlayVideo(backend, urlOrId, startSeconds, finishOnEnded, incognito, addToQueue)
    override fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean = externalBridge.launchSearch(backend, query)
    override fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean = externalBridge.launchSection(backend, kind)
    override fun launchSetup(backend: InstalledVideoBackend): Boolean = externalBridge.launchSetup(backend)
    override fun readSessionSnapshot(): VideoSessionSnapshot? = externalBridge.readSessionSnapshot()
    override fun transportPlay(): Boolean = externalBridge.transportPlay()
    override fun transportPause(): Boolean = externalBridge.transportPause()
    override fun transportNext(): Boolean = externalBridge.transportNext()
    override fun transportPrevious(): Boolean = externalBridge.transportPrevious()

    override fun loadSettings(): VideoSettingsConfig = VideoSettingsConfig.fromJson(configStore.current.videoSettingsJson)

    override fun saveSettings(settings: VideoSettingsConfig) {
        val serialized = settings.toJson()
        configStore.update { cur -> cur.copy(videoSettingsJson = serialized) }
    }

    override fun getRuntimeConfigVersion(): String {
        val cfg = runtimeConfigStore.current()
        return if (cfg.updatedAt.isNotBlank()) "v${cfg.version} (${cfg.updatedAt})" else "v${cfg.version}"
    }

    override suspend fun refreshRuntimeConfig(settings: VideoSettingsConfig): String {
        runCatching {
            runtimeConfigStore.refresh(settings.runtimeConfigUrl, mediaHubUrlProvider(), mediaHubTokenProvider())
        }.onFailure { err -> FaserfLogger.w(TAG, "Runtime extractor config refresh failed: ${err.message}", err) }
        return getRuntimeConfigVersion()
    }

    override suspend fun loadNativeFeed(browseId: String, settings: VideoSettingsConfig): List<VideoFeedCard> {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return emptyList()
        return runCatching { extractorRouter.resolveFeed(browseId = browseId, settings = settings).first }
            .onFailure { err -> FaserfLogger.w(TAG, "Native feed load failed for $browseId: ${err.message}", err) }
            .getOrDefault(emptyList())
    }

    override suspend fun searchNative(query: String, settings: VideoSettingsConfig): List<VideoFeedCard> {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return emptyList()
        return runCatching { extractorRouter.search(query = query, settings = settings).first }
            .onFailure { err -> FaserfLogger.w(TAG, "Native search failed: ${err.message}", err) }
            .getOrDefault(emptyList())
    }

    override suspend fun resolvePlayback(videoId: String, settings: VideoSettingsConfig): VideoPlaybackBundle? {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return null
        ensureFreshAuthToken(settings)
        return runCatching { extractorRouter.resolvePlayback(videoId = videoId, settings = settings) }
            .onFailure { err -> FaserfLogger.w(TAG, "Native playback resolution failed for $videoId: ${err.message}", err) }
            .getOrNull()
    }

    override suspend fun fetchComments(
        videoId: String,
        continuation: String,
        settings: VideoSettingsConfig,
    ): Pair<List<VideoComment>, String> {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return emptyList<VideoComment>() to ""
        return runCatching { extractorRouter.fetchComments(videoId, continuation, settings) }
            .onFailure { err -> FaserfLogger.w(TAG, "Fetching comments failed for $videoId: ${err.message}", err) }
            .getOrDefault(emptyList<VideoComment>() to "")
    }

    override suspend fun fetchLiveChat(continuation: String): Pair<List<VideoLiveChatMessage>, String> {
        if (continuation.isBlank()) return emptyList<VideoLiveChatMessage>() to ""
        return runCatching { innerTubeClient.getLiveChat(continuation) }
            .onFailure { err -> FaserfLogger.w(TAG, "Fetching live chat failed: ${err.message}", err) }
            .getOrDefault(emptyList<VideoLiveChatMessage>() to "")
    }

    override suspend fun checkHealthStatus(): String = runCatching {
        extractorRouter.checkHealth().joinToString(" · ") { h ->
            "${h.tier}: ${if (h.available) "${h.latencyMs}ms" else h.detail.ifBlank { "OFF" }}"
        }
    }.onFailure { err -> FaserfLogger.w(TAG, "Health check failed: ${err.message}", err) }.getOrDefault("")

    override fun currentAuthSession(): VideoAuthSession? = authVault.currentSession()

    override suspend fun startDeviceCodeSignIn(): DeviceCodeChallenge? {
        val clientId = runtimeConfigStore.current().oauthClientId
        if (clientId.isBlank()) {
            FaserfLogger.w(TAG, "OAuth client ID missing in runtime extractor config")
            return null
        }
        return authVault.startDeviceCodeFlow(clientId)
    }

    override suspend fun pollDeviceCodeSignIn(challenge: DeviceCodeChallenge, syncAcrossDevices: Boolean): VideoAuthSession? {
        val cfg = runtimeConfigStore.current()
        val session = authVault.pollDeviceToken(cfg.oauthClientId, cfg.oauthClientSecret, challenge.deviceCode) ?: return null
        persistAndOptionallyPushAuth(syncAcrossDevices)
        return session
    }

    override suspend fun signOutEverywhere(syncAcrossDevices: Boolean): Boolean {
        authVault.signOut()
        configStore.update { cur -> cur.copy(youtubeOAuthJson = "") }
        return if (syncAcrossDevices) UnifiedMediaCredentials.deleteYouTubeAuthFromMediaHub(configStore) else true
    }

    override suspend fun syncYouTubeAuthFromHub(syncAcrossDevices: Boolean): VideoAuthSession? {
        if (!syncAcrossDevices) return authVault.currentSession()
        val syncResult = UnifiedMediaCredentials.syncFromMediaHub(configStore, overwriteExisting = false)
        if (syncResult.youtubeHydrated || configStore.current.youtubeOAuthJson.isNotBlank()) {
            val remote = VideoAuthVault.decodeSession(configStore.current.youtubeOAuthJson)
            val local = authVault.currentSession()
            if (remote != null && remote.isValid && (local == null || remote.updatedAtEpochSec >= local.updatedAtEpochSec)) {
                authVault.saveSession(remote)
                return remote
            }
        }
        return authVault.currentSession()?.also { if (it.isValid) persistAndOptionallyPushAuth(true) }
    }

    override fun readLibrarySnapshot(): VideoLibrarySnapshot = libraryStore.snapshot()
    override fun recordHistory(card: VideoFeedCard) = libraryStore.recordHistory(card)
    override fun toggleWatchLater(card: VideoFeedCard): Boolean = libraryStore.toggleWatchLater(card)

    override fun toggleSubscription(channelId: String, channelName: String): Boolean {
        if (channelId.isBlank()) return false
        val name = channelName.ifBlank { channelId }
        return libraryStore.toggleSubscription(VideoFeedCard(id = channelId, title = name, channelName = name, channelId = channelId))
    }

    override fun upsertBookmark(bookmark: VideoBookmark) = libraryStore.upsertBookmark(bookmark)
    override fun deleteBookmark(videoId: String, positionMs: Long) = libraryStore.removeBookmark(videoId, positionMs)
    override fun listDownloads(): List<VideoDownloadItem> = VideoDownloadWorker.listDownloads(appContext)

    override fun requestDownload(item: VideoHubItem, audioOnly: Boolean, settings: VideoSettingsConfig): VideoDownloadItem? {
        val vid = item.videoId.ifBlank { item.id }.trim()
        if (vid.isEmpty()) return null
        return VideoDownloadWorker.enqueue(appContext, vid, item.title, item.channelName, item.thumbnailUrl, audioOnly, settings.maxResolution)
    }

    override fun deleteDownload(videoId: String) = VideoDownloadWorker.cancelOrDelete(appContext, videoId)

    private suspend fun ensureFreshAuthToken(settings: VideoSettingsConfig) {
        val session = authVault.currentSession() ?: return
        if (!session.isExpired()) return
        if (authVault.refreshAccessToken(session) != null) persistAndOptionallyPushAuth(settings.syncAuthAcrossDevices)
    }

    private suspend fun persistAndOptionallyPushAuth(syncAcrossDevices: Boolean) {
        val exported = authVault.exportSyncJson()
        if (exported.isBlank() || exported == "{}") return
        configStore.update { cur -> cur.copy(youtubeOAuthJson = exported) }
        if (syncAcrossDevices) UnifiedMediaCredentials.pushYouTubeAuthToMediaHub(configStore, exported)
    }

    private companion object {
        const val TAG = "NativeVideoHubGateway"
    }
}
