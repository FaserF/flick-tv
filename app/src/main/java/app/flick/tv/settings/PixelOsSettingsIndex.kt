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
    val fallbackActions: List<String> = emptyList(),
    val launchPackage: String? = null,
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
        fallbacks: List<String> = emptyList(),
        launchPackage: String? = null,
    ) = PixelOsSettingSpec(id, grp, title, summary, icon, tone, action, kw.toList(), fallbacks, launchPackage)

    val groups: List<PixelOsGroupSpec> = listOf(
        PixelOsGroupSpec("px_special", "Pixel Specials", "Quick Tap, Clear Calling, Private Space, App Lock & AI", "bolt", SettingsTone.PRIMARY, listOf("pixel", "quick tap", "clear calling", "private space", "app lock", "promoted", "live updates", "navigation", "one handed", "wellbeing")),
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
        // 0. Pixel Specials (verified on Pixel 10 Pro / Android 17)
        s("px_sp_quick_tap", "px_special", "Quick Tap", "Double-tap back of Pixel for actions", "bolt", SettingsTone.PRIMARY, "com.google.android.settings.gestures.QUICK_TAP_SETTINGS", "quick tap", "columbus", "double tap", "rückseite", fallbacks = listOf(ACT_SETTINGS)),
        s("px_sp_clear_call", "px_special", "Clear Calling", "Reduce background noise during phone calls", "music", SettingsTone.TEAL, "com.google.android.settings.notification.CLEAR_CALLING", "clear calling", "noise", "voice", "anruf", fallbacks = listOf(ACT_SOUND)),
        s("px_sp_private_space", "px_special", "Private Space", "Isolated biometric-locked app container", "security", SettingsTone.PURPLE, "com.android.settings.action.OPEN_PRIVATE_SPACE_SETTINGS", "private space", "privater bereich", "vault", fallbacks = listOf(ACT_SECURITY)),
        s("px_sp_app_lock", "px_special", "App Lock", "Biometric protection for individual apps", "security", SettingsTone.AMBER, "android.settings.APP_LOCK_SETTINGS", "app lock", "sperre", "biometric", fallbacks = listOf(ACT_SECURITY)),
        s("px_sp_promoted", "px_special", "Promoted Live Updates", "Allow status-bar & lockscreen Live Updates", "notifications", SettingsTone.TEAL, "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS", "live updates", "promoted", "status bar", fallbacks = listOf(ACT_NOTIFS)),
        s("px_sp_notif_bundles", "px_special", "Notification Bundles & AI", "Smart notification grouping & summaries", "notifications", SettingsTone.INFO, "android.settings.NOTIFICATION_BUNDLES", "bundles", "summaries", "ai", "bündel", fallbacks = listOf("android.settings.NOTIFICATION_SUMMARIZATION", ACT_NOTIFS)),
        s("px_sp_nav_mode", "px_special", "Navigation mode", "Gesture navigation or 3-button bar", "tune", SettingsTone.PRIMARY, "com.android.settings.NAVIGATION_MODE_SETTINGS", "navigation", "gestures", "buttons", "gestensteuerung", fallbacks = listOf(ACT_SETTINGS)),
        s("px_sp_one_handed", "px_special", "One-handed mode", "Reach top of screen with a quick swipe", "tune", SettingsTone.INFO, "android.settings.action.ONE_HANDED_SETTINGS", "one handed", "einhandmodus", fallbacks = listOf(ACT_SETTINGS)),
        s("px_sp_pixel_update", "px_special", "Pixel Software Update", "Check Pixel OS & Feature Drop updates", "update", SettingsTone.SUCCESS, "com.google.android.settings.update.SOFTWARE_UPDATE", "pixel update", "feature drop", "ota", fallbacks = listOf("android.settings.SYSTEM_UPDATE_SETTINGS")),
        s("px_sp_wellbeing", "px_special", "Digital Wellbeing", "Screen time dashboard & focus timers", "tune", SettingsTone.TEAL, ACT_SETTINGS, "wellbeing", "screen time", "bildschirmzeit", launchPackage = "com.google.android.apps.wellbeing"),

        // 1. Network & internet (10)
        s("px_wifi", "px_net", "Wi-Fi", "Connect to wireless networks & saved profiles", "wifi", SettingsTone.INFO, ACT_WIFI, "wifi", "wlan", "wireless", "internet", "network", "netzwerk"),
        s("px_wifi_saved", "px_net", "Saved Wi-Fi networks", "Manage & forget previously joined networks", "wifi", SettingsTone.INFO, "android.settings.WIFI_SAVED_NETWORK_SETTINGS", "saved wifi", "gespeicherte netzwerke", fallbacks = listOf(ACT_WIFI)),
        s("px_mobile", "px_net", "Mobile network", "5G/LTE data, roaming & carrier settings", "wifi", SettingsTone.INFO, "android.settings.MOBILE_NETWORK_LIST", "mobile", "cellular", "5g", "lte", "roaming", "mobilfunk", "daten", fallbacks = listOf("android.settings.DATA_ROAMING_SETTINGS")),
        s("px_sims", "px_net", "SIMs & eSIM", "Manage active SIM cards & mobile carriers", "devices", SettingsTone.INFO, "android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS", "sim", "esim", "carrier", "provider", "netzanbieter", fallbacks = listOf("android.settings.NETWORK_OPERATOR_SETTINGS")),
        s("px_hotspot", "px_net", "Hotspot & tethering", "Share internet via Wi-Fi, USB or Bluetooth", "wifi", SettingsTone.TEAL, "com.android.settings.WIFI_TETHER_SETTINGS", "hotspot", "tethering", "ap", "share internet", "wlan hotspot", fallbacks = listOf("android.settings.TETHER_SETTINGS")),
        s("px_vpn", "px_net", "VPN", "Always-on VPN profiles & Tailscale tunnel", "shield", SettingsTone.PRIMARY, "android.settings.VPN_SETTINGS", "vpn", "wireguard", "tailscale", "tunnel", "proxy"),
        s("px_data_usage", "px_net", "Data usage", "Mobile & Wi-Fi data usage statistics", "wifi", SettingsTone.INFO, "android.settings.DATA_USAGE_SETTINGS", "data usage", "datenverbrauch", fallbacks = listOf(ACT_WIRELESS)),
        s("px_data_saver", "px_net", "Data Saver", "Restrict background mobile data usage", "wifi", SettingsTone.AMBER, "android.settings.DATA_SAVER_SETTINGS", "data saver", "datensparmodus", "background data", "limit"),
        s("px_private_dns", "px_net", "Private DNS", "DNS-over-TLS ad-blocking & provider mode", "security", SettingsTone.TEAL, ACT_WIRELESS, "private dns", "dns", "dot", "adblock", "privates dns"),
        s("px_wireless_all", "px_net", "All network settings", "Full Android network & internet panel", "wifi", SettingsTone.INFO, ACT_WIRELESS, "wireless", "connectivity", "internet", "wlan"),

        // 2. Connected devices (9)
        s("px_bt", "px_conn", "Bluetooth", "Manage paired headphones, speakers & remotes", "bluetooth", SettingsTone.PRIMARY, "android.settings.BLUETOOTH_DASHBOARD_SETTINGS", "bluetooth", "audio", "headphones", "kopfhörer", "bt", fallbacks = listOf(ACT_BT)),
        s("px_pair_new", "px_conn", "Pair new device", "Scan and pair nearby Bluetooth accessories", "bluetooth", SettingsTone.PRIMARY, "android.settings.BLUETOOTH_PAIRING_SETTINGS", "pair", "new device", "koppeln", "accessory", "controller", fallbacks = listOf("com.android.settings.action.LAUNCH_BLUETOOTH_PAIRING", ACT_BT)),
        s("px_cast", "px_conn", "Cast", "Mirror screen or stream media to receivers", "devices", SettingsTone.TEAL, "android.settings.CAST_SETTINGS", "cast", "chromecast", "miracast", "screen mirror", "übertragen"),
        s("px_nfc", "px_conn", "NFC", "Contactless payments, tags & tap handoff", "devices", SettingsTone.INFO, "android.settings.NFC_SETTINGS", "nfc", "contactless", "tap", "kontaktlos", "wallet"),
        s("px_conn_dashboard", "px_conn", "Connected devices hub", "All paired & nearby connected devices", "devices", SettingsTone.INFO, "android.settings.CONNECTED_DEVICES", "connected", "devices", "verbundene geräte", fallbacks = listOf(ACT_WIRELESS)),
        s("px_bt_audio_share", "px_conn", "Audio sharing (LE Audio)", "Share Bluetooth audio with nearby headsets", "bluetooth", SettingsTone.TEAL, "com.android.settings.BLUETOOTH_AUDIO_SHARING_SETTINGS", "audio sharing", "le audio", "auracast", fallbacks = listOf(ACT_BT)),
        s("px_usb", "px_conn", "USB preferences", "File transfer, MIDI, tethering & charging", "storage", SettingsTone.DEFAULT, ACT_DEV, "usb", "mtp", "file transfer", "dateiübertragung"),
        s("px_print", "px_conn", "Printing", "System print services & network printers", "docs", SettingsTone.DEFAULT, "android.settings.PRINT_SETTINGS", "printing", "printer", "drucker", "drucken", "pdf"),
        s("px_conn_prefs", "px_conn", "Connection preferences", "All connected device protocols & options", "devices", SettingsTone.INFO, "com.android.settings.ADVANCED_CONNECTED_DEVICE_SETTINGS", "connection", "verbindung", "accessories", "zubehör", fallbacks = listOf(ACT_WIRELESS)),

        // 3. Apps & notifications (14)
        s("px_all_apps", "px_apps", "All apps", "Inspect, force stop, clear cache or uninstall", "apps", SettingsTone.AMBER, "android.settings.MANAGE_APPLICATIONS_SETTINGS", "apps", "installed", "uninstall", "storage", "anwendungen"),
        s("px_default_apps", "px_apps", "Default apps", "Home launcher, browser, phone & SMS defaults", "home", SettingsTone.PRIMARY, "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", "default apps", "launcher", "home", "browser", "standard-apps"),
        s("px_app_perms", "px_apps", "App permissions", "Camera, microphone, location & storage access", "shield", SettingsTone.AMBER, "android.settings.APPLICATION_SETTINGS", "permissions", "berechtigungen", "access", "zugriff"),
        s("px_notif_all", "px_apps", "App notifications", "Per-app alerts, channels & quiet mode", "notifications", SettingsTone.PRIMARY, ACT_NOTIFS, "notifications", "alerts", "benachrichtigungen", "channels"),
        s("px_notif_hist", "px_apps", "Notification history", "Review dismissed & snoozed notifications", "notifications", SettingsTone.INFO, "android.settings.NOTIFICATION_HISTORY", "notification history", "verlauf", "snoozed", "dismissed"),
        s("px_bubbles", "px_apps", "Bubbles", "Floating conversation bubbles over apps", "notifications", SettingsTone.TEAL, "android.settings.APP_NOTIFICATION_BUBBLE_SETTINGS", "bubbles", "chat heads", "blasen", "floating"),
        s("px_dnd", "px_apps", "Do Not Disturb & Modes", "Focus schedules, bedside & driving modes", "notifications", SettingsTone.PURPLE, "android.settings.ZEN_MODE_SETTINGS", "dnd", "do not disturb", "modes", "nicht stören", "fokus"),
        s("px_zen_prio", "px_apps", "Priority interruptions", "Allow calls, alarms & starred contacts in DND", "notifications", SettingsTone.PURPLE, "android.settings.ZEN_MODE_PRIORITY_SETTINGS", "priority", "exceptions", "ausnahmen", "alarms"),
        s("px_special_access", "px_apps", "Special app access", "System-level permissions & exemptions", "security", SettingsTone.AMBER, "android.settings.SPECIAL_ACCESS_SETTINGS", "special access", "modify system", "sonderzugriff", fallbacks = listOf("android.settings.action.MANAGE_WRITE_SETTINGS")),
        s("px_usage_access", "px_apps", "Usage access", "Apps allowed to view app usage statistics", "apps", SettingsTone.INFO, "android.settings.USAGE_ACCESS_SETTINGS", "usage access", "nutzungszugriff", "stats", "screen time"),
        s("px_notif_access", "px_apps", "Notification access", "Read, reply & manage active notifications", "notifications", SettingsTone.TEAL, "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", "notification access", "listener", "benachrichtigungszugriff"),
        s("px_unknown_apps", "px_apps", "Install unknown apps", "Allow APK sideloading per app source", "apps", SettingsTone.AMBER, "android.settings.MANAGE_UNKNOWN_APP_SOURCES", "unknown apps", "sideload", "apk", "unbekannte quellen"),
        s("px_overlay_perm", "px_apps", "Draw over other apps", "Floating windows, overlays & mini players", "display", SettingsTone.INFO, "android.settings.action.MANAGE_OVERLAY_PERMISSION", "overlay", "draw over", "einblenden", "floating"),
        s("px_battery_opt", "px_apps", "Battery optimization", "Unrestricted background activity for key apps", "bolt", SettingsTone.SUCCESS, "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS", "battery optimization", "doze", "akkuoptimierung", "unrestricted"),
        s("px_all_files", "px_apps", "All files access", "Manage full shared storage permission", "storage", SettingsTone.AMBER, "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION", "all files", "storage access", "dateizugriff"),

        // 4. Sound & vibration (8)
        s("px_volume", "px_sound", "Sound & volume", "Master volume sliders & audio output routing", "music", SettingsTone.PURPLE, "com.android.settings.SOUND_SETTINGS", "sound", "volume", "ton", "lautstärke", "audio", fallbacks = listOf(ACT_SOUND)),
        s("px_ringtone", "px_sound", "Ringtone", "Incoming call ringtone & default melody", "music", SettingsTone.PURPLE, "com.google.android.settings.RINGTONE_SOUND", "ringtone", "klingelton", "call", "anruf", "ton", fallbacks = listOf(ACT_SOUND)),
        s("px_alarm_vol", "px_sound", "Alarm sound", "Clock alarms & timer alert tone", "notifications", SettingsTone.AMBER, "com.google.android.settings.ALARM_SOUND", "alarm", "wecker", "timer", "lautstärke", fallbacks = listOf(ACT_SOUND)),
        s("px_notif_sound", "px_sound", "Notification sound", "Default chime for alerts and messages", "notifications", SettingsTone.INFO, "com.google.android.settings.NOTIFICATION_SOUND", "notification sound", "alert tone", "benachrichtigungston", fallbacks = listOf(ACT_SOUND)),
        s("px_live_caption", "px_sound", "Live Caption", "Real-time on-device speech captions", "text", SettingsTone.TEAL, ACT_CAPTIONS, "live caption", "subtitles", "untertitel", "automatische untertitel"),
        s("px_media_ctrl", "px_sound", "Media controls", "Quick player persistence & recommendations", "music", SettingsTone.INFO, "android.settings.ACTION_MEDIA_CONTROLS_SETTINGS", "media controls", "player", "mediensteuerung", fallbacks = listOf(ACT_SOUND)),
        s("px_other_sound", "px_sound", "Vibration & other sounds", "Touch feedback, dial tones & haptics", "tune", SettingsTone.PURPLE, "android.settings.ACTION_OTHER_SOUND_SETTINGS", "vibration", "haptics", "haptik", "touch feedback", fallbacks = listOf(ACT_SOUND)),
        s("px_vol_panel", "px_sound", "Quick volume panel", "Open system volume slider sheet", "music", SettingsTone.PRIMARY, "android.settings.panel.action.VOLUME", "volume panel", "sliders", fallbacks = listOf(ACT_SOUND)),

        // 5. Display & touch (12)
        s("px_dark_theme", "px_display", "Dark theme", "System-wide dark mode & sunset schedule", "display", SettingsTone.TEAL, "android.settings.DARK_THEME_SETTINGS", "dark mode", "dark theme", "dunkelmodus", "night", fallbacks = listOf(ACT_DISPLAY)),
        s("px_adaptive_bright", "px_display", "Adaptive brightness", "Auto-adjust screen brightness to ambient light", "display", SettingsTone.TEAL, "android.settings.ADAPTIVE_BRIGHTNESS_SETTINGS", "adaptive brightness", "auto brightness", "automatische helligkeit", fallbacks = listOf(ACT_DISPLAY)),
        s("px_night_light", "px_display", "Night Light", "Reduce blue light with warm evening tint", "palette", SettingsTone.AMBER, "android.settings.NIGHT_DISPLAY_SETTINGS", "night light", "blue light", "nachtlicht", "blaulicht"),
        s("px_timeout", "px_display", "Screen timeout", "Idle delay before turning off display", "display", SettingsTone.INFO, "android.settings.SCREEN_TIMEOUT_SETTINGS", "screen timeout", "sleep", "bildschirm-timeout", "standby", fallbacks = listOf(ACT_DISPLAY)),
        s("px_auto_rotate", "px_display", "Auto-rotate screen", "Rotate display with device orientation", "display", SettingsTone.TEAL, "android.settings.AUTO_ROTATE_SETTINGS", "auto rotate", "rotation", "drehen", "bildschirm drehen"),
        s("px_font_size", "px_display", "Display size & text", "Font size, UI density & bold text", "text", SettingsTone.PRIMARY, "android.settings.TEXT_READING_SETTINGS", "font size", "text size", "schriftgröße", "display size", "dpi", fallbacks = listOf(ACT_DISPLAY)),
        s("px_color_mode", "px_display", "Colors", "Natural vs Adaptive color gamut", "palette", SettingsTone.INFO, "android.settings.COLOR_MODE_SETTINGS", "colors", "gamut", "farben", fallbacks = listOf(ACT_DISPLAY)),
        s("px_contrast", "px_display", "Color contrast", "Standard, medium or high UI contrast", "palette", SettingsTone.INFO, "android.settings.ACCESSIBILITY_COLOR_CONTRAST_SETTINGS", "color contrast", "contrast", "kontrast", "colors", fallbacks = listOf(ACT_DISPLAY)),
        s("px_lockscreen", "px_display", "Lock screen", "Notifications, privacy & clock on lock screen", "security", SettingsTone.INFO, "android.settings.LOCK_SCREEN_SETTINGS", "lock screen", "sperrbildschirm", "clock", fallbacks = listOf(ACT_DISPLAY)),
        s("px_dream", "px_display", "Screensaver", "Docked or charging ambient display mode", "screensaver", SettingsTone.PURPLE, "android.settings.DREAM_SETTINGS", "screensaver", "dream", "bildschirmschoner", "ambient", fallbacks = listOf("com.android.settings.action.SCREEN_SAVER")),
        s("px_touch", "px_display", "Touch sensitivity", "Screen protector mode & tap responsiveness", "tune", SettingsTone.TEAL, "com.google.android.settings.touch.TOUCH_SENSITIVITY_SETTINGS", "touch", "screen protector", "berührung", "empfindlichkeit", fallbacks = listOf(ACT_DISPLAY)),
        s("px_display_all", "px_display", "All display settings", "Refresh rate, AOD & full display screen", "display", SettingsTone.TEAL, "com.android.settings.DISPLAY_SETTINGS", "display", "bildschirm", "refresh rate", "120hz", fallbacks = listOf(ACT_DISPLAY)),

        // 6. Security, Privacy & Location (10)
        s("px_location", "px_sec", "Location", "GPS, Wi-Fi scanning & emergency location", "pin", SettingsTone.SUCCESS, ACT_LOCATION, "location", "gps", "standort", "position"),
        s("px_loc_scan", "px_sec", "Location services & scanning", "Wi-Fi & Bluetooth accuracy scanning", "pin", SettingsTone.SUCCESS, "android.settings.LOCATION_SCANNING_SETTINGS", "location scanning", "accuracy", fallbacks = listOf(ACT_LOCATION)),
        s("px_privacy_dash", "px_sec", "Privacy dashboard", "Timeline of camera, mic & location access", "security", SettingsTone.SUCCESS, ACT_PRIVACY, "privacy dashboard", "datenschutz", "timeline"),
        s("px_privacy_ctrl", "px_sec", "Privacy controls", "Camera, microphone & clipboard toggles", "security", SettingsTone.AMBER, "android.settings.PRIVACY_CONTROLS", "privacy controls", "camera", "microphone", fallbacks = listOf(ACT_PRIVACY)),
        s("px_security_hub", "px_sec", "Security & privacy", "Play Protect, updates & device integrity", "shield", SettingsTone.SUCCESS, ACT_SECURITY, "security", "play protect", "sicherheit", "check"),
        s("px_biometrics", "px_sec", "Device unlock & biometrics", "Fingerprint, Face Unlock & screen lock", "shield", SettingsTone.PRIMARY, "android.settings.COMBINED_BIOMETRICS_SETTINGS", "fingerprint", "biometrics", "fingerabdruck", "unlock", fallbacks = listOf("android.settings.FINGERPRINT_SETTINGS_V2", "android.settings.FINGERPRINT_ENROLL", ACT_SECURITY)),
        s("px_face_unlock", "px_sec", "Face unlock", "Manage Face Unlock settings", "shield", SettingsTone.PRIMARY, "android.settings.FACE_SETTINGS", "face unlock", "biometric", "gesichtserkennung", fallbacks = listOf("android.settings.BIOMETRIC_ENROLL", ACT_SECURITY)),
        s("px_passkeys", "px_sec", "Passwords & passkeys", "Saved credentials & FIDO2 passkey provider", "security", SettingsTone.TEAL, "android.settings.CREDENTIAL_PROVIDER", "passwords", "passkeys", "passwörter", "fido", fallbacks = listOf(ACT_AUTOFILL)),
        s("px_safety", "px_sec", "Safety & emergency", "Medical info, SOS & emergency contacts", "shield", SettingsTone.AMBER, "android.settings.EMERGENCY_SETTINGS", "safety", "emergency", "sos", "notfall", "sicherheit", fallbacks = listOf(ACT_SECURITY)),
        s("px_sec_adv", "px_sec", "More security & privacy", "Encryption, certificates & advanced guards", "security", SettingsTone.INFO, "com.android.settings.MORE_SECURITY_PRIVACY_SETTINGS", "encryption", "certificates", "verschlüsselung", fallbacks = listOf(ACT_SECURITY)),

        // 7. Accounts, Backup & Wellbeing (6)
        s("px_accounts", "px_acc", "Accounts & backup", "Signed-in accounts, sync & cloud backup", "sync", SettingsTone.INFO, "com.android.settings.action.ACCOUNTS_AND_BACKUP_SETTINGS", "accounts", "sync", "backup", "konten", "sicherung", fallbacks = listOf("android.settings.SYNC_SETTINGS")),
        s("px_add_account", "px_acc", "Add account", "Sign in to a new email, cloud or app account", "sync", SettingsTone.PRIMARY, "android.settings.ADD_ACCOUNT_SETTINGS", "add account", "konto hinzufügen", "sign in"),
        s("px_backup", "px_acc", "Cloud backup", "Backup apps, SMS & device settings", "backup", SettingsTone.INFO, "com.android.settings.BACKUP_SETTINGS", "backup", "sicherung", "cloud", "restore", fallbacks = listOf(ACT_PRIVACY)),
        s("px_a11y", "px_acc", "Accessibility", "All screen reader, display & motor aids", "shield", SettingsTone.TEAL, ACT_A11Y, "accessibility", "bedienungshilfen", "barrierefreiheit"),
        s("px_captions", "px_acc", "Captions & subtitles", "System caption size, style & language", "text", SettingsTone.INFO, ACT_CAPTIONS, "captions", "subtitles", "untertitel"),
        s("px_hearing", "px_acc", "Hearing devices", "Bluetooth hearing aids & audio balance", "bluetooth", SettingsTone.INFO, "android.settings.HEARING_DEVICES_SETTINGS", "hearing", "hörgeräte", "mono audio", "balance", fallbacks = listOf(ACT_A11Y)),

        // 8. System, Developer & ADB (12)
        s("px_lang", "px_sys", "Languages", "System language, region & per-app locales", "language", SettingsTone.PRIMARY, "android.settings.LANGUAGE_SETTINGS", "language", "locale", "sprache", "region", "deutsch", fallbacks = listOf("android.settings.LOCALE_SETTINGS")),
        s("px_regional", "px_sys", "Regional preferences", "Temperature unit, week start & numbering", "language", SettingsTone.INFO, "android.settings.REGIONAL_PREFERENCES_SETTINGS", "regional", "celsius", "week", fallbacks = listOf("android.settings.LOCALE_SETTINGS")),
        s("px_keyboard", "px_sys", "On-screen keyboard", "Virtual keyboards, voice typing & autofill", "text", SettingsTone.INFO, "android.settings.INPUT_METHOD_SETTINGS", "keyboard", "tastatur", "ime", "gboard"),
        s("px_hw_kb", "px_sys", "Physical keyboard", "Bluetooth/USB keyboard layouts & shortcuts", "text", SettingsTone.DEFAULT, "android.settings.HARD_KEYBOARD_SETTINGS", "physical keyboard", "hardware keyboard", "tastatur"),
        s("px_date_time", "px_sys", "Date & time", "Automatic time zone, 24-hour clock & NTP", "tune", SettingsTone.INFO, "android.settings.DATE_SETTINGS", "date", "time", "timezone", "datum", "uhrzeit"),
        s("px_sys_update", "px_sys", "System update (OTA)", "Check Android OS firmware updates", "update", SettingsTone.INFO, "com.google.android.settings.update.SOFTWARE_UPDATE", "system update", "ota", "firmware", "android update", fallbacks = listOf("android.settings.SYSTEM_UPDATE_SETTINGS")),
        s("px_play_update", "px_sys", "Google Play system update", "Project Mainline security & module updates", "shield", SettingsTone.SUCCESS, "android.settings.MODULE_UPDATE_SETTINGS", "play system", "mainline", "security update", "modul"),
        s("px_storage", "px_sys", "Storage", "Internal storage breakdown & cache cleanup", "storage", SettingsTone.AMBER, "android.settings.INTERNAL_STORAGE_SETTINGS", "storage", "space", "speicher", "cache", "free"),
        s("px_battery", "px_sys", "Battery", "Battery level, app drain & usage graph", "bolt", SettingsTone.SUCCESS, "com.android.settings.battery.action.POWER_USAGE_ADVANCED", "battery", "akku", "power", "energie", "usage", fallbacks = listOf("android.intent.action.POWER_USAGE_SUMMARY")),
        s("px_bat_saver", "px_sys", "Battery saver", "Extreme & standard power saving schedules", "bolt", SettingsTone.AMBER, "android.settings.BATTERY_SAVER_SETTINGS", "battery saver", "energiesparmodus", "low power"),
        s("px_reverse_charge", "px_sys", "Battery Share", "Reverse wireless charging for buds/watches", "bolt", SettingsTone.TEAL, "android.settings.REVERSE_CHARGING_SETTINGS", "battery share", "reverse charging", fallbacks = listOf("android.intent.action.POWER_USAGE_SUMMARY")),
        s("px_dev_opts", "px_sys", "Developer options & ADB", "Wireless/USB debugging, logs & animation scales", "code", SettingsTone.DEFAULT, ACT_DEV, "developer", "entwickler", "flags", "debug", "adb"),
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

/** Resolves a Pixel/Android Settings spec across primary action, fallbacks, package launch, and main Settings. */
internal fun resolvePixelOsIntent(context: Context, spec: PixelOsSettingSpec): Intent? {
    val pm = context.packageManager
    for (action in listOf(spec.intentAction) + spec.fallbackActions) {
        val candidate = Intent(action)
        if (runCatching { candidate.resolveActivity(pm) != null }.getOrDefault(false)) return candidate
    }
    if (!spec.launchPackage.isNullOrBlank()) {
        val launch = runCatching { pm.getLaunchIntentForPackage(spec.launchPackage) }.getOrNull()
        if (launch != null) return launch
    }
    return null
}

/** Safely dispatches an OS settings action with fallback chain to `android.settings.SETTINGS`. */
internal fun openPixelOsAction(
    context: Context,
    action: String,
    openIntent: (Intent) -> Unit,
    fallbackActions: List<String> = emptyList(),
    launchPackage: String? = null,
) {
    val pm = context.packageManager
    for (candidateAction in listOf(action) + fallbackActions) {
        val target = Intent(candidateAction)
        if (runCatching { target.resolveActivity(pm) != null }.getOrDefault(false)) {
            openIntent(target)
            return
        }
    }
    if (!launchPackage.isNullOrBlank()) {
        val launch = runCatching { pm.getLaunchIntentForPackage(launchPackage) }.getOrNull()
        if (launch != null) {
            openIntent(launch)
            return
        }
    }
    openIntent(Intent("android.settings.SETTINGS"))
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
                    else openPixelOsAction(
                        context = context,
                        action = spec.intentAction,
                        openIntent = openIntent,
                        fallbackActions = spec.fallbackActions,
                        launchPackage = spec.launchPackage,
                    )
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
                title = "System Services",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "px_open_tailscale", title = "Tailscale Mesh VPN",
                        summary = "Mesh VPN status, exit node & quick controls",
                        iconKey = "shield", iconTint = SettingsTone.PRIMARY,
                        visibleOn = setOf(de.faserf.settingsui.SettingsFormFactor.TV),
                        keywords = listOf("tailscale", "vpn", "mesh", "wireguard"),
                        onClick = onOpenTailscale,
                    ),
                    SettingsEntry.Action(
                        id = "px_open_dbf", title = "DBF Live Departures",
                        summary = "Live train & transit departure board",
                        iconKey = "devices", iconTint = SettingsTone.TEAL,
                        visibleOn = setOf(de.faserf.settingsui.SettingsFormFactor.TV),
                        keywords = listOf("dbf", "bahn", "train", "departures", "transit"),
                        onClick = onOpenDbf,
                    ),
                    buildPwaManagerEntry(onOpenPwaManager, setOf(de.faserf.settingsui.SettingsFormFactor.TV)),
                ),
            ),
        ),
    ),
)
