// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import de.faserf.hamqtt.OsMessagingMessage
import de.faserf.hamqtt.OsMessagingThread
import de.faserf.hamqtt.PluginRelayRouter
import de.faserf.messaginghub.core.ChatMessage
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingCapabilities
import de.faserf.messaginghub.core.MessagingCommandResult
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessagingRelayProtocol
import de.faserf.messaginghub.core.MessagingTransportDriver
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.plugin.PluginHealthStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagingHubTest {
    private class FakeDriver(
        override val driverId: String,
        initialThreads: List<ConversationThread>,
    ) : MessagingTransportDriver {
        override val threadsFlow: StateFlow<List<ConversationThread>> = MutableStateFlow(initialThreads)
        override val capabilities: StateFlow<MessagingCapabilities> = MutableStateFlow(
            MessagingCapabilities(canReadNotifications = true, canInlineReply = true, canMarkRead = true),
        )
        val replies = mutableListOf<Pair<String, String>>()
        val markedRead = mutableListOf<String>()

        override suspend fun sendReply(threadId: String, text: String): MessagingCommandResult {
            replies += threadId to text
            return MessagingCommandResult.ok("Replied")
        }

        override suspend fun markRead(threadId: String): MessagingCommandResult {
            markedRead += threadId
            return MessagingCommandResult.ok("Read")
        }

        override suspend fun openConversation(threadId: String): MessagingCommandResult =
            MessagingCommandResult.ok("Opened")
    }

    @After
    fun tearDown() {
        PluginRelayRouter.clearForTest()
    }

    @Test
    fun convertOsThreadMapsWhatsappAndTelegram() {
        val os = OsMessagingThread(
            key = "k1",
            packageName = "com.whatsapp",
            conversationTitle = "Family",
            sender = "Mom",
            shortcutId = "sc1",
            messages = listOf(OsMessagingMessage("Mom", "Dinner at 7", 1_000L)),
            hasInlineReply = true,
            hasMarkRead = true,
            postTimeMs = 1_100L,
        )
        val converted = OsMessagingDriver.convertOsThread(os)
        assertNotNull(converted)
        assertEquals(MessengerApp.WHATSAPP, converted!!.app)
        assertEquals("Family", converted.title)
        assertTrue(converted.hasInlineReply)
        assertEquals(MessengerApp.TELEGRAM, OsMessagingDriver.appFromMimeType(OsMessagingDriver.MIME_TELEGRAM_PROFILE))
    }

    @Test
    fun relayDriverAppliesTvPrivacyBlurAndReveal() = runTest {
        val tvPolicy = MessagingPrivacyPolicy(
            tvPrivacyBlur = true,
            kidsProfileBlocked = true,
            allowedDeviceIds = setOf("phone-1"),
            isTvDevice = true,
        )
        val driver = MessagingRelayDriver(
            localDeviceId = "tv-1",
            policyProvider = { tvPolicy },
        )
        val sample = ConversationThread(
            threadId = "t1",
            app = MessengerApp.TELEGRAM,
            packageName = "org.telegram.messenger",
            title = "Team",
            sender = "Bob",
            messages = listOf(ChatMessage("m1", "Bob", "Secret deploy", 2_000L)),
            hasInlineReply = true,
            lastTimestampMs = 2_000L,
        )
        val syncJson = MessagingRelayProtocol.encodeInboxSync(
            threads = listOf(sample),
            sourceDeviceId = "phone-1",
            policy = tvPolicy.copy(isTvDevice = false),
        )
        driver.start()
        PluginRelayRouter.dispatch("home/synergy/messaging/inbox_sync", syncJson)
        assertEquals(1, driver.threadsFlow.value.size)
        assertTrue(driver.threadsFlow.value.first().redacted)
        driver.revealThread("t1")
        assertFalse(driver.threadsFlow.value.first().redacted)
        assertEquals("Secret deploy", driver.threadsFlow.value.first().previewText)
        driver.stop()
    }

    @Test
    fun pluginExposesShelvesSearchActionsAndKidsBlock() = runTest {
        val sample = ConversationThread(
            threadId = "wa_1",
            app = MessengerApp.WHATSAPP,
            packageName = "com.whatsapp",
            title = "Alice",
            sender = "Alice",
            phoneE164 = "+491701234567",
            messages = listOf(ChatMessage("m1", "Alice", "Meet at noon", 3_000L)),
            unreadCount = 2,
            hasInlineReply = true,
            hasMarkRead = true,
            lastTimestampMs = 3_000L,
        )
        val fakeOs = FakeDriver("os", listOf(sample))
        var kidsActive = false
        val plugin = MessagingHubPlugin(
            optionsProvider = {
                MessagingHubOptions(enabled = true, isKidsProfileActive = kidsActive)
            },
            osDriver = fakeOs,
        )

        assertEquals(PluginHealthStatus.HEALTHY, plugin.checkHealth().status)
        val shelves = plugin.homeShelves()
        assertEquals(1, shelves.size)
        assertEquals("faserf-app://messaging-hub?thread=wa_1", shelves.first().items.first().deepLink)
        val hits = plugin.search("noon")
        assertEquals(1, hits.size)
        assertEquals("faserf-app://messaging-hub?thread=wa_1", hits.first().deepLink)
        assertTrue(plugin.executeAction(MessagingHubPlugin.ACTION_REPLY, mapOf("thread_id" to "wa_1", "text" to "OK")).success)
        assertEquals(listOf("wa_1" to "OK"), fakeOs.replies)

        kidsActive = true
        assertTrue(plugin.homeShelves().isEmpty())
        assertTrue(plugin.search("noon").isEmpty())
        assertFalse(plugin.executeAction(MessagingHubPlugin.ACTION_REPLY, mapOf("thread_id" to "wa_1", "text" to "Hi")).success)
    }

    @Test
    fun encryptedRingBufferCapsAtFiftyMessagesAndRoundTrips() {
        val ring = EncryptedMessagingRingBuffer(EncryptedMessagingRingBuffer.AesGcmInMemoryStorage())
        val messages = (1..75).map { idx ->
            ChatMessage(id = "m$idx", sender = "Alice", text = "Message $idx", timestampMs = idx.toLong() * 100L)
        }
        ring.recordAll(
            listOf(
                ConversationThread(
                    threadId = "wa_bulk",
                    app = MessengerApp.WHATSAPP,
                    packageName = "com.whatsapp",
                    title = "Alice",
                    sender = "Alice",
                    messages = messages,
                    lastTimestampMs = 7_500L,
                ),
            ),
        )
        val snap = ring.snapshot()
        assertEquals(1, snap.size)
        assertEquals(50, snap.first().messages.size)
        assertEquals("m75", snap.first().messages.maxBy { it.timestampMs }.id)
        ring.clear()
        assertTrue(ring.snapshot().isEmpty())
    }
}
