// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.pm.ApplicationInfo
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.NotificationHideRule
import de.faserf.hamqtt.NotificationHideStrategy
import de.faserf.hamqtt.NotificationHiderEngine
import de.faserf.hamqtt.NotificationHiderStore
import de.faserf.hamqtt.NotificationMatchMode
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.pwaengine.InstalledPwa
import de.faserf.pwaengine.PwaRegistryStore

enum class PopupSuggestionActionKind {
    COMPANION_ACTION,
    CHECK_PWA_UPDATE,
    MANAGE_PWA,
    CLEAR_PWA_CACHE,
    OPEN_MUSIC_HUB,
    OPEN_SMART_HOME,
    OPEN_NOTIF_BLOCKER,
    MUTE_APP_NOTIFS,
    PIN_DOCK,
    PIN_HOME,
}

data class PopupSmartSuggestion(
    val id: String,
    val label: String,
    val subtitle: String,
    val iconKey: String,
    val kind: PopupSuggestionActionKind,
    val companionSpecId: String? = null,
    val companionActionId: String? = null,
)

/**
 * Contextual, app-aware suggestions for the Pixel 18 Expressive long-press popup.
 * Core ranking lives in [buildSuggestions] so rules remain 100% JVM unit-testable.
 */
object PhoneSmartPopupSuggestions {
    const val PWA_PKG_PREFIX = "pwa."

    private val MEDIA_HINTS = listOf(
        "music", "audio", "spotify", "soundcloud", "tidal", "deezer", "podcast",
        "radio", "youtube", "vlc", "media", "plex", "jellyfin", "video", "stream",
        "cinema", "netflix",
    )

    private val SMART_HOME_HINTS = listOf(
        "homeassistant", "home assistant", "smarthome", "smart home", "smart_home",
        "hass", "hue", "tado", "zigbee", "mqtt", "matter", "deskclock", "clock",
        "alarm", "chromecast",
    )

    fun isPwaPackage(packageName: String): Boolean = packageName.startsWith(PWA_PKG_PREFIX)

    fun pwaIdFromPackage(packageName: String): String = packageName.removePrefix(PWA_PKG_PREFIX)

    fun buildSuggestions(
        packageName: String,
        appName: String,
        isPwa: Boolean = isPwaPackage(packageName),
        hasUnreadNotifications: Boolean = false,
        isPinnedHome: Boolean = true,
        isPinnedDock: Boolean = true,
        isMediaApp: Boolean = false,
        isSmartHomeApp: Boolean = false,
        limit: Int = 3,
    ): List<PopupSmartSuggestion> {
        val cap = limit.coerceAtLeast(0)
        if (cap == 0) return emptyList()
        val displayName = appName.trim().ifBlank { packageName }
        val result = ArrayList<PopupSmartSuggestion>(6)

        if (hasUnreadNotifications) {
            result += PopupSmartSuggestion(
                "notif_mute", "Mute permanently", "Auto-hide alerts from $displayName",
                "mute", PopupSuggestionActionKind.MUTE_APP_NOTIFS,
            )
        }
        if (isPwa) {
            result += PopupSmartSuggestion(
                "pwa_update", "Check for update", "Refresh manifest & app version",
                "update", PopupSuggestionActionKind.CHECK_PWA_UPDATE,
            )
            result += PopupSmartSuggestion(
                "pwa_manage", "Manage Web App", "Settings, display & permissions",
                "manage", PopupSuggestionActionKind.MANAGE_PWA,
            )
            result += PopupSmartSuggestion(
                "pwa_cache", "Clear web cache", "Reset offline data & cookies",
                "cache", PopupSuggestionActionKind.CLEAR_PWA_CACHE,
            )
        }
        if (isMediaApp) {
            result += PopupSmartSuggestion(
                "open_music_hub", "Open Music Hub", "Play & control media in one place",
                "music", PopupSuggestionActionKind.OPEN_MUSIC_HUB,
            )
        }
        if (isSmartHomeApp) {
            result += PopupSmartSuggestion(
                "open_smart_home", "Smart Home controls", "Quick lights, rooms & automations",
                "smart_home", PopupSuggestionActionKind.OPEN_SMART_HOME,
            )
        }
        if (!isPinnedDock) {
            result += PopupSmartSuggestion(
                "pin_dock", "Pin to Dock", "Keep $displayName within thumb reach",
                "pin_dock", PopupSuggestionActionKind.PIN_DOCK,
            )
        }
        if (!isPinnedHome) {
            result += PopupSmartSuggestion(
                "pin_home", "Add to Home", "Place shortcut on current page",
                "pin_home", PopupSuggestionActionKind.PIN_HOME,
            )
        }
        if (hasUnreadNotifications && !isPwa) {
            result += PopupSmartSuggestion(
                "open_notif_blocker", "Notification rules", "Review & manage mute filters",
                "notif_blocker", PopupSuggestionActionKind.OPEN_NOTIF_BLOCKER,
            )
        }
        return result.distinctBy { it.kind }.take(cap)
    }

    fun buildFor(
        context: Context,
        app: AppEntry,
        badge: PhoneNotificationBadge?,
        isPinnedHome: Boolean,
        isPinnedDock: Boolean,
        limit: Int = 3,
    ): List<PopupSmartSuggestion> {
        val pkg = app.packageName
        val caps = PhoneAppCategorizer.capabilities.value
        val isMedia = app.category == ApplicationInfo.CATEGORY_AUDIO ||
            app.category == ApplicationInfo.CATEGORY_VIDEO ||
            pkg in caps.media ||
            matchesHints(pkg, app.name, MEDIA_HINTS)
        val isSmartHome = pkg in caps.smartHome || matchesHints(pkg, app.name, SMART_HOME_HINTS)
        val companion = PhoneCompanionBridge.resolveForApp(context, pkg, app.name)
        val companionSuggestions = companion?.spec?.quickActions?.take(2)?.map { action ->
            PopupSmartSuggestion(
                id = "companion_${companion.spec.id}_${action.id}",
                label = action.label,
                subtitle = action.subtitle.ifBlank { companion.spec.displayName },
                iconKey = action.iconKey,
                kind = PopupSuggestionActionKind.COMPANION_ACTION,
                companionSpecId = companion.spec.id,
                companionActionId = action.id,
            )
        }.orEmpty()
        val baseSuggestions = buildSuggestions(
            packageName = pkg,
            appName = app.name,
            isPwa = isPwaPackage(pkg),
            hasUnreadNotifications = badge != null && badge.count > 0,
            isPinnedHome = isPinnedHome,
            isPinnedDock = isPinnedDock,
            isMediaApp = isMedia,
            isSmartHomeApp = isSmartHome,
            limit = (limit - companionSuggestions.size).coerceAtLeast(0),
        )
        return (companionSuggestions + baseSuggestions).take(limit.coerceAtLeast(0))
    }

    fun resolvePwaVersionBadge(context: Context, packageName: String): String? {
        if (!isPwaPackage(packageName)) return null
        val pwaId = pwaIdFromPackage(packageName)
        if (pwaId.isBlank()) return null
        val pwa = runCatching { PwaRegistryStore.getById(context, pwaId) }.getOrNull()
        val version = pwa?.version?.trim()?.ifBlank { InstalledPwa.DEFAULT_VERSION }
            ?: InstalledPwa.DEFAULT_VERSION
        return "PWA · v$version"
    }

    fun muteAppNotifications(context: Context, app: AppEntry, badge: PhoneNotificationBadge?) {
        val rule = NotificationHideRule(
            id = "popup_mute_${app.packageName}",
            label = "Mute ${app.name.ifBlank { app.packageName }}",
            packageName = app.packageName,
            matchMode = NotificationMatchMode.CONTAINS,
            ignoreCase = true,
            strategy = NotificationHideStrategy.AUTO,
            enabled = true,
        )
        NotificationHiderStore.get(context).upsertRule(rule)
        badge?.key?.takeIf { it.isNotBlank() }?.let {
            LauncherNotificationListenerService.dismissBadgeNotification(it)
        }
        LauncherNotificationListenerService.instance?.let { service ->
            runCatching { NotificationHiderEngine.sweepActiveNotifications(service) }
        }
    }

    private fun matchesHints(packageName: String, appName: String, hints: List<String>): Boolean {
        val haystack = "${packageName.lowercase()} ${appName.lowercase()}"
        return hints.any { haystack.contains(it) }
    }
}
