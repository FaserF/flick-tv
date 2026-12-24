package de.faserf.videohub

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoBridgeFeedRepository
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import de.faserf.videobridge.VideoBridgeSearchClient
import de.faserf.videobridge.VideoBridgeSessionController
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot

/**
 * Injectable adapter over `de.faserf.videobridge.*` so [VideoHubController] can be
 * exercised cleanly in pure JVM unit tests as well as on Android devices.
 */
interface VideoHubBridgeGateway {
    fun discoverBackends(): List<InstalledVideoBackend>
    fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend?
    suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf>
    suspend fun loadFallbackShelves(): List<VideoFeedShelf> = emptyList()
    fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean
    suspend fun searchProvider(backend: InstalledVideoBackend, query: String): List<VideoSearchResult>
    suspend fun searchFallback(query: String): List<VideoSearchResult> = emptyList()
    fun launchPlayVideo(
        backend: InstalledVideoBackend,
        urlOrId: String,
        startSeconds: Long,
        finishOnEnded: Boolean,
        incognito: Boolean,
        addToQueue: Boolean,
    ): Boolean
    fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean
    fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean
    fun launchSetup(backend: InstalledVideoBackend): Boolean
    fun readSessionSnapshot(): VideoSessionSnapshot?
    fun transportPlay(): Boolean
    fun transportPause(): Boolean
    fun transportNext(): Boolean
    fun transportPrevious(): Boolean
}

/**
 * Default Android implementation delegating directly to `de.faserf:video-bridge-core:8.6.0`.
 */
class AndroidVideoHubBridgeGateway(
    context: Context,
    notificationListenerComponent: ComponentName? = null,
    private val mediaHubUrlProvider: () -> String = { "" },
    private val mediaHubTokenProvider: () -> String = { "" },
    private val pipedBaseUrlProvider: () -> String = { "https://pipedapi.kavin.rocks" },
) : VideoHubBridgeGateway {
    private val appContext = context.applicationContext
    private val sessionController = VideoBridgeSessionController(
        context = appContext,
        notificationListenerComponent = notificationListenerComponent,
    )

    override fun discoverBackends(): List<InstalledVideoBackend> =
        VideoBridgeResolver.discoverInstalledBackends(appContext)

    override fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend? =
        VideoBridgeResolver.resolveActiveBackend(appContext, preferredTierOrPkg)

    override suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf> {
        val tvShelves = VideoBridgeFeedRepository.loadShelves(
            context = appContext,
            backend = backend,
            includeFallbackTvBackends = true,
        )
        return if (tvShelves.any { it.items.isNotEmpty() }) tvShelves else loadFallbackShelves()
    }

    override suspend fun loadFallbackShelves(): List<VideoFeedShelf> =
        VideoRestFeedProvider.fetchFallbackShelves(
            mediaHubUrl = mediaHubUrlProvider(),
            mediaHubToken = mediaHubTokenProvider(),
            pipedBaseUrl = pipedBaseUrlProvider(),
        )

    override fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean =
        VideoBridgeFeedRepository.triggerSilentRefresh(appContext, backend)

    override suspend fun searchProvider(
        backend: InstalledVideoBackend,
        query: String,
    ): List<VideoSearchResult> {
        val providerResults = VideoBridgeSearchClient.search(
            context = appContext,
            backend = backend,
            query = query,
        )
        return providerResults.ifEmpty { searchFallback(query) }
    }

    override suspend fun searchFallback(query: String): List<VideoSearchResult> =
        VideoRestFeedProvider.searchFallback(
            query = query,
            mediaHubUrl = mediaHubUrlProvider(),
            mediaHubToken = mediaHubTokenProvider(),
            pipedBaseUrl = pipedBaseUrlProvider(),
        )

    override fun launchPlayVideo(
        backend: InstalledVideoBackend,
        urlOrId: String,
        startSeconds: Long,
        finishOnEnded: Boolean,
        incognito: Boolean,
        addToQueue: Boolean,
    ): Boolean {
        val intent = VideoBridgeIntentBuilder.buildVideoPlayIntent(
            backend = backend,
            urlOrId = urlOrId,
            startSeconds = startSeconds,
            finishOnEnded = finishOnEnded,
            incognito = incognito,
            addToQueue = addToQueue,
        )
        return startIntentSafely(intent, "playVideo:${backend.packageName}")
    }

    override fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean {
        val intent = VideoBridgeIntentBuilder.buildSearchIntent(backend, query)
        return startIntentSafely(intent, "search:${backend.packageName}")
    }

    override fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean {
        val intent = VideoBridgeIntentBuilder.buildSectionIntent(appContext, backend, kind)
        return startIntentSafely(intent, "section:${kind.name}:${backend.packageName}")
    }

    override fun launchSetup(backend: InstalledVideoBackend): Boolean {
        val intent = VideoBridgeIntentBuilder.buildSetupLaunchIntent(appContext, backend)
            ?: return false
        return startIntentSafely(intent, "setup:${backend.packageName}")
    }

    override fun readSessionSnapshot(): VideoSessionSnapshot? = sessionController.getSnapshot()
    override fun transportPlay(): Boolean = sessionController.play()
    override fun transportPause(): Boolean = sessionController.pause()
    override fun transportNext(): Boolean = sessionController.next()
    override fun transportPrevious(): Boolean = sessionController.previous()

    private fun startIntentSafely(intent: Intent, actionTag: String): Boolean {
        return try {
            appContext.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            FaserfLogger.w(TAG, "No activity resolved for $actionTag", e)
            false
        } catch (e: SecurityException) {
            FaserfLogger.w(TAG, "Security rejection for $actionTag", e)
            false
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Launch failure for $actionTag", e)
            false
        }
    }

    private companion object {
        const val TAG = "VideoHubGateway"
    }
}
