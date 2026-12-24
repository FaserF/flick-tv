// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MessagingNotificationBridgeTest {
    @Before
    fun setUp() {
        PluginRelayRouter.clearForTest()
        MessagingNotificationBridge.clearForTest()
    }

    @After
    fun tearDown() {
        PluginRelayRouter.clearForTest()
        MessagingNotificationBridge.clearForTest()
    }

    @Test
    fun relayRouterDispatchesSynergyAndPrefixedTopics() {
        val seen = mutableListOf<Pair<String, String>>()
        PluginRelayRouter.registerHandler("messaging") { topic, payload ->
            seen += topic to payload
        }

        assertTrue(PluginRelayRouter.dispatch("faserf/synergy/messaging/threads", """{"ok":true}"""))
        assertTrue(PluginRelayRouter.dispatch("messaging/reply", """{"id":"1"}"""))
        assertFalse(PluginRelayRouter.dispatch("faserf/synergy/googlehome/state", "{}"))
        assertEquals(2, seen.size)
        assertEquals("faserf/synergy/messaging/threads", seen[0].first)
        assertEquals("messaging/reply", seen[1].first)
    }

    @Test
    fun relayRouterUnregistersAndIgnoresUnknownNamespaces() {
        var count = 0
        PluginRelayRouter.registerHandler("googlehome") { _, _ -> count++ }
        assertTrue(PluginRelayRouter.dispatch("home/synergy/googlehome/cmd", "{}"))
        PluginRelayRouter.unregisterHandler("googlehome")
        assertFalse(PluginRelayRouter.dispatch("home/synergy/googlehome/cmd", "{}"))
        assertEquals(1, count)
    }

    @Test
    fun relayRouterPublishesThroughBoundPublisher() {
        val published = mutableListOf<Triple<String, String, String>>()
        assertFalse(PluginRelayRouter.publish("appstore", "sync", "{}"))

        PluginRelayRouter.setPublisher { ns, sub, payload ->
            published += Triple(ns, sub, payload)
        }
        assertTrue(PluginRelayRouter.publish("AppStore", "/sync/", """{"v":1}"""))
        assertFalse(PluginRelayRouter.publish("", "sync", "{}"))
        assertFalse(PluginRelayRouter.publish("appstore", "/", "{}"))
        assertEquals(listOf(Triple("appstore", "sync", """{"v":1}""")), published)
    }

    @Test
    fun relayRouterCatchesHandlerExceptionsSafely() {
        PluginRelayRouter.registerHandler("appstore") { _, _ ->
            throw IllegalStateException("boom")
        }
        assertFalse(PluginRelayRouter.dispatch("faserf/synergy/appstore/update", "{}"))
    }

    @Test
    fun supportedPackagesAcceptsWhatsAppAndTelegramVariantsOnly() {
        assertTrue(MessagingNotificationBridge.isSupportedPackage("com.whatsapp"))
        assertTrue(MessagingNotificationBridge.isSupportedPackage("com.whatsapp.w4b"))
        assertTrue(MessagingNotificationBridge.isSupportedPackage("org.telegram.messenger"))
        assertTrue(MessagingNotificationBridge.isSupportedPackage("org.telegram.messenger.web"))
        assertTrue(MessagingNotificationBridge.isSupportedPackage("org.thunderdog.challegram"))
        assertTrue(MessagingNotificationBridge.isSupportedPackage("tw.nekomimi.nekogram"))
        assertFalse(MessagingNotificationBridge.isSupportedPackage("com.android.vending"))
        assertFalse(MessagingNotificationBridge.isSupportedPackage(null))
        assertFalse(MessagingNotificationBridge.isSupportedPackage(""))
    }

    @Test
    fun filterAndNormalizeMessagesDropsBlankSortsAndCaps() {
        val raw = listOf(
            OsMessagingMessage("  Alice ", "  later ", 2_000L),
            OsMessagingMessage("Bob", "   ", 3_000L),
            OsMessagingMessage("Alice", "first", 1_000L),
            OsMessagingMessage("Bob", "newest", 4_000L),
        )
        val result = MessagingNotificationBridge.filterAndNormalizeMessages(raw, maxMessages = 2)
        assertEquals(2, result.size)
        assertEquals(OsMessagingMessage("Alice", "later", 2_000L), result[0])
        assertEquals(OsMessagingMessage("Bob", "newest", 4_000L), result[1])
    }

    @Test
    fun sortThreadsOrdersNewestActivityFirst() {
        val older = OsMessagingThread(
            key = "k1",
            packageName = "com.whatsapp",
            conversationTitle = "Alice",
            sender = "Alice",
            shortcutId = null,
            messages = listOf(OsMessagingMessage("Alice", "hi", 1_000L)),
            hasInlineReply = true,
            hasMarkRead = true,
            postTimeMs = 1_000L,
        )
        val newerMsg = OsMessagingThread(
            key = "k2",
            packageName = "org.telegram.messenger",
            conversationTitle = "Family",
            sender = "Bob",
            shortcutId = "sc2",
            messages = listOf(OsMessagingMessage("Bob", "on my way", 5_000L)),
            hasInlineReply = true,
            hasMarkRead = false,
            postTimeMs = 2_000L,
        )
        val newerPostOnly = OsMessagingThread(
            key = "k3",
            packageName = "com.whatsapp.w4b",
            conversationTitle = "Support",
            sender = "Support",
            shortcutId = null,
            messages = emptyList(),
            hasInlineReply = false,
            hasMarkRead = false,
            postTimeMs = 3_000L,
        )
        val sorted = MessagingNotificationBridge.sortThreads(listOf(older, newerPostOnly, newerMsg))
        assertEquals(listOf("k2", "k3", "k1"), sorted.map { it.key })
    }

    @Test
    fun actionLabelMatchersHandleEnglishAndGerman() {
        assertTrue(MessagingNotificationBridge.isMarkReadLabel("Mark as read"))
        assertTrue(MessagingNotificationBridge.isMarkReadLabel("Als gelesen markieren"))
        assertFalse(MessagingNotificationBridge.isMarkReadLabel("Reply"))
        assertTrue(MessagingNotificationBridge.isReplyLabel("Reply"))
        assertTrue(MessagingNotificationBridge.isReplyLabel("Antworten"))
        assertFalse(MessagingNotificationBridge.isReplyLabel("Mute"))
    }

    @Test
    fun pluginsSyncChangedListenerAndPublisherWorkEndToEnd() {
        val published = mutableListOf<Triple<String, String, String>>()
        val received = mutableListOf<String>()
        PluginRelayRouter.setPublisher { ns, sub, payload ->
            published += Triple(ns, sub, payload)
        }
        PluginRelayRouter.registerPluginsSyncChangedListener { payload ->
            received += payload
        }

        assertTrue(PluginRelayRouter.notifyPluginsSyncChanged(deviceId = "pixel-9", reason = "install"))
        assertEquals(1, published.size)
        assertEquals(PluginRelayRouter.NAMESPACE_PLUGINS, published.first().first)
        assertEquals(PluginRelayRouter.SUBTOPIC_SYNC_CHANGED, published.first().second)
        assertTrue(published.first().third.contains("pixel-9"))

        assertTrue(PluginRelayRouter.dispatch("faserf/synergy/plugins/sync_changed", """{"device_id":"tv-1"}"""))
        assertFalse(PluginRelayRouter.dispatch("faserf/synergy/plugins/other", "{}"))
        assertEquals(1, received.size)
        assertEquals("""{"device_id":"tv-1"}""", received.first())

        PluginRelayRouter.unregisterPluginsSyncChangedListener()
        assertFalse(PluginRelayRouter.dispatch("faserf/synergy/plugins/sync_changed", "{}"))
    }
}
