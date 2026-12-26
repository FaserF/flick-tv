// SPDX-License-Identifier: MIT
package de.faserf.common.notify

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.feed.AmbientSurfaceItem
import de.faserf.notify.feed.AmbientSurfaceKind
import de.faserf.notify.feed.SurfaceRotationController
import de.faserf.notify.feed.SurfaceSourceToggles
import de.faserf.notify.feed.UnifiedSurfaceFeedEngine
import de.faserf.notify.inbox.InboxMutation
import de.faserf.notify.inbox.QuietHoursOverlayPolicy
import de.faserf.notify.inbox.UnifiedNotificationInbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide unified Notification Engine hub backing Overlay, NotificationCenterDrawer,
 * SmartFeedHeroRow, Phone SmartSpace, and both HA & Native TV Screensavers.
 */
object LauncherNotificationHub {
    private const val STORAGE_FILE = "unified_notifications_v1.json"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)

    @Volatile
    private var appContext: Context? = null
    private val hydrated = AtomicBoolean(false)

    val rotation = SurfaceRotationController(defaultManualPauseMs = 20_000L)

    private val _isCinemaOrVideoPlaying = MutableStateFlow(false)
    val isCinemaOrVideoPlaying: StateFlow<Boolean> = _isCinemaOrVideoPlaying.asStateFlow()

    private val _isNightOrDndActive = MutableStateFlow(false)
    val isNightOrDndActive: StateFlow<Boolean> = _isNightOrDndActive.asStateFlow()

    private val _activeHeroExcludedTitles = MutableStateFlow<Set<String>>(emptySet())
    val activeHeroExcludedTitles: StateFlow<Set<String>> = _activeHeroExcludedTitles.asStateFlow()

    val inbox: UnifiedNotificationInbox = UnifiedNotificationInbox(
        onPersist = { json -> persistJson(json) },
        onMutation = { mutation -> dispatchRemoteSync(mutation) },
    )

    fun ensureInitialized(context: Context) {
        val ctx = context.applicationContext
        if (appContext == null) appContext = ctx
        if (!hydrated.compareAndSet(false, true)) return
        scope.launch {
            runCatching {
                val file = File(ctx.filesDir, STORAGE_FILE)
                if (file.exists()) inbox.hydrateFromJson(file.readText(Charsets.UTF_8))
            }.onFailure { err ->
                de.faserf.common.FaserfLogger.d("NotificationHub", "History hydrate skipped: ${err.message}")
            }
        }
    }

    fun setCinemaPlaying(playing: Boolean) {
        _isCinemaOrVideoPlaying.value = playing
    }

    fun setNightOrDndActive(active: Boolean) {
        _isNightOrDndActive.value = active
    }

    fun updateHeroExcludedTitles(titles: Set<String>) {
        _activeHeroExcludedTitles.value = titles.map { it.trim().lowercase() }.filter(String::isNotEmpty).toSet()
    }

    fun sourceToggles(cfg: FaserfRuntimeConfig): SurfaceSourceToggles = SurfaceSourceToggles(
        showNotifications = cfg.screensaverShowNotifications,
        showAiBriefing = cfg.screensaverShowAiBriefing,
        showAppliances = cfg.screensaverShowAppliances,
        showTransit = cfg.screensaverShowTransit,
        showCalendar = cfg.screensaverShowCalendar,
        showNews = cfg.screensaverShowNews,
        showMediaPicks = cfg.screensaverShowMediaPicks,
        showFleetPill = cfg.screensaverShowFleetPill,
        livingRoomChatPrivacy = cfg.livingRoomChatPrivacy,
    )

    fun shouldShowOverlay(envelope: NotificationEnvelope): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val quietNight = _isNightOrDndActive.value || hour >= 23 || hour < 6
        return QuietHoursOverlayPolicy.shouldShowInterruptiveOverlay(
            envelope = envelope,
            isCinemaPlaying = _isCinemaOrVideoPlaying.value,
            isNightOrDnd = quietNight,
        )
    }

    fun upsert(envelope: NotificationEnvelope, origin: String = UnifiedNotificationInbox.ORIGIN_LOCAL): NotificationEnvelope? =
        inbox.upsert(envelope, origin = origin)

    fun dismiss(idOrTag: String, origin: String = UnifiedNotificationInbox.ORIGIN_LOCAL): Boolean =
        inbox.dismiss(idOrTag, origin = origin)

    fun dismissAll(origin: String = UnifiedNotificationInbox.ORIGIN_LOCAL) {
        inbox.dismissAll(origin = origin)
    }

    fun snoozeTopic(topic: String, durationMs: Long = 7_200_000L, origin: String = UnifiedNotificationInbox.ORIGIN_LOCAL) {
        inbox.snoozeTopic(topic, durationMs, origin = origin)
    }

    fun toSmartChannelHubCards(
        cfg: FaserfRuntimeConfig,
        excludedTitles: Set<String> = _activeHeroExcludedTitles.value,
    ): List<SmartFeedCard> {
        val raw = inbox.snapshot()
        val clusters = de.faserf.notify.feed.SmartChannelNotificationAggregator.buildClusterCards(raw, maxClusters = 3)
        return clusters
            .filterNot { c -> c.title.trim().lowercase() in excludedTitles }
            .map { c ->
                SmartFeedCard(
                    id = c.id,
                    badge = if (c.metricBadge.isNotBlank()) "${c.eyebrow} · ${c.metricBadge}" else c.eyebrow,
                    title = c.title,
                    subtitle = c.subtitle,
                    actionType = c.actionType.ifBlank { "open_notification_hub" },
                    target = c.target,
                    accentHex = c.accentHex,
                    qrUrl = c.qrUrl,
                    imageUrl = c.imageUrl,
                    iconKey = if (c.category == de.faserf.notify.feed.SmartChannelCategory.ALERT) "alert" else "ha",
                    quickActions = c.actions.take(2).map { act ->
                        SmartFeedAction(id = act.id, label = act.label, actionType = act.actionType, target = act.target)
                    },
                    topic = c.target,
                )
            }
    }

    fun toSmartFeedCards(
        cfg: FaserfRuntimeConfig,
        excludedTitles: Set<String> = _activeHeroExcludedTitles.value,
    ): List<SmartFeedCard> {
        val toggles = sourceToggles(cfg)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val candidates = inbox.snapshot().mapNotNull { UnifiedSurfaceFeedEngine.fromEnvelope(it, livingRoomPrivacy = false) }
        val ranked = UnifiedSurfaceFeedEngine.rankAndDeduplicate(
            candidates = candidates,
            toggles = toggles,
            excludedTitles = excludedTitles,
            localHour = hour,
        )
        return ranked.map(::toSmartFeedCard)
    }

    fun toSmartFeedCard(item: AmbientSurfaceItem): SmartFeedCard {
        val actionType = when {
            item.cameraEntityId.isNotBlank() -> "camera"
            item.kind == AmbientSurfaceKind.LIVE_APPLIANCE -> "tab_ha"
            item.qrUrl.isNotBlank() -> "qr_card"
            else -> "tab_ha"
        }
        val iconKey = when (item.kind) {
            AmbientSurfaceKind.CAMERA_ALERT, AmbientSurfaceKind.WEATHER_WARNING -> "alert"
            AmbientSurfaceKind.MEDIA_PICK -> "media"
            AmbientSurfaceKind.CALENDAR -> "calendar"
            else -> "ha"
        }
        return SmartFeedCard(
            id = "inbox_${item.id}",
            badge = item.badge,
            title = item.title,
            subtitle = item.subtitle,
            actionType = actionType,
            target = item.targetPayload.ifBlank { item.id },
            accentHex = item.accentHex,
            qrUrl = item.qrUrl,
            qrCaption = item.qrCaption,
            imageUrl = item.imageUrl,
            iconKey = iconKey,
            quickActions = item.actions.take(2).map { act ->
                SmartFeedAction(id = act.id, label = act.label, actionType = "notice_action", target = "${item.id}:${act.id}")
            },
            liveProgressPercent = item.liveCard?.progress,
            liveEtaLabel = item.liveCard?.etaText.orEmpty(),
            cameraEntityId = item.cameraEntityId,
            triageTier = item.triageTier.wireName,
            dwellMultiplier = item.dwellMultiplier,
            topic = item.badge.lowercase(),
        )
    }

    private fun persistJson(json: String) {
        val ctx = appContext ?: return
        scope.launch {
            runCatching { File(ctx.filesDir, STORAGE_FILE).writeText(json, Charsets.UTF_8) }
        }
    }

    private fun dispatchRemoteSync(mutation: InboxMutation) {
        if (mutation.origin != UnifiedNotificationInbox.ORIGIN_LOCAL) return
        val ctx = appContext ?: return
        val cfg = EcosystemConfigStore.get(ctx).current
        val haBase = cfg.haUrl.trimEnd('/')
        if (haBase.startsWith("http") && cfg.haToken.isNotBlank()) {
            scope.launch {
                val payload = when (mutation) {
                    is InboxMutation.Dismissed -> JSONObject()
                        .put("action", "dismiss")
                        .put("id", mutation.effectiveId)
                        .put("device_id", cfg.deviceId)
                    is InboxMutation.Snoozed -> JSONObject()
                        .put("action", "snooze")
                        .put("topic", mutation.topic)
                        .put("duration_s", (mutation.durationMs / 1000L).coerceAtLeast(60L))
                        .put("device_id", cfg.deviceId)
                    else -> null
                } ?: return@launch
                val req = Request.Builder()
                    .url("$haBase/api/smarthome_launcher/ambient_action")
                    .header("Authorization", "Bearer ${cfg.haToken}")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                runCatching { http.newCall(req).execute().close() }
            }
        }
    }
}
