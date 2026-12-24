package de.faserf.cinema.state

import android.content.Context
import android.content.Intent
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.crypto.InMemoryCastPairedPeerStore
import de.faserf.cast.discovery.CastPeerRegistry
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cinema.ui.SeerrAdminAndIssuesClient
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cast.transport.CastSenderClient
import de.faserf.cast.transport.CastSessionState
import de.faserf.cinemaproto.api.DeduplicatedItem
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.ratings.RatingsAggregator
import de.faserf.cinemaproto.ratings.RatingsConfig
import de.faserf.cinemaproto.requests.SeerrClient
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoBackendTier
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.util.UUID

/**
 * Pure helper routing Movie/Series YouTube trailers through the 4-tier Video bridge
 * (`SMARTTUBE -> MORPHE_YOUTUBE -> REVANCED_YOUTUBE -> OFFICIAL_YOUTUBE`) with
 * `finish_on_ended = true` so playback returns directly to CinemaDetailScreen.
 */
object CinemaTrailerRouter {
    @Volatile
    var nativeTrailerLauncher: ((videoId: String) -> Boolean)? = null

    fun resolveBackend(context: Context, preferredTierOrPkg: String = "auto"): InstalledVideoBackend? =
        runCatching { VideoBridgeResolver.resolveActiveBackend(context, preferredTierOrPkg) }
            .onFailure { FaserfLogger.w(TAG, "Failed to resolve video bridge backend", it) }
            .getOrNull()

    fun extractVideoId(urlOrId: String?): String? =
        urlOrId?.takeIf { it.isNotBlank() }?.let(VideoBridgeResolver::extractYouTubeVideoId)

    fun buildTrailerIntent(
        context: Context,
        urlOrId: String,
        preferredTierOrPkg: String = "auto",
        startSeconds: Long = 0L,
    ): Intent? {
        val backend = resolveBackend(context, preferredTierOrPkg) ?: return null
        val videoId = extractVideoId(urlOrId) ?: return null
        return VideoBridgeIntentBuilder.buildVideoPlayIntent(
            backend = backend,
            urlOrId = videoId,
            startSeconds = startSeconds,
            finishOnEnded = true,
            incognito = false,
            addToQueue = false,
        )
    }

    fun launchTrailer(
        context: Context,
        urlOrId: String,
        preferredTierOrPkg: String = "auto",
    ): Result<InstalledVideoBackend> = runCatching {
        val videoId = extractVideoId(urlOrId)
            ?: throw IllegalArgumentException("Invalid YouTube trailer URL or ID")
        val launchedNatively = nativeTrailerLauncher?.let { launcher ->
            runCatching { launcher(videoId) }
                .onFailure { FaserfLogger.w(TAG, "Native trailer launcher failed; falling back to bridge", it) }
                .getOrDefault(false)
        } ?: false
        if (launchedNatively) {
            return@runCatching InstalledVideoBackend(
                tier = VideoBackendTier.SMARTTUBE,
                packageName = "native",
                displayLabel = "Native Video",
                searchAuthority = null,
                supportsFinishOnEnded = true,
                supportsChannelsRefresh = true,
                isTvVariant = true,
            )
        }
        val backend = resolveBackend(context, preferredTierOrPkg)
            ?: throw IllegalStateException("No compatible video backend installed for trailers")
        val intent = VideoBridgeIntentBuilder.buildVideoPlayIntent(
            backend = backend,
            urlOrId = videoId,
            startSeconds = 0L,
            finishOnEnded = true,
            incognito = false,
            addToQueue = false,
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        backend
    }.onFailure {
        FaserfLogger.w(TAG, "Failed to launch trailer via video bridge", it)
    }

    private const val TAG = "CinemaTrailerRouter"
}

/**
 * Coordinates multi-server Cinema state, Seerr requests client, ratings aggregation,
 * YouTube trailer launching, and centralized Cast sender handoff.
 */
class CinemaSessionCoordinator(
    private val context: Context,
    val vaultManager: CinemaVaultManager,
    val settingsStore: CinemaSettingsStore,
    val httpClient: OkHttpClient = CinemaHttpClients.base,
    val castPeerRegistry: CastPeerRegistry = CastPeerRegistry(),
    private val pairedStore: CastPairedPeerStore = InMemoryCastPairedPeerStore(),
) {
    private val appContext = context.applicationContext
    private val ecosystemConfigStore: EcosystemConfigStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        EcosystemConfigStore.get(appContext)
    }

    private val _pendingPairing = MutableStateFlow<CastSessionState.PairingRequired?>(null)
    val pendingPairing: StateFlow<CastSessionState.PairingRequired?> = _pendingPairing.asStateFlow()

    val castSender = CastSenderClient(
        senderId = "cinema-${UUID.randomUUID().toString().take(8)}",
        senderName = android.os.Build.MODEL.orEmpty().ifBlank { "SmartHome Cinema" },
        peerStore = pairedStore,
        onPairingConfirm = { prompt ->
            _pendingPairing.value = prompt
            val decision = pairingDecisionFlow()
            _pendingPairing.value = null
            decision
        },
        okHttpClient = httpClient,
    )

    @Volatile
    private var pendingPairingDeferred: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    fun answerPairingPrompt(accepted: Boolean) {
        pendingPairingDeferred?.complete(accepted)
    }

    private suspend fun pairingDecisionFlow(): Boolean {
        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
        pendingPairingDeferred = deferred
        return try {
            deferred.await()
        } finally {
            pendingPairingDeferred = null
        }
    }

    suspend fun loadContinueWatchingMerged(limitPerServer: Int = 20): List<DeduplicatedItem<MediaItem>> {
        vaultManager.ensureAllUserIdsResolved()
        return MediaServerApiClient.getContinueWatchingMerged(
            clients = vaultManager.allClients(),
            limitPerServer = limitPerServer,
            preferredServerId = vaultManager.activeServer?.id,
        )
    }

    suspend fun loadNextUpMerged(limitPerServer: Int = 20): List<DeduplicatedItem<MediaItem>> {
        vaultManager.ensureAllUserIdsResolved()
        return MediaServerApiClient.getNextUpMerged(
            clients = vaultManager.allClients(),
            limitPerServer = limitPerServer,
            preferredServerId = vaultManager.activeServer?.id,
        )
    }

    fun seerrClient(server: MediaServerConfig? = vaultManager.activeServer): SeerrClient? {
        val runtime = runCatching { ecosystemConfigStore.current }.getOrNull()
        val url = server?.seerrUrl?.takeIf { it.isNotBlank() }
            ?: runtime?.seerrUrl?.takeIf { it.isNotBlank() }
            ?: return null
        val key = server?.seerrApiKey?.takeIf { it.isNotBlank() }
            ?: runtime?.seerrApiKey?.takeIf { it.isNotBlank() }
        return SeerrClient(baseUrl = url, apiKey = key, httpClient = httpClient)
    }

    fun seerrAdminClient(server: MediaServerConfig? = vaultManager.activeServer): SeerrAdminAndIssuesClient {
        val runtime = { runCatching { ecosystemConfigStore.current }.getOrNull() }
        return SeerrAdminAndIssuesClient(
            baseUrlProvider = {
                server?.seerrUrl?.takeIf { it.isNotBlank() }
                    ?: runtime()?.seerrUrl.orEmpty()
            },
            apiKeyProvider = {
                server?.seerrApiKey?.takeIf { it.isNotBlank() }
                    ?: runtime()?.seerrApiKey.orEmpty()
            },
            client = httpClient,
        )
    }

    fun ratingsAggregator(): RatingsAggregator {
        val runtime = runCatching { ecosystemConfigStore.current }.getOrNull()
        return RatingsAggregator(
            config = RatingsConfig(mdbListApiKey = runtime?.mdblistApiKey?.takeIf { it.isNotBlank() }),
            httpClient = httpClient,
        )
    }

    fun handoffItem(
        server: MediaServerConfig?,
        item: CastItem,
        title: String,
        artworkUrl: String = "",
        streamUrl: String = "",
    ): Boolean {
        val bridge = UniversalHandoffBridgeHost.instance
        if (bridge != null) {
            val payload = when (item) {
                is CastItem.LiveTv -> UniversalHandoffPayload(
                    kind = HandoffContentKind.LIVE_TV,
                    title = title,
                    artworkUrl = artworkUrl,
                    streamUrl = streamUrl,
                    contentType = "application/x-mpegURL",
                    serverId = server?.id,
                    itemId = item.channelId,
                    isPlaying = true,
                    virtualAppId = "cinema",
                )
                is CastItem.Video -> UniversalHandoffPayload(
                    kind = HandoffContentKind.CINEMA_VIDEO,
                    title = item.title ?: title,
                    artworkUrl = item.artworkUrl ?: artworkUrl,
                    streamUrl = item.streamUrl ?: streamUrl,
                    contentType = "video/mp4",
                    positionMs = item.startMs.coerceAtLeast(0L),
                    serverId = server?.id,
                    itemId = item.itemId,
                    mediaSourceId = item.mediaSourceId,
                    audioStreamIndex = item.audioStreamIndex,
                    subtitleStreamIndex = item.subtitleStreamIndex,
                    isPlaying = true,
                    virtualAppId = "cinema",
                )
                else -> return false
            }
            bridge.requestHandoff(payload, payload.title)
            return true
        }
        val peer = castPeerRegistry.peers.value.firstOrNull() ?: return false
        val srv = server ?: return false
        return castItemToPeer(peer, srv, item).isSuccess
    }

    fun castItemToPeer(
        peer: CastServiceAnnouncement,
        server: MediaServerConfig,
        item: CastItem,
    ): Result<Unit> {
        val token = server.token?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("Server authentication token missing"))
        val userId = server.userId?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("Server userId missing"))
        val access = CastServerAccess(
            kind = if (server.kind == MediaServerKind.EMBY) CastServerKind.EMBY else CastServerKind.JELLYFIN,
            serverId = server.id,
            name = server.name,
            baseUrls = server.normalizedBaseUrls,
            token = token,
            userId = userId,
            userName = server.userName.orEmpty(),
            deviceId = server.deviceId,
        )
        if (castSender.sessionState.value !is CastSessionState.Connected) {
            castSender.connect(peer)
        }
        return castSender.sendCommand(CastCommand.Load(access, item))
    }

    fun launchTrailer(urlOrId: String): Result<InstalledVideoBackend> =
        CinemaTrailerRouter.launchTrailer(
            context = appContext,
            urlOrId = urlOrId,
            preferredTierOrPkg = settingsStore.trailerBackendOverride.value,
        )

    fun close() {
        castSender.close()
        vaultManager.close()
    }
}
