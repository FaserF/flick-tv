// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import app.flick.tv.cast.CastLoadDispatcher
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceCodec
import app.flick.tv.phone.PhoneWorkspaceStore
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastQueueEntry
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.launcherux.VirtualApps
import de.faserf.mediahub.controller.FaserfPlaybackController
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Shared root-level glue helpers keeping [FaserfEcosystemHost], [MainActivity],
 * and [FaserfOverlayHost] strictly under the 500-line ceiling.
 */
internal object EcosystemGlueHelpers {
    private const val TAG = "EcosystemGlue"
    private const val WORKSPACE_FILE = "phone_workspace_v2.json"
    private const val PHONE_PREFS_ENTRY = "phone_launcher_prefs_v2.json"
    private const val META_ENTRY = "ecosystem_redacted.json"
    private const val MAX_ENTRY_BYTES = 2 * 1024 * 1024

    /**
     * Resolves a real LAN or Tailscale IPv4 address for mDNS Cast advertisement.
     * Prefers RFC 1918 site-local addresses, then carrier-grade/mesh IPv4 (e.g. VPN),
     * falling back to any non-loopback IPv4, and never returning 127.0.0.1 when online.
     */
    fun resolveCastAdvertiseIpv4(): String = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching "127.0.0.1"
        val siteLocal = mutableListOf<String>()
        val meshOrOther = mutableListOf<String>()
        for (ni in interfaces) {
            if (!ni.isUp || ni.isLoopback || ni.isPointToPoint.and(ni.name.startsWith("dummy"))) continue
            for (addr in ni.inetAddresses) {
                if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                val host = addr.hostAddress ?: continue
                if (host == "0.0.0.0" || host.startsWith("127.")) continue
                if (addr.isSiteLocalAddress) siteLocal += host else meshOrOther += host
            }
        }
        siteLocal.firstOrNull() ?: meshOrOther.firstOrNull() ?: "127.0.0.1"
    }.onFailure {
        FaserfLogger.w(TAG, "Failed resolving LAN/mesh IPv4 for Cast mDNS", it)
    }.getOrDefault("127.0.0.1")

    /**
     * Routes all [CastCommand] variants arriving on [CastReceiverServer].
     */
    fun dispatchCastReceiverCommand(
        context: Context,
        command: CastCommand,
        videoBackendPreference: String,
        playbackController: FaserfPlaybackController,
        sendEvent: (CastEvent) -> Unit,
        callbacks: CastLoadDispatcher.Callbacks? = null,
    ) {
        when (command) {
            is CastCommand.Load -> CastLoadDispatcher.dispatch(
                context = context,
                command = command,
                videoBackendPreference = videoBackendPreference,
                playbackController = playbackController,
                sendError = { err -> sendEvent(err) },
                callbacks = callbacks ?: object : CastLoadDispatcher.Callbacks {
                    override fun onSendAck(ack: CastEvent.LoadAck) = sendEvent(ack)
                    override fun onSendError(err: CastEvent.Error) = sendEvent(err)
                },
            )
            is CastCommand.RequestTransferOut -> {
                val st = playbackController.uiState.value
                val payload = JSONObject()
                    .put("requester_device_id", command.requesterDeviceId)
                    .put("requester_device_name", command.requesterDeviceName)
                    .put("title", st.track?.title.orEmpty())
                    .put("artist", st.track?.artist.orEmpty())
                    .put("item_id", st.track?.id.orEmpty())
                    .put("position_ms", st.positionMs)
                    .put("duration_ms", st.durationMs)
                    .put("is_playing", st.isPlaying)
                sendEvent(CastEvent.TransferState(payload.toString()))
                if (st.isPlaying) playbackController.togglePlayPause()
            }
            is CastCommand.Play -> {
                if (!playbackController.uiState.value.isPlaying) playbackController.togglePlayPause()
            }
            is CastCommand.Pause -> {
                if (playbackController.uiState.value.isPlaying) playbackController.togglePlayPause()
            }
            is CastCommand.Stop -> {
                if (playbackController.uiState.value.isPlaying) playbackController.togglePlayPause()
                playbackController.seekToMs(0L)
            }
            is CastCommand.Seek -> playbackController.seekToMs(command.positionMs.coerceAtLeast(0L))
            is CastCommand.QueueNext -> {
                playbackController.skipNext()
                emitQueueUpdated(playbackController, sendEvent)
            }
            is CastCommand.QueuePrev -> {
                playbackController.skipPrevious()
                emitQueueUpdated(playbackController, sendEvent)
            }
            is CastCommand.QueueJump -> {
                playbackController.jumpToQueueIndex(command.index)
                emitQueueUpdated(playbackController, sendEvent)
            }
            is CastCommand.QueueReorder -> {
                playbackController.reorderQueue(command.fromIndex, command.toIndex)
                emitQueueUpdated(playbackController, sendEvent)
            }
            is CastCommand.QueueRemove -> {
                playbackController.removeFromQueue(command.index)
                emitQueueUpdated(playbackController, sendEvent)
            }
            is CastCommand.QueueShuffle -> {
                if (playbackController.uiState.value.shuffle != command.enabled) {
                    playbackController.toggleShuffle()
                }
                emitQueueUpdated(playbackController, sendEvent)
            }
            is CastCommand.RequestSnapshot -> emitQueueUpdated(playbackController, sendEvent)
            is CastCommand.Disconnect -> Unit
            else -> sendEvent(
                CastEvent.Error("unsupported_or_routed", "Routed command ${command::class.simpleName}"),
            )
        }
    }

    private fun emitQueueUpdated(
        playbackController: FaserfPlaybackController,
        sendEvent: (CastEvent) -> Unit,
    ) {
        val st = playbackController.uiState.value
        val activeId = st.track?.id
        val entries = st.queue.map { track ->
            CastQueueEntry(
                itemId = track.id,
                title = track.title,
                subtitle = track.artist.ifBlank { null },
                artworkUrl = track.artworkUrl.ifBlank { null },
                durationMs = track.durationMs,
            )
        }
        val activeIdx = st.queue.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
        sendEvent(CastEvent.QueueUpdated(entries, activeIdx, st.shuffle))
    }

    /** Returns `true` when the native Video Engine is active (not `EXTERNAL_BRIDGE`). */
    fun isNativeVideoEnabled(cfg: de.faserf.common.FaserfRuntimeConfig): Boolean =
        de.faserf.videoengine.VideoSettingsConfig.fromJson(cfg.videoSettingsJson).backendMode !=
            de.faserf.videoengine.VideoBackendMode.EXTERNAL_BRIDGE

    /** Hands off a YouTube video stream into the unified Music/Audio player. */
    fun handoffVideoToAudioPlayer(
        ecosystem: FaserfEcosystemHost,
        videoId: String,
        title: String,
        streamUrl: String,
    ) {
        if (streamUrl.isBlank()) return
        val track = de.faserf.mediacore.sync.PlaybackTrack(
            id = "yt:$videoId",
            uri = streamUrl,
            title = title.ifBlank { videoId },
            artist = "YouTube",
            album = "Video Audio",
            source = "youtube",
        )
        ecosystem.playbackController.playTrack(track, listOf(track))
        ecosystem.openOverlay(EcosystemOverlay.Music)
    }

    /** Launches the highest-priority installed external YouTube app (`SmartTube -> Morphe -> ReVanced -> YouTube`). */
    fun launchExternalYouTube(context: Context, preference: String, urlOrId: String? = null): Boolean {
        val backend = de.faserf.videobridge.VideoBridgeResolver.resolveActiveBackend(context, preference) ?: return false
        val intent = if (!urlOrId.isNullOrBlank()) {
            de.faserf.videobridge.VideoBridgeIntentBuilder.buildVideoPlayIntent(backend = backend, urlOrId = urlOrId, finishOnEnded = true)
        } else {
            de.faserf.videobridge.VideoBridgeIntentBuilder.buildSetupLaunchIntent(context, backend)
        } ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
            .onFailure { FaserfLogger.w("EcosystemGlue", "External YouTube launch failed", it) }.getOrDefault(false)
    }

    /**
     * Handles `faserf-app://feed/<section>[/<itemId>]` deep links from Android TV channels / widgets.
     */
    fun dispatchFeedDeepLink(uri: Uri, ecosystem: FaserfEcosystemHost): Boolean {
        val segs = uri.pathSegments
        val target = segs.firstOrNull()?.lowercase().orEmpty()
        val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
            ?: segs.getOrNull(1)?.takeIf { it.isNotBlank() }
        val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
        return when (target) {
            "cinema", "movie", "show", "series", "item", "jellyfin" -> {
                ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId, serverId = serverId))
                true
            }
            "music", "audio" -> { ecosystem.openOverlay(EcosystemOverlay.Music); true }
            "video", "youtube" -> ecosystem.openVideoOrBridge()
            "hermes", "ai" -> { ecosystem.openOverlay(EcosystemOverlay.HermesAgent); true }
            "agents", "agy" -> { ecosystem.openOverlay(EcosystemOverlay.Agents()); true }
            "integrations" -> { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()); true }
            "updates" -> { ecosystem.openOverlay(EcosystemOverlay.Updates); true }
            "settings" -> { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()); true }
            else -> {
                if (itemId != null) {
                    ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId, serverId = serverId))
                    true
                } else {
                    ecosystem.closeOverlay()
                    true
                }
            }
        }
    }

    /** Exports `phone_workspace_v2.json` + `phone_launcher_prefs_v2` into a ZIP and uploads to Media Hub. */
    suspend fun exportAndUploadPhoneBackup(
        context: Context,
        ecosystem: FaserfEcosystemHost,
        note: String = "manual",
    ): Result<String> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val tmpZip = File(appCtx.cacheDir, "hub-backup-upload-${System.currentTimeMillis()}.zip")
        try {
            val wsFile = File(appCtx.filesDir, WORKSPACE_FILE)
            val phonePrefsJson = PhoneLauncherPrefsStore.get(appCtx).exportSyncJson().toString()
            val ecoRedacted = ecosystem.configStore.redactedSummaryJson().toString()
            ZipOutputStream(tmpZip.outputStream()).use { zip ->
                if (wsFile.exists()) {
                    zip.putNextEntry(ZipEntry(WORKSPACE_FILE))
                    wsFile.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry(PHONE_PREFS_ENTRY))
                zip.write(phonePrefsJson.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(META_ENTRY))
                zip.write(ecoRedacted.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            ecosystem.backupSync.uploadBackup(tmpZip, BuildConfig.VERSION_NAME, note)
        } catch (err: Exception) {
            FaserfLogger.w(TAG, "Backup export failed: ${err.message}", err)
            Result.failure(err)
        } finally {
            runCatching { if (tmpZip.exists()) tmpZip.delete() }
        }
    }

    /** Downloads the latest Media Hub backup ZIP and restores phone workspace & prefs safely. */
    suspend fun downloadAndRestorePhoneBackup(
        context: Context,
        ecosystem: FaserfEcosystemHost,
    ): Result<String> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val tmpZip = File(appCtx.cacheDir, "hub-backup-restore-${System.currentTimeMillis()}.zip")
        try {
            val dl = ecosystem.backupSync.downloadLatestBackup(tmpZip)
            if (dl.isFailure) return@withContext Result.failure(dl.exceptionOrNull() ?: IllegalStateException("Download failed"))
            val restored = mutableListOf<String>()
            ZipInputStream(tmpZip.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory || entry.name.contains("..") || entry.name.contains('/')) {
                        zip.closeEntry()
                        continue
                    }
                    when (entry.name) {
                        WORKSPACE_FILE -> {
                            val bytes = readBoundedBytes(zip, MAX_ENTRY_BYTES)
                            val raw = bytes.toString(Charsets.UTF_8)
                            val decoded = PhoneWorkspaceCodec.decode(raw)
                            if (decoded != null) {
                                File(appCtx.filesDir, WORKSPACE_FILE).writeText(raw, Charsets.UTF_8)
                                PhoneWorkspaceStore.get(appCtx).update { decoded }
                                restored += "workspace"
                            }
                        }
                        PHONE_PREFS_ENTRY -> {
                            val bytes = readBoundedBytes(zip, MAX_ENTRY_BYTES)
                            val obj = JSONObject(bytes.toString(Charsets.UTF_8))
                            PhoneLauncherPrefsStore.get(appCtx).applySyncPatch(obj)
                            restored += "phone prefs"
                        }
                    }
                    zip.closeEntry()
                }
            }
            if (restored.isEmpty()) {
                Result.success("Backup downloaded (no phone layout entries inside)")
            } else {
                Result.success("Restored ${restored.joinToString(" + ")}")
            }
        } catch (err: Exception) {
            FaserfLogger.w(TAG, "Backup restore failed: ${err.message}", err)
            Result.failure(err)
        } finally {
            runCatching { if (tmpZip.exists()) tmpZip.delete() }
        }
    }

    fun buildExtraVirtualEntries(context: Context, cfg: FaserfRuntimeConfig): List<AppEntry> = buildList {
        add(AppEntry(
            packageName = "de.faserf.virtual.updates",
            name = "Updates",
            artwork = ContextCompat.getDrawable(context, R.drawable.banner_virtual_settings),
            system = false, artworkIsBanner = true, canUninstall = false,
        ))
    }

    private fun readBoundedBytes(zip: ZipInputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val read = zip.read(buf)
            if (read < 0) break
            total += read
            require(total <= maxBytes) { "Backup entry exceeds size limit" }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun buildCastLoadCallbacks(
        ecosystem: FaserfEcosystemHost,
        sendEvent: (CastEvent) -> Unit,
    ): app.flick.tv.cast.CastLoadDispatcher.Callbacks = object : app.flick.tv.cast.CastLoadDispatcher.Callbacks {
        override fun onOpenOverlay(overlay: EcosystemOverlay) = ecosystem.openOverlay(overlay)
        override fun onClipboardReceived(item: de.faserf.cast.model.CastItem.ClipboardFile) {
            ecosystem.universalHandoff.clipboardService.ingestRemoteEntry(
                app.flick.tv.cast.ClipboardEntry(
                    entryId = "cb-${System.currentTimeMillis()}",
                    text = item.text.orEmpty(),
                    kind = item.kind,
                    fileUrl = item.downloadUrl,
                    fileName = item.fileName,
                ),
            )
        }
        override fun onTogetherJoin(item: de.faserf.cast.model.CastItem.TogetherJoin) {
            ecosystem.universalHandoff.startTogetherRoom(item.mediaKind, item.itemId, item.roomId, item.startMs)
        }
        override fun onSendAck(ack: CastEvent.LoadAck) = sendEvent(ack)
        override fun onSendError(err: CastEvent.Error) = sendEvent(err)
    }

    fun handleNfcHandoffIfPresent(intent: android.content.Intent, ecosystem: FaserfEcosystemHost): Boolean {
        val req = app.flick.tv.cast.NfcHandoffManager.parseIncomingIntent(intent) ?: return false
        ecosystem.universalHandoff.handleNfcTap(req)
        return true
    }

    fun hubFingerprint(cfg: FaserfRuntimeConfig): String? =
        cfg.mediaHubToken.ifBlank { cfg.haToken }.takeIf { it.isNotBlank() }?.hashCode()?.toUInt()?.toString(16)

    fun handlePlayStoreIntercept(context: android.content.Context, appStoreEnabled: Boolean, openAppStore: () -> Boolean): Boolean {
        if (appStoreEnabled) return openAppStore()
        val intent = (context.packageManager.getLeanbackLaunchIntentForPackage(VirtualApps.REAL_PLAY_STORE_PKG)
            ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://home")))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { FaserfLogger.w("EcosystemHost", "Play Store launch failed", it) }
        return true
    }

    fun resolveInterceptSurface(packageName: String): String? = when (packageName) {
        VirtualApps.LAUNCHER_PKG, VirtualApps.SETTINGS_PKG -> "settings"
        VirtualApps.CINEMA_PKG -> "cinema"
        "de.faserf.virtual.media" -> "media"
        "de.faserf.virtual.integrations" -> "integrations"
        "de.faserf.virtual.updates" -> "updates"
        VirtualApps.MUSIC_PKG, VirtualApps.MEDIA_HUB_PKG -> "music"
        "de.faserf.virtual.shorts" -> "shorts"
        "de.faserf.virtual.android" -> "virtual_android"
        VirtualApps.HERMES_PKG -> "hermes"
        VirtualApps.AUTOMATIONS_PKG, "de.faserf.virtual.automations" -> "automations"
        "de.faserf.virtual.hermes.agy" -> "agents"
        "de.faserf.virtual.nexscore" -> "nexscore"
        VirtualApps.TV_REMOTE_PKG -> "tv_remote"
        else -> null
    }
}
