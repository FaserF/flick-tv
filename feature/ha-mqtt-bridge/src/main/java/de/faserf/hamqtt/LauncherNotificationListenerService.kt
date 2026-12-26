package de.faserf.hamqtt

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.FaserfLogger
import de.faserf.common.NowPlayingDreamBus
import de.faserf.notify.redroid.RedroidNotificationTranslator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveMediaSnapshot(
    val state: String = "idle",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val artworkUri: String = "",
    val artworkBitmap: Bitmap? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val canSkipNext: Boolean = true,
    val canSkipPrev: Boolean = true,
    val mediaHubActive: Boolean = false,
) {
    val isActive: Boolean get() = (state == "playing" || state == "paused") && (title.isNotBlank() || packageName.isNotBlank())
}

data class PhoneNotificationBadge(
    val packageName: String,
    val count: Int,
    val title: String,
    val text: String,
    val key: String,
    val contentIntent: android.app.PendingIntent?,
)

/**
 * Tracks active MediaSession playback state, Play Store update notifications,
 * Android 16/17 Promoted Ongoing Live Updates, and live per-package notification
 * badges/previews for the smartphone launcher.
 */
class LauncherNotificationListenerService : NotificationListenerService() {
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        NotificationHiderEngine.sweepActiveNotifications(this)
        de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(this).sweepActiveNotifications(this)
        registerSessionsListener()
        refreshMediaSession(this)
        refreshBadges(this)
        MessagingNotificationBridge.refreshFrom(this)
    }

    override fun onListenerDisconnected() {
        unregisterSessionsListener()
        super.onListenerDisconnected()
    }

    private fun registerSessionsListener() {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        unregisterSessionsListener()
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateFromControllers(controllers.orEmpty())
        }
        val cn = ComponentName(this, LauncherNotificationListenerService::class.java)
        runCatching {
            msm.addOnActiveSessionsChangedListener(listener, cn)
            sessionsListener = listener
        }.onFailure {
            FaserfLogger.d("NotifListener", "ActiveSessions listener failed: ${it.message}")
        }
    }

    private fun unregisterSessionsListener() {
        val listener = sessionsListener ?: return
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        runCatching { msm?.removeOnActiveSessionsChangedListener(listener) }
        sessionsListener = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null && NotificationHiderEngine.evaluateAndSuppress(this, sbn)) return
        val digestSuppressed = sbn != null && de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(this).processPosted(this, sbn)
        val pkg = sbn?.packageName ?: return
        if (pkg == "com.android.vending") {
            val extras = sbn.notification?.extras
            val title = extras?.getCharSequence("android.title")?.toString().orEmpty()
            val text = extras?.getCharSequence("android.text")?.toString().orEmpty()
            if (title.contains("update", ignoreCase = true) || text.contains("update", ignoreCase = true) ||
                title.contains("Aktualisier", ignoreCase = true) || text.contains("Aktualisier", ignoreCase = true)
            ) {
                lastPlayStoreUpdateNotice = "$title $text".trim()
            }
        }
        refreshBadges(this)
        val notifExtras = sbn.notification?.extras
        val notifBody = "${notifExtras?.getCharSequence("android.title")?.toString().orEmpty()} ${notifExtras?.getCharSequence("android.text")?.toString().orEmpty()}".trim()
        GoogleClockAlarmMonitor.onNotificationPosted(sbn)
        AutomationSystemMonitors.onNotificationEvent(pkg, notifBody, posted = true)
        if (notifBody.isNotBlank()) AutomationRuntimeBridge.dispatchNotification(pkg, notifBody)
        val curMedia = _media.value
        if (curMedia.isActive && sbn.notification?.category == android.app.Notification.CATEGORY_TRANSPORT) {
            refreshMediaSession(this)
            AutomationRuntimeBridge.dispatchMediaMetadata(curMedia.title, curMedia.artist)
        }
        CallSynergyDetector.onNotificationPosted(sbn)
        MessagingNotificationBridge.onNotificationPosted(sbn)
        val plConfig = de.faserf.hamqtt.phonelink.PhoneLinkConfigStore(this)
        if (pkg !in plConfig.mutedPackages) {
            val obj = NotificationActionHelper.sbnToJson(this, sbn)
            if (obj.optString("title").isNotBlank() || obj.optString("text").isNotBlank()) {
                val deviceId = de.faserf.common.EcosystemConfigStore.get(this).current.deviceId
                val isTvMode = (getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
                    ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
                val source = if (RedroidNotificationTranslator.isRedroidDeviceId(deviceId)) "redroid" else "native"
                obj.put("source", source)
                if (deviceId.isNotBlank()) obj.put("source_device_id", deviceId)
                if (isTvMode) {
                    obj.put("tv", org.json.JSONObject().put("suppress_stock_toast", true))
                    obj.put("suppress_stock_toast", true)
                }
                de.faserf.hamqtt.phonelink.PhoneLinkEventBus.emit("notification_posted", obj)
            }
        }
        if (!digestSuppressed) {
            maybeForwardToTv(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) {
            GoogleClockAlarmMonitor.onNotificationRemoved(sbn)
            val title = sbn.notification?.extras?.getCharSequence("android.title")?.toString().orEmpty()
            AutomationSystemMonitors.onNotificationEvent(sbn.packageName.orEmpty(), title, posted = false)
            CallSynergyDetector.onNotificationRemoved(sbn)
            MessagingNotificationBridge.onNotificationRemoved(sbn.key)
            de.faserf.hamqtt.phonelink.PhoneLinkEventBus.emit(
                "notification_removed",
                org.json.JSONObject().put("key", sbn.key).put("pkg", sbn.packageName.orEmpty()),
            )
        }
        refreshBadges(this)
    }

    private fun maybeForwardToTv(sbn: android.service.notification.StatusBarNotification) {
        val cfg = de.faserf.common.EcosystemConfigStore.get(this).current
        if (!cfg.forwardPhoneNotificationsToTv || cfg.pairedTvDeviceId.isBlank()) return
        if (!de.faserf.common.DeviceModeHelper.isPhoneMode(this, cfg.formFactorOverride)) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        val notif = sbn.notification ?: return
        if ((notif.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0) return
        val allow = cfg.forwardedAppAllowlist.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (allow.isNotEmpty() && pkg !in allow) return
        val extras = notif.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty().trim()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return
        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
        val deviceId = cfg.deviceId.ifBlank { Build.MODEL.orEmpty() }
        val source = if (RedroidNotificationTranslator.isRedroidDeviceId(deviceId)) "redroid" else "phone_mirror"
        val body = org.json.JSONObject()
            .put("title", "$appLabel: $title".take(100))
            .put("message", text.take(240))
            .put("source", source)
            .put("source_device_id", deviceId)
            .put("duration", 7)
            .toString()
        HaMqttBridgeService.publishToPairedTv("notify/command", body)
    }

    override fun onDestroy() {
        unregisterSessionsListener()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: LauncherNotificationListenerService? = null
            private set

        @Volatile
        var lastPlayStoreUpdateNotice: String = ""

        @Volatile
        private var trackedController: MediaController? = null

        private val sessionCallback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                trackedController?.let { publishFromController(it) }
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                trackedController?.let { publishFromController(it) }
            }

            override fun onSessionDestroyed() {
                trackedController = null
                _media.value = ActiveMediaSnapshot(state = "idle")
            }
        }

        private val _media = MutableStateFlow(ActiveMediaSnapshot())
        val media: StateFlow<ActiveMediaSnapshot> = _media.asStateFlow()

        private val _badges = MutableStateFlow<Map<String, PhoneNotificationBadge>>(emptyMap())
        val badges: StateFlow<Map<String, PhoneNotificationBadge>> = _badges.asStateFlow()

        private val _liveUpdates = MutableStateFlow<List<LiveUpdateNotification>>(emptyList())
        val liveUpdates: StateFlow<List<LiveUpdateNotification>> = _liveUpdates.asStateFlow()

        fun refreshBadges(service: NotificationListenerService? = instance) {
            val active = service?.let { runCatching { it.activeNotifications }.getOrNull() }
            if (active == null) {
                if (service == null) {
                    _badges.value = emptyMap()
                    _liveUpdates.value = emptyList()
                }
                return
            }
            val ownPkg = service.packageName
            val hiderStore = NotificationHiderStore.get(service)
            val grouped = LinkedHashMap<String, MutableList<StatusBarNotification>>()
            val ongoingChips = mutableListOf<LiveUpdateNotification>()
            val appLabels = HashMap<String, String>()
            for (sbn in active) {
                val pkg = sbn.packageName ?: continue
                if (pkg == ownPkg || pkg == "android" || pkg == "com.android.systemui") continue
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sbn.notification?.channelId == de.faserf.hamqtt.digest.SilentDigestNotifier.CHANNEL_ID) continue
                if (NotificationHiderEngine.shouldHide(hiderStore, sbn)) continue
                val n = sbn.notification ?: continue
                if ((n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) continue
                val isOngoing = (n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0
                val extras = n.extras
                val title = extras?.getCharSequence("android.title")?.toString().orEmpty().trim()
                val text = extras?.getCharSequence("android.text")?.toString().orEmpty().trim()
                if (isOngoing && n.category != android.app.Notification.CATEGORY_TRANSPORT) {
                    val label = appLabels.getOrPut(pkg) {
                        runCatching {
                            service.packageManager.getApplicationLabel(
                                service.packageManager.getApplicationInfo(pkg, 0),
                            ).toString()
                        }.getOrDefault(pkg.substringAfterLast('.'))
                    }
                    LiveUpdateParser.parseStatusBarNotification(sbn, label)?.let(ongoingChips::add)
                }
                if (isOngoing && title.isBlank() && text.isBlank()) continue
                if (isOngoing && (n.category == android.app.Notification.CATEGORY_SERVICE || n.category == android.app.Notification.CATEGORY_TRANSPORT)) continue
                grouped.getOrPut(pkg) { mutableListOf() }.add(sbn)
            }
            val next = LinkedHashMap<String, PhoneNotificationBadge>(grouped.size)
            for ((pkg, list) in grouped) {
                val latest = list.maxByOrNull { it.postTime } ?: continue
                val extras = latest.notification?.extras
                next[pkg] = PhoneNotificationBadge(
                    packageName = pkg,
                    count = list.size,
                    title = extras?.getCharSequence("android.title")?.toString().orEmpty().trim(),
                    text = extras?.getCharSequence("android.text")?.toString().orEmpty().trim(),
                    key = latest.key,
                    contentIntent = latest.notification?.contentIntent,
                )
            }
            _badges.value = next
            _liveUpdates.value = LiveUpdateParser.rankAndDedupe(ongoingChips, limit = LiveUpdateParser.DEFAULT_LIMIT)
        }

        fun dismissBadgeNotification(key: String): Boolean {
            val svc = instance ?: return false
            return runCatching {
                svc.cancelNotification(key)
                true
            }.getOrDefault(false)
        }

        fun sweepHiddenNotifications(): Int =
            instance?.let { NotificationHiderEngine.sweepActiveNotifications(it) } ?: 0

        fun activeNotificationCandidates(): List<ActiveNotificationCandidate> =
            instance?.let { NotificationHiderEngine.listActiveCandidates(it) }.orEmpty()

        private fun publishFromController(active: MediaController) {
            val pb = active.playbackState
            val md = active.metadata
            val mappedState = when (pb?.state) {
                PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> "playing"
                PlaybackState.STATE_PAUSED -> "paused"
                PlaybackState.STATE_STOPPED -> "idle"
                else -> "idle"
            }
            val pkg = active.packageName.orEmpty()
            val artUri = md?.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                ?: ""
            val artBmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val actions = pb?.actions ?: 0L
            val snap = ActiveMediaSnapshot(
                state = mappedState,
                title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty(),
                artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(),
                album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
                packageName = pkg,
                artworkUri = artUri,
                artworkBitmap = artBmp,
                durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                positionMs = pb?.position ?: 0L,
                canSkipNext = actions == 0L || (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
                canSkipPrev = actions == 0L || (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
                mediaHubActive = pkg.contains("mediahub", ignoreCase = true) || pkg.contains("de.fabiseitz.launcher", ignoreCase = true),
            )
            _media.value = snap
            // Bridge external system/TV media sessions to Dream screensaver, phone lockscreen & smart widgets.
            if (!snap.mediaHubActive) {
                val artBmpRef = snap.artworkBitmap
                if (artBmpRef != null && !artBmpRef.isRecycled && snap.title.isNotBlank()) {
                    NowPlayingDreamBus.latestSessionArtworkBitmap =
                        NowPlayingDreamBus.sessionBitmapKey(snap.packageName, snap.title, snap.artist) to artBmpRef
                }
                if (snap.isActive && snap.title.isNotBlank()) {
                    val pbStatus = when (snap.state) {
                        "playing" -> de.faserf.wallpaperstyle.MediaPlaybackStatus.PLAYING
                        "paused" -> de.faserf.wallpaperstyle.MediaPlaybackStatus.PAUSED
                        else -> de.faserf.wallpaperstyle.MediaPlaybackStatus.STOPPED
                    }
                    NowPlayingDreamBus.updateSource(
                        de.faserf.wallpaperstyle.MediaWallpaperSource.LOCAL_MEDIA_SESSION,
                        DreamNowPlayingSnapshot(
                            title = snap.title,
                            artist = snap.artist,
                            album = snap.album,
                            artworkUrl = snap.artworkUri,
                            positionMs = snap.positionMs,
                            durationMs = snap.durationMs,
                            isPlaying = snap.state == "playing",
                            source = de.faserf.wallpaperstyle.MediaWallpaperSource.LOCAL_MEDIA_SESSION,
                            packageName = snap.packageName,
                            playbackStatus = pbStatus,
                        ),
                    )
                } else if (snap.state == "idle") {
                    NowPlayingDreamBus.markSourceStopped(de.faserf.wallpaperstyle.MediaWallpaperSource.LOCAL_MEDIA_SESSION)
                }
            }
        }

        private fun updateFromControllers(controllers: List<MediaController>): MediaController? {
            val active = controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: controllers.firstOrNull()
            if (active == null) {
                trackedController?.let { runCatching { it.unregisterCallback(sessionCallback) } }
                trackedController = null
                _media.value = ActiveMediaSnapshot(state = "idle")
                return null
            }
            if (trackedController?.sessionToken != active.sessionToken) {
                trackedController?.let { runCatching { it.unregisterCallback(sessionCallback) } }
                trackedController = active
                runCatching { active.registerCallback(sessionCallback) }
            }
            publishFromController(active)
            return active
        }

        fun refreshMediaSession(context: Context): MediaController? {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
            val cn = ComponentName(context, LauncherNotificationListenerService::class.java)
            val controllers = runCatching { msm.getActiveSessions(cn) }.getOrDefault(emptyList())
            return updateFromControllers(controllers)
        }

        fun openActiveApp(context: Context): Boolean {
            val pkg = _media.value.packageName
            if (pkg.isBlank() || pkg == context.packageName) return false
            val pm = context.packageManager
            val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }

        fun sendTransportCommand(context: Context, command: String, seekMs: Long = 0L): Boolean {
            val ctrl = refreshMediaSession(context) ?: return false
            val tc = ctrl.transportControls
            return when (command.lowercase()) {
                "play" -> { tc.play(); true }
                "pause" -> { tc.pause(); true }
                "stop" -> { tc.stop(); true }
                "next" -> { tc.skipToNext(); true }
                "previous", "prev" -> { tc.skipToPrevious(); true }
                "play_pause" -> {
                    if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
                    true
                }
                "seek" -> { tc.seekTo(seekMs); true }
                else -> false
            }
        }
    }
}
