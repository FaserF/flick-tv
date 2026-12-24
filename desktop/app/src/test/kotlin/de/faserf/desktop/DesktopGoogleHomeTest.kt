// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.ui.DesktopGoogleHomeState
import de.faserf.googlehome.CameraEventEntry
import de.faserf.googlehome.GoogleHomeCommand
import de.faserf.googlehome.GoogleHomeDevice
import de.faserf.googlehome.GoogleHomeDeviceType
import de.faserf.googlehome.GoogleHomeRoom
import de.faserf.googlehome.GoogleHomeSnapshot
import de.faserf.googlehome.GoogleHomeStructure
import de.faserf.googlehome.GoogleHomeTrait
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopGoogleHomeTest {
    private val snapshot = GoogleHomeSnapshot(
        structures = listOf(
            GoogleHomeStructure(
                id = "h1",
                name = "Home",
                rooms = listOf(
                    GoogleHomeRoom(
                        id = "living",
                        name = "Wohnzimmer",
                        structureId = "h1",
                        devices = listOf(
                            GoogleHomeDevice(
                                id = "l1",
                                name = "Desk Lamp",
                                roomId = "living",
                                structureId = "h1",
                                type = GoogleHomeDeviceType.LIGHT,
                                traits = listOf(GoogleHomeTrait.OnOff(true)),
                            ),
                        ),
                    ),
                    GoogleHomeRoom(
                        id = "kitchen",
                        name = "Küche",
                        structureId = "h1",
                        devices = listOf(
                            GoogleHomeDevice(
                                id = "l2",
                                name = "Kitchen Strip",
                                roomId = "kitchen",
                                structureId = "h1",
                                type = GoogleHomeDeviceType.LIGHT,
                                traits = listOf(GoogleHomeTrait.OnOff(true)),
                            ),
                        ),
                    ),
                ),
            ),
        ),
        cameraEvents = listOf(
            CameraEventEntry("ev1", "cam1", "Door", "package", "Package delivered", 100L, listOf("package")),
        ),
        sourceDeviceId = "pixel-phone",
    )

    @Test
    fun askHomeReturnsLiveAnswerWithoutCommands() = runTest {
        val state = DesktopGoogleHomeState()
        val dispatched = mutableListOf<GoogleHomeCommand>()
        val (msg, draft) = state.submitPrompt("Welche Lichter sind an?", snapshot) { dispatched.add(it) }
        assertTrue(msg.contains("Desk Lamp"))
        assertNull(draft)
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun commandWithExceptionDispatchesExpectedDeviceOnly() = runTest {
        val state = DesktopGoogleHomeState()
        val dispatched = mutableListOf<GoogleHomeCommand>()
        val (msg, draft) = state.submitPrompt("Alle Lichter außer Küche aus", snapshot) { dispatched.add(it) }
        assertNull(draft)
        assertEquals(listOf("l1"), dispatched.map { it.deviceId })
        assertTrue(msg.contains("1 sent"))
    }

    @Test
    fun helpMeCreateReturnsAutomationDraft() = runTest {
        val state = DesktopGoogleHomeState()
        val (_, draft) = state.submitPrompt("Abends um 22 Uhr Wohnzimmer aus", snapshot) {}
        val created = assertNotNull(draft)
        assertTrue(created.isValid)
        assertEquals("22:00", created.trigger.cronOrTime)
    }

    @Test
    fun sourceFilterSplitsGoogleHomeAndHomeAssistantDevices() {
        val state = DesktopGoogleHomeState()
        val devices = listOf(
            GoogleHomeDevice("1", "Nest Hub", "r", "h", GoogleHomeDeviceType.LIGHT, source = "google_home"),
            GoogleHomeDevice("2", "Zigbee Bulb", "r", "h", GoogleHomeDeviceType.LIGHT, source = "ha"),
        )
        assertEquals(2, state.filterDevices(devices, de.faserf.desktop.ui.GoogleHomeSourceFilter.MERGED).size)
        assertEquals(listOf("1"), state.filterDevices(devices, de.faserf.desktop.ui.GoogleHomeSourceFilter.GOOGLE_HOME).map { it.id })
        assertEquals(listOf("2"), state.filterDevices(devices, de.faserf.desktop.ui.GoogleHomeSourceFilter.HOME_ASSISTANT).map { it.id })
    }
}
