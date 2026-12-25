// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/** Media servers status & centralized Cast paired-devices manager. */
internal fun buildServersAndCastSection(
    configStore: EcosystemConfigStore,
    castBoundPort: Int,
    pairedPeers: List<CastPairedPeer>,
    onUnpairCastPeer: (String) -> Unit,
    onOpenCinema: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onEditVirtualAndroid: () -> Unit = {},
    onOpenVirtualAndroid: () -> Unit = {},
): SettingsSection {
    val cfg = configStore.current
    val castStatus = if (castBoundPort > 0) "Listening on TCP :$castBoundPort" else "Stopped"

    val peerEntries = if (pairedPeers.isEmpty()) {
        listOf(
            SettingsEntry.StatusPill(
                id = "cast_no_peers",
                title = "No Paired Cast Devices",
                summary = "Pair from Cinema or Music using 6-digit ECDH verification",
                statusLabel = "Empty",
                tone = SettingsTone.INFO,
            ),
        )
    } else {
        pairedPeers.map { peer ->
            SettingsEntry.Action(
                id = "cast_unpair_${peer.peerId}",
                title = peer.peerName.ifBlank { peer.peerId },
                summary = "Tap to unpair device (${peer.peerId.take(10)})",
                iconKey = "devices",
                iconTint = SettingsTone.TEAL,
                onClick = { onUnpairCastPeer(peer.peerId) },
            )
        }
    }

    return SettingsSection(
        id = "section_servers_cast",
        title = "Servers & Cast Devices",
        subtitle = "Jellyfin, Emby, Seerr & encrypted _faserf-cast._tcp. pairing",
        iconKey = "devices",
        iconTint = SettingsTone.TEAL,
        order = 6,
        keywords = listOf("jellyfin", "emby", "seerr", "cast", "pair", "mdns", "nsd", "ecdh"),
        groups = listOf(
            SettingsCardGroup(
                id = "servers_vault",
                title = "Connected Servers",
                entries = listOf(
                    SettingsEntry.StatusPill(
                        id = "srv_jellyfin",
                        title = "Jellyfin / Emby Vault",
                        summary = cfg.jellyfinUrl.ifBlank { "Add multiple servers inside Cinema Server Vault" },
                        statusLabel = if (cfg.jellyfinUrl.isNotBlank()) "Configured" else "Unset",
                        tone = if (cfg.jellyfinUrl.isNotBlank()) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.StatusPill(
                        id = "srv_seerr",
                        title = "Seerr Requests",
                        summary = cfg.seerrUrl.ifBlank { cfg.mediaHubUrl.ifBlank { "Optional discovery & 4K requests" } },
                        statusLabel = if (cfg.seerrConnected) "Ready" else "Unset",
                        tone = if (cfg.seerrConnected) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.Action("srv_manage_vault", "Manage Cinema Server Vault", "LAN discovery, Quick Connect, failover URLs & PIN profiles", onClick = onOpenCinema),
                    SettingsEntry.Action("srv_pair_qr", "Pair Media Hub / Hermes via QR", "Quick SSO credential sync", onClick = onOpenQrLogin),
                ),
            ),
            SettingsCardGroup(
                id = "cast_receiver_group",
                title = "Cast Receiver & Paired Devices",
                entries = buildList {
                    add(
                        SettingsEntry.StatusPill(
                            id = "cast_receiver_status",
                            title = "Centralized Cast Receiver",
                            summary = "_faserf-cast._tcp. · AES-256-GCM encrypted control",
                            statusLabel = castStatus,
                            tone = if (castBoundPort > 0) SettingsTone.SUCCESS else SettingsTone.AMBER,
                        ),
                    )
                    addAll(peerEntries)
                },
            ),
            SettingsCardGroup(
                id = "integrations_services_group",
                title = "Connected Integration Status",
                entries = listOf(
                    SettingsEntry.StatusPill(
                        id = "int_dbf",
                        title = "DBF Departures Status",
                        summary = cfg.dbfFavoriteStations.ifBlank { "Standalone or self-hosted DBF station board" },
                        statusLabel = if (cfg.dbfFavoriteStations.isNotBlank()) "Ready" else "Unset",
                        tone = if (cfg.dbfFavoriteStations.isNotBlank()) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.StatusPill(
                        id = "int_paperless",
                        title = "Paperless-ngx",
                        summary = cfg.paperlessUrl.ifBlank { "Share-sheet PDF upload & document scanner" },
                        statusLabel = if (cfg.paperlessUrl.isNotBlank()) "Direct" else "Unset",
                        tone = if (cfg.paperlessUrl.isNotBlank()) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.StatusPill(
                        id = "int_shielddns",
                        title = "ShieldDNS",
                        summary = cfg.shieldDnsUrl.ifBlank { if (cfg.haConfigured) "Via HA bridge (/shielddns)" else "Not configured" },
                        statusLabel = if (cfg.shieldDnsUrl.isNotBlank()) "Direct" else if (cfg.haConfigured) "HA" else "Unset",
                        tone = if (cfg.shieldDnsUrl.isNotBlank() || cfg.haConfigured) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.StatusPill(
                        id = "int_aegisbot",
                        title = "AegisBot",
                        summary = cfg.aegisBotUrl.ifBlank { if (cfg.haConfigured) "Via HA bridge (/aegisbot)" else "Not configured" },
                        statusLabel = if (cfg.aegisBotUrl.isNotBlank()) "Direct" else if (cfg.haConfigured) "HA" else "Unset",
                        tone = if (cfg.aegisBotUrl.isNotBlank() || cfg.haConfigured) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.StatusPill(
                        id = "int_ha_panels",
                        title = "Finance Hub & OpenWrt",
                        summary = if (cfg.haConfigured) "Connected via Home Assistant Custom Panels" else "Connect Home Assistant to enable",
                        statusLabel = if (cfg.haConfigured) "HA" else "Unset",
                        tone = if (cfg.haConfigured) SettingsTone.SUCCESS else SettingsTone.INFO,
                    ),
                    SettingsEntry.StatusPill(
                        id = "int_pixel_ai",
                        title = "Pixel AI & Gemini",
                        summary = if (cfg.pixelAiPreferLocal) "Local-first (AICore/Nano)" else "Cloud-assisted",
                        statusLabel = if (cfg.omniRouteFallbackEnabled) "Fallback ON" else "Local Only",
                        tone = SettingsTone.INFO,
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "virtual_android_group",
                title = "Virtual Android (Opt-In)",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "va_enabled",
                        title = "Enable Virtual Android",
                        summary = "Show Cloud Phone app, QSB search & Integrations Hub card",
                        iconKey = "devices",
                        iconTint = SettingsTone.PRIMARY,
                        checked = cfg.virtualAndroidEnabled,
                        keywords = listOf("virtual", "android", "cloud", "phone", "pwa"),
                        onCheckedChange = { on -> configStore.update { it.copy(virtualAndroidEnabled = on) } },
                    ),
                    SettingsEntry.Action(
                        id = "va_setup",
                        title = "Server URL, Token & Allowlist",
                        summary = if (cfg.virtualAndroidUrl.isNotBlank()) {
                            "${cfg.virtualAndroidUrl} · Token ${if (cfg.virtualAndroidApiToken.isNotBlank()) "set" else "missing"}"
                        } else {
                            "Configure endpoint, Bearer token & app allowlist"
                        },
                        iconKey = "settings",
                        iconTint = SettingsTone.TEAL,
                        onClick = onEditVirtualAndroid,
                    ),
                    SettingsEntry.Toggle(
                        id = "va_notif_bridge",
                        title = "Mirror Allowlisted Notifications",
                        summary = cfg.virtualAndroidNotificationAllowlist.ifBlank { "No apps allowed yet (mirrors nothing)" },
                        iconKey = "notifications",
                        iconTint = SettingsTone.INFO,
                        checked = cfg.virtualAndroidNotificationsEnabled,
                        onCheckedChange = { on -> configStore.update { it.copy(virtualAndroidNotificationsEnabled = on) } },
                    ),
                    SettingsEntry.SliderStep(
                        id = "va_poll_interval",
                        title = "Notification Poll Interval",
                        summary = "Background check interval for allowlisted apps",
                        value = cfg.virtualAndroidPollIntervalSeconds.toFloat(),
                        valueRange = 15f..300f,
                        steps = 18,
                        valueFormatter = { "${it.toInt()} s" },
                        onValueChange = { v -> configStore.update { it.copy(virtualAndroidPollIntervalSeconds = v.toInt().coerceIn(15, 600)) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "va_mail_hub_badge",
                        title = "Mail Hub Keepalive Badge",
                        summary = "Show ha-mail-hub unread & keepalive status inside Virtual Android",
                        iconKey = "notifications",
                        iconTint = SettingsTone.AMBER,
                        checked = cfg.virtualAndroidMailHubBadgeEnabled,
                        onCheckedChange = { on -> configStore.update { it.copy(virtualAndroidMailHubBadgeEnabled = on) } },
                    ),
                    SettingsEntry.Action(
                        id = "va_open_now",
                        title = "Open Virtual Android",
                        summary = "Launch hybrid native controls + embedded PWA",
                        iconKey = "bolt",
                        iconTint = SettingsTone.SUCCESS,
                        onClick = onOpenVirtualAndroid,
                    ),
                ),
            ),
        ),
    )
}
