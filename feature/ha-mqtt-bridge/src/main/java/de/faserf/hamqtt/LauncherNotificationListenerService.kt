package de.faserf.hamqtt

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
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

/**
 * Tracks active MediaSession playback state & Play Store update notifications.
 */
class LauncherNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        refreshMediaSession(this)
    }

    private fun maybeForwardToTv(sbn: android.service.notification.StatusBarNotification) {
        val cfg = de.faserf.common.EcosystemConfigStore(this).current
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
        val body = org.json.JSONObject()
            .put("title", "$appLabel: $title".take(100))
            .put("message", text.take(240))
            .put("source", "phone_mirror")
            .put("duration", 7)
            .toString()
        HaMqttBridgeService.publishToPairedTv("notify/command", body)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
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
        refreshMediaSession(this)
        maybeForwardToTv(sbn)
    }

    private fun maybeForwardToTv(sbn: android.service.notification.StatusBarNotification) {
        val cfg = de.faserf.common.EcosystemConfigStore(this).current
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
        val body = org.json.JSONObject()
            .put("title", "$appLabel: $title".take(100))
            .put("message", text.take(240))
            .put("source", "phone_mirror")
            .put("duration", 7)
            .toString()
        HaMqttBridgeService.publishToPairedTv("notify/command", body)
    }

    override fun onDestroy() {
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
            _media.value = ActiveMediaSnapshot(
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
                mediaHubActive = pkg.contains("mediahub", ignoreCase = true) || pkg.contains("revera", ignoreCase = true),
            )
        }

        fun refreshMediaSession(context: Context): MediaController? {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
            val cn = ComponentName(context, LauncherNotificationListenerService::class.java)
            val controllers = runCatching { msm.getActiveSessions(cn) }.getOrDefault(emptyList())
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
