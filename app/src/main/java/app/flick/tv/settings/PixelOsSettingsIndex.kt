// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import java.util.Locale

data class PixelOsGroupSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconKey: String,
    val tone: SettingsTone,
    val keywords: List<String>,
)

data class PixelOsSettingSpec(
    val id: String,
    val groupId: String,
    val title: String,
    val summary: String,
    val iconKey: String,
    val tone: SettingsTone,
    val intentAction: String,
    val keywords: List<String>,
)

/**
 * Pure JVM searchable catalog of global Pixel 18 Expressive OS settings across 8 categories.
 * Uses public Android intent action strings only (zero proprietary assets or code).
 */
object PixelOsSettingsIndex {
    private const val ACT_SETTINGS = "android.settings.SETTINGS"
    private const val ACT_WIFI = "android.settings.WIFI_SETTINGS"
    private const val ACT_WIRELESS = "android.settings.WIRELESS_SETTINGS"
    private const val ACT_BT = "android.settings.BLUETOOTH_SETTINGS"
    private const val ACT_NOTIFS = "android.settings.ALL_APPS_NOTIFICATION_SETTINGS"
    private const val ACT_SOUND = "android.settings.SOUND_SETTINGS"
    private const val ACT_CAPTIONS = "android.settings.CAPTIONING_SETTINGS"
    private const val ACT_DISPLAY = "android.settings.DISPLAY_SETTINGS"
    private const val ACT_LOCATION = "android.settings.LOCATION_SOURCE_SETTINGS"
    private const val ACT_PRIVACY = "android.settings.PRIVACY_SETTINGS"
    private const val ACT_SECURITY = "android.settings.SECURITY_SETTINGS"
    private const val ACT_AUTOFILL = "android.settings.REQUEST_SET_AUTOFILL_SERVICE"
    private const val ACT_A11Y = "android.settings.ACCESSIBILITY_SETTINGS"
    private const val ACT_DEV = "android.settings.APPLICATION_DEVELOPMENT_SETTINGS"

    private fun s(
        id: String, grp: String, title: String, summary: String,
        icon: String, tone: SettingsTone, action: String, vararg kw: String,
    ) = PixelOsSettingSpec(id, grp, title, summary, icon, tone, action, kw.toList())

    val groups: List<PixelOsGroupSpec> = listOf(
        PixelOsGroupSpec("px_net", "Network & internet", "Wi-Fi, mobile, hotspot, VPN & Private DNS", "wifi", SettingsTone.INFO, listOf("network", "internet", "wlan", "wifi", "hotspot", "vpn", "dns", "sim", "netzwerk")),
        PixelOsGroupSpec("px_conn", "Connected devices", "Bluetooth, Cast, NFC, Quick Share & USB", "bluetooth", SettingsTone.PRIMARY, listOf("bluetooth", "devices", "cast", "nfc", "usb", "printing", "geräte", "drucker")),
        PixelOsGroupSpec("px_apps", "Apps & notifications", "All apps, permissions, DND & special access", "apps", SettingsTone.AMBER, listOf("apps", "notifications", "permissions", "dnd", "benachrichtigungen", "berechtigungen")),
        PixelOsGroupSpec("px_sound", "Sound & vibration", "Volume, ringtones, haptics & Live Caption", "music", SettingsTone.PURPLE, listOf("sound", "volume", "vibration", "ton", "lautstärke", "klingelton", "haptik")),
        PixelOsGroupSpec("px_display", "Display & touch", "Dark theme, brightness, font, AOD & refresh rate", "display", SettingsTone.TEAL, listOf("display", "dark mode", "brightness", "font", "bildschirm", "helligkeit", "schrift")),
        PixelOsGroupSpec("px_sec", "Security, Privacy & Location", "Location, biometrics, passkeys & safety", "security", SettingsTone.SUCCESS, listOf("security", "privacy", "location", "fingerprint", "sicherheit", "datenschutz", "standort")),
        PixelOsGroupSpec("px_acc", "Accounts, Backup & Wellbeing", "Accounts, backup, wellbeing & accessibility", "shield", SettingsTone.INFO, listOf("accounts", "backup", "wellbeing", "accessibility", "konten", "sicherung", "bedienungshilfen")),
        PixelOsGroupSpec("px_sys", "System, Developer & ADB", "Languages, updates, storage, battery & ADB", "code", SettingsTone.DEFAULT, listOf("system", "language", "storage", "battery", "adb", "developer", "speicher", "akku", "entwickler")),
    )

    val entries: List<PixelOsSettingSpec> = listOf(
        // 1. Network & internet (10)
        s("px_wifi", "px_net", "Wi-Fi", "Connect to wireless networks & saved profiles", "wifi", SettingsTone.INFO, ACT_WIFI, "wifi", "wlan", "wireless", "internet", "network", "netzwerk"),
        s("px_mobile", "px_net", "Mobile network", "5G/LTE data, roaming & carrier settings", "wifi", SettingsTone.INFO, "android.settings.DATA_ROAMING_SETTINGS", "mobile", "cellular", "5g", "lte", "roaming", "mobilfunk", "daten"),
        s("px_sims", "px_net", "SIMs & eSIM", "Manage active SIM cards & mobile carriers", "devices", SettingsTone.INFO, "android.settings.NETWORK_OPERATOR_SETTINGS", "sim", "esim", "carrier", "provider", "netzanbieter"),
        s("px_hotspot", "px_net", "Hotspot & tethering", "Share internet via Wi-Fi, USB or Bluetooth", "wifi", SettingsTone.TEAL, "android.settings.TETHER_SETTINGS", "hotspot", "tethering", "ap", "share internet", "wlan hotspot"),
        s("px_vpn", "px_net", "VPN", "Always-on VPN profiles & Tailscale tunnel", "shield", SettingsTone.PRIMARY, "android.settings.VPN_SETTINGS", "vpn", "wireguard", "tailscale", "tunnel", "proxy"),
        s("px_data_saver", "px_net", "Data Saver", "Restrict background mobile data usage", "wifi", SettingsTone.AMBER, "android.settings.DATA_SAVER_SETTINGS", "data saver", "datensparmodus", "background data", "limit"),
        s("px_airplane", "px_net", "Airplane mode", "Disable wireless radios quickly", "wifi", SettingsTone.DEFAULT, "android.settings.AIRPLANE_MODE_SETTINGS", "airplane", "flight mode", "flugmodus", "radios"),
        s("px_private_dns", "px_net", "Private DNS", "DNS-over-TLS ad-blocking & provider mode", "security", SettingsTone.TEAL, ACT_WIRELESS, "private dns", "dns", "dot", "adblock", "privates dns"),
        s("px_net_prefs", "px_net", "Network preferences", "Auto-connect, IP config & advanced wireless", "tune", SettingsTone.INFO, "android.settings.WIFI_IP_SETTINGS", "network preferences", "ip", "dhcp", "netzwerkeinstellungen"),
        s("px_wireless_all", "px_net", "All network settings", "Full Android network & internet panel", "wifi", SettingsTone.INFO, ACT_WIRELESS, "wireless", "connectivity", "internet", "wlan"),

        // 2. Connected devices (9)
        s("px_bt", "px_conn", "Bluetooth", "Manage paired headphones, speakers & remotes", "bluetooth", SettingsTone.PRIMARY, ACT_BT, "bluetooth", "audio", "headphones", "kopfhörer", "bt"),
        s("px_pair_new", "px_conn", "Pair new device", "Scan and pair nearby Bluetooth accessories", "bluetooth", SettingsTone.PRIMARY, ACT_BT, "pair", "new device", "koppeln", "accessory", "controller"),
        s("px_cast", "px_conn", "Cast", "Mirror screen or stream media to receivers", "devices", SettingsTone.TEAL, "android.settings.CAST_SETTINGS", "cast", "chromecast", "miracast", "screen mirror", "übertragen"),
        s("px_nfc", "px_conn", "NFC", "Contactless payments, tags & tap handoff", "devices", SettingsTone.INFO, "android.settings.NFC_SETTINGS", "nfc", "contactless", "tap", "kontaktlos", "wallet"),
        s("px_android_auto", "px_conn", "Android Auto", "In-car dashboard & projection settings", "devices", SettingsTone.TEAL, ACT_WIRELESS, "android auto", "car", "auto", "dashboard"),
        s("px_quick_share", "px_conn", "Quick Share", "Nearby file sharing with phones & laptops", "sync", SettingsTone.PRIMARY, "android.settings.NFCSHARING_SETTINGS", "quick share", "nearby share", "send file", "teilen"),
        s("px_usb", "px_conn", "USB preferences", "File transfer, MIDI, tethering & charging", "storage", SettingsTone.DEFAULT, ACT_DEV, "usb", "mtp", "file transfer", "dateiübertragung"),
        s("px_print", "px_conn", "Printing", "System print services & network printers", "docs", SettingsTone.DEFAULT, "android.settings.PRINT_SETTINGS", "printing", "printer", "drucker", "drucken", "pdf"),
        s("px_conn_prefs", "px_conn", "Connection preferences", "All connected device protocols & options", "devices", SettingsTone.INFO, ACT_WIRELESS, "connection", "verbindung", "accessories", "zubehör"),

        // 3. Apps & notifications (15)
        s("px_all_apps", "px_apps", "All apps", "Inspect, force stop, clear cache or uninstall", "apps", SettingsTone.AMBER, "android.settings.MANAGE_APPLICATIONS_SETTINGS", "apps", "installed", "uninstall", "storage", "anwendungen"),
        s("px_default_apps", "px_apps", "Default apps", "Home launcher, browser, phone & SMS defaults", "home", SettingsTone.PRIMARY, "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", "default apps", "launcher", "home", "browser", "standard-apps"),
        s("px_app_perms", "px_apps", "App permissions", "Camera, microphone, location & storage access", "shield", SettingsTone.AMBER, "android.settings.APPLICATION_SETTINGS", "permissions", "berechtigungen", "access", "zugriff"),
        s("px_notif_all", "px_apps", "App notifications", "Per-app alerts, channels & quiet mode", "notifications", SettingsTone.PRIMARY, ACT_NOTIFS, "notifications", "alerts", "benachrichtigungen", "channels"),
        s("px_notif_hist", "px_apps", "Notification history", "Review dismissed & snoozed notifications", "notifications", SettingsTone.INFO, "android.settings.NOTIFICATION_HISTORY", "notification history", "verlauf", "snoozed", "dismissed"),
        s("px_bubbles", "px_apps", "Bubbles", "Floating conversation bubbles over apps", "notifications", SettingsTone.TEAL, "android.settings.APP_NOTIFICATION_BUBBLE_SETTINGS", "bubbles", "chat heads", "blasen", "floating"),
        s("px_dnd", "px_apps", "Do Not Disturb & Modes", "Focus schedules, bedside & driving modes", "notifications", SettingsTone.PURPLE, "android.settings.ZEN_MODE_SETTINGS", "dnd", "do not disturb", "modes", "nicht stören", "fokus"),
        s("px_zen_prio", "px_apps", "Priority interruptions", "Allow calls, alarms & starred contacts in DND", "notifications", SettingsTone.PURPLE, "android.settings.ZEN_MODE_PRIORITY_SETTINGS", "priority", "exceptions", "ausnahmen", "alarms"),
        s("px_emerg_alerts", "px_apps", "Wireless emergency alerts", "Extreme weather, AMBER & public safety alerts", "shield", SettingsTone.AMBER, ACT_NOTIFS, "emergency alerts", "cell broadcast", "warnungen", "katastrophenschutz"),
        s("px_special_access", "px_apps", "Special app access", "System-level permissions & exemptions", "security", SettingsTone.AMBER, "android.settings.action.MANAGE_WRITE_SETTINGS", "special access", "modify system", "sonderzugriff"),
        s("px_usage_access", "px_apps", "Usage access", "Apps allowed to view app usage statistics", "apps", SettingsTone.INFO, "android.settings.USAGE_ACCESS_SETTINGS", "usage access", "nutzungszugriff", "stats", "screen time"),
        s("px_notif_access", "px_apps", "Notification access", "Read, reply & manage active notifications", "notifications", SettingsTone.TEAL, "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", "notification access", "listener", "benachrichtigungszugriff"),
        s("px_unknown_apps", "px_apps", "Install unknown apps", "Allow APK sideloading per app source", "apps", SettingsTone.AMBER, "android.settings.MANAGE_UNKNOWN_APP_SOURCES", "unknown apps", "sideload", "apk", "unbekannte quellen"),
        s("px_overlay_perm", "px_apps", "Draw over other apps", "Floating windows, overlays & mini players", "display", SettingsTone.INFO, "android.settings.action.MANAGE_OVERLAY_PERMISSION", "overlay", "draw over", "einblenden", "floating"),
        s("px_battery_opt", "px_apps", "Battery optimization", "Unrestricted background activity for key apps", "bolt", SettingsTone.SUCCESS, "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS", "battery optimization", "doze", "akkuoptimierung", "unrestricted"),
        s("px_all_files", "px_apps", "All files access", "Manage full shared storage permission", "storage", SettingsTone.AMBER, "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION", "all files", "storage access", "dateizugriff"),

        // 4. Sound & vibration (10)
        s("px_volume", "px_sound", "Sound & volume", "Master volume sliders & audio output routing", "music", SettingsTone.PURPLE, ACT_SOUND, "sound", "volume", "ton", "lautstärke", "audio"),
        s("px_ringtone", "px_sound", "Ringtone", "Incoming call ringtone & default melody", "music", SettingsTone.PURPLE, ACT_SOUND, "ringtone", "klingelton", "call", "anruf", "ton"),
        s("px_media_vol", "px_sound", "Media volume", "Music, video & game playback loudness", "music", SettingsTone.PRIMARY, ACT_SOUND, "media", "music volume", "medienlautstärke", "musik"),
        s("px_alarm_vol", "px_sound", "Alarm volume", "Clock alarms & timer alert loudness", "notifications", SettingsTone.AMBER, ACT_SOUND, "alarm", "wecker", "timer", "lautstärke"),
        s("px_notif_sound", "px_sound", "Notification sound", "Default chime for alerts and messages", "notifications", SettingsTone.INFO, ACT_SOUND, "notification sound", "alert tone", "benachrichtigungston"),
        s("px_vibration", "px_sound", "Vibration & haptics", "Touch feedback, ring vibration & intensity", "tune", SettingsTone.PURPLE, ACT_SOUND, "vibration", "haptics", "haptik", "touch feedback"),
        s("px_live_caption", "px_sound", "Live Caption", "Real-time on-device speech captions", "text", SettingsTone.TEAL, ACT_CAPTIONS, "live caption", "subtitles", "untertitel", "automatische untertitel"),
        s("px_media_ctrl", "px_sound", "Media controls", "Quick player persistence & recommendations", "music", SettingsTone.INFO, ACT_SOUND, "media controls", "player", "mediensteuerung"),
        s("px_call_screen", "px_sound", "Call screening", "Filter spam calls & caller ID options", "shield", SettingsTone.SUCCESS, ACT_SOUND, "call screening", "spam", "anrufprüfung", "anruf"),
        s("px_audio_prefs", "px_sound", "Now Playing & audio", "Spatial audio, Do Not Disturb & mono options", "music", SettingsTone.TEAL, ACT_SOUND, "now playing", "spatial", "audio", "ton"),

        // 5. Display & touch (14)
        s("px_dark_theme", "px_display", "Dark theme", "System-wide dark mode & sunset schedule", "display", SettingsTone.TEAL, ACT_DISPLAY, "dark mode", "dark theme", "dunkelmodus", "night"),
        s("px_brightness", "px_display", "Brightness level", "Adjust screen backlight manually", "display", SettingsTone.AMBER, ACT_DISPLAY, "brightness", "helligkeit", "screen", "bildschirm"),
        s("px_adaptive_bright", "px_display", "Adaptive brightness", "Auto-adjust screen brightness to ambient light", "display", SettingsTone.TEAL, ACT_DISPLAY, "adaptive brightness", "auto brightness", "automatische helligkeit"),
        s("px_night_light", "px_display", "Night Light", "Reduce blue light with warm evening tint", "palette", SettingsTone.AMBER, "android.settings.NIGHT_DISPLAY_SETTINGS", "night light", "blue light", "nachtlicht", "blaulicht"),
        s("px_timeout", "px_display", "Screen timeout", "Idle delay before turning off display", "display", SettingsTone.INFO, ACT_DISPLAY, "screen timeout", "sleep", "bildschirm-timeout", "standby"),
        s("px_auto_rotate", "px_display", "Auto-rotate screen", "Rotate display with device orientation", "display", SettingsTone.TEAL, "android.settings.AUTO_ROTATE_SETTINGS", "auto rotate", "rotation", "drehen", "bildschirm drehen"),
        s("px_font_size", "px_display", "Font size", "Global system text scaling", "text", SettingsTone.PRIMARY, ACT_DISPLAY, "font size", "text size", "schriftgröße", "text"),
        s("px_display_size", "px_display", "Display size & text", "UI density, DPI scaling & bold text", "text", SettingsTone.PRIMARY, ACT_DISPLAY, "display size", "dpi", "zoom", "anzeigegröße"),
        s("px_refresh_rate", "px_display", "Smooth Display / Refresh rate", "60 Hz / 120 Hz adaptive refresh rate", "bolt", SettingsTone.TEAL, ACT_DISPLAY, "refresh rate", "120hz", "60hz", "bildwiederholrate", "smooth"),
        s("px_lockscreen", "px_display", "Lock screen", "Notifications, privacy & clock on lock screen", "security", SettingsTone.INFO, ACT_DISPLAY, "lock screen", "sperrbildschirm", "clock"),
        s("px_aod", "px_display", "Always-On Display", "Show time and icons while screen sleeps", "screensaver", SettingsTone.PURPLE, ACT_DISPLAY, "aod", "always on display", "ambient", "immer aktiv"),
        s("px_dream", "px_display", "Screensaver", "Docked or charging ambient display mode", "screensaver", SettingsTone.PURPLE, "android.settings.DREAM_SETTINGS", "screensaver", "dream", "bildschirmschoner", "ambient"),
        s("px_contrast", "px_display", "Color contrast", "Standard, medium or high UI contrast", "palette", SettingsTone.INFO, ACT_DISPLAY, "color contrast", "contrast", "kontrast", "colors"),
        s("px_touch", "px_display", "Touch sensitivity", "Screen protector mode & tap responsiveness", "tune", SettingsTone.TEAL, ACT_DISPLAY, "touch", "screen protector", "berührung", "empfindlichkeit"),

        // 6. Security, Privacy & Location (14)
        s("px_location", "px_sec", "Location", "GPS, Wi-Fi scanning & emergency location", "pin", SettingsTone.SUCCESS, ACT_LOCATION, "location", "gps", "standort", "position"),
        s("px_loc_perms", "px_sec", "App location permissions", "Allow while using, always or deny per app", "pin", SettingsTone.SUCCESS, ACT_LOCATION, "location permissions", "standortberechtigungen", "gps"),
        s("px_privacy_dash", "px_sec", "Privacy dashboard", "Timeline of camera, mic & location access", "security", SettingsTone.SUCCESS, ACT_PRIVACY, "privacy dashboard", "datenschutz", "timeline"),
        s("px_mic_access", "px_sec", "Microphone access", "System microphone kill switch & permissions", "security", SettingsTone.AMBER, ACT_PRIVACY, "microphone", "mic", "mikrofon", "audio privacy"),
        s("px_cam_access", "px_sec", "Camera access", "System camera kill switch & permissions", "security", SettingsTone.AMBER, ACT_PRIVACY, "camera", "kamera", "privacy"),
        s("px_security_hub", "px_sec", "Security hub", "Play Protect, updates & device integrity", "shield", SettingsTone.SUCCESS, ACT_SECURITY, "security", "play protect", "sicherheit", "check"),
        s("px_screen_lock", "px_sec", "Screen lock", "PIN, pattern, password or swipe unlock", "security", SettingsTone.PRIMARY, ACT_SECURITY, "screen lock", "pin", "password", "passwort", "bildschirmsperre"),
        s("px_biometrics", "px_sec", "Biometrics & Fingerprint", "Enroll fingerprint & biometric unlock", "shield", SettingsTone.PRIMARY, "android.settings.FINGERPRINT_ENROLL", "fingerprint", "biometrics", "fingerabdruck", "unlock"),
        s("px_face_unlock", "px_sec", "Face unlock", "Enroll face recognition or class-3 unlock", "shield", SettingsTone.PRIMARY, "android.settings.BIOMETRIC_ENROLL", "face unlock", "biometric", "gesichtserkennung"),
        s("px_encryption", "px_sec", "Encryption & credentials", "Certificates, CA store & storage encryption", "security", SettingsTone.INFO, ACT_SECURITY, "encryption", "certificates", "verschlüsselung", "zertifikat"),
        s("px_passkeys", "px_sec", "Passwords & passkeys", "Saved credentials & FIDO2 passkey provider", "security", SettingsTone.TEAL, ACT_AUTOFILL, "passwords", "passkeys", "passwörter", "fido"),
        s("px_autofill", "px_sec", "Autofill service", "Bitwarden, KeePass or system autofill", "security", SettingsTone.TEAL, ACT_AUTOFILL, "autofill", "bitwarden", "keepass", "ausfüllen"),
        s("px_find_my", "px_sec", "Find My Device", "Locate, ring or wipe your device remotely", "pin", SettingsTone.INFO, ACT_SECURITY, "find my device", "locate", "mein gerät finden", "lost"),
        s("px_safety", "px_sec", "Safety & emergency", "Medical info, SOS & emergency contacts", "shield", SettingsTone.AMBER, ACT_SECURITY, "safety", "emergency", "sos", "notfall", "sicherheit"),

        // 7. Accounts, Backup & Wellbeing (11)
        s("px_accounts", "px_acc", "Accounts & sync", "Manage signed-in accounts & auto-sync", "sync", SettingsTone.INFO, "android.settings.SYNC_SETTINGS", "accounts", "sync", "konten", "synchronisierung"),
        s("px_add_account", "px_acc", "Add account", "Sign in to a new email, cloud or app account", "sync", SettingsTone.PRIMARY, "android.settings.ADD_ACCOUNT_SETTINGS", "add account", "konto hinzufügen", "sign in"),
        s("px_backup", "px_acc", "Backup", "Cloud backup for apps, SMS & device settings", "backup", SettingsTone.INFO, ACT_PRIVACY, "backup", "sicherung", "cloud", "restore"),
        s("px_google_srv", "px_acc", "Google services", "Preferences for platform services & ads", "settings", SettingsTone.DEFAULT, ACT_SETTINGS, "google", "services", "dienste", "ads"),
        s("px_wellbeing", "px_acc", "Digital Wellbeing", "Screen time dashboard & app timers", "tune", SettingsTone.TEAL, ACT_SETTINGS, "wellbeing", "screen time", "bildschirmzeit", "timers"),
        s("px_parental", "px_acc", "Parental controls", "Content restrictions & family supervision", "shield", SettingsTone.AMBER, ACT_SETTINGS, "parental", "family", "kindersicherung", "eltern"),
        s("px_a11y", "px_acc", "Accessibility", "All screen reader, display & motor aids", "shield", SettingsTone.TEAL, ACT_A11Y, "accessibility", "bedienungshilfen", "barrierefreiheit"),
        s("px_talkback", "px_acc", "TalkBack", "Spoken feedback screen reader", "shield", SettingsTone.TEAL, ACT_A11Y, "talkback", "screen reader", "sprachausgabe"),
        s("px_color_corr", "px_acc", "Color correction", "Color blindness filters & grayscale", "palette", SettingsTone.INFO, ACT_A11Y, "color correction", "colorblind", "farbkorrektur"),
        s("px_captions", "px_acc", "Captions & subtitles", "System caption size, style & language", "text", SettingsTone.INFO, ACT_CAPTIONS, "captions", "subtitles", "untertitel"),
        s("px_hearing", "px_acc", "Hearing devices", "Bluetooth hearing aids & audio balance", "bluetooth", SettingsTone.INFO, ACT_A11Y, "hearing", "hörgeräte", "mono audio", "balance"),

        // 8. System, Developer & ADB (19)
        s("px_lang", "px_sys", "Languages", "System language, region & per-app locales", "language", SettingsTone.PRIMARY, "android.settings.LOCALE_SETTINGS", "language", "locale", "sprache", "region", "deutsch"),
        s("px_keyboard", "px_sys", "On-screen keyboard", "Virtual keyboards, voice typing & autofill", "text", SettingsTone.INFO, "android.settings.INPUT_METHOD_SETTINGS", "keyboard", "tastatur", "ime", "gboard"),
        s("px_hw_kb", "px_sys", "Physical keyboard", "Bluetooth/USB keyboard layouts & shortcuts", "text", SettingsTone.DEFAULT, "android.settings.HARD_KEYBOARD_SETTINGS", "physical keyboard", "hardware keyboard", "tastatur"),
        s("px_dict", "px_sys", "Personal dictionary", "Custom words & text expansion shortcuts", "docs", SettingsTone.DEFAULT, "android.settings.USER_DICTIONARY_SETTINGS", "dictionary", "wörterbuch", "shortcuts"),
        s("px_date_time", "px_sys", "Date & time", "Automatic time zone, 24-hour clock & NTP", "tune", SettingsTone.INFO, "android.settings.DATE_SETTINGS", "date", "time", "timezone", "datum", "uhrzeit"),
        s("px_gestures", "px_sys", "Gestures", "Quick tap, camera launch & power menu", "tune", SettingsTone.PURPLE, ACT_SETTINGS, "gestures", "gesten", "quick tap", "swipe"),
        s("px_nav_mode", "px_sys", "Navigation mode", "Gesture navigation or 3-button bar", "tune", SettingsTone.PRIMARY, ACT_SETTINGS, "navigation", "buttons", "gestensteuerung", "bar"),
        s("px_sys_update", "px_sys", "System update (OTA)", "Check Android OS firmware updates", "update", SettingsTone.INFO, "android.settings.SYSTEM_UPDATE_SETTINGS", "system update", "ota", "firmware", "android update"),
        s("px_play_update", "px_sys", "Google Play system update", "Project Mainline security & module updates", "shield", SettingsTone.SUCCESS, "android.settings.MODULE_UPDATE_SETTINGS", "play system", "mainline", "security update", "modul"),
        s("px_storage", "px_sys", "Storage", "Internal storage breakdown & cache cleanup", "storage", SettingsTone.AMBER, "android.settings.INTERNAL_STORAGE_SETTINGS", "storage", "space", "speicher", "cache", "free"),
        s("px_battery", "px_sys", "Battery", "Battery level, app drain & usage graph", "bolt", SettingsTone.SUCCESS, "android.intent.action.POWER_USAGE_SUMMARY", "battery", "akku", "power", "energie", "usage"),
        s("px_bat_saver", "px_sys", "Battery saver", "Extreme & standard power saving schedules", "bolt", SettingsTone.AMBER, "android.settings.BATTERY_SAVER_SETTINGS", "battery saver", "energiesparmodus", "low power"),
        s("px_dev_opts", "px_sys", "Developer options", "Debugging, logger buffers & system flags", "code", SettingsTone.DEFAULT, ACT_DEV, "developer", "entwickler", "flags", "debug"),
        s("px_wireless_adb", "px_sys", "Wireless debugging (ADB)", "Wi-Fi ADB pairing code & loopback port", "code", SettingsTone.TEAL, ACT_DEV, "wireless debugging", "wireless adb", "adb", "wlan debugging"),
        s("px_usb_adb", "px_sys", "USB debugging (ADB)", "Enable ADB bridge over USB connection", "code", SettingsTone.TEAL, ACT_DEV, "usb debugging", "adb", "usb", "bridge"),
        s("px_stay_awake", "px_sys", "Stay awake", "Keep screen on while plugged into power", "bolt", SettingsTone.INFO, ACT_DEV, "stay awake", "wach bleiben", "charging"),
        s("px_show_taps", "px_sys", "Show taps", "Visual feedback dot for screen touches", "tune", SettingsTone.INFO, ACT_DEV, "show taps", "show touches", "tippen anzeigen"),
        s("px_anim_scale", "px_sys", "Window animation scale", "Tune window, transition & animator speed", "tune", SettingsTone.PURPLE, ACT_DEV, "animation", "transition", "speed", "animator"),
        s("px_about", "px_sys", "About phone / device", "Model, Android version, build & kernel info", "info", SettingsTone.INFO, "android.settings.DEVICE_INFO_SETTINGS", "about", "über", "version", "build", "model", "imei"),
        s("px_regulatory", "px_sys", "Regulatory labels", "Compliance marks, FCC/CE & SAR info", "docs", SettingsTone.DEFAULT, "android.settings.SHOW_REGULATORY_INFO", "regulatory", "ce", "fcc", "rechtliche hinweise"),
    )

    fun entriesForGroup(groupId: String): List<PixelOsSettingSpec> =
        entries.filter { it.groupId == groupId }

    fun search(query: String): List<PixelOsSettingSpec> {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return entries
        return entries.filter { spec ->
            spec.title.lowercase(Locale.ROOT).contains(needle) ||
                spec.summary.lowercase(Locale.ROOT).contains(needle) ||
                spec.groupId.lowercase(Locale.ROOT).contains(needle) ||
                spec.keywords.any { it.lowercase(Locale.ROOT).contains(needle) }
        }
    }
}

/** Safely dispatches an OS settings action with fallback to `android.settings.SETTINGS`. */
internal fun openPixelOsAction(context: Context, action: String, openIntent: (Intent) -> Unit) {
    val target = Intent(action)
    val canResolve = runCatching { target.resolveActivity(context.packageManager) != null }.getOrDefault(false)
    openIntent(if (canResolve) target else Intent("android.settings.SETTINGS"))
}

/**
 * Builds the 8 authentic Pixel 18 Expressive OS category SubPages with live subtitles
 * and safe direct toggles where permitted.
 */
internal fun buildPixelOsCategoryEntries(
    context: Context,
    liveStatus: PixelOsLiveStatus,
    openIntent: (Intent) -> Unit,
    onOpenPrivateDns: () -> Unit,
    onOpenNotificationBlocker: () -> Unit,
    onOpenIssueReporter: () -> Unit,
    onMessage: (String) -> Unit,
): List<SettingsEntry> = PixelOsSettingsIndex.groups.map { grp ->
    val liveSub = when (grp.id) {
        "px_net" -> "${liveStatus.networkSummary} · DNS: ${liveStatus.privateDnsSummary}"
        "px_conn" -> "Bluetooth: ${liveStatus.bluetoothSummary} · Cast, NFC & USB"
        "px_display" -> "AOD: ${if (liveStatus.aodEnabled) "On" else "Off"} · Auto-rotate: ${if (liveStatus.autoRotateEnabled) "On" else "Off"}"
        "px_sec" -> "Location: ${liveStatus.locationSummary} · Biometrics & privacy"
        "px_sys" -> "${liveStatus.storageSummary} · ${liveStatus.batterySummary} · ${liveStatus.developerSummary}"
        else -> grp.subtitle
    }
    val groupEntries = buildList<SettingsEntry> {
        // Direct safe toggles inside Display & System categories
        when (grp.id) {
            "px_display" -> {
                add(SettingsEntry.Toggle(
                    id = "px_toggle_auto_rotate", title = "Auto-rotate screen (Quick Toggle)",
                    summary = if (liveStatus.canWriteSettings) "Toggle rotation immediately" else "Opens Display settings if unprivileged",
                    iconKey = "display", iconTint = SettingsTone.TEAL, checked = liveStatus.autoRotateEnabled,
                    keywords = listOf("auto rotate", "rotation", "drehen"),
                    onCheckedChange = {
                        val direct = PixelOsLiveStatusProvider.toggleAutoRotate(context, openIntent)
                        onMessage(if (direct) "Auto-rotate updated" else "Grant 'Modify system settings' or toggle in Display")
                    },
                ))
                add(SettingsEntry.Toggle(
                    id = "px_toggle_aod", title = "Always-On Display (Quick Toggle)",
                    summary = if (liveStatus.canWriteSecureSettings) "Toggle ambient AOD immediately" else "Requires WRITE_SECURE_SETTINGS; falls back to Display",
                    iconKey = "screensaver", iconTint = SettingsTone.PURPLE, checked = liveStatus.aodEnabled,
                    keywords = listOf("aod", "always on", "ambient"),
                    onCheckedChange = {
                        val direct = PixelOsLiveStatusProvider.toggleAod(context, openIntent)
                        onMessage(if (direct) "Always-On Display updated" else "Opened Display settings (grant WRITE_SECURE_SETTINGS for 1-tap)")
                    },
                ))
            }
            "px_sys" -> {
                add(SettingsEntry.Toggle(
                    id = "px_toggle_show_taps", title = "Show taps (Quick Toggle)",
                    summary = if (liveStatus.canWriteSettings) "Toggle touch pointer dots immediately" else "Opens Developer options if unprivileged",
                    iconKey = "tune", iconTint = SettingsTone.INFO, checked = liveStatus.showTouchesEnabled,
                    keywords = listOf("show taps", "touches", "tippen"),
                    onCheckedChange = {
                        val direct = PixelOsLiveStatusProvider.toggleShowTouches(context, openIntent)
                        onMessage(if (direct) "Show taps updated" else "Opened Developer options")
                    },
                ))
                add(SettingsEntry.Toggle(
                    id = "px_toggle_stay_awake", title = "Stay awake while charging (Quick Toggle)",
                    summary = if (liveStatus.canWriteSecureSettings) "Toggle screen-on while plugged in" else "Requires WRITE_SECURE_SETTINGS; falls back to Developer options",
                    iconKey = "bolt", iconTint = SettingsTone.AMBER, checked = liveStatus.stayAwakeEnabled,
                    keywords = listOf("stay awake", "charging", "wach bleiben"),
                    onCheckedChange = {
                        val direct = PixelOsLiveStatusProvider.toggleStayAwake(context, openIntent)
                        onMessage(if (direct) "Stay awake updated" else "Opened Developer options")
                    },
                ))
                add(SettingsEntry.Action(
                    id = "px_action_issue_reporter", title = "Diagnostics & Issue Reporter",
                    summary = "Opt-in crash, ANR & UI bug reporter (redacted preview)",
                    iconKey = "code", iconTint = SettingsTone.AMBER,
                    keywords = listOf("diagnostics", "crash", "bug", "issue", "logs"),
                    onClick = onOpenIssueReporter,
                ))
            }
            "px_apps" -> add(SettingsEntry.Action(
                id = "px_action_notif_blocker", title = "Launcher Notification Blocker",
                summary = "Hide ongoing or locked notifications",
                iconKey = "security", iconTint = SettingsTone.PRIMARY,
                keywords = listOf("notification blocker", "hide", "ongoing", "mute"),
                onClick = onOpenNotificationBlocker,
            ))
            "px_net" -> add(SettingsEntry.Action(
                id = "px_action_private_dns_hub", title = "Launcher Private DNS & Quick Toggles",
                summary = "Current: ${liveStatus.privateDnsSummary}",
                iconKey = "security", iconTint = SettingsTone.TEAL,
                keywords = listOf("private dns", "dot", "adblock", "quick tile"),
                onClick = onOpenPrivateDns,
            ))
        }
        PixelOsSettingsIndex.entriesForGroup(grp.id).forEach { spec ->
            val summary = when (spec.id) {
                "px_wifi" -> "${liveStatus.networkSummary} · ${spec.summary}"
                "px_bt" -> "${liveStatus.bluetoothSummary} · ${spec.summary}"
                "px_location" -> "${liveStatus.locationSummary} · ${spec.summary}"
                "px_private_dns" -> "${liveStatus.privateDnsSummary} · ${spec.summary}"
                "px_storage" -> "${liveStatus.storageSummary} · ${spec.summary}"
                "px_battery" -> "${liveStatus.batterySummary} · ${spec.summary}"
                "px_dev_opts" -> "${liveStatus.developerSummary} · ${spec.summary}"
                else -> spec.summary
            }
            add(SettingsEntry.Action(
                id = spec.id, title = spec.title, summary = summary,
                iconKey = spec.iconKey, iconTint = spec.tone, keywords = spec.keywords,
                onClick = {
                    if (spec.id == "px_private_dns") onOpenPrivateDns()
                    else openPixelOsAction(context, spec.intentAction, openIntent)
                },
            ))
        }
    }
    SettingsEntry.SubPage(
        id = "sub_${grp.id}",
        title = grp.title,
        summary = liveSub,
        iconKey = grp.iconKey,
        iconTint = grp.tone,
        keywords = grp.keywords + PixelOsSettingsIndex.entriesForGroup(grp.id).flatMap { it.keywords }.distinct(),
        groups = listOf(SettingsCardGroup(id = "grp_${grp.id}", title = grp.title, entries = groupEntries)),
    )
}

/**
 * Builds the Pixel 18 Expressive OS & Integrations sections ready to embed in unified Settings.
 */
internal fun buildPixelOsSections(
    context: Context,
    liveStatus: PixelOsLiveStatus,
    openIntent: (Intent) -> Unit,
    onOpenPrivateDns: () -> Unit,
    onOpenNotificationBlocker: () -> Unit,
    onOpenPwaManager: () -> Unit,
    onOpenTailscale: () -> Unit,
    onOpenDbf: () -> Unit,
    onOpenIssueReporter: () -> Unit,
    onMessage: (String) -> Unit,
): List<SettingsSection> = listOf(
    SettingsSection(
        id = "section_pixel_os",
        title = "Pixel OS Settings",
        subtitle = "${liveStatus.networkSummary} · ${liveStatus.storageSummary} · ${liveStatus.batterySummary}",
        iconKey = "android_settings",
        iconTint = SettingsTone.INFO,
        order = 1,
        keywords = PixelOsSettingsIndex.entries.flatMap { it.keywords }.distinct(),
        groups = listOf(
            SettingsCardGroup(
                id = "pixel_os_categories",
                title = "System & OS Categories",
                entries = buildPixelOsCategoryEntries(
                    context = context, liveStatus = liveStatus, openIntent = openIntent,
                    onOpenPrivateDns = onOpenPrivateDns, onOpenNotificationBlocker = onOpenNotificationBlocker,
                    onOpenIssueReporter = onOpenIssueReporter, onMessage = onMessage,
                ),
            ),
            SettingsCardGroup(
                id = "pixel_os_integrations",
                title = "Integrations & Services",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "px_open_tailscale", title = "Tailscale VPN",
                        summary = "Mesh VPN status, exit node & quick controls",
                        iconKey = "shield", iconTint = SettingsTone.PRIMARY,
                        keywords = listOf("tailscale", "vpn", "mesh", "wireguard"),
                        onClick = onOpenTailscale,
                    ),
                    SettingsEntry.Action(
                        id = "px_open_dbf", title = "DBF Departures",
                        summary = "Live train & transit departure board",
                        iconKey = "devices", iconTint = SettingsTone.TEAL,
                        keywords = listOf("dbf", "bahn", "train", "departures", "transit"),
                        onClick = onOpenDbf,
                    ),
                    buildPwaManagerEntry(onOpenPwaManager),
                ),
            ),
        ),
    ),
)
