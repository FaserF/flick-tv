// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import de.faserf.mediahub.cast.SpotifyConnectReceiverManager
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Unified Settings entry for the embedded on-device Spotify Connect receiver (`librespot-java`).
 */
internal fun buildSpotifyConnectSubPage(
    context: Context,
    onMessage: (String) -> Unit,
    visibleOn: Set<SettingsFormFactor> = setOf(SettingsFormFactor.TV, SettingsFormFactor.PHONE),
): SettingsEntry.SubPage {
    val mgr = SpotifyConnectReceiverManager.get(context)
    val st = mgr.state.value
    val summary = when {
        !st.enabled -> "Disabled · Turn on to appear in Spotify Connect picker"
        st.lastError.isNotBlank() -> "Error: ${st.lastError.take(60)}"
        st.connectedUser.isNotBlank() -> "Connected · ${st.connectedUser} · ${st.deviceName}"
        st.running -> "Ready on network · '${st.deviceName}' (${st.deviceType})"
        else -> "Starting · '${st.deviceName}'"
    }
    return SettingsEntry.SubPage(
        id = "sub_spotify_connect",
        title = "Spotify Connect Receiver",
        summary = summary,
        iconKey = "apps",
        iconTint = SettingsTone.TEAL,
        visibleOn = visibleOn,
        keywords = listOf("spotify", "connect", "librespot", "zeroconf", "cast", "audio", "speaker"),
        groups = listOf(
            SettingsCardGroup(
                id = "spotify_connect_group",
                title = "On-Device Spotify Connect (librespot)",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "spotify_connect_enabled",
                        title = "Enable Spotify Connect Receiver",
                        summary = "Advertises this device directly via Zeroconf — no standalone Spotify app or server required.",
                        checked = st.enabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            mgr.setEnabled(enabled)
                            onMessage("Spotify Connect ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "spotify_connect_disconnect",
                        title = "Disconnect & Clear Cached Session",
                        summary = if (st.connectedUser.isNotBlank()) "Signed in as ${st.connectedUser}" else "No active Spotify session cached",
                        iconKey = "security",
                        iconTint = SettingsTone.AMBER,
                        visibleOn = visibleOn,
                        onClick = {
                            mgr.disconnectSession()
                            onMessage("Spotify Connect session cleared")
                        },
                    ),
                ),
            ),
        ),
    )
}
