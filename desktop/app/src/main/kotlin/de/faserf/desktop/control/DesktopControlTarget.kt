// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.control.ControlRegistry
import de.faserf.control.ControlTarget
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.state.DesktopRoute
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import javax.imageio.ImageIO

/**
 * [ControlTarget] implementation backed by [DesktopAppController].
 */
class DesktopControlTarget(
    private val controller: DesktopAppController,
    appVersion: String = "0.5.0",
    private val snapshotProvider: ((Path) -> Boolean)? = null,
) : ControlTarget {
    override val registry: ControlRegistry = DesktopControlRegistry.build(appVersion)
    private val navStack = ArrayDeque<DesktopRoute>()
    private val controlState = DesktopControlState()

    @Volatile
    var activeSubRoute: String? = null
        private set

    override fun navigate(route: String, sub: String?): JSONObject {
        val resolved = DesktopRoute.entries.firstOrNull {
            it.name.equals(route, ignoreCase = true) || it.label.equals(route, ignoreCase = true)
        } ?: throw NoSuchElementException("Unknown route '$route'")
        val current = controller.state.value.route
        if (current != resolved) {
            navStack.addLast(current)
            if (navStack.size > 32) navStack.removeFirst()
        }
        activeSubRoute = sub?.trim()?.takeIf { it.isNotEmpty() }
        controller.navigate(resolved)
        return JSONObject()
            .put("route", resolved.name)
            .put("sub", activeSubRoute ?: JSONObject.NULL)
    }

    override fun back(): JSONObject {
        val st = controller.state.value
        return when {
            st.showQuickSearch -> {
                controller.toggleQuickSearch(false)
                JSONObject().put("handled", "quickSearch")
            }
            st.showCastSheet -> {
                controller.toggleCastSheet(false)
                JSONObject().put("handled", "castSheet")
            }
            st.playback != null -> {
                controller.stopPlayback()
                JSONObject().put("handled", "playback")
            }
            navStack.isNotEmpty() -> {
                val previous = navStack.removeLast()
                activeSubRoute = null
                controller.navigate(previous)
                JSONObject().put("handled", "route").put("route", previous.name)
            }
            else -> JSONObject().put("handled", "none").put("route", st.route.name)
        }
    }

    override fun getSetting(key: String): Any? {
        val p = controller.state.value.preferences
        val c = p.cinema
        return when (key) {
            "forceTvMode" -> p.forceTvMode
            "language" -> p.language
            "theme" -> controlState.theme
            "mediaHubBaseUrl" -> p.mediaHubBaseUrl
            "tvCompanionHost" -> p.tvCompanionHost
            "tvCompanionPort" -> p.tvCompanionPort
            "updateFeedUrl" -> p.updateFeedUrl
            "receiverName" -> p.receiverName
            "haUrl" -> p.haUrl
            "companionEnabled" -> p.companionEnabled
            "companionPort" -> p.companionPort
            "lightingRoomProfile" -> p.lightingRoomProfile
            "lightingMonitorIndex" -> p.lightingMonitorIndex
            "lightingCaptureMode" -> p.lightingCaptureMode
            "lightingDynamicBrightness" -> p.lightingDynamicBrightness
            "lightingNightMaxBrightness" -> p.lightingNightMaxBrightness
            "lightingAutoTurnOnDark" -> p.lightingAutoTurnOnDark
            "omnideskPort" -> p.omnideskPort
            "mqttHost" -> p.mqttHost
            "mqttPort" -> p.mqttPort
            "mqttUsername" -> p.mqttUsername
            "mqttUseTls" -> p.mqttUseTls
            "mqttTopicPrefix" -> p.mqttTopicPrefix
            "launcherAccountBaseUrl" -> p.launcherAccountBaseUrl
            "seerrBaseUrl" -> p.seerrBaseUrl
            "telegramApprovalRequired" -> p.telegramApprovalRequired
            "respectFocusAssist" -> p.respectFocusAssist
            "autoMuteOnCall" -> p.autoMuteOnCall
            "cinema.autoFrameRate" -> c.autoFrameRate
            "cinema.matchDisplayResolution" -> c.matchDisplayResolution
            "cinema.dolbyVisionEnabled" -> c.dolbyVisionEnabled
            "cinema.hdrToSdrToneMapping" -> c.hdrToSdrToneMapping
            "cinema.audioPassthroughEnabled" -> c.audioPassthroughEnabled
            "cinema.downmixNormalize" -> c.downmixNormalize
            "cinema.shaderPreset" -> c.shaderPreset.name
            "cinema.mpvCustomConfig" -> c.mpvCustomConfig
            else -> throw NoSuchElementException("Unknown setting '$key'")
        }
    }

    override fun setSetting(key: String, value: Any?): Any? {
        fun asBool(v: Any?): Boolean = when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            is Number -> v.toInt() != 0
            else -> throw IllegalArgumentException("Setting '$key' expects boolean")
        }
        fun asInt(v: Any?): Int = when (v) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: throw IllegalArgumentException("Setting '$key' expects integer")
            else -> throw IllegalArgumentException("Setting '$key' expects integer")
        }
        fun asStr(v: Any?): String = v?.toString() ?: ""

        if (key == "theme") {
            val normalized = asStr(value).trim().lowercase().ifBlank { "dark" }
            require(normalized in setOf("dark", "light", "system")) { "Unknown theme '$normalized'" }
            controlState.theme = normalized
            return controlState.theme
        }
        controller.updatePreferences { p ->
            when (key) {
                "forceTvMode" -> p.copy(forceTvMode = asBool(value))
                "language" -> p.copy(language = asStr(value).ifBlank { "system" })
                "mediaHubBaseUrl" -> p.copy(mediaHubBaseUrl = asStr(value))
                "tvCompanionHost" -> p.copy(tvCompanionHost = asStr(value))
                "tvCompanionPort" -> p.copy(tvCompanionPort = asInt(value).coerceIn(1, 65535))
                "updateFeedUrl" -> p.copy(updateFeedUrl = asStr(value))
                "receiverName" -> p.copy(receiverName = asStr(value).ifBlank { "Desktop Cinema" })
                "haUrl" -> p.copy(haUrl = asStr(value))
                "companionEnabled" -> p.copy(companionEnabled = asBool(value))
                "companionPort" -> p.copy(companionPort = asInt(value).coerceIn(1, 65535))
                "lightingRoomProfile" -> p.copy(lightingRoomProfile = de.faserf.desktop.state.DesktopPreferences.normalizeRoomProfile(asStr(value)))
                "omnideskEnabled" -> p.copy(omnideskEnabled = asBool(value))
                "activePreset" -> p.copy(activePreset = asStr(value).ifBlank { "default" })
                "hideUnavailableFeatures" -> p.copy(hideUnavailableFeatures = asBool(value))
                "lightingMonitorIndex" -> p.copy(lightingMonitorIndex = asInt(value).coerceAtLeast(0))
                "lightingCaptureMode" -> p.copy(lightingCaptureMode = asStr(value).ifBlank { "media_only" })
                "lightingDynamicBrightness" -> p.copy(lightingDynamicBrightness = asBool(value))
                "lightingNightMaxBrightness" -> p.copy(lightingNightMaxBrightness = asInt(value).coerceIn(15, 100))
                "lightingAutoTurnOnDark" -> p.copy(lightingAutoTurnOnDark = asBool(value))
                "omnideskPort" -> p.copy(omnideskPort = asInt(value).coerceIn(1, 65535))
                "mqttHost" -> p.copy(mqttHost = asStr(value))
                "mqttPort" -> p.copy(mqttPort = asInt(value).coerceIn(1, 65535))
                "mqttUsername" -> p.copy(mqttUsername = asStr(value))
                "mqttUseTls" -> p.copy(mqttUseTls = asBool(value))
                "mqttTopicPrefix" -> p.copy(mqttTopicPrefix = asStr(value).ifBlank { "homeassistant" })
                "launcherAccountBaseUrl" -> p.copy(launcherAccountBaseUrl = asStr(value))
                "seerrBaseUrl" -> p.copy(seerrBaseUrl = asStr(value))
                "telegramApprovalRequired" -> p.copy(telegramApprovalRequired = asBool(value))
                "respectFocusAssist" -> p.copy(respectFocusAssist = asBool(value))
                "autoMuteOnCall" -> p.copy(autoMuteOnCall = asBool(value))
                "cinema.autoFrameRate" -> p.copy(cinema = p.cinema.copy(autoFrameRate = asBool(value)))
                "cinema.matchDisplayResolution" -> p.copy(cinema = p.cinema.copy(matchDisplayResolution = asBool(value)))
                "cinema.dolbyVisionEnabled" -> p.copy(cinema = p.cinema.copy(dolbyVisionEnabled = asBool(value)))
                "cinema.hdrToSdrToneMapping" -> p.copy(cinema = p.cinema.copy(hdrToSdrToneMapping = asBool(value)))
                "cinema.audioPassthroughEnabled" -> p.copy(cinema = p.cinema.copy(audioPassthroughEnabled = asBool(value)))
                "cinema.downmixNormalize" -> p.copy(cinema = p.cinema.copy(downmixNormalize = asBool(value)))
                "cinema.shaderPreset" -> {
                    val raw = asStr(value).trim()
                    val preset = ShaderPreset.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                        ?: throw IllegalArgumentException("Unknown shaderPreset '$raw'")
                    p.copy(cinema = p.cinema.copy(shaderPreset = preset))
                }
                "cinema.mpvCustomConfig" -> p.copy(cinema = p.cinema.copy(mpvCustomConfig = asStr(value)))
                else -> throw NoSuchElementException("Unknown setting '$key'")
            }
        }
        return getSetting(key)
    }

    override fun resetSetting(key: String?): JSONObject {
        if (key.isNullOrBlank()) {
            controller.updatePreferences { DesktopPreferences() }
            return JSONObject().put("reset", "all")
        }
        val spec = registry.settings().firstOrNull { it.key == key }
            ?: throw NoSuchElementException("Unknown setting '$key'")
        val updated = setSetting(key, spec.defaultValue)
        return JSONObject().put("reset", key).put("value", updated ?: JSONObject.NULL)
    }

    override fun invokeAction(id: String, args: JSONObject): JSONObject =
        DesktopControlActions.execute(controller, id, args, controlState)

    override fun state(scope: String): JSONObject {
        val st = controller.state.value
        val playbackObj = st.playback?.let {
            JSONObject()
                .put("title", it.title)
                .put("streamUrl", it.streamUrl)
                .put("paused", it.paused)
                .put("volume", it.volume)
                .put("muted", it.muted)
                .put("positionSeconds", it.positionSeconds)
        } ?: JSONObject.NULL
        val navObj = JSONObject()
            .put("route", st.route.name)
            .put("sub", activeSubRoute ?: JSONObject.NULL)
            .put("showCastSheet", st.showCastSheet)
            .put("showQuickSearch", st.showQuickSearch)
        val settingsObj = JSONObject(st.preferences.exportJson()).put("theme", controlState.theme)
        val appObj = JSONObject()
            .put("current_route", st.route.name.lowercase())
            .put("route", st.route.name)
            .put("sub", activeSubRoute ?: JSONObject.NULL)
            .put("offline", controlState.offline)
        val musicObj = JSONObject()
            .put("provider", st.selectedMusicProvider.wire)
            .put("queueCount", st.musicQueue.size)
            .put("trackCount", st.musicTracks.size)
            .put("activeTrackId", st.activeTrack?.id ?: JSONObject.NULL)
        val serversArr = JSONArray().apply {
            for (srv in st.vault.servers) {
                put(JSONObject().put("id", srv.id).put("name", srv.name).put("kind", srv.kind.wireName))
            }
        }
        return when (scope.lowercase()) {
            "app" -> appObj
            "nav", "route" -> navObj
            "playback" -> JSONObject().put("playback", playbackObj)
            "settings" -> settingsObj
            "music" -> musicObj
            "auth" -> controlState.authJson()
            "accounts" -> controlState.accountsJson()
            "cinema" -> controlState.cinemaJson()
            "video" -> controlState.videoJson()
            "updates" -> controlState.updatesJson()
            "window" -> controlState.windowJson()
            "servers" -> JSONObject().put("activeServerId", st.vault.activeServer?.id ?: JSONObject.NULL).put("servers", serversArr)
            else -> JSONObject()
                .put("route", st.route.name)
                .put("current_route", st.route.name.lowercase())
                .put("sub", activeSubRoute ?: JSONObject.NULL)
                .put("offline", controlState.offline)
                .put("app", appObj)
                .put("nav", navObj)
                .put("playback", playbackObj)
                .put("music", musicObj)
                .put("settings", settingsObj)
                .put("auth", controlState.authJson())
                .put("accounts", controlState.accountsJson())
                .put("cinema", controlState.cinemaJson())
                .put("video", controlState.videoJson())
                .put("updates", controlState.updatesJson())
                .put("window", controlState.windowJson())
                .put("servers", serversArr)
                .put("toast", st.toast ?: JSONObject.NULL)
                .put("isLoading", st.isLoading)
        }
    }

    override fun snapshot(path: String?): JSONObject {
        val targetPath = if (!path.isNullOrBlank()) Path.of(path) else null
        if (targetPath != null) {
            targetPath.parent?.let { Files.createDirectories(it) }
            val captured = if (snapshotProvider != null) {
                snapshotProvider.invoke(targetPath)
            } else {
                runCatching {
                    val size = Toolkit.getDefaultToolkit().screenSize
                    val image = Robot().createScreenCapture(Rectangle(size))
                    ImageIO.write(image, "png", targetPath.toFile())
                }.getOrDefault(false)
            }
            if (captured) {
                return JSONObject().put("path", targetPath.toAbsolutePath().toString()).put("kind", "image")
            }
        }
        return JSONObject()
            .put("kind", "state")
            .put("state", state("all"))
    }

    override fun logs(tail: Int, level: String?): JSONObject =
        JSONObject()
            .put("entries", DesktopLogBuffer.tail(tail, level))
}
