// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.relay.DesktopEncryptedRingBuffer
import de.faserf.desktop.relay.DesktopRelayClient
import de.faserf.desktop.relay.RelayBufferEntry
import de.faserf.googlehome.GoogleHomeDevice
import de.faserf.googlehome.GoogleHomeDeviceType
import de.faserf.googlehome.GoogleHomeRelayProtocol
import de.faserf.googlehome.GoogleHomeRoom
import de.faserf.googlehome.GoogleHomeSnapshot
import de.faserf.googlehome.GoogleHomeStructure
import de.faserf.messaginghub.core.ChatMessage
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessagingRelayProtocol
import de.faserf.messaginghub.core.MessagingSource
import de.faserf.messaginghub.core.MessengerApp
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopRelayClientTest {
    @Test
    fun encryptedRingBufferRoundtripsAndEnforces50Cap() {
        val dir = Files.createTempDirectory("shl-ring-test")
        try {
            val buf = DesktopEncryptedRingBuffer(dataDir = dir, capacity = 50, isWindows = false)
            for (i in 1..60) {
                buf.append(RelayBufferEntry("id-$i", "homeassistant/synergy/messaging/inbox_sync", """{"n":$i}""", i.toLong()))
            }
            assertEquals(50, buf.size())
            assertEquals("id-60", buf.list().first().id)
            assertEquals("id-11", buf.list().last().id)

            // File on disk must be encrypted (not contain plaintext JSON).
            val rawDisk = Files.readString(dir.resolve("relay-ring-buffer.enc"), Charsets.ISO_8859_1)
            assertFalse(rawDisk.contains("homeassistant/synergy"))

            // Reload from disk verifies persistence + decryption.
            val reloaded = DesktopEncryptedRingBuffer(dataDir = dir, capacity = 50, isWindows = false)
            assertEquals(50, reloaded.size())
            assertEquals("id-60", reloaded.list().first().id)
            reloaded.clear()
            assertEquals(0, reloaded.size())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun relayClientRoutesMessagingAndGoogleHomeAndRestoresFromRingBuffer() {
        val dir = Files.createTempDirectory("shl-relay-test")
        try {
            val buf = DesktopEncryptedRingBuffer(dataDir = dir, capacity = 50, isWindows = false)
            val relay = DesktopRelayClient(ringBuffer = buf, deviceId = "win-test")

            val thread = ConversationThread(
                threadId = "t1",
                app = MessengerApp.WHATSAPP,
                packageName = "com.whatsapp",
                title = "Alice",
                sender = "Alice",
                messages = listOf(ChatMessage("m1", "Alice", "Hello Desktop", 1000L)),
                hasInlineReply = true,
                source = MessagingSource.RELAY,
            )
            val msgPayload = MessagingRelayProtocol.encodeInboxSync(
                threads = listOf(thread),
                sourceDeviceId = "pixel-1",
                policy = MessagingPrivacyPolicy(isTvDevice = false, tvPrivacyBlur = false),
            )
            relay.handleIncoming("homeassistant/synergy/messaging/inbox_sync", msgPayload)
            assertEquals(1, relay.messagingThreads.value.size)
            assertEquals("Alice", relay.messagingThreads.value.first().title)

            val snap = GoogleHomeSnapshot(
                structures = listOf(
                    GoogleHomeStructure(
                        id = "s1",
                        name = "Home",
                        rooms = listOf(
                            GoogleHomeRoom(
                                id = "r1",
                                name = "Desk",
                                structureId = "s1",
                                devices = listOf(
                                    GoogleHomeDevice("d1", "Lamp", "r1", "s1", GoogleHomeDeviceType.LIGHT, source = "google_home"),
                                ),
                            ),
                        ),
                    ),
                ),
                sourceDeviceId = "pixel-1",
            )
            relay.handleIncoming("homeassistant/synergy/googlehome/state_sync", GoogleHomeRelayProtocol.encodeSnapshot(snap))
            assertEquals(1, relay.googleHomeSnapshot.value.structures.size)

            // New relay instance sharing same encrypted ring buffer restores messaging threads.
            val restored = DesktopRelayClient(ringBuffer = DesktopEncryptedRingBuffer(dataDir = dir, isWindows = false))
            assertEquals(1, restored.messagingThreads.value.size)
            assertTrue(restored.messagingThreads.value.first().threadId == "t1")
            relay.close()
            restored.close()
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
