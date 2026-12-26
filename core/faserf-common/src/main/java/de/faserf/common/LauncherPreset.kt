// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

/**
 * Built-in configuration presets selectable during onboarding, in Settings,
 * and via the server bootstrap config file (`server-config.yaml`).
 *
 * Strictly zero secrets, zero private URLs, zero personal names/cities, and zero IPs.
 */
enum class LauncherPreset(
    val id: String,
    val titleEn: String,
    val titleDe: String,
    val summaryEn: String,
    val summaryDe: String,
) {
    MINIMAL_STANDALONE(
        id = "minimal_standalone",
        titleEn = "Minimal Standalone",
        titleDe = "Minimal Standalone",
        summaryEn = "Pure local launcher & video bridge. No server needed; unavailable features are hidden.",
        summaryDe = "Reiner lokaler Launcher & Video-Bridge. Kein Server nötig; nicht nutzbare Features werden ausgeblendet.",
    ),
    DEFAULT(
        id = "default",
        titleEn = "Default",
        titleDe = "Standard",
        summaryEn = "Balanced setup for most users & friends. Ready for Home Assistant & Jellyfin; unconfigured features show grayed out with hints.",
        summaryDe = "Ausgewogenes Setup für die meisten Nutzer & Freunde. Bereit für Home Assistant & Jellyfin; unkonfigurierte Features ausgegraut mit Hinweis.",
    ),
    FASERF_DEFAULT(
        id = "faserf_default",
        titleEn = "FaserF Default",
        titleDe = "FaserF Standard",
        summaryEn = "Full power-user stack: all modules, HA dashboards, Ambilight, curated apps & 10 neutral automation templates (no URLs or passwords).",
        summaryDe = "Vollständiger Power-User-Stack: alle Module, HA-Dashboards, Ambilight, kuratierte Apps & 10 neutrale Automationen (ohne URLs oder Passwörter).",
    ),
    ;

    companion object {
        fun fromId(raw: String?): LauncherPreset {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == norm } ?: DEFAULT
        }
    }
}

/**
 * Declarative automation template shipped inside a [LauncherPreset] using neutral
 * placeholder entity IDs that users can bind to their own Home Assistant entities.
 */
data class PresetAutomationTemplate(
    val id: String,
    val nameEn: String,
    val nameDe: String,
    val descriptionEn: String,
    val descriptionDe: String,
    val category: String,
    val requiresHa: Boolean,
    val requiresServer: Boolean,
    val defaultEnabled: Boolean,
    val triggerType: String,
    val actionSummary: String,
    val entityPlaceholders: Map<String, String> = emptyMap(),
)

/**
 * Applies [LauncherPreset] defaults cleanly to [FaserfRuntimeConfig] and [TuningConfig].
 * Preserves existing user server URLs/tokens by default so switching presets never wipes pairings.
 */
object LauncherPresetEngine {
    const val FASERF_FORWARD_ALLOWLIST =
        "com.whatsapp,org.telegram.messenger,org.thoughtcrime.securesms,chat.rocket.android,io.homeassistant.companion.android"

    const val FASERF_TV_SMARTTUBE_PACKAGE = "org.smarttube.stable"
    const val FASERF_TV_JELLYFIN_PACKAGE = "org.jellyfin.androidtv"

    fun applyPreset(
        current: FaserfRuntimeConfig,
        preset: LauncherPreset,
        isTv: Boolean,
        preserveConnections: Boolean = true,
    ): FaserfRuntimeConfig {
        val base = if (preserveConnections) {
            current
        } else {
            current.copy(
                mqttHost = "", mqttUsername = "", mqttPassword = "",
                haUrl = "", haPublicUrl = "", haToken = "",
                mediaHubUrl = "", mediaHubPublicUrl = "", mediaHubToken = "",
                hermesUrl = "", hermesToken = "", hermesHubUrl = "",
                jellyfinUrl = "", jellyfinApiKey = "",
                seerrUrl = "", seerrApiKey = "",
                omniRouteUrl = "", omniRouteApiKey = "",
                paperlessUrl = "", paperlessToken = "",
                shieldDnsUrl = "", shieldDnsToken = "", shieldDnsDotHost = "",
                aegisBotUrl = "", aegisBotToken = "",
                tailscaleApiUrl = "", tailscaleApiKey = "",
                dbfBaseUrl = "", morphePortalUrl = "", morphePortalToken = "",
                virtualAndroidUrl = "", virtualAndroidApiToken = "",
            )
        }
        return when (preset) {
            LauncherPreset.MINIMAL_STANDALONE -> base.copy(
                activePreset = preset.id,
                hideUnavailableFeatures = true,
                topicPrefix = base.topicPrefix.ifBlank { "smarthome" },
                appsOnlyMode = false,
                tvHomeTabEnabled = false,
                tvMediaTabEnabled = false,
                tvHermesTabEnabled = false,
                tvWidgetsTabEnabled = true,
                mediaHubNativeEnabled = false,
                mediaHubTabEnabled = false,
                mediaHubIconEnabled = false,
                mediaHubMiniPlayerEnabled = false,
                mediaHubScreensaverLyricsEnabled = false,
                mediaHubCoverAmbilightEnabled = false,
                hermesHubEnabled = false,
                hermesIconEnabled = false,
                cinemaIconEnabled = false,
                videoIconEnabled = true,
                shortsIconEnabled = false,
                hideManagedMediaIcons = false,
                agyPluginEnabled = false,
                agyGlobalCompanionEnabled = false,
                virtualAndroidEnabled = false,
                streamingHubEnabled = false,
                messagingHubEnabled = false,
                googleHomeEnabled = false,
                appStoreEnabled = true,
                omniRouteFallbackEnabled = false,
                autoBackupEnabled = false,
                updateIncludeHaFleet = false,
                pluginAutoSyncEnabled = false,
                useHaWebViewDream = false,
            )

            LauncherPreset.DEFAULT -> base.copy(
                activePreset = preset.id,
                hideUnavailableFeatures = false,
                topicPrefix = base.topicPrefix.ifBlank { "smarthome" },
                appsOnlyMode = false,
                tvHomeTabEnabled = true,
                tvMediaTabEnabled = true,
                tvHermesTabEnabled = false,
                tvWidgetsTabEnabled = true,
                mediaHubNativeEnabled = true,
                mediaHubTabEnabled = true,
                mediaHubIconEnabled = true,
                mediaHubMiniPlayerEnabled = true,
                mediaHubScreensaverLyricsEnabled = true,
                mediaHubCoverAmbilightEnabled = true,
                hermesHubEnabled = false,
                hermesIconEnabled = false,
                cinemaIconEnabled = true,
                videoIconEnabled = true,
                shortsIconEnabled = false,
                hideManagedMediaIcons = true,
                agyPluginEnabled = false,
                agyGlobalCompanionEnabled = false,
                virtualAndroidEnabled = false,
                streamingHubEnabled = true,
                messagingHubEnabled = false,
                googleHomeEnabled = true,
                googleHomeGeminiVoiceEnabled = true,
                googleHomeSourceMode = "merged",
                appStoreEnabled = true,
                omniRouteFallbackEnabled = false,
                autoBackupEnabled = true,
                updateIncludeHaFleet = false,
                pluginAutoSyncEnabled = true,
                useHaWebViewDream = true,
            )

            LauncherPreset.FASERF_DEFAULT -> base.copy(
                activePreset = preset.id,
                hideUnavailableFeatures = false,
                topicPrefix = "faserf",
                haDashboardPath = base.haDashboardPath.ifBlank { "dashboard-home" },
                haScreensaverPath = base.haScreensaverPath.ifBlank { "dashboard-tv-screensaver" },
                useHaWebViewDream = true,
                appsOnlyMode = false,
                tvHomeTabEnabled = true,
                tvMediaTabEnabled = true,
                tvHermesTabEnabled = true,
                tvWidgetsTabEnabled = true,
                mediaHubNativeEnabled = true,
                mediaHubTabEnabled = true,
                mediaHubIconEnabled = true,
                mediaHubMiniPlayerEnabled = true,
                mediaHubScreensaverLyricsEnabled = true,
                mediaHubCoverAmbilightEnabled = true,
                cinemaIconEnabled = true,
                videoIconEnabled = true,
                shortsIconEnabled = true,
                hideManagedMediaIcons = true,
                smartTubePackage = FASERF_TV_SMARTTUBE_PACKAGE,
                videoBackendPreference = if (isTv) "SMARTTUBE" else "MORPHE_YOUTUBE",
                jellyfinClientPackage = if (isTv) FASERF_TV_JELLYFIN_PACKAGE else base.jellyfinClientPackage,
                hermesHubEnabled = true,
                hermesIconEnabled = true,
                omniRouteModel = "auto/fast",
                omniRouteFallbackEnabled = true,
                pixelAiPreferLocal = true,
                agyPluginEnabled = true,
                agySkinMascotEnabled = true,
                agyOnboardingTipsEnabled = true,
                agyProactiveAlertsEnabled = true,
                agyLocalAndroidNodeEnabled = true,
                virtualAndroidEnabled = true,
                streamingHubEnabled = true,
                messagingHubEnabled = true,
                messagingTvPrivacyMode = true,
                googleHomeEnabled = true,
                googleHomeGeminiVoiceEnabled = true,
                googleHomeSourceMode = "merged",
                appStoreEnabled = true,
                autoBackupEnabled = true,
                updateIncludeHaFleet = true,
                pluginAutoSyncEnabled = true,
                dbfWalkTimeMinutes = 5,
                dbfAutoLocationEnabled = true,
                crossfadeSeconds = 2,
                gaplessPreload = true,
                normalizeVolume = true,
                sponsorBlockEnabled = true,
                dynamicColorEnabled = true,
                phoneRemoteHaptics = true,
                forwardPhoneNotificationsToTv = !isTv,
                forwardedAppAllowlist = base.forwardedAppAllowlist.ifBlank { FASERF_FORWARD_ALLOWLIST },
                customTvInputNamesEnabled = isTv,
                spatialDepthMode = "subtle",
            )
        }
    }

    fun applyTuningPreset(
        current: TuningConfig,
        preset: LauncherPreset,
        isTv: Boolean = true,
    ): TuningConfig = when (preset) {
        LauncherPreset.MINIMAL_STANDALONE -> current.copy(
            ambilightEnabled = false,
            ambilightRoomProfile = "living_room",
            ambilightParentEntity = "",
            ambilightWholeEntities = "",
            ambilightSegmentEntities = "",
        )
        LauncherPreset.DEFAULT -> current.copy(
            ambilightEnabled = false,
            ambilightRoomProfile = "living_room",
            ambilightParentEntity = "",
            ambilightWholeEntities = "",
            ambilightSegmentEntities = "",
        )
        LauncherPreset.FASERF_DEFAULT -> current.copy(
            ambilightEnabled = isTv,
            ambilightProfile = "calm",
            ambilightRoomProfile = "living_room",
            ambilightParentEntity = current.ambilightParentEntity.ifBlank { "light.tv_backlight" },
            ambilightWholeEntities = current.ambilightWholeEntities.ifBlank {
                "light.floor_lamp_main,light.floor_lamp_dining,light.couch_leds"
            },
            ambilightDynamicBrightness = true,
            ambilightAutoTurnOnDark = true,
        )
    }

    fun pluginDefaults(preset: LauncherPreset): Map<String, Boolean> = when (preset) {
        LauncherPreset.MINIMAL_STANDALONE,
        LauncherPreset.DEFAULT,
        -> mapOf(
            "omnidesk-peripherals" to false,
            "switchcraft" to false,
            "morphe" to false,
            "nexscore" to false,
            "ha-mydealz-deals" to false,
            "ha-foodsharing-alerts" to false,
            "ha-mail-hub-notify" to false,
            "ha-kadermanager-events" to false,
        )
        LauncherPreset.FASERF_DEFAULT -> mapOf(
            "omnidesk-peripherals" to true,
            "switchcraft" to true,
            "morphe" to true,
            "nexscore" to true,
            "ha-mydealz-deals" to true,
            "ha-foodsharing-alerts" to true,
            "ha-mail-hub-notify" to true,
            "ha-kadermanager-events" to true,
        )
    }

    fun automationTemplates(preset: LauncherPreset): List<PresetAutomationTemplate> = when (preset) {
        LauncherPreset.MINIMAL_STANDALONE -> MINIMAL_AUTOMATIONS
        LauncherPreset.DEFAULT -> DEFAULT_AUTOMATIONS
        LauncherPreset.FASERF_DEFAULT -> FASERF_AUTOMATIONS
    }

    private val NIGHT_BATTERY_SAVER = PresetAutomationTemplate(
        id = "night_battery_saver",
        nameEn = "Night Battery Saver (22:30)",
        nameDe = "Nacht-Energiesparmodus (22:30)",
        descriptionEn = "Enable battery saver at 22:30 and guard idle TV/lights.",
        descriptionDe = "Aktiviert um 22:30 den Energiesparmodus und schützt vor vergessenen Lichtern/TV.",
        category = "energy",
        requiresHa = false,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "time:22:30",
        actionSummary = "battery_saver=true",
    )

    private val GAMING_DND_MUTE = PresetAutomationTemplate(
        id = "gaming_dnd_mute",
        nameEn = "Gaming DND & Distraction Mute",
        nameDe = "Gaming-Ruhemodus & Ablenkungs-Stumm",
        descriptionEn = "Enable Do Not Disturb on game launch; optionally mute distracting social apps.",
        descriptionDe = "Aktiviert Bitte nicht stören beim Spielstart und schaltet optional Ablenkungs-Apps stumm.",
        category = "focus",
        requiresHa = false,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "event:game_launched",
        actionSummary = "dnd_mode=true",
    )

    private val MORNING_ALARM_WAKEUP = PresetAutomationTemplate(
        id = "morning_alarm_wakeup",
        nameEn = "Morning Alarm Wakeup",
        nameDe = "Morgenwecker-Routine",
        descriptionEn = "Open covers, ramp bedroom lights, and trigger morning briefing on alarm.",
        descriptionDe = "Öffnet Rollläden, dimmt das Licht sanft hoch und startet das Morgen-Briefing.",
        category = "routine",
        requiresHa = true,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "alarm_clock:ringing",
        actionSummary = "cover.set_position + light.turn_on",
        entityPlaceholders = mapOf(
            "covers" to "cover.living_room_blinds",
            "light" to "light.bedroom_lamp",
            "scene" to "scene.morning_routine",
        ),
    )

    private val HOME_AWAY_RINGER_HA = PresetAutomationTemplate(
        id = "home_away_ringer_ha",
        nameEn = "Home / Away Ringer & Presence Sync",
        nameDe = "Zuhause / Unterwegs Klingelton & Präsenz",
        descriptionEn = "Silent on home Wi-Fi, vibrate away, and sync presence with Home Assistant.",
        descriptionDe = "Lautlos im Heim-WLAN, Vibration unterwegs und Präsenz-Sync mit Home Assistant.",
        category = "presence",
        requiresHa = true,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "wifi_presence",
        actionSummary = "ringer_mode + person sync",
        entityPlaceholders = mapOf(
            "person" to "person.primary_user",
            "home_toggle" to "input_boolean.home_mode",
        ),
    )

    private val CINEMA_LIGHTING_SYNC = PresetAutomationTemplate(
        id = "cinema_lighting_sync",
        nameEn = "Cinema / Media Lighting Sync",
        nameDe = "Kino- & Medien-Lichtsteuerung",
        descriptionEn = "Dim living room lights and enable TV backlight when Cinema/Jellyfin plays; restore on pause.",
        descriptionDe = "Dimmt Wohnzimmerlichter und schaltet TV-Backlight bei Kino-Wiedergabe ein; stellt bei Pause wieder her.",
        category = "media",
        requiresHa = true,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "media_player:playing",
        actionSummary = "light.turn_on(dim) + ambilight",
        entityPlaceholders = mapOf(
            "media_player" to "media_player.living_room_tv",
            "backlight" to "light.tv_backlight",
            "room_lights" to "light.floor_lamp_main,light.couch_leds",
        ),
    )

    private val DOORBELL_DISTINCT_CHIME = PresetAutomationTemplate(
        id = "doorbell_distinct_chime",
        nameEn = "Doorbell Distinct Chime",
        nameDe = "Türklingel-Spezialton",
        descriptionEn = "Play a distinct chime bypassing silent mode when the doorbell sensor triggers.",
        descriptionDe = "Spielt einen eigenen Klingelton (auch im Lautlos-Modus), wenn der Klingelsensor auslöst.",
        category = "home",
        requiresHa = true,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "ha_state:doorbell",
        actionSummary = "play_custom_sound(bypass_silent=true)",
        entityPlaceholders = mapOf(
            "doorbell" to "binary_sensor.front_doorbell",
        ),
    )

    private val INCOMING_CALL_ALERT = PresetAutomationTemplate(
        id = "incoming_call_alert",
        nameEn = "Incoming Call Alert & Media Pause",
        nameDe = "Anruf-Alarm & Medien-Pause",
        descriptionEn = "Pause active TV/music playback and trigger a home announcement on incoming call.",
        descriptionDe = "Pausiert aktive TV-/Musikwiedergabe und löst bei eingehendem Anruf eine Durchsage aus.",
        category = "comms",
        requiresHa = true,
        requiresServer = true,
        defaultEnabled = true,
        triggerType = "event:incoming_call",
        actionSummary = "media_pause + ha_notify",
        entityPlaceholders = mapOf(
            "media_player" to "media_player.living_room_tv",
            "caller_sensor" to "sensor.incoming_caller",
        ),
    )

    private val SMART_CHARGING_OTP = PresetAutomationTemplate(
        id = "smart_charging_otp",
        nameEn = "Smart Charging Sync & 2FA OTP Clipboard",
        nameDe = "Lade-Sync & 2FA-SMS Zwischenablage",
        descriptionEn = "Publish phone charging state to Home Assistant and auto-copy 2FA OTP codes.",
        descriptionDe = "Sendet den Ladestatus an Home Assistant und kopiert 2FA-Codes automatisch in die Zwischenablage.",
        category = "utility",
        requiresHa = true,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "event:device_connected,sms_security_code",
        actionSummary = "clipboard + ha_state",
        entityPlaceholders = mapOf(
            "charging_sensor" to "sensor.phone_charging",
        ),
    )

    private val LOST_PHONE_RING = PresetAutomationTemplate(
        id = "lost_phone_ring",
        nameEn = "Lost Phone Unmute & Ring",
        nameDe = "Handy finden (Laut & Klingeln)",
        descriptionEn = "Unmute the ringer stream and play a loud alert on lost-phone trigger.",
        descriptionDe = "Hebt die Stummschaltung auf und klingelt laut bei Auslösung über SMS/HA.",
        category = "utility",
        requiresHa = false,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "event:sms_find_phone",
        actionSummary = "audio_unmute(ring) + alert",
        entityPlaceholders = mapOf(
            "find_button" to "input_button.find_primary_phone",
        ),
    )

    private val AUTO_PRIVATE_DNS_SWITCH = PresetAutomationTemplate(
        id = "auto_private_dns_switch",
        nameEn = "Auto Private-DNS Switch",
        nameDe = "Automatischer Private-DNS-Wechsel",
        descriptionEn = "Disable DoT on trusted home Wi-Fi or VPN; enable on cellular and public networks.",
        descriptionDe = "Deaktiviert DoT im Heim-WLAN oder VPN und aktiviert es im Mobilfunk/öffentlichen WLAN.",
        category = "network",
        requiresHa = false,
        requiresServer = false,
        defaultEnabled = true,
        triggerType = "network_change",
        actionSummary = "private_dns_mode=toggle",
    )

    private val MINIMAL_AUTOMATIONS = listOf(NIGHT_BATTERY_SAVER, GAMING_DND_MUTE)
    private val DEFAULT_AUTOMATIONS = listOf(
        MORNING_ALARM_WAKEUP,
        HOME_AWAY_RINGER_HA,
        CINEMA_LIGHTING_SYNC,
        DOORBELL_DISTINCT_CHIME,
    )
    private val FASERF_AUTOMATIONS = listOf(
        CINEMA_LIGHTING_SYNC,
        INCOMING_CALL_ALERT,
        HOME_AWAY_RINGER_HA,
        DOORBELL_DISTINCT_CHIME,
        MORNING_ALARM_WAKEUP,
        NIGHT_BATTERY_SAVER,
        GAMING_DND_MUTE,
        SMART_CHARGING_OTP,
        LOST_PHONE_RING,
        AUTO_PRIVATE_DNS_SWITCH,
    )
}
