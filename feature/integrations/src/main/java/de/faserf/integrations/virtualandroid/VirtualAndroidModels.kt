// SPDX-License-Identifier: MIT
package de.faserf.integrations.virtualandroid

/** Immutable models and pure allowlist helpers for the Virtual Android v1 API. */
data class VirtualAndroidStatus(
    val ok: Boolean,
    val adbConnected: Boolean,
    val width: Int = 1080,
    val height: Int = 2400,
    val foregroundPackage: String = "",
    val foregroundActivity: String = "",
    val foregroundLabel: String = "",
    val awake: Boolean = true,
    val notificationCount: Int = 0,
)

data class VirtualAndroidApp(
    val packageName: String,
    val label: String,
)

data class VirtualAndroidNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTime: Long = 0L,
    val ongoing: Boolean = false,
    val clearable: Boolean = true,
)

data class VirtualAndroidMailHubBadge(
    val unreadCount: Int = 0,
    val keepaliveAlert: Boolean = false,
    val label: String = "",
)

enum class VirtualAndroidAction(val wireName: String, val label: String) {
    HOME("home", "Home"),
    BACK("back", "Back"),
    RECENTS("recents", "Recents"),
    WAKE("wake", "Wake"),
    SLEEP("sleep", "Sleep"),
    VOLUME_UP("volume_up", "Vol +"),
    VOLUME_DOWN("volume_down", "Vol -"),
}

object VirtualAndroidFilters {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    /** Normalizes base URL by stripping trailing slashes and verifying http(s) scheme. */
    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        return if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            ""
        }
    }

    /** Parses a comma-separated package allowlist into validated package IDs. Empty = mirror nothing. */
    fun parseAllowlist(raw: String): Set<String> =
        raw.split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() && PACKAGE_REGEX.matches(it) }
            .toSet()

    /** Strictly filters notifications to allowlisted, non-ongoing packages. */
    fun filterAllowedNotifications(
        notifications: List<VirtualAndroidNotification>,
        allowlist: Set<String>,
    ): List<VirtualAndroidNotification> {
        if (allowlist.isEmpty()) return emptyList()
        return notifications.filter { !it.ongoing && it.packageName in allowlist }
    }

    fun isValidPackage(packageName: String): Boolean =
        PACKAGE_REGEX.matches(packageName.trim())
}
