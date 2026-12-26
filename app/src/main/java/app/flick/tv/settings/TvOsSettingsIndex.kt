// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.launch
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsOsAction
import de.faserf.settingsui.SettingsTone

data class TvOsSettingSpec(
    val id: String,
    val title: String,
    val summary: String,
    val iconKey: String,
    val tone: SettingsTone,
    val actions: List<String> = emptyList(),
    val componentPkg: String? = null,
    val componentCls: String? = null,
    val launchPackage: String? = null,
    val keywords: List<String> = emptyList(),
)

/**
 * Pure JVM + Android-safe catalog of Android TV OS Settings (`com.android.tv.settings`),
 * TCL Android TV Settings (`com.tcl.settings` + Dashboard/GameBar/Guard/Updater),
 * and TCL Live TV Settings (`com.tcl.tv`). Every jump resolves safely with graceful fallback.
 */
object TvOsSettingsIndex {
    val androidTvEntries: List<TvOsSettingSpec> = listOf(
        TvOsSettingSpec("tv_os_main", "Android TV Settings", "Open main TV system settings", "android_settings", SettingsTone.INFO, listOf(Settings.ACTION_SETTINGS), keywords = listOf("settings", "android tv", "einstellungen")),
        TvOsSettingSpec("tv_os_network", "Network & Internet", "Wi-Fi, Ethernet & proxy settings", "wifi", SettingsTone.INFO, listOf(Settings.ACTION_WIFI_SETTINGS, "android.settings.NETWORK_SETTINGS_TV_OEM_LINK", Settings.ACTION_SETTINGS), keywords = listOf("wifi", "wlan", "ethernet", "network", "netzwerk")),
        TvOsSettingSpec("tv_os_display", "Display & Picture", "Resolution, HDR & screen calibration", "display", SettingsTone.TEAL, listOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("display", "picture", "hdr", "bild", "auflösung")),
        TvOsSettingSpec("tv_os_sound", "Sound & Audio", "Audio output, Dolby & system sounds", "music", SettingsTone.PURPLE, listOf(Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("sound", "audio", "dolby", "ton", "lautstärke")),
        TvOsSettingSpec("tv_os_captions", "Captions & Subtitles", "System caption styling & language", "text", SettingsTone.TEAL, listOf(Settings.ACTION_CAPTIONING_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("captions", "subtitles", "untertitel")),
        TvOsSettingSpec("tv_os_cec", "HDMI-CEC & Inputs", "Device control, ARC/eARC & power sync", "devices", SettingsTone.PRIMARY, listOf("com.android.tv.settings.CEC", Settings.ACTION_SETTINGS), keywords = listOf("hdmi", "cec", "arc", "earc", "input")),
        TvOsSettingSpec("tv_os_remotes", "Remotes & Accessories", "Bluetooth remotes, speakers & controllers", "bluetooth", SettingsTone.PRIMARY, listOf("com.android.tv.settings.ACCESSORIES_CONNECTED_DEVICES", "com.android.tv.settings.DEVICES", Settings.ACTION_BLUETOOTH_SETTINGS), keywords = listOf("remote", "bluetooth", "accessory", "fernbedienung")),
        TvOsSettingSpec("tv_os_apps", "Apps", "Installed apps, permissions & cache", "apps", SettingsTone.AMBER, listOf(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, Settings.ACTION_APPLICATION_SETTINGS), keywords = listOf("apps", "installed", "uninstall", "cache")),
        TvOsSettingSpec("tv_os_default_apps", "Default Apps", "Default launcher & assistant apps", "home", SettingsTone.PRIMARY, listOf(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_HOME_SETTINGS), keywords = listOf("default", "launcher", "home", "standard")),
        TvOsSettingSpec("tv_os_unknown_apps", "Install Unknown Apps", "Allow APK installs from Updater & file managers", "apps", SettingsTone.AMBER, listOf("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), keywords = listOf("unknown", "sideload", "apk", "unbekannt")),
        TvOsSettingSpec("tv_os_usage", "Usage Access", "Special app usage permissions", "shield", SettingsTone.INFO, listOf(Settings.ACTION_USAGE_ACCESS_SETTINGS, Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), keywords = listOf("usage", "nutzungszugriff", "stats")),
        TvOsSettingSpec("tv_os_overlay", "Display Over Other Apps", "Special overlay permission for floating HUDs", "display", SettingsTone.INFO, listOf("android.settings.action.MANAGE_OVERLAY_PERMISSION", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), keywords = listOf("overlay", "einblenden")),
        TvOsSettingSpec("tv_os_battery", "Energy Optimization", "Exempt launcher from background killing", "bolt", SettingsTone.SUCCESS, listOf(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("energy", "battery", "power", "energie", "akku")),
        TvOsSettingSpec("tv_os_storage", "Storage", "Internal & USB storage management", "storage", SettingsTone.DEFAULT, listOf("com.android.tv.settings.STORAGE", Settings.ACTION_INTERNAL_STORAGE_SETTINGS), keywords = listOf("storage", "speicher", "usb")),
        TvOsSettingSpec("tv_os_accounts", "Accounts & Sign-In", "Google & app account synchronization", "shield", SettingsTone.INFO, listOf(Settings.ACTION_SYNC_SETTINGS, Settings.ACTION_ADD_ACCOUNT), keywords = listOf("account", "google", "sync", "konto")),
        TvOsSettingSpec("tv_os_a11y", "Accessibility", "TalkBack, switch access & launcher service", "shield", SettingsTone.TEAL, listOf("android.settings.ACCESSIBILITY_TV_OEM_LINK", Settings.ACTION_ACCESSIBILITY_SETTINGS), keywords = listOf("accessibility", "bedienungshilfen", "talkback")),
        TvOsSettingSpec("tv_os_date", "Date & Time", "Timezone, NTP & 24-hour clock format", "tune", SettingsTone.DEFAULT, listOf(Settings.ACTION_DATE_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("date", "time", "datum", "zeit")),
        TvOsSettingSpec("tv_os_lang", "Language", "System display language", "text", SettingsTone.INFO, listOf(Settings.ACTION_LOCALE_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("language", "locale", "sprache")),
        TvOsSettingSpec("tv_os_keyboard", "Keyboard & Input", "On-screen keyboards & autofill", "tune", SettingsTone.DEFAULT, listOf(Settings.ACTION_INPUT_METHOD_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("keyboard", "tastatur", "input")),
        TvOsSettingSpec("tv_os_sleep", "Sleep Timer", "TV auto power-off timer", "screensaver", SettingsTone.PURPLE, listOf("com.android.tv.settings.SLEEP_TIMER", Settings.ACTION_DREAM_SETTINGS), keywords = listOf("sleep", "timer", "standby")),
        TvOsSettingSpec("tv_os_about", "Device Info & About", "Android TV version, patch level & serial", "about", SettingsTone.INFO, listOf(Settings.ACTION_DEVICE_INFO_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("about", "info", "version", "über")),
        TvOsSettingSpec("tv_os_dev", "Developer Options & ADB", "USB/Network debugging & animation scales", "code", SettingsTone.DEFAULT, listOf(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_SETTINGS), keywords = listOf("developer", "adb", "debugging", "entwickler")),
        TvOsSettingSpec("tv_os_reboot", "Restart TV", "Open system restart confirmation", "bolt", SettingsTone.AMBER, listOf("com.android.tv.settings.REBOOT_DEVICE", Settings.ACTION_DEVICE_INFO_SETTINGS), keywords = listOf("reboot", "restart", "neustart")),
    )

    val tclAndroidTvEntries: List<TvOsSettingSpec> = listOf(
        TvOsSettingSpec("tcl_quick", "TCL Quick Settings", "Open TCL system settings overlay", "tune", SettingsTone.PRIMARY, listOf("com.tcl.settings.action.QUICKSETTINGS"), componentPkg = "com.tcl.settings", componentCls = "com.tcl.settings.MainActivity", keywords = listOf("tcl", "quick", "settings", "einstellungen")),
        TvOsSettingSpec("tcl_picture", "TCL Picture Settings", "Brightness, contrast, motion & HDR modes", "display", SettingsTone.TEAL, listOf(Settings.ACTION_DISPLAY_SETTINGS), componentPkg = "com.tcl.settings", componentCls = "com.tcl.settings.PictureActivity", keywords = listOf("tcl", "picture", "bild", "hdr", "brightness")),
        TvOsSettingSpec("tcl_network", "TCL Network & Wi-Fi", "TCL wireless & Ethernet configuration", "wifi", SettingsTone.INFO, listOf("com.tcl.settings.action.NETWORKSETTINGS", "com.tcl.settings.action.WIFISETTING"), componentPkg = "com.tcl.settings", componentCls = "com.tcl.settings.MainActivity", keywords = listOf("tcl", "wifi", "network", "netzwerk")),
        TvOsSettingSpec("tcl_bt_pair", "TCL Bluetooth Pairing", "Pair TCL voice remote or BT audio", "bluetooth", SettingsTone.PRIMARY, listOf("com.tcl.settings.action.BT_PAIR"), componentPkg = "com.tcl.settings", componentCls = "com.tcl.settings.view.BluetoothPairActivity", keywords = listOf("tcl", "bluetooth", "remote", "pair", "fernbedienung")),
        TvOsSettingSpec("tcl_dashboard", "TCL Dashboard", "TCL Home & device shortcuts", "home", SettingsTone.INFO, listOf("com.tcl.dashboard.MAIN"), launchPackage = "com.tcl.dashboard", keywords = listOf("tcl", "dashboard")),
        TvOsSettingSpec("tcl_gamebar", "TCL Game Bar", "VRR, ALLM, crosshair & FPS overlay", "bolt", SettingsTone.PURPLE, listOf("com.tcl.gamebar.main"), launchPackage = "com.tcl.gamebar", keywords = listOf("tcl", "gamebar", "game", "vrr", "allm")),
        TvOsSettingSpec("tcl_guard", "TCL Safety Guard & Permissions", "TCL permission shield & cleanup", "security", SettingsTone.AMBER, listOf("com.tcl.guard.action.PermissionManager", "com.tcl.guard.action.SAFETY_GUARD_START"), launchPackage = "com.tcl.guard", keywords = listOf("tcl", "guard", "permission", "security", "berechtigung")),
        TvOsSettingSpec("tcl_update", "TCL System Update", "Check TCL TV firmware updates", "update", SettingsTone.SUCCESS, listOf("com.tcl.versionUpdateApp.action.MaualUpdate"), launchPackage = "com.tcl.versionUpdateApp", keywords = listOf("tcl", "update", "firmware")),
    )

    val tclTvEntries: List<TvOsSettingSpec> = listOf(
        TvOsSettingSpec("tcl_tv_live", "TCL Live TV & Sources", "Open TCL TV tuner & input view", "tv", SettingsTone.PRIMARY, listOf("tcl.sys.intent.action.TV"), componentPkg = "com.tcl.tv", componentCls = "com.tcl.tv.TVActivity", keywords = listOf("tcl", "tv", "live", "tuner", "sender")),
        TvOsSettingSpec("tcl_tv_autoscan", "TCL Channel Auto-Scan", "Search all DVB/cable/satellite channels", "sync", SettingsTone.TEAL, listOf("com.tcl.tv.action.TV_AUTO_SCAN"), componentPkg = "com.tcl.tv", componentCls = "com.tcl.tv.chscan.AutoScanActivity", keywords = listOf("tcl", "scan", "autoscan", "sendersuchlauf")),
        TvOsSettingSpec("tcl_tv_manualscan", "TCL Manual Channel Scan", "Tune a specific frequency or transponder", "tune", SettingsTone.INFO, listOf("com.tcl.tv.action.TV_MANUAL_SCAN"), componentPkg = "com.tcl.tv", componentCls = "com.tcl.tv.chscan.ManualScanActivity", keywords = listOf("tcl", "manual", "scan", "frequency")),
        TvOsSettingSpec("tcl_tv_updatescan", "TCL Update Channel Scan", "Refresh existing channel list", "sync", SettingsTone.INFO, listOf("com.tcl.tv.action.TV_UPDATE_SCAN"), componentPkg = "com.tcl.tv", componentCls = "com.tcl.tv.chscan.UpdateScanActivity", keywords = listOf("tcl", "update", "channels")),
        TvOsSettingSpec("tcl_tv_timeshift", "TCL TimeShift", "Configure Live TV pause & USB buffer", "music", SettingsTone.PURPLE, listOf("com.tcl.tv.action.TIMESHIFT"), componentPkg = "com.tcl.tv", componentCls = "com.tcl.tv.timeshift.TimeShiftMainActivity", keywords = listOf("tcl", "timeshift", "pause", "recording")),
        TvOsSettingSpec("tcl_tv_schedule", "TCL EPG Schedule", "Open TV recording & reminder schedule", "notifications", SettingsTone.AMBER, listOf("com.tcl.tv.action.SCHEDULE"), keywords = listOf("tcl", "epg", "schedule", "guide", "timer")),
    )

    fun isPackageInstalled(context: Context, packageName: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    }.getOrDefault(false)

    fun resolveIntent(context: Context, spec: TvOsSettingSpec): Intent? {
        val pm = context.packageManager
        for (action in spec.actions) {
            val intent = Intent(action)
            if (runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)) return intent
        }
        if (!spec.componentPkg.isNullOrBlank() && !spec.componentCls.isNullOrBlank()) {
            val compIntent = Intent().setComponent(ComponentName(spec.componentPkg, spec.componentCls))
            if (runCatching { compIntent.resolveActivity(pm) != null }.getOrDefault(false)) return compIntent
        }
        if (!spec.launchPackage.isNullOrBlank()) {
            val launch = runCatching { pm.getLaunchIntentForPackage(spec.launchPackage) }.getOrNull()
            if (launch != null) return launch
        }
        return null
    }

    fun openSpec(
        context: Context,
        spec: TvOsSettingSpec,
        openIntent: (Intent) -> Unit,
        onMessage: (String) -> Unit,
    ) {
        val resolved = resolveIntent(context, spec)
        if (resolved != null) {
            runCatching { openIntent(resolved.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure {
                    runCatching { openIntent(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { onMessage("Unable to open ${spec.title}") }
                }
        } else {
            runCatching { openIntent(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { onMessage("Not available on this TV: ${spec.title}") }
        }
    }

    fun buildTvQuickChips(
        context: Context,
        openIntent: (Intent) -> Unit,
        onOpenScreensaverSettings: () -> Unit,
        onMessage: (String) -> Unit,
    ): List<SettingsEntry.OsSystemEntry> = buildList {
        add(
            SettingsEntry.OsSystemEntry(
                id = "os_wifi", title = "Wi-Fi", iconKey = "wifi", iconTint = SettingsTone.INFO,
                osAction = SettingsOsAction.WIFI, keywords = listOf("network", "internet", "lan"),
                onOpen = { openIntent(Intent(Settings.ACTION_WIFI_SETTINGS)) },
            ),
        )
        add(
            SettingsEntry.OsSystemEntry(
                id = "os_display", title = "Display & Sound", iconKey = "display", iconTint = SettingsTone.TEAL,
                osAction = SettingsOsAction.DISPLAY_AND_SOUND, keywords = listOf("hdr", "resolution", "audio", "hdmi"),
                onOpen = {
                    val pic = tclAndroidTvEntries.firstOrNull { it.id == "tcl_picture" }
                    if (pic != null && isPackageInstalled(context, "com.tcl.settings")) {
                        openSpec(context, pic, openIntent, onMessage)
                    } else {
                        openIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS))
                    }
                },
            ),
        )
        add(
            SettingsEntry.OsSystemEntry(
                id = "os_bluetooth", title = "Remotes & Accessories", iconKey = "bluetooth", iconTint = SettingsTone.PRIMARY,
                osAction = SettingsOsAction.BLUETOOTH_AND_REMOTES, keywords = listOf("bluetooth", "pairing", "controller"),
                onOpen = {
                    val spec = androidTvEntries.first { it.id == "tv_os_remotes" }
                    openSpec(context, spec, openIntent, onMessage)
                },
            ),
        )
        add(
            SettingsEntry.OsSystemEntry(
                id = "os_dream", title = "Screensaver", iconKey = "screensaver", iconTint = SettingsTone.PURPLE,
                osAction = SettingsOsAction.SCREENSAVER, keywords = listOf("dream", "ambient"),
                onOpen = onOpenScreensaverSettings,
            ),
        )
        add(
            SettingsEntry.OsSystemEntry(
                id = "os_cinema_pause", title = "2h Kino-Pause", iconKey = "display", iconTint = SettingsTone.AMBER,
                osAction = SettingsOsAction.CUSTOM, keywords = listOf("cinema", "kino", "hdr", "eye", "bluelight"),
                onOpen = {
                    val paused = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.eyeCare?.toggleCinemaPause2h() == true
                    onMessage(if (paused) "2h Kino-Pause aktiv" else "Kino-Pause beendet")
                },
            ),
        )
        if (isPackageInstalled(context, "com.tcl.settings")) {
            val tclQuick = tclAndroidTvEntries.first { it.id == "tcl_quick" }
            add(
                SettingsEntry.OsSystemEntry(
                    id = "os_tcl_quick", title = "TCL TV Settings", iconKey = "tune", iconTint = SettingsTone.AMBER,
                    osAction = SettingsOsAction.DISPLAY_AND_SOUND, keywords = listOf("tcl", "picture", "tv", "settings"),
                    onOpen = { openSpec(context, tclQuick, openIntent, onMessage) },
                ),
            )
            add(
                SettingsEntry.OsSystemEntry(
                    id = "os_tcl_audio_only", title = "Audio Only", iconKey = "screensaver", iconTint = SettingsTone.PURPLE,
                    osAction = SettingsOsAction.CUSTOM, keywords = listOf("tcl", "audio only", "screen off", "bildschirm aus", "strom sparen"),
                    onOpen = {
                        val helper = de.faserf.hamqtt.companion.TclTvLocalController(
                            context = context.applicationContext,
                            adb = de.faserf.hamqtt.LoopbackAdbClient(java.io.File(context.applicationContext.filesDir, "adb_keys")),
                            adbHost = { "127.0.0.1" },
                            adbPort = { 5555 },
                        )
                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                            val res = helper.setAudioOnly(null)
                            onMessage(if (res.optBoolean("audio_only")) "Audio Only aktiv (Bildschirm aus)" else "Bildschirm wieder an")
                        }
                    },
                ),
            )
            add(
                SettingsEntry.OsSystemEntry(
                    id = "os_tcl_audio_output", title = "Audio Output", iconKey = "music", iconTint = SettingsTone.TEAL,
                    osAction = SettingsOsAction.CUSTOM, keywords = listOf("tcl", "audio output", "arc", "earc", "speaker", "bluetooth", "spdif", "ausgang"),
                    onOpen = {
                        val helper = de.faserf.hamqtt.companion.TclTvLocalController(
                            context = context.applicationContext,
                            adb = de.faserf.hamqtt.LoopbackAdbClient(java.io.File(context.applicationContext.filesDir, "adb_keys")),
                            adbHost = { "127.0.0.1" },
                            adbPort = { 5555 },
                        )
                        val opts = de.faserf.hamqtt.companion.TclTvProtocol.audioOutputOptions
                        val cur = helper.getAudioOutputRaw()
                        val idx = opts.indexOfFirst { it.vendorValue == cur }
                        val next = opts[(idx + 1).mod(opts.size)]
                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                            val res = helper.setAudioOutput(next.id)
                            onMessage(if (res.optBoolean("ok")) "Audio Output: ${next.label}" else "Audio Output fehlgeschlagen")
                        }
                    },
                ),
            )
            add(
                SettingsEntry.OsSystemEntry(
                    id = "os_tcl_optimize", title = "TCL Optimizer", iconKey = "bolt", iconTint = SettingsTone.SUCCESS,
                    osAction = SettingsOsAction.CUSTOM, keywords = listOf("tcl", "optimize", "audit", "privacy", "dns", "animation", "location"),
                    onOpen = {
                        val opt = de.faserf.hamqtt.companion.TclTvOptimizer(
                            context = context.applicationContext,
                            adb = de.faserf.hamqtt.LoopbackAdbClient(java.io.File(context.applicationContext.filesDir, "adb_keys")),
                            adbHost = { "127.0.0.1" },
                            adbPort = { 5555 },
                        )
                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                            val res = opt.applyOptimization("all")
                            val optimal = res.optInt("optimal_count", 0)
                            val total = res.optInt("total", 0)
                            onMessage("TCL Optimizer fertig: $optimal/$total optimal")
                        }
                    },
                ),
            )
        }
    }

    fun buildTvOsSettingGroups(
        context: Context,
        openIntent: (Intent) -> Unit,
        onOpenPrivateDns: () -> Unit,
        onOpenNotificationBlocker: () -> Unit,
        onOpenPwaManager: () -> Unit,
        onOpenTailscale: () -> Unit,
        onOpenDbf: () -> Unit,
        onMessage: (String) -> Unit,
    ): List<SettingsCardGroup> = buildList {
        val toAction: (TvOsSettingSpec) -> SettingsEntry.Action = { spec ->
            SettingsEntry.Action(
                id = spec.id,
                title = spec.title,
                summary = spec.summary,
                iconKey = spec.iconKey,
                iconTint = spec.tone,
                keywords = spec.keywords,
                onClick = { openSpec(context, spec, openIntent, onMessage) },
            )
        }

        val resolvedTclAndroid = tclAndroidTvEntries.filter { resolveIntent(context, it) != null }
        if (resolvedTclAndroid.isNotEmpty()) {
            add(
                SettingsCardGroup(
                    id = "grp_tcl_android_tv_settings",
                    title = "TCL Android TV Settings",
                    entries = resolvedTclAndroid.map(toAction),
                ),
            )
        }

        val resolvedTclTv = tclTvEntries.filter { resolveIntent(context, it) != null }
        if (resolvedTclTv.isNotEmpty()) {
            add(
                SettingsCardGroup(
                    id = "grp_tcl_tv_settings",
                    title = "TCL TV Settings",
                    entries = resolvedTclTv.map(toAction),
                ),
            )
        }

        add(
            SettingsCardGroup(
                id = "grp_android_tv_os",
                title = "Android TV System Settings",
                entries = androidTvEntries.filter { resolveIntent(context, it) != null }.map(toAction),
            ),
        )

        add(
            SettingsCardGroup(
                id = "grp_tv_system_services",
                title = "Launcher System Services",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "tv_open_private_dns", title = "Private DNS & Quick Toggles",
                        summary = "DNS-over-TLS ad-blocking & network guards",
                        iconKey = "security", iconTint = SettingsTone.TEAL,
                        keywords = listOf("private dns", "dot", "adblock"),
                        onClick = onOpenPrivateDns,
                    ),
                    SettingsEntry.Action(
                        id = "tv_open_notif_blocker", title = "Notification Blocker",
                        summary = "Mute ongoing or noisy TV notifications",
                        iconKey = "notifications", iconTint = SettingsTone.PRIMARY,
                        keywords = listOf("notification", "blocker", "mute"),
                        onClick = onOpenNotificationBlocker,
                    ),
                    SettingsEntry.Action(
                        id = "tv_open_tailscale", title = "Tailscale Mesh VPN",
                        summary = "Mesh VPN status, exit node & quick controls",
                        iconKey = "shield", iconTint = SettingsTone.PRIMARY,
                        keywords = listOf("tailscale", "vpn", "mesh"),
                        onClick = onOpenTailscale,
                    ),
                    SettingsEntry.Action(
                        id = "tv_open_dbf", title = "DBF Live Departures",
                        summary = "Live train & transit departure board",
                        iconKey = "devices", iconTint = SettingsTone.TEAL,
                        keywords = listOf("dbf", "bahn", "train"),
                        onClick = onOpenDbf,
                    ),
                    buildPwaManagerEntry(onOpenPwaManager, setOf(de.faserf.settingsui.SettingsFormFactor.TV)),
                ),
            ),
        )
    }
}
