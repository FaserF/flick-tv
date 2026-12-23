package de.faserf.desktop

import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.protocol.CastProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopCastBridgeTest {
    @Test
    fun txtPropertiesRoundTripIntoAnnouncement() {
        val original = CastServiceAnnouncement(
            id = "win-desktop-01",
            name = "Desktop Cinema",
            host = "192.0.2.42",
            port = CastProtocol.DEFAULT_PORT,
            wsPath = CastProtocol.DEFAULT_WS_PATH,
            protocolVersion = CastProtocol.PROTOCOL_VERSION,
            capabilities = setOf("video", "music", "hdr"),
            deviceType = "windows-desktop",
            source = CastDiscoverySource.MDNS,
        )

        val txt = DesktopCastBridge.buildTxtProperties(original)
        val parsed = assertNotNull(
            DesktopCastBridge.parseTxtAnnouncement(original.name, original.host, original.port, txt),
        )

        assertEquals(original.id, parsed.id)
        assertEquals(original.name, parsed.name)
        assertEquals(original.host, parsed.host)
        assertEquals(original.port, parsed.port)
        assertEquals(original.wsPath, parsed.wsPath)
        assertEquals(original.capabilities, parsed.capabilities)
        assertEquals(original.deviceType, parsed.deviceType)
        assertEquals(CastDiscoverySource.MDNS, parsed.source)
    }

    @Test
    fun malformedAnnouncementReturnsNull() {
        assertNull(DesktopCastBridge.parseTxtAnnouncement("TV", "", 48640, mapOf("id" to "abc")))
        assertNull(DesktopCastBridge.parseTxtAnnouncement("TV", "192.0.2.1", 0, mapOf("id" to "abc")))
        assertNull(DesktopCastBridge.parseTxtAnnouncement("TV", "192.0.2.1", 48640, emptyMap()))
    }
}
