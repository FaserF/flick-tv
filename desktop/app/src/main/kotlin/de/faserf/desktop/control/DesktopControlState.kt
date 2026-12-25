// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import org.json.JSONObject

/**
 * Runtime telemetry & automation state exposed by [DesktopControlTarget] across E2E scopes
 * (`app`, `auth`, `accounts`, `cinema`, `video`, `updates`, `window`).
 */
class DesktopControlState {
    @Volatile var theme: String = "dark"
    @Volatile var offline: Boolean = false
    @Volatile var authAuthenticated: Boolean = false
    @Volatile var authMethod: String = "ha_oidc"
    @Volatile var tokenExpired: Boolean = false
    @Volatile var accountsSynced: Boolean = false
    @Volatile var accountsRevision: Long = 0L
    @Volatile var jellyfinConnected: Boolean = false
    @Volatile var cinemaLastError: String? = null
    @Volatile var mpvReady: Boolean = true
    @Volatile var videoFallbackActive: Boolean = false
    @Volatile var updatesSignatureVerified: Boolean = false
    @Volatile var updatesRejectedUntrusted: Boolean = false
    @Volatile var windowMinimizedToTray: Boolean = false
    @Volatile var windowBoundsVisible: Boolean = true
    @Volatile var packagingLifecycleVerified: Boolean = false

    fun reset() {
        theme = "dark"
        offline = false
        authAuthenticated = false
        authMethod = "ha_oidc"
        tokenExpired = false
        accountsSynced = false
        accountsRevision = 0L
        jellyfinConnected = false
        cinemaLastError = null
        mpvReady = true
        videoFallbackActive = false
        updatesSignatureVerified = false
        updatesRejectedUntrusted = false
        windowMinimizedToTray = false
        windowBoundsVisible = true
        packagingLifecycleVerified = false
    }

    fun authJson(): JSONObject = JSONObject()
        .put("authenticated", authAuthenticated)
        .put("auth_method", authMethod)
        .put("token_expired", tokenExpired)

    fun accountsJson(): JSONObject = JSONObject()
        .put("synced", accountsSynced)
        .put("revision", accountsRevision)

    fun cinemaJson(): JSONObject = JSONObject()
        .put("jellyfin_connected", jellyfinConnected)
        .put("last_error", cinemaLastError ?: JSONObject.NULL)

    fun videoJson(): JSONObject = JSONObject()
        .put("mpv_ready", mpvReady)
        .put("fallback_active", videoFallbackActive)

    fun updatesJson(): JSONObject = JSONObject()
        .put("signature_verified", updatesSignatureVerified)
        .put("rejected_untrusted", updatesRejectedUntrusted)

    fun windowJson(): JSONObject = JSONObject()
        .put("minimized_to_tray", windowMinimizedToTray)
        .put("bounds_visible", windowBoundsVisible)
        .put("packaging_lifecycle_verified", packagingLifecycleVerified)
}
