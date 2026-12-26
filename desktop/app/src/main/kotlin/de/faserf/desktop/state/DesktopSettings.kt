package de.faserf.desktop.state

import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.ScopedTrackMemoryStore
import de.faserf.cinemaproto.vault.MediaServerVault
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import org.json.JSONObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Customizable desktop hotkey bindings with preset defaults. */
data class DesktopHotkeyConfig(
    val playPause: String = "SPACE",
    val toggleFullscreen: String = "F",
    val seekBackward: String = "LEFT",
    val seekForward: String = "RIGHT",
    val volumeUp: String = "UP",
    val volumeDown: String = "DOWN",
    val toggleMute: String = "M",
    val back: String = "ESCAPE",
    val openSearch: String = "CTRL+K",
    val openSettings: String = "CTRL+COMMA",
    val toggleTvMode: String = "CTRL+SHIFT+T",
    val toggleCast: String = "CTRL+SHIFT+C",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("playPause", playPause)
        put("toggleFullscreen", toggleFullscreen)
        put("seekBackward", seekBackward)
        put("seekForward", seekForward)
        put("volumeUp", volumeUp)
        put("volumeDown", volumeDown)
        put("toggleMute", toggleMute)
        put("back", back)
        put("openSearch", openSearch)
        put("openSettings", openSettings)
        put("toggleTvMode", toggleTvMode)
        put("toggleCast", toggleCast)
    }

    fun withBinding(actionId: String, keyCombo: String): DesktopHotkeyConfig {
        val k = keyCombo.trim().uppercase()
        if (k.isEmpty()) return this
        return when (actionId) {
            "playPause" -> copy(playPause = k)
            "toggleFullscreen" -> copy(toggleFullscreen = k)
            "seekBackward" -> copy(seekBackward = k)
            "seekForward" -> copy(seekForward = k)
            "volumeUp" -> copy(volumeUp = k)
            "volumeDown" -> copy(volumeDown = k)
            "toggleMute" -> copy(toggleMute = k)
            "back" -> copy(back = k)
            "openSearch" -> copy(openSearch = k)
            "openSettings" -> copy(openSettings = k)
            "toggleTvMode" -> copy(toggleTvMode = k)
            "toggleCast" -> copy(toggleCast = k)
            else -> this
        }
    }

    companion object {
        val ACTION_IDS = listOf(
            "playPause" to "Play / Pause",
            "toggleFullscreen" to "Toggle Fullscreen",
            "seekBackward" to "Seek Backward",
            "seekForward" to "Seek Forward",
            "volumeUp" to "Volume Up",
            "volumeDown" to "Volume Down",
            "toggleMute" to "Mute",
            "back" to "Back / Close",
            "openSearch" to "Quick Search",
            "openSettings" to "Open Settings",
            "toggleTvMode" to "Force 10-ft TV Mode",
            "toggleCast" to "Open Cast Picker",
        )

        fun fromJson(obj: JSONObject): DesktopHotkeyConfig = DesktopHotkeyConfig(
            playPause = obj.optString("playPause", "SPACE"),
            toggleFullscreen = obj.optString("toggleFullscreen", "F"),
            seekBackward = obj.optString("seekBackward", "LEFT"),
            seekForward = obj.optString("seekForward", "RIGHT"),
            volumeUp = obj.optString("volumeUp", "UP"),
            volumeDown = obj.optString("volumeDown", "DOWN"),
            toggleMute = obj.optString("toggleMute", "M"),
            back = obj.optString("back", "ESCAPE"),
            openSearch = obj.optString("openSearch", "CTRL+K"),
            openSettings = obj.optString("openSettings", "CTRL+COMMA"),
            toggleTvMode = obj.optString("toggleTvMode", "CTRL+SHIFT+T"),
            toggleCast = obj.optString("toggleCast", "CTRL+SHIFT+C"),
        )
    }
}

/** Combined persisted desktop preferences (wraps ~49 V3 `CinemaSettings` + Desktop UI flags). */
data class DesktopPreferences(
    val cinema: CinemaSettings = CinemaSettings(),
    val forceTvMode: Boolean = false,
    val language: String = "system",
    val mediaHubBaseUrl: String = "",
    val tvCompanionHost: String = "",
    val tvCompanionPort: Int = 8765,
    val hotkeys: DesktopHotkeyConfig = DesktopHotkeyConfig(),
    val updateFeedUrl: String = "",
    val updateChannel: String = "stable",
    val updateCheckIntervalHours: Int = 24,
    val updateAutoPolicy: String = "check_notify",
    val updateSilentInstall: Boolean = true,
    val updateNotifyMode: String = "os_and_badge",
    val updateDeferDuringPlayback: Boolean = true,
    val updateCustomRepo: String = "",
    val updateSkippedVersion: String = "",
    val updateSnoozedUntilMs: Long = 0L,
    val lastLaunchedVersion: String = "",
    val receiverName: String = "Desktop Cinema",
    val haUrl: String = "",
    val companionEnabled: Boolean = true,
    val companionPort: Int = 8765,
    val lightingRoomProfile: String = "living_room",
    val lightingLampsJson: String = "",
    val lightingMonitorIndex: Int = 0,
    val lightingCaptureMode: String = "media_only",
    val lightingDynamicBrightness: Boolean = true,
    val lightingNightMaxBrightness: Int = 45,
    val lightingAutoTurnOnDark: Boolean = true,
    val omnideskPort: Int = 17890,
    val omnideskEnabled: Boolean = false,
    val activePreset: String = "default",
    val hideUnavailableFeatures: Boolean = false,
    val setupCompleted: Boolean = false,
    val mqttHost: String = "",
    val mqttPort: Int = 1883,
    val mqttUsername: String = "",
    val mqttUseTls: Boolean = false,
    val mqttTopicPrefix: String = "homeassistant",
    val launcherAccountBaseUrl: String = "",
    val seerrBaseUrl: String = "",
    val telegramApprovalRequired: Boolean = true,
    val respectFocusAssist: Boolean = true,
    val autoMuteOnCall: Boolean = true,
    val mutedNotificationApps: Set<String> = emptySet(),
    val autoBackupEnabled: Boolean = true,
) {
    fun exportJson(): String = JSONObject().apply {
        put("schemaVersion", 1)
        put("cinema", cinema.toJson())
        put("forceTvMode", forceTvMode)
        put("language", language)
        put("mediaHubBaseUrl", mediaHubBaseUrl)
        put("tvCompanionHost", tvCompanionHost)
        put("tvCompanionPort", tvCompanionPort)
        put("hotkeys", hotkeys.toJson())
        put("updateFeedUrl", updateFeedUrl)
        put("updateChannel", updateChannel)
        put("updateCheckIntervalHours", updateCheckIntervalHours)
        put("updateAutoPolicy", updateAutoPolicy)
        put("updateSilentInstall", updateSilentInstall)
        put("updateNotifyMode", updateNotifyMode)
        put("updateDeferDuringPlayback", updateDeferDuringPlayback)
        put("updateCustomRepo", updateCustomRepo)
        put("updateSkippedVersion", updateSkippedVersion)
        put("updateSnoozedUntilMs", updateSnoozedUntilMs)
        put("lastLaunchedVersion", lastLaunchedVersion)
        put("receiverName", receiverName)
        put("haUrl", haUrl)
        put("companionEnabled", companionEnabled)
        put("companionPort", companionPort)
        put("lightingRoomProfile", lightingRoomProfile)
        put("lightingLampsJson", lightingLampsJson)
        put("lightingMonitorIndex", lightingMonitorIndex)
        put("lightingCaptureMode", lightingCaptureMode)
        put("lightingDynamicBrightness", lightingDynamicBrightness)
        put("lightingNightMaxBrightness", lightingNightMaxBrightness)
        put("lightingAutoTurnOnDark", lightingAutoTurnOnDark)
        put("omnideskPort", omnideskPort)
        put("omnideskEnabled", omnideskEnabled)
        put("activePreset", activePreset)
        put("hideUnavailableFeatures", hideUnavailableFeatures)
        put("setupCompleted", setupCompleted)
        put("mqttHost", mqttHost)
        put("mqttPort", mqttPort)
        put("mqttUsername", mqttUsername)
        put("mqttUseTls", mqttUseTls)
        put("mqttTopicPrefix", mqttTopicPrefix)
        put("launcherAccountBaseUrl", launcherAccountBaseUrl)
        put("seerrBaseUrl", seerrBaseUrl)
        put("telegramApprovalRequired", telegramApprovalRequired)
        put("respectFocusAssist", respectFocusAssist)
        put("autoMuteOnCall", autoMuteOnCall)
        put("mutedNotificationApps", org.json.JSONArray(mutedNotificationApps.sorted()))
        put("autoBackupEnabled", autoBackupEnabled)
    }.toString(2)

    companion object {
        fun importJson(raw: String): DesktopPreferences {
            val obj = JSONObject(raw)
            val cinema = obj.optJSONObject("cinema")?.let { CinemaSettings.fromJson(it) } ?: CinemaSettings()
            val hotkeys = obj.optJSONObject("hotkeys")?.let { DesktopHotkeyConfig.fromJson(it) } ?: DesktopHotkeyConfig()
            val mutedArr = obj.optJSONArray("mutedNotificationApps")
            val mutedSet = if (mutedArr != null) {
                (0 until mutedArr.length()).mapNotNull { mutedArr.optString(it).takeIf(String::isNotBlank) }.toSet()
            } else {
                emptySet()
            }
            return DesktopPreferences(
                cinema = cinema,
                forceTvMode = obj.optBoolean("forceTvMode", false),
                language = obj.optString("language", "system").ifBlank { "system" },
                mediaHubBaseUrl = obj.optString("mediaHubBaseUrl", ""),
                tvCompanionHost = obj.optString("tvCompanionHost", ""),
                tvCompanionPort = obj.optInt("tvCompanionPort", 8765).coerceIn(1, 65535),
                hotkeys = hotkeys,
                updateFeedUrl = obj.optString("updateFeedUrl", ""),
                updateChannel = obj.optString("updateChannel", "stable").ifBlank { "stable" },
                updateCheckIntervalHours = obj.optInt("updateCheckIntervalHours", 24).takeIf { it in listOf(0, 4, 6, 12, 24) } ?: 24,
                updateAutoPolicy = obj.optString("updateAutoPolicy", "check_notify").ifBlank { "check_notify" },
                updateSilentInstall = obj.optBoolean("updateSilentInstall", true),
                updateNotifyMode = obj.optString("updateNotifyMode", "os_and_badge").ifBlank { "os_and_badge" },
                updateDeferDuringPlayback = obj.optBoolean("updateDeferDuringPlayback", true),
                updateCustomRepo = obj.optString("updateCustomRepo", ""),
                updateSkippedVersion = obj.optString("updateSkippedVersion", ""),
                updateSnoozedUntilMs = obj.optLong("updateSnoozedUntilMs", 0L),
                lastLaunchedVersion = obj.optString("lastLaunchedVersion", ""),
                receiverName = obj.optString("receiverName", "Desktop Cinema").ifBlank { "Desktop Cinema" },
                haUrl = obj.optString("haUrl", ""),
                companionEnabled = obj.optBoolean("companionEnabled", true),
                companionPort = obj.optInt("companionPort", 8765).coerceIn(1, 65535),
                lightingRoomProfile = normalizeRoomProfile(obj.optString("lightingRoomProfile", "living_room")),
                lightingLampsJson = obj.optString("lightingLampsJson", ""),
                lightingMonitorIndex = obj.optInt("lightingMonitorIndex", 0).coerceAtLeast(0),
                lightingCaptureMode = obj.optString("lightingCaptureMode", "media_only").ifBlank { "media_only" },
                lightingDynamicBrightness = obj.optBoolean("lightingDynamicBrightness", true),
                lightingNightMaxBrightness = obj.optInt("lightingNightMaxBrightness", 45).coerceIn(15, 100),
                lightingAutoTurnOnDark = obj.optBoolean("lightingAutoTurnOnDark", true),
                omnideskPort = obj.optInt("omnideskPort", 17890).coerceIn(1, 65535),
                omnideskEnabled = obj.optBoolean("omnideskEnabled", false),
                activePreset = obj.optString("activePreset", "default").ifBlank { "default" },
                hideUnavailableFeatures = obj.optBoolean("hideUnavailableFeatures", false),
                setupCompleted = obj.optBoolean("setupCompleted", false),
                mqttHost = obj.optString("mqttHost", ""),
                mqttPort = obj.optInt("mqttPort", 1883).coerceIn(1, 65535),
                mqttUsername = obj.optString("mqttUsername", ""),
                mqttUseTls = obj.optBoolean("mqttUseTls", false),
                mqttTopicPrefix = obj.optString("mqttTopicPrefix", "homeassistant").ifBlank { "homeassistant" },
                launcherAccountBaseUrl = obj.optString("launcherAccountBaseUrl", ""),
                seerrBaseUrl = obj.optString("seerrBaseUrl", ""),
                telegramApprovalRequired = obj.optBoolean("telegramApprovalRequired", true),
                respectFocusAssist = obj.optBoolean("respectFocusAssist", true),
                autoMuteOnCall = obj.optBoolean("autoMuteOnCall", true),
                mutedNotificationApps = mutedSet,
                autoBackupEnabled = obj.optBoolean("autoBackupEnabled", true),
            )
        }

        internal fun normalizeRoomProfile(raw: String?): String = when (raw?.trim()?.lowercase()) {
            "wohnzimmer", "living_room", "", null -> "living_room"
            "schlafzimmer", "bedroom" -> "bedroom"
            "custom" -> "custom"
            else -> raw.trim().lowercase()
        }
    }
}

/** File-backed settings & vault store (tokens belong in DPAPI [de.faserf.desktop.secrets.SecretStore] in prod). */
class DesktopSettingsStore(private val dataDir: Path = DesktopCache.dataDirectory()) {
    private val prefsFile = dataDir.resolve("desktop-settings.json")
    private val vaultFile = dataDir.resolve("media-vault.json")
    private val trackMemoryFile = dataDir.resolve("track-memory.json")

    fun loadPreferences(): DesktopPreferences = try {
        if (Files.isRegularFile(prefsFile)) DesktopPreferences.importJson(Files.readString(prefsFile)) else DesktopPreferences()
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "Could not parse desktop settings; using defaults" }
        DesktopPreferences()
    } catch (e: IOException) {
        DesktopLog.w(TAG, e) { "Could not read desktop settings; using defaults" }
        DesktopPreferences()
    }

    fun savePreferences(prefs: DesktopPreferences) {
        DesktopCache.createPrivateDirectories(dataDir)
        Files.writeString(prefsFile, prefs.exportJson())
    }

    fun loadVault(): MediaServerVault = try {
        if (Files.isRegularFile(vaultFile)) MediaServerVault.fromJsonString(Files.readString(vaultFile)) else MediaServerVault()
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "Could not parse media vault; starting empty" }
        MediaServerVault()
    } catch (e: IOException) {
        DesktopLog.w(TAG, e) { "Could not read media vault; starting empty" }
        MediaServerVault()
    }

    fun saveVault(vault: MediaServerVault) {
        DesktopCache.createPrivateDirectories(dataDir)
        Files.writeString(vaultFile, vault.toJsonString())
    }

    fun loadTrackMemory(): ScopedTrackMemoryStore = try {
        if (Files.isRegularFile(trackMemoryFile)) {
            ScopedTrackMemoryStore.fromJsonString(Files.readString(trackMemoryFile))
        } else {
            ScopedTrackMemoryStore()
        }
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "Could not parse track memory" }
        ScopedTrackMemoryStore()
    } catch (e: IOException) {
        DesktopLog.w(TAG, e) { "Could not read track memory" }
        ScopedTrackMemoryStore()
    }

    fun saveTrackMemory(store: ScopedTrackMemoryStore) {
        DesktopCache.createPrivateDirectories(dataDir)
        Files.writeString(trackMemoryFile, store.toJsonString())
    }

    private companion object {
        const val TAG = "DesktopSettingsStore"
    }
}
