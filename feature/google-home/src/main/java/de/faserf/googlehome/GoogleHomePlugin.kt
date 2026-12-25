// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPermission
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem

/**
 * Built-in [LauncherPlugin] exposing Google Home rooms/favorites, camera Home Brief,
 * device/automation search, and Gemini for Home NL action execution.
 */
class GoogleHomePlugin(
    private val driver: GoogleHomeDriver,
    private val controller: GeminiForHomeController = GeminiForHomeController(driver),
    override val manifest: PluginManifest = defaultManifest(),
) : LauncherPlugin {
    override suspend fun checkHealth(): PluginHealthReport {
        val caps = driver.capabilities.value
        val deviceCount = driver.structuresFlow.value.sumOf { it.allDevices().size }
        val status = when {
            caps.nativeSdkAvailable || caps.relayConnected || caps.haFallbackAvailable -> PluginHealthStatus.HEALTHY
            deviceCount > 0 -> PluginHealthStatus.DEGRADED
            else -> PluginHealthStatus.DEGRADED
        }
        val msg = when {
            caps.nativeSdkAvailable -> "Connected via Google Home SDK ($deviceCount devices)"
            caps.relayConnected -> "Connected via Phone relay ($deviceCount devices)"
            caps.haFallbackAvailable -> "Using Home Assistant fallback ($deviceCount devices)"
            else -> "Waiting for Phone relay or OAuth 2.0 setup"
        }
        return PluginHealthReport(
            slug = manifest.slug,
            status = status,
            message = msg,
            details = mapOf("driver" to caps.driverKind, "devices" to deviceCount.toString()),
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        val roomDevices = driver.structuresFlow.value.flatMap { structure ->
            structure.rooms.flatMap { room -> room.devices.map { room.name to it } }
        }
        val favPairs = roomDevices.filter { (_, dev) -> dev.isFavorite }
        val candidates = if (favPairs.isNotEmpty()) favPairs else roomDevices
        val seenTitleAndRoom = mutableSetOf<Pair<String, String>>()
        val seenPrefix = mutableSetOf<String>()
        val primary = mutableListOf<Pair<String, GoogleHomeDevice>>()
        val overflow = mutableListOf<Pair<String, GoogleHomeDevice>>()
        val ordered = candidates.sortedWith(
            compareByDescending<Pair<String, GoogleHomeDevice>> { (_, d) -> d.isFavorite }
                .thenByDescending { (_, d) -> d.isOn || d.isLocked == false }
                .thenBy { (_, d) -> d.name.lowercase() },
        )
        for ((roomName, dev) in ordered) {
            val normName = dev.name.trim().lowercase()
            val normRoom = roomName.trim().lowercase()
            if (!seenTitleAndRoom.add(normName to normRoom)) continue
            val prefixKey = normName.split(Regex("\\s+")).take(2).joinToString(" ")
            if (seenPrefix.add(prefixKey)) {
                primary.add(roomName to dev)
            } else {
                overflow.add(roomName to dev)
            }
        }
        val selected = (primary + overflow).take(8)
        val events = driver.cameraEventsFlow.value.sortedByDescending { it.timestampMs }.take(5)
        return buildList {
            if (selected.isNotEmpty()) {
                add(
                    PluginShelf(
                        id = "google_home_favorites",
                        title = "Google Home",
                        items = selected.map { (roomName, dev) ->
                            val cleanRoom = roomName.trim()
                            val stateText = summarizeDeviceState(dev)
                            val showRoom = cleanRoom.isNotEmpty() &&
                                !cleanRoom.equals("General", ignoreCase = true) &&
                                !cleanRoom.equals("Home Assistant", ignoreCase = true) &&
                                !dev.name.contains(cleanRoom, ignoreCase = true)
                            PluginShelfItem(
                                id = dev.id,
                                title = dev.name,
                                subtitle = if (showRoom) "$cleanRoom · $stateText" else stateText,
                                badge = if (dev.isOn || dev.isLocked == false) "ACTIVE" else null,
                                deepLink = "faserf-app://google-home/device?id=${dev.id}",
                                aspectRatio = 4.0 / 3.0,
                                metadata = mapOf("type" to dev.type.wireName, "room" to cleanRoom),
                            )
                        },
                    ),
                )
            }
            if (events.isNotEmpty()) {
                add(
                    PluginShelf(
                        id = "google_home_brief",
                        title = "Home Brief",
                        items = events.map { ev ->
                            PluginShelfItem(
                                id = ev.id,
                                title = ev.deviceName,
                                subtitle = ev.summary,
                                imageUrl = ev.thumbnailUrl,
                                badge = ev.eventType.uppercase(),
                                deepLink = "faserf-app://google-home/event?id=${ev.id}",
                            )
                        },
                    ),
                )
            }
        }
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        val term = query.trim().lowercase()
        if (term.isEmpty()) return emptyList()
        val deviceHits = driver.structuresFlow.value.flatMap { it.allDevices() }
            .filter { it.name.lowercase().contains(term) || it.type.wireName.contains(term) }
            .map { dev ->
                PluginSearchHit(
                    id = "gh-dev-${dev.id}",
                    pluginSlug = manifest.slug,
                    title = dev.name,
                    subtitle = summarizeDeviceState(dev),
                    deepLink = "faserf-app://google-home/device?id=${dev.id}",
                    kind = "device",
                    score = if (dev.name.lowercase().startsWith(term)) 1.0 else 0.7,
                )
            }
        val autoHits = driver.automationsFlow.value
            .filter { it.name.lowercase().contains(term) }
            .map { auto ->
                PluginSearchHit(
                    id = "gh-auto-${auto.id}",
                    pluginSlug = manifest.slug,
                    title = auto.name,
                    subtitle = auto.trigger.description,
                    deepLink = "faserf-app://google-home/automation?id=${auto.id}",
                    kind = "automation",
                    score = 0.65,
                )
            }
        return (deviceHits + autoHits).sortedByDescending { it.score }
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
        when (actionId) {
            ACTION_ASK_GEMINI -> {
                val prompt = params["prompt"]?.toString().orEmpty()
                val res = controller.submitPrompt(prompt)
                val msg = when (res) {
                    is GeminiHomeResponse.Answer -> res.text
                    is GeminiHomeResponse.Commands -> res.summary
                    is GeminiHomeResponse.AutomationDraftResult -> "Draft: ${res.draft.name}"
                }
                PluginActionResult(success = true, message = msg)
            }
            ACTION_TOGGLE_DEVICE -> {
                val deviceId = params["deviceId"]?.toString().orEmpty()
                val result = driver.executeCommand(GoogleHomeCommand(deviceId, "on_off", "toggle"))
                PluginActionResult(success = result.success, message = result.message)
            }
            ACTION_TRIGGER_AUTOMATION -> {
                val id = params["automationId"]?.toString().orEmpty()
                val result = driver.triggerAutomation(id)
                PluginActionResult(success = result.success, message = result.message)
            }
            ACTION_COMMISSION_MATTER -> {
                val result = driver.startCommissioning(params["setupPayload"]?.toString())
                PluginActionResult(success = result.success, message = result.message)
            }
            else -> PluginActionResult(success = false, message = "Unsupported action: $actionId")
        }

    private fun summarizeDeviceState(device: GoogleHomeDevice): String {
        device.trait<GoogleHomeTrait.Thermostat>()?.let { return "${it.currentCelsius}°C → ${it.targetCelsius}°C" }
        device.trait<GoogleHomeTrait.Lock>()?.let { return if (it.isLocked) "Locked" else "Unlocked" }
        device.trait<GoogleHomeTrait.Brightness>()?.let { b ->
            return if (device.isOn) "On · ${b.percent}%" else "Off"
        }
        return if (device.isOn) "On" else if (device.isOnline) "Off" else "Offline"
    }

    companion object {
        const val SLUG = "google-home"
        const val ACTION_ASK_GEMINI = "ask_gemini"
        const val ACTION_TOGGLE_DEVICE = "toggle_device"
        const val ACTION_TRIGGER_AUTOMATION = "trigger_automation"
        const val ACTION_COMMISSION_MATTER = "commission_matter"

        fun defaultManifest(): PluginManifest = PluginManifest(
            slug = SLUG,
            name = "Google Home & Gemini",
            version = "1.0.0",
            schemaVersion = "1.0",
            author = "FaserF",
            description = "Google Home devices, automations, Home Brief, Matter commissioning, and Gemini for Home.",
            builtin = true,
            removable = false,
            engine = "native:google-home",
            capabilities = listOf(
                PluginCapability.HOME_SHELVES,
                PluginCapability.SEARCH_PROVIDER,
                PluginCapability.AUTOMATION_ACTIONS,
                PluginCapability.SETTINGS_PANEL,
            ),
            permissions = listOf(
                PluginPermission.NETWORK,
                PluginPermission.NOTIFICATIONS,
                PluginPermission.BACKGROUND_SYNC,
                PluginPermission.SECRETS,
            ),
            secrets = listOf("google_oauth_client_id", "gemini_llm_api_key"),
        )
    }
}
