// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import de.faserf.hamqtt.PluginRelayRouter
import de.faserf.plugin.PluginHealthStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GoogleHomeTest {
    private val published = mutableListOf<Triple<String, String, String>>()

    private val sampleStructure = GoogleHomeStructure(
        id = "home-1",
        name = "Home",
        rooms = listOf(
            GoogleHomeRoom(
                id = "living",
                name = "Wohnzimmer",
                structureId = "home-1",
                devices = listOf(
                    GoogleHomeDevice(
                        id = "light-1",
                        name = "Sofa Lamp",
                        roomId = "living",
                        structureId = "home-1",
                        type = GoogleHomeDeviceType.LIGHT,
                        traits = listOf(GoogleHomeTrait.OnOff(true), GoogleHomeTrait.Brightness(60)),
                        isFavorite = true,
                    ),
                    GoogleHomeDevice(
                        id = "lock-1",
                        name = "Haustür",
                        roomId = "living",
                        structureId = "home-1",
                        type = GoogleHomeDeviceType.LOCK,
                        traits = listOf(GoogleHomeTrait.Lock(isLocked = false)),
                    ),
                ),
            ),
        ),
    )

    private val sampleEvents = listOf(
        CameraEventEntry("e1", "cam-1", "Front Door", "package", "Package arrived", 1234L, listOf("package")),
    )

    @Before
    fun setUp() {
        published.clear()
        PluginRelayRouter.clearForTest()
        PluginRelayRouter.setPublisher { ns, sub, payload ->
            published.add(Triple(ns, sub, payload))
        }
    }

    @After
    fun tearDown() {
        PluginRelayRouter.clearForTest()
    }

    @Test
    fun sdkDriverExecutesToggleAndCreatesAutomation() = runTest {
        val driver = AndroidGoogleHomeSdkDriver(context = null)
        driver.applySnapshot(GoogleHomeSnapshot(structures = listOf(sampleStructure), cameraEvents = sampleEvents))

        val toggle = driver.executeCommand(GoogleHomeCommand("light-1", "on_off", "turn_off"))
        assertTrue(toggle.success)
        assertFalse(driver.structuresFlow.value.first().allDevices().first { it.id == "light-1" }.isOn)

        val controller = GeminiForHomeController(driver)
        controller.submitPrompt("Abends um 22 Uhr Sofa Lamp aus und Haustür verriegeln", autoExecuteCommands = false)
        val saved = controller.confirmPendingDraft()
        assertTrue(saved.isSuccess)
        assertEquals(1, driver.automationsFlow.value.size)
    }

    @Test
    fun relayDriverSyncsStateAndDispatchesCommand() = runTest {
        val tvDriver = GoogleHomeRelayDriver(isRelayHost = false, deviceId = "tv-living")
        tvDriver.start()
        val payload = GoogleHomeRelayProtocol.encodeSnapshot(
            GoogleHomeSnapshot(structures = listOf(sampleStructure), cameraEvents = sampleEvents, updatedAtMs = 42L),
            senderId = "pixel-phone",
        )
        val routed = PluginRelayRouter.dispatch("homeassistant/synergy/googlehome/state_sync", payload)
        assertTrue(routed)
        assertEquals(2, tvDriver.structuresFlow.value.first().allDevices().size)

        val cmdRes = tvDriver.executeCommand(GoogleHomeCommand("light-1", "on_off", "turn_off"))
        assertTrue(cmdRes.success)
        assertEquals("googlehome", published.last().first)
        assertEquals(GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_REQ, published.last().second)
        tvDriver.stop()
    }

    @Test
    fun relayFallsBackToHomeAssistantWhenPublisherMissing() = runTest {
        PluginRelayRouter.setPublisher(null)
        var fallbackCalled = false
        val haFallback = object : HaGoogleHomeFallbackAdapter {
            override val isAvailable: Boolean = true
            override suspend fun executeCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
                fallbackCalled = true
                return GoogleHomeCommandResult(true, "HA executed", command.deviceId)
            }
        }
        val tvDriver = GoogleHomeRelayDriver(isRelayHost = false, haFallback = haFallback)
        val result = tvDriver.executeCommand(GoogleHomeCommand("light-1", "on_off", "turn_off"))
        assertTrue(result.success)
        assertTrue(fallbackCalled)
    }

    @Test
    fun pluginExposesShelvesSearchActionsAndHealth() = runTest {
        val driver = AndroidGoogleHomeSdkDriver(context = null)
        driver.applySnapshot(GoogleHomeSnapshot(structures = listOf(sampleStructure), cameraEvents = sampleEvents))
        val plugin = GoogleHomePlugin(driver)

        val shelves = plugin.homeShelves()
        assertEquals(2, shelves.size)
        assertEquals("google_home_favorites", shelves.first().id)

        val hits = plugin.search("sofa")
        assertEquals(1, hits.size)
        assertEquals("Sofa Lamp", hits.first().title)

        val ask = plugin.executeAction(GoogleHomePlugin.ACTION_ASK_GEMINI, mapOf("prompt" to "Which lights are on?"))
        assertTrue(ask.success)
        assertTrue(ask.message.contains("Sofa Lamp"))

        val health = plugin.checkHealth()
        assertEquals(PluginHealthStatus.DEGRADED, health.status)
    }

    @Test
    fun sourceModeMergesAndDeduplicatesGoogleHomeAndHaStructures() = runTest {
        val haStructure = GoogleHomeStructure(
            id = "ha-1",
            name = "Home Assistant",
            rooms = listOf(
                GoogleHomeRoom(
                    id = "ha-living",
                    name = "wohnzimmer",
                    structureId = "ha-1",
                    devices = listOf(
                        // Duplicate of Google Home "Sofa Lamp" in Wohnzimmer (must be deduped in MERGED)
                        GoogleHomeDevice("ha-light-dup", "sofa lamp", "ha-living", "ha-1", GoogleHomeDeviceType.LIGHT, listOf(GoogleHomeTrait.OnOff(false))),
                        GoogleHomeDevice("ha-plug-1", "TV Plug", "ha-living", "ha-1", GoogleHomeDeviceType.PLUG, listOf(GoogleHomeTrait.OnOff(true))),
                    ),
                ),
            ),
        )
        val haAdapter = object : HaGoogleHomeFallbackAdapter {
            override val isAvailable: Boolean = true
            override suspend fun executeCommand(command: GoogleHomeCommand) = GoogleHomeCommandResult(true, "HA ok", command.deviceId)
            override suspend fun fetchStructures(): List<GoogleHomeStructure> = listOf(haStructure)
        }
        val tvDriver = GoogleHomeRelayDriver(isRelayHost = false, haFallback = haAdapter)
        tvDriver.handleRelayMessage(
            "home/synergy/googlehome/state_sync",
            GoogleHomeRelayProtocol.encodeSnapshot(GoogleHomeSnapshot(structures = listOf(sampleStructure)), "phone"),
        )
        tvDriver.refreshStructures()
        assertEquals(3, tvDriver.structuresFlow.value.flatMap { it.allDevices() }.size)

        tvDriver.setSourceMode(GoogleHomeSourceMode.GOOGLE_HOME_ONLY)
        assertEquals(2, tvDriver.structuresFlow.value.flatMap { it.allDevices() }.size)

        tvDriver.setSourceMode(GoogleHomeSourceMode.HOME_ASSISTANT_ONLY)
        assertEquals(2, tvDriver.structuresFlow.value.flatMap { it.allDevices() }.size)
    }

    @Test
    fun phoneHostHandlesCommissioningRequestAndPublishesAck() = runTest {
        var commissioningPayloadSeen: String? = null
        val local = object : GoogleHomeDriver {
            override val structuresFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<GoogleHomeStructure>())
            override val automationsFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<GoogleHomeAutomation>())
            override val cameraEventsFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<CameraEventEntry>())
            override val capabilities = kotlinx.coroutines.flow.MutableStateFlow(GoogleHomeCapabilities(matterCommissioningSupported = true))
            override suspend fun executeCommand(command: GoogleHomeCommand) = GoogleHomeCommandResult(true, "ok")
            override suspend fun triggerAutomation(automationId: String) = GoogleHomeCommandResult(true, "ok")
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft) = Result.failure<GoogleHomeAutomation>(UnsupportedOperationException())
            override suspend fun startCommissioning(setupPayload: String?): GoogleHomeCommandResult {
                commissioningPayloadSeen = setupPayload
                return GoogleHomeCommandResult(true, "Commissioning started")
            }
        }
        val host = GoogleHomeRelayDriver(isRelayHost = true, localDriver = local, scope = this)
        host.handleRelayMessage("home/synergy/googlehome/${GoogleHomeRelayProtocol.SUBTOPIC_COMMISSIONING_REQ}", "MT:Y.K9042C00KA0648G00")
        testScheduler.advanceUntilIdle()
        assertEquals("MT:Y.K9042C00KA0648G00", commissioningPayloadSeen)
        assertTrue(published.any { it.first == "googlehome" && it.second == GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK })
    }

    @Test
    fun relayClientPublishesAndHostHandlesCreateAutomation() = runTest {
        val draft = GoogleHomeAutomationDraft(
            name = "Night Lights Off",
            originalPrompt = "Turn off sofa lamp at 22:00",
            locale = "en",
            trigger = GoogleHomeTrigger(type = "time", description = "At 22:00", cronOrTime = "22:00"),
            actions = listOf(
                GoogleHomeActionSpec(
                    targetId = "light-1",
                    targetName = "Sofa Lamp",
                    traitName = "on_off",
                    command = "turn_off",
                    params = mapOf("fade" to "fast"),
                ),
            ),
            warnings = listOf("verify room"),
            confidence = 0.92,
        )

        val tvClient = GoogleHomeRelayDriver(isRelayHost = false, deviceId = "tv-living", scope = this)
        val clientRes = tvClient.createAutomation(draft)
        assertTrue(clientRes.isSuccess)
        val queued = clientRes.getOrThrow()
        assertTrue(queued.id.startsWith("auto-pending-"))
        assertFalse(queued.enabled)
        val reqMsg = published.last()
        assertEquals(GoogleHomeRelayProtocol.NAMESPACE, reqMsg.first)
        assertEquals(GoogleHomeRelayDriver.SUBTOPIC_AUTOMATION_CREATE_REQ, reqMsg.second)

        var hostReceivedDraft: GoogleHomeAutomationDraft? = null
        val local = object : GoogleHomeDriver {
            override val structuresFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<GoogleHomeStructure>())
            override val automationsFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<GoogleHomeAutomation>())
            override val cameraEventsFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<CameraEventEntry>())
            override val capabilities = kotlinx.coroutines.flow.MutableStateFlow(GoogleHomeCapabilities())
            override suspend fun executeCommand(command: GoogleHomeCommand) = GoogleHomeCommandResult(true, "ok")
            override suspend fun triggerAutomation(automationId: String) = GoogleHomeCommandResult(true, "ok")
            override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
                hostReceivedDraft = draft
                return Result.success(
                    GoogleHomeAutomation(
                        id = "auto-created-1",
                        name = draft.name,
                        structureId = "home-1",
                        enabled = true,
                        trigger = draft.trigger,
                        actions = draft.actions,
                    ),
                )
            }
            override suspend fun startCommissioning(setupPayload: String?) = GoogleHomeCommandResult(true, "ok")
        }
        val host = GoogleHomeRelayDriver(isRelayHost = true, localDriver = local, scope = this)
        host.handleRelayMessage("home/synergy/googlehome/${GoogleHomeRelayDriver.SUBTOPIC_AUTOMATION_CREATE_REQ}", reqMsg.third)
        testScheduler.advanceUntilIdle()
        assertEquals(draft, hostReceivedDraft)
        val ackMsg = published.last()
        assertEquals(GoogleHomeRelayProtocol.NAMESPACE, ackMsg.first)
        assertEquals(GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK, ackMsg.second)
        val ack = GoogleHomeRelayProtocol.decodeCommandResult(ackMsg.third).getOrThrow()
        assertTrue(ack.success)
        assertEquals("auto-created-1", ack.deviceId)
        assertEquals(queued.id, ack.requestId)

        PluginRelayRouter.setPublisher(null)
        val offlineRes = tvClient.createAutomation(draft)
        assertTrue(offlineRes.isFailure)
        assertTrue(offlineRes.exceptionOrNull() is IllegalStateException)
    }
}
